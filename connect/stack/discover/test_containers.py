import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import containers as ct

D1 = "sha256:" + "1" * 64
D2 = "sha256:" + "2" * 64


class Refs(unittest.TestCase):
    def test_docker_hub_names(self):
        self.assertEqual(ct.parse_ref("deluan/navidrome:latest"), {"host": ct.HUB, "repo": "deluan/navidrome", "tag": "latest", "digest": None})
        self.assertEqual(ct.parse_ref("python:3.12-alpine")["repo"], "library/python")
        self.assertEqual(ct.parse_ref("nginx")["tag"], "latest")

    def test_other_registries_digests_and_ports(self):
        got = ct.parse_ref("ghcr.io/owner/image:1.2")
        self.assertEqual((got["host"], got["repo"], got["tag"]), ("ghcr.io", "owner/image", "1.2"))
        self.assertEqual(ct.parse_ref("python:3.12-alpine@sha256:abc")["digest"], "sha256:abc")
        self.assertEqual(ct.parse_ref("localhost:5000/x/y:t")["host"], "localhost:5000")
        self.assertIsNone(ct.parse_ref(""))
        self.assertIsNone(ct.parse_ref(None))

    def test_locally_built_images_have_no_registry(self):
        self.assertFalse(ct.is_remote("piterfy-caddy"))
        self.assertFalse(ct.is_remote(""))
        self.assertTrue(ct.is_remote("caddy:2-alpine"))
        self.assertTrue(ct.is_remote("ghcr.io/o/piterfy-thing:1"))


class Versions(unittest.TestCase):
    def test_parse(self):
        self.assertEqual(ct.parse_version("v0.64.0"), (0, 64, 0))
        self.assertEqual(ct.parse_version("0.26.0.0+e42a525d"), (0, 26, 0, 0))
        self.assertEqual(ct.parse_version("2.11.4"), (2, 11, 4))
        self.assertIsNone(ct.parse_version("latest"))
        self.assertIsNone(ct.parse_version("3.12-alpine"))
        self.assertIsNone(ct.parse_version(None))

    def test_classify(self):
        self.assertEqual(ct.classify((0, 64, 0), (1, 0, 0)), "major")
        self.assertEqual(ct.classify((0, 64, 0), (0, 65, 0)), "minor")
        self.assertEqual(ct.classify((0, 64, 0), (0, 64, 1)), "patch")
        self.assertIsNone(ct.classify((0, 64, 0), (0, 64, 0)))
        self.assertIsNone(ct.classify((0, 64, 0), (0, 63, 9)))
        self.assertIsNone(ct.classify((0, 64), (0, 64, 0)))                # 0.64 == 0.64.0
        self.assertIsNone(ct.classify(None, (1, 0)))

    def test_newest_tag_ignores_variants_and_older_versions(self):
        tags = ["latest", "0.63.2", "0.64.0", "0.64", "0.65.0-rc1", "0.65.1", "0.65", "develop", "0.65.1-alpine", "0.60.0"]
        self.assertEqual(ct.newest_version_tag(tags, (0, 64, 0)), ("0.65.1", (0, 65, 1)))
        self.assertIsNone(ct.newest_version_tag(tags, (0, 65, 1)))
        self.assertIsNone(ct.newest_version_tag([], (1, 0)))
        self.assertIsNone(ct.newest_version_tag(None, (1, 0)))

    def test_newest_tag_keeps_v_prefix_style_free(self):
        self.assertEqual(ct.newest_version_tag(["v2.11.4", "v2.11.5", "2.11.6"], (2, 11, 4))[1], (2, 11, 6))

    def test_short_digest(self):
        self.assertEqual(ct.short_digest("repo@" + D1), "sha256:" + "1" * 12 + "…")
        self.assertEqual(ct.short_digest(""), "?")


class FakeFetch:
    """Rejestr udający Docker Hub z tokenem: bez tokenu 401, z tokenem manifesty i lista znaczników."""

    def __init__(self, digests, tags, pages=None):
        self.digests, self.tags, self.pages, self.calls, self.token_calls = digests, tags, pages, [], 0

    def __call__(self, url, headers=None):
        headers = headers or {}
        self.calls.append(url)
        if "auth.docker.io" in url:
            self.token_calls += 1
            return 200, {}, json.dumps({"token": "T0KEN"}).encode()
        if headers.get("Authorization") != "Bearer T0KEN":
            return 401, {"www-authenticate": 'Bearer realm="https://auth.docker.io/token",service="registry.docker.io",scope="repository:x:pull"'}, b""
        if "/manifests/" in url:
            repo_tag = url.split("/v2/")[1].replace("/manifests/", ":")
            if repo_tag in self.digests:
                return 200, {"docker-content-digest": self.digests[repo_tag]}, b"{}"
            return 404, {}, b""
        if "/tags/list" in url:
            repo = url.split("/v2/")[1].split("/tags/list")[0]
            if self.pages and "page=2" in url:
                return 200, {}, json.dumps({"tags": self.pages[1]}).encode()
            body = {"tags": self.pages[0] if self.pages else self.tags.get(repo, [])}
            link = {"link": '</v2/%s/tags/list?n=1000&page=2>; rel="next"' % repo} if self.pages else {}
            return 200, link, json.dumps(body).encode()
        return 500, {}, b""


def item(**kw):
    base = {"container": "piterfy-navidrome", "service": "piterfy-navidrome", "config_image": "deluan/navidrome:latest",
            "image_id": "sha256:local", "repo_digests": ["deluan/navidrome@" + D1], "version": "0.64.0", "built": False,
            "base_image": None, "base_repo_digests": []}
    base.update(kw)
    return base


class Registry(unittest.TestCase):
    def test_token_flow_and_digest(self):
        fetch = FakeFetch({"deluan/navidrome:latest": D2}, {})
        registry = ct.Registry(fetch)
        self.assertEqual(registry.digest(ct.parse_ref("deluan/navidrome:latest")), D2)
        self.assertEqual(registry.digest(ct.parse_ref("deluan/navidrome:latest")), D2)
        self.assertEqual(fetch.token_calls, 1)                              # token jest zapamiętany

    def test_unknown_manifest_raises(self):
        registry = ct.Registry(FakeFetch({}, {}))
        with self.assertRaises(RuntimeError):
            registry.digest(ct.parse_ref("a/b:c"))

    def test_tag_pages_are_followed(self):
        fetch = FakeFetch({}, {}, pages=[["0.1.0", "latest"], ["0.2.0"]])
        self.assertEqual(ct.Registry(fetch).tags(ct.parse_ref("a/b")), ["0.1.0", "latest", "0.2.0"])


class CheckItems(unittest.TestCase):
    def check(self, it, digests, tags=None):
        return ct.check_item(it, ct.Registry(FakeFetch(digests, tags or {})))

    def test_up_to_date(self):
        got = self.check(item(), {"deluan/navidrome:latest": D1}, {"deluan/navidrome": ["0.64.0", "latest"]})
        self.assertEqual((got["status"], got["kind"], got["error"]), ("ok", None, None))

    def test_newer_minor_version(self):
        got = self.check(item(), {"deluan/navidrome:latest": D2}, {"deluan/navidrome": ["0.64.0", "0.65.1", "latest"]})
        self.assertEqual((got["status"], got["kind"], got["current"], got["latest"]), ("update", "minor", "0.64.0", "0.65.1"))

    def test_same_version_but_new_image_is_a_digest_update(self):
        got = self.check(item(), {"deluan/navidrome:latest": D2}, {"deluan/navidrome": ["0.64.0", "latest"]})
        self.assertEqual((got["status"], got["kind"], got["latest"], got["current"]), ("update", "digest", "nowy obraz", "0.64.0"))

    def test_digest_update_without_a_version_label_shows_a_short_digest(self):
        it = item(config_image="cloudflare/cloudflared:latest", service="piterfy-cloudflared", version=None,
                  repo_digests=["cloudflare/cloudflared@" + D1])
        got = self.check(it, {"cloudflare/cloudflared:latest": D2})
        self.assertEqual((got["status"], got["kind"], got["name"]), ("update", "digest", "cloudflared"))
        self.assertTrue(got["current"].startswith("sha256:1111"))

    def test_pinned_floating_tag(self):
        it = item(config_image="python:3.12-alpine", service="piterfy-discover", version=None, repo_digests=["python@" + D1])
        self.assertEqual(self.check(it, {"library/python:3.12-alpine": D1})["status"], "ok")
        self.assertEqual(self.check(it, {"library/python:3.12-alpine": D2})["kind"], "digest")

    def test_built_image_is_checked_through_its_base(self):
        it = item(service="piterfy-caddy", config_image="piterfy-caddy", built=True, version="2.11.4", repo_digests=[],
                  base_image="caddy:2-alpine", base_repo_digests=["caddy@" + D1])
        got = self.check(it, {"library/caddy:2-alpine": D2}, {"library/caddy": ["2.11.4", "2.11.5", "2-alpine"]})
        # znacznik „2-alpine” nie jest wersją, więc nowsze numery wersji nie są szukane; zostaje porównanie skrótu bazy
        self.assertEqual((got["status"], got["kind"], got["name"]), ("update", "digest", "caddy"))

    def test_built_image_without_base_is_unknown_not_an_error(self):
        got = self.check(item(service="piterfy-beets", config_image="piterfy-beets", built=True, base_image=None), {})
        self.assertEqual((got["status"], got["error"]), ("unknown", "obraz zbudowany lokalnie bez obrazu bazowego"))

    def test_missing_local_digest_cannot_be_compared(self):
        got = self.check(item(repo_digests=[]), {"deluan/navidrome:latest": D2}, {"deluan/navidrome": ["0.64.0"]})
        self.assertEqual(got["status"], "unknown")
        self.assertIn("brak lokalnego skrótu", got["error"])

    def test_registry_errors_are_contained(self):
        got = self.check(item(), {})                                        # manifest 404
        self.assertEqual(got["status"], "error")
        self.assertIn("404", got["error"])


class Whole(unittest.TestCase):
    def report(self):
        return {"generated": "2026-11-29T00:00:00+00:00", "containers": [
            item(), item(service="piterfy-slskd", config_image="slskd/slskd:latest", version="0.26.0.0+e42a525d", repo_digests=["slskd/slskd@" + D1]),
            "śmieć", {"container": "piterfy-x"}]}

    def test_updates_summary_and_garbage_entries(self):
        registry = ct.Registry(FakeFetch({"deluan/navidrome:latest": D2, "slskd/slskd:latest": D1},
                                         {"deluan/navidrome": ["0.64.0", "0.64.3"], "slskd/slskd": ["0.26.0"]}))
        result = ct.check(self.report(), registry, now=1_800_000_000.0)
        self.assertEqual(len(result["items"]), 3)                           # „śmieć” pominięty
        self.assertEqual([(u["name"], u["kind"], u["latest"]) for u in result["updates"]], [("navidrome", "patch", "0.64.3")])
        self.assertEqual(result["v"], 1)
        self.assertEqual(result["report_generated"], "2026-11-29T00:00:00+00:00")
        self.assertIn("1 do aktualizacji", ct.render(result))

    def test_containers_on_the_same_image_are_one_update(self):
        shared = {"config_image": "python:3.12-alpine", "version": None, "repo_digests": ["python@" + D1]}
        report = {"containers": [item(service="piterfy-discover", **shared), item(service="piterfy-connect", container="piterfy-connect", **shared)]}
        result = ct.check(report, ct.Registry(FakeFetch({"library/python:3.12-alpine": D2}, {})))
        self.assertEqual(len(result["items"]), 2)
        self.assertEqual([(u["name"], u["kind"]) for u in result["updates"]], [("discover, connect", "digest")])

    def test_built_image_with_unknown_base_digest_explains_what_to_do(self):
        got = ct.check_item(item(service="piterfy-beets", config_image="piterfy-beets", built=True, version=None, repo_digests=[],
                                 base_image="python:3.12-slim", base_repo_digests=[]),
                            ct.Registry(FakeFetch({"library/python:3.12-slim": D2}, {})))
        self.assertEqual(got["status"], "unknown")
        self.assertIn("przebuduj z --pull", got["error"])

    def test_check_never_raises(self):
        self.assertEqual(ct.check(None)["updates"], [])
        self.assertEqual(ct.check({"containers": "x"})["items"], [])

    def test_files(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertIsNone(ct.load_report(Path(folder, "no.json")))
            Path(folder, "r.json").write_text(json.dumps(self.report()), encoding="utf-8")
            self.assertEqual(len(ct.load_report(Path(folder, "r.json"))["containers"]), 4)
            Path(folder, "bad.json").write_text("{x", encoding="utf-8")
            self.assertIsNone(ct.load_report(Path(folder, "bad.json")))
            Path(folder, "list.json").write_text('{"containers": 5}', encoding="utf-8")
            self.assertIsNone(ct.load_report(Path(folder, "list.json")))
            ct.save_check(Path(folder, ct.CHECK_FILE), {"updates": []})
            self.assertEqual(json.loads(Path(folder, ct.CHECK_FILE).read_text(encoding="utf-8")), {"updates": []})

    def test_fake_registry_cli(self):
        with tempfile.TemporaryDirectory() as folder:
            Path(folder, "r.json").write_text(json.dumps(self.report()), encoding="utf-8")
            Path(folder, "f.json").write_text(json.dumps({"digests": {"deluan/navidrome:latest": D2, "slskd/slskd:latest": D1},
                                                          "tags": {"deluan/navidrome": ["0.65.0"]}}), encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()) as out, contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(ct.main(["check", "--report", str(Path(folder, "r.json")), "--fake", str(Path(folder, "f.json"))]), 0)
                self.assertEqual(ct.main(["check", "--report", str(Path(folder, "missing.json"))]), 2)
                self.assertEqual(ct.main([]), 1)
            self.assertIn("navidrome", out.getvalue())


class RefreshInDiscover(unittest.TestCase):
    """discover.refresh_containers: harmonogram, brak raportu (ponowna próba za 6 godzin), zapis wyniku i stanu."""

    def setUp(self):
        import os
        import sys
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))   # report_formatter
        import discover
        self.d = discover
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.saved = (discover.DATA_DIR, discover.CONTAINERS_REPORT, discover.CONTAINERS_CHECK_DAYS, discover.log, ct.check)
        discover.DATA_DIR = Path(self.folder.name)
        discover.CONTAINERS_REPORT = Path(self.folder.name, "containers.json")
        discover.CONTAINERS_CHECK_DAYS = 7
        self.logs = []
        discover.log = self.logs.append
        self.result = {"v": 1, "checked": "2026-11-29T01:00+01:00", "updates": [{"name": "navidrome", "current": "0.64.0", "latest": "0.64.2",
                                                                                   "kind": "patch", "image": "x"}], "items": [], "errors": 0}
        ct.check = lambda report, registry=None, now=None: self.result
        self.addCleanup(self.restore)

    def restore(self):
        (self.d.DATA_DIR, self.d.CONTAINERS_REPORT, self.d.CONTAINERS_CHECK_DAYS, self.d.log, ct.check) = self.saved

    def write_report(self):
        Path(self.folder.name, "containers.json").write_text(json.dumps({"containers": [{"container": "piterfy-navidrome"}]}), encoding="utf-8")

    def test_missing_report_retries_in_six_hours_and_stays_quiet_unless_forced(self):
        state = {}
        self.assertIsNone(self.d.refresh_containers(state))
        self.assertEqual(self.logs, [])
        self.assertAlmostEqual(state["containers_checked"] + 7 * 86400 - 6 * 3600, __import__("time").time(), delta=5)
        self.assertIsNone(self.d.refresh_containers({}, force=True))
        self.assertIn("brak raportu", self.logs[0])

    def test_check_saves_the_file_and_the_state_and_logs_new_updates_once(self):
        self.write_report()
        state = {}
        self.assertEqual(self.d.refresh_containers(state), self.result)
        self.assertEqual(state["containers_check"], {"checked": self.result["checked"], "updates": self.result["updates"]})
        self.assertTrue(Path(self.folder.name, ct.CHECK_FILE).is_file())
        self.assertEqual(len([m for m in self.logs if "dostępna aktualizacja navidrome" in m]), 1)
        self.assertIsNone(self.d.refresh_containers(state))                       # za wcześnie na kolejne sprawdzenie
        state["containers_checked"] = 0
        self.d.refresh_containers(state)
        self.assertEqual(len([m for m in self.logs if "dostępna aktualizacja navidrome" in m]), 1)   # ta sama aktualizacja: bez powtórki

    def test_up_to_date_and_disabled(self):
        self.write_report()
        self.result = {**self.result, "updates": []}
        state = {}
        self.d.refresh_containers(state)
        self.assertEqual(state["containers_check"]["updates"], [])
        self.assertIn("wszystkie obrazy są aktualne", self.logs[-1])
        self.d.CONTAINERS_CHECK_DAYS = 0
        self.assertIsNone(self.d.refresh_containers({}))

    def test_registry_failure_does_not_raise(self):
        self.write_report()

        def boom(report, registry=None, now=None):
            raise OSError("brak sieci")
        ct.check = boom
        state = {}
        self.assertIsNone(self.d.refresh_containers(state))
        self.assertIn("sprawdzenie się nie udało", self.logs[-1])
        self.assertNotIn("containers_check", state)


if __name__ == "__main__":
    unittest.main()
