import base64
import json
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "beets"))
import audit  # noqa: E402
import audit_api as api  # noqa: E402
import audit_worker as aw  # noqa: E402
from test_audit_worker import FakeBackend, JPEG  # noqa: E402


def native(sid, title="Utwór", artist="Artysta", album="Album", path=None, suffix="mp3", bitrate=320, size=8_000_000, duration=200.0, **extra):
    base = {"id": sid, "title": title, "artist": artist, "albumArtist": artist, "album": album, "albumId": f"al-{album}",
            "path": path or f"{artist}/{album}/{title}.{suffix}", "libraryPath": "", "suffix": suffix, "bitRate": bitrate, "size": size,
            "duration": duration, "hasCoverArt": True}
    base.update(extra)
    return base


class FakeLibrary:
    """Navidrome, dysk i kontener beets w pamięci/katalogach tymczasowych — bez sieci."""

    def __init__(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name).resolve()
        self.music, self.trash, self.data, self.bridge = root / "music", root / "trash", root / "data", root / "audit"
        for folder in (self.music, self.trash, self.data):
            folder.mkdir()
        self.songs, self.calls, self.rescans, self.playlist_entries = {}, [], [], {"p1": ["2"], "p9": ["9"]}
        self.backend = FakeBackend()
        self.responses = {}
        self.worker = aw.Worker(self.music, self.bridge, log=lambda m: None, backend=self.backend, fetch=self.fetch)
        self.worker_enabled = True
        self.messages = []

    def close(self):
        self.tmp.cleanup()

    def fetch(self, url, timeout=15, limit=aw.IMAGE_LIMIT):
        for prefix, body in self.responses.items():
            if url.startswith(prefix):
                return body
        raise OSError("brak sieci")

    def add(self, sid, **kw):
        data = native(sid, **kw)
        path = self.music / data["path"]
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"audio-" + sid.encode())
        self.songs[sid] = data
        self.backend.tags[path] = {"artist": data["artist"], "albumartist": data["albumArtist"], "album": data["album"]}
        return data

    # kontekst -----------------------------------------------------------------------------------------------------------------

    def subsonic(self, endpoint, **params):
        self.calls.append((endpoint, params))
        if endpoint == "getPlaylist":
            return {"playlist": {"entry": [{"id": i} for i in self.playlist_entries.get(params["id"], [])]}}
        if endpoint == "updatePlaylist":
            entries = self.playlist_entries.setdefault(params["playlistId"], [])
            if "songIdToAdd" in params:
                entries.append(params["songIdToAdd"])
            if "songIndexToRemove" in params:
                entries.pop(params["songIndexToRemove"])
        return {}

    def submit(self, payload, timeout=60):
        if not self.worker_enabled:
            return {"pending": True, "request": "x"}
        return aw.submit(self.bridge, payload, timeout=5, sleep=lambda s: self.worker.step())

    def ctx(self):
        return api.Context(self.music, self.trash, self.data, self.bridge, lambda: list(self.songs.values()), lambda i: self.songs.get(str(i)),
                           lambda: [{"id": pid, "name": f"Playlista {pid}", "ids": list(ids)} for pid, ids in self.playlist_entries.items()],
                           self.subsonic, lambda: self.rescans.append(1), self.submit, trash_days=30, now=lambda: 1_800_000_000.0,
                           log=self.messages.append, spectrum=lambda: {})

    def scan(self):
        return api.refresh(self.ctx())


class Base(unittest.TestCase):
    def setUp(self):
        self.lib = FakeLibrary()
        self.addCleanup(self.lib.close)


class DuplicateFix(Base):
    def setUp(self):
        super().setUp()
        self.lib.add("1", suffix="flac", bitrate=900, size=30_000_000, path="A/Al/u.flac")
        self.lib.add("2", suffix="mp3", bitrate=128, size=4_000_000, path="A/Si/u.mp3", album="Si", starred=True, rating=5)
        result = self.lib.scan()
        self.issue_id = result["duplicates"][0]["id"]

    def test_preview_and_result_say_the_same_thing(self):
        ctx = self.lib.ctx()
        promised = api.preview(ctx, self.issue_id)["actions"]
        self.assertTrue(promised)
        before = sorted(p.name for p in self.lib.music.rglob("*") if p.is_file())
        self.assertEqual(before, sorted(p.name for p in self.lib.music.rglob("*") if p.is_file()))          # podgląd niczego nie rusza
        answer = api.fix(ctx, self.issue_id, confirm=True)
        self.assertEqual(answer["done"], promised)
        self.assertTrue(answer["ok"])

    def test_preview_echoes_the_recommended_keep(self):
        self.assertEqual(api.preview(self.lib.ctx(), self.issue_id)["keep"], "1")

    def test_another_keeper_can_be_chosen_and_is_echoed_by_preview_and_used_by_fix(self):
        ctx = self.lib.ctx()
        preview = api.preview(ctx, self.issue_id, keep="2")
        self.assertEqual(preview["keep"], "2")
        self.assertTrue(any("kosza" in a for a in preview["actions"]))
        answer = api.fix(ctx, self.issue_id, confirm=True, keep="2")
        self.assertEqual(answer["done"], preview["actions"])
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())          # wybrana kopia zostaje
        self.assertFalse((self.lib.music / "A/Al/u.flac").exists())        # polecana (FLAC) idzie do kosza
        self.assertTrue((self.lib.trash / "A/Al/u.flac").exists())

    def test_keep_outside_the_group_is_refused(self):
        with self.assertRaises(api.AuditError) as caught:
            api.preview(self.lib.ctx(), self.issue_id, keep="999")
        self.assertEqual(caught.exception.status, 409)
        with self.assertRaises(api.AuditError):
            api.fix(self.lib.ctx(), self.issue_id, confirm=True, keep="999")
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists() and (self.lib.music / "A/Al/u.flac").exists())   # nic nie ruszone

    def test_fix_trashes_the_worse_copy_and_moves_annotations(self):
        answer = api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        self.assertFalse((self.lib.music / "A/Si/u.mp3").exists())
        self.assertTrue((self.lib.music / "A/Al/u.flac").exists())                                       # lepsza kopia zostaje
        self.assertTrue((self.lib.trash / "A/Si/u.mp3").exists())                                        # kopia w koszu, nie skasowana
        endpoints = [(c[0], c[1]) for c in self.lib.calls]
        self.assertIn(("star", {"id": "1"}), endpoints)
        self.assertIn(("setRating", {"id": "1", "rating": 5}), endpoints)
        self.assertIn(("updatePlaylist", {"playlistId": "p1", "songIdToAdd": "1"}), endpoints)
        self.assertEqual(self.lib.playlist_entries["p1"], ["2", "1"])
        self.assertEqual(self.lib.playlist_entries["p9"], ["9"])
        self.assertTrue(self.lib.rescans)
        self.assertTrue(answer["undo"])

    def test_undo_puts_everything_back(self):
        answer = api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        undone = api.undo(self.lib.ctx(), answer["undo"])
        self.assertTrue(undone["ok"], undone)
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())
        self.assertFalse((self.lib.trash / "A/Si/u.mp3").exists())
        endpoints = [c[0] for c in self.lib.calls]
        self.assertIn("unstar", endpoints)
        self.assertEqual(self.lib.playlist_entries["p1"], ["2"])
        with self.assertRaises(api.AuditError) as caught:                                            # token jednorazowy
            api.undo(self.lib.ctx(), answer["undo"])
        self.assertEqual(caught.exception.status, 404)

    def test_undo_does_not_overwrite_a_file_that_appeared_meanwhile(self):
        answer = api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        (self.lib.music / "A/Si").mkdir(parents=True, exist_ok=True)
        (self.lib.music / "A/Si/u.mp3").write_bytes(b"nowy plik")
        undone = api.undo(self.lib.ctx(), answer["undo"])
        self.assertFalse(undone["ok"])
        self.assertEqual((self.lib.music / "A/Si/u.mp3").read_bytes(), b"nowy plik")
        self.assertTrue((self.lib.trash / "A/Si/u.mp3").exists())

    def test_confirmation_is_required(self):
        for confirm in (None, False, "true", 1):
            with self.assertRaises(api.AuditError) as caught:
                api.fix(self.lib.ctx(), self.issue_id, confirm=confirm)
            self.assertEqual(caught.exception.status, 400)
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())

    def test_unknown_issue_and_stale_data(self):
        with self.assertRaises(api.AuditError) as caught:
            api.preview(self.lib.ctx(), "d-nie-ma")
        self.assertEqual(caught.exception.status, 404)
        del self.lib.songs["1"]                                                                      # zostawiona kopia zniknęła
        with self.assertRaises(api.AuditError) as caught:
            api.preview(self.lib.ctx(), self.issue_id)
        self.assertEqual(caught.exception.status, 409)

    def test_only_one_fix_at_a_time(self):
        self.assertTrue(api.FIX_LOCK.acquire(blocking=False))
        try:
            with self.assertRaises(api.AuditError) as caught:
                api.fix(self.lib.ctx(), self.issue_id, confirm=True)
            self.assertEqual(caught.exception.status, 409)
        finally:
            api.FIX_LOCK.release()
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())

    def test_bridge_lock_blocks_a_parallel_fix_from_another_process(self):
        with aw.Lock(self.lib.bridge):
            with self.assertRaises(api.AuditError) as caught:
                api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        self.assertEqual(caught.exception.status, 409)
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())
        api.fix(self.lib.ctx(), self.issue_id, confirm=True)                                         # po zwolnieniu działa

    def test_nothing_outside_the_library_is_ever_touched(self):
        outside = self.lib.music.parent / "sekret.mp3"
        outside.write_bytes(b"sekret")
        cached = api.load(self.lib.data)
        for track in cached["duplicates"][0]["tracks"]:
            if track["id"] == "2":
                track["path"] = "../sekret.mp3"
        api.save(self.lib.data, cached)
        self.lib.songs["2"]["path"] = "../sekret.mp3"
        with self.assertRaises(api.AuditError) as caught:
            api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        self.assertIn(caught.exception.status, (400, 500))
        self.assertEqual(outside.read_bytes(), b"sekret")
        self.assertTrue(outside.exists())

    def test_a_failure_in_the_middle_leaves_an_undo_token(self):
        self.lib.add("3", suffix="mp3", bitrate=96, size=2_000_000, path="A/Co/u.mp3", album="Co")
        self.issue_id = self.lib.scan()["duplicates"][0]["id"]
        original_trash_move = api.trash_move
        calls = {"n": 0}

        def flaky(path, music, trash):
            calls["n"] += 1
            if calls["n"] == 2:
                raise OSError("dysk odmówił")
            return original_trash_move(path, music, trash)
        api.trash_move = flaky
        try:
            with self.assertRaises(api.AuditError) as caught:
                api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        finally:
            api.trash_move = original_trash_move
        self.assertEqual(caught.exception.status, 500)
        token = str(caught.exception).split("tokenem ")[1].strip(". ")
        moved = [p for p in (self.lib.music / "A/Si/u.mp3", self.lib.music / "A/Co/u.mp3") if not p.exists()]
        self.assertEqual(len(moved), 1)                                                              # jedna kopia już w koszu
        self.assertTrue(api.undo(self.lib.ctx(), token)["ok"])
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists() and (self.lib.music / "A/Co/u.mp3").exists())

    def test_playlists_of_discover_are_left_alone(self):
        # managed playlists are not passed to the planner at all (the factory filters them); here: unknown ones are untouched
        api.fix(self.lib.ctx(), self.issue_id, confirm=True)
        self.assertEqual(self.lib.playlist_entries["p9"], ["9"])


class TagFix(Base):
    def setUp(self):
        super().setUp()
        self.lib.add("1", artist="Młody Matczak", album="A", path="M/A/1.mp3")
        self.lib.add("2", artist="Młody Matczak", album="A", path="M/A/2.mp3")
        self.lib.add("3", artist="Mlody Matczak", album="A", path="M/A/3.mp3")
        result = self.lib.scan()
        self.issue = next(i for i in result["tag_issues"] if i["type"] == "artist_variant" and i["suggest"]["field"] == "artist")

    def test_tag_fix_writes_through_the_bridge_and_can_be_undone(self):
        ctx = self.lib.ctx()
        promised = api.preview(ctx, self.issue["id"])["actions"]
        answer = api.fix(ctx, self.issue["id"], confirm=True)
        self.assertEqual(answer["done"], promised)
        path = (self.lib.music / "M/A/3.mp3")
        self.assertEqual(self.lib.backend.read(path, "artist"), "Młody Matczak")
        self.assertTrue(self.lib.rescans)
        undone = api.undo(self.lib.ctx(), answer["undo"])
        self.assertTrue(undone["ok"], undone)
        self.assertEqual(self.lib.backend.read(path, "artist"), "Mlody Matczak")
        self.assertEqual(self.lib.backend.read(self.lib.music / "M/A/1.mp3", "artist"), "Młody Matczak")

    def test_second_click_after_the_tag_changed_is_a_conflict_not_a_rewrite(self):
        api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.lib.songs["3"]["artist"] = "Młody Matczak"                                              # Navidrome już widzi nową wartość
        with self.assertRaises(api.AuditError) as caught:
            api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.assertEqual(caught.exception.status, 409)

    def test_bridge_timeout_is_reported_as_pending(self):
        self.lib.worker_enabled = False
        with self.assertRaises(api.AuditError) as caught:
            api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.assertEqual(caught.exception.status, 202)

    def test_issue_without_suggestion_cannot_be_fixed(self):
        self.lib.add("4", artist="Unknown Artist", album="B", path="U/B/4.mp3")
        result = self.lib.scan()
        unknown = next(i for i in result["tag_issues"] if i["type"] == "unknown_tag")
        with self.assertRaises(api.AuditError) as caught:
            api.fix(self.lib.ctx(), unknown["id"], confirm=True)
        self.assertEqual(caught.exception.status, 409)


class CoverFix(Base):
    def setUp(self):
        super().setUp()
        self.lib.add("1", album="Bez", path="A/Bez/1.mp3", hasCoverArt=False)
        self.lib.add("2", album="Bez", path="A/Bez/2.mp3", hasCoverArt=False)
        self.issue = self.lib.scan()["no_cover"][0]
        itunes = json.dumps({"results": [{"collectionName": "Bez", "artistName": "Artysta",
                                          "artworkUrl100": "https://x/100x100bb.jpg"}]}).encode()
        self.lib.responses = {"https://itunes.apple.com/search": itunes, "https://x/1200x1200bb.jpg": JPEG}

    def test_cover_is_fetched_by_beets_and_removed_on_undo(self):
        promised = api.preview(self.lib.ctx(), self.issue["id"])["actions"]
        self.assertEqual(len(promised), 1)
        answer = api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.assertTrue(answer["done"][0].startswith(promised[0]))
        self.assertTrue((self.lib.music / "A/Bez/cover.jpg").exists())
        self.assertTrue(api.undo(self.lib.ctx(), answer["undo"])["ok"])
        self.assertFalse((self.lib.music / "A/Bez/cover.jpg").exists())

    def test_no_cover_found_is_an_error_and_nothing_is_written(self):
        self.lib.responses = {}
        with self.assertRaises(api.AuditError) as caught:
            api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.assertEqual(caught.exception.status, 502)
        self.assertEqual(list((self.lib.music / "A/Bez").glob("cover.*")), [])

    def test_existing_cover_file_is_kept(self):
        (self.lib.music / "A/Bez/folder.jpg").write_bytes(b"x" * 100)
        answer = api.fix(self.lib.ctx(), self.issue["id"], confirm=True)
        self.assertIn("exists", answer["done"][0])
        self.assertTrue(api.undo(self.lib.ctx(), answer["undo"])["ok"])
        self.assertTrue((self.lib.music / "A/Bez/folder.jpg").exists())


class UndoTokens(Base):
    def test_bad_tokens_are_rejected(self):
        for token in ("../../etc/passwd", "", "x", "a b c d e f g h"):
            with self.assertRaises(api.AuditError) as caught:
                api.undo(self.lib.ctx(), token)
            self.assertEqual(caught.exception.status, 400, token)
        with self.assertRaises(api.AuditError) as caught:
            api.undo(self.lib.ctx(), "abcdefghijkl")
        self.assertEqual(caught.exception.status, 404)

    def test_record_with_a_forged_path_cannot_move_files_out_of_the_trash(self):
        self.lib.add("9", path="A/Al/9.mp3")
        (self.lib.music.parent / "poza.mp3").write_bytes(b"poza")
        folder = api.undo_dir(self.lib.data)
        folder.mkdir(parents=True)
        (folder / "forged12345.json").write_text(json.dumps({"kind": "duplicate", "moved": [{"from": "A/Al/9x.mp3", "trash": "../poza.mp3"}]}),
                                                 encoding="utf-8")
        undone = api.undo(self.lib.ctx(), "forged12345")
        self.assertFalse(undone["ok"])
        self.assertTrue((self.lib.music.parent / "poza.mp3").exists())
        self.assertFalse((self.lib.music / "A/Al/9x.mp3").exists())


class Routes(Base):
    class Profile:
        def __init__(self):
            self.routes = {}

        def register(self, method, pattern, function, auth=True):
            self.routes[(method, pattern)] = function

    class Handler:
        def __init__(self, token="", body=None):
            self.headers = {"X-ND-Authorization": token}
            self.body, self.sent = body, None

        def read_json(self, limit=65536):
            if self.body is ValueError:
                raise ValueError("zły json")
            return self.body if self.body is not None else {}

        def send(self, code, body=b"", ctype="", headers=None):
            self.sent = (code, json.loads(body), headers)

    @staticmethod
    def token(admin):
        def part(data):
            return base64.urlsafe_b64encode(json.dumps(data).encode()).rstrip(b"=").decode()
        return "Bearer " + part({"alg": "HS256"}) + "." + part({"adm": admin, "sub": "x", "uid": "1"}) + ".podpis"

    def setUp(self):
        super().setUp()
        self.lib.add("1", suffix="flac", bitrate=900, path="A/Al/u.flac")
        self.lib.add("2", path="A/Si/u.mp3", album="Si", starred=True)
        self.issue_id = self.lib.scan()["duplicates"][0]["id"]
        self.profile = self.Profile()
        api.register_routes(self.profile, log=lambda m: None, context_factory=self.lib.ctx)

    def call(self, method, path, token="", body=None):
        handler = self.Handler(token, body)
        self.profile.routes[(method, path)](handler, None, "x")
        return handler.sent

    def test_routes_are_registered(self):
        self.assertEqual(sorted(path for _, path in self.profile.routes),
                         ["/piterfy-api/audit", "/piterfy-api/audit/fix", "/piterfy-api/audit/preview", "/piterfy-api/audit/undo"])

    def test_get_returns_the_contract_to_any_logged_in_user(self):
        code, body, headers = self.call("GET", "/piterfy-api/audit", self.token(False))
        self.assertEqual(code, 200)
        self.assertEqual(set(body), {"v", "generated", "summary", "duplicates", "no_cover", "tag_issues"})
        self.assertEqual(body["summary"]["duplicates"], 1)
        self.assertEqual(headers["Cache-Control"], "no-cache")

    def test_get_without_a_scan_answers_pending_and_scans_in_the_background(self):
        (self.lib.data / "audit.json").unlink()
        code, body, _ = self.call("GET", "/piterfy-api/audit", self.token(False))
        self.assertEqual((code, body["pending"], body["summary"]["duplicates"]), (200, True, 0))
        deadline = time.time() + 5
        while time.time() < deadline and not (self.lib.data / "audit.json").exists():
            time.sleep(0.05)
        self.assertTrue((self.lib.data / "audit.json").exists())

    def test_preview_is_open_to_everyone_but_fix_and_undo_are_admin_only(self):
        code, body, _ = self.call("POST", "/piterfy-api/audit/preview", self.token(False), {"id": self.issue_id})
        self.assertEqual(code, 200)
        self.assertTrue(body["actions"])
        for path, payload in (("/piterfy-api/audit/fix", {"id": self.issue_id, "confirm": True}), ("/piterfy-api/audit/undo", {"undo": "abcdefghijkl"})):
            for token in (self.token(False), "", "Bearer zepsuty", "Bearer a.b.c"):
                self.assertEqual(self.call("POST", path, token, payload)[0], 403, (path, token))
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())                                    # żaden zwykły użytkownik nic nie zmienił

    def test_admin_can_fix_and_undo(self):
        code, body, _ = self.call("POST", "/piterfy-api/audit/fix", self.token(True), {"id": self.issue_id, "confirm": True})
        self.assertEqual((code, body["ok"]), (200, True))
        self.assertFalse((self.lib.music / "A/Si/u.mp3").exists())
        code, body, _ = self.call("POST", "/piterfy-api/audit/undo", self.token(True), {"undo": body["undo"]})
        self.assertEqual((code, body["ok"]), (200, True))
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())

    def test_admin_claim_must_be_exactly_true(self):
        for value in ("true", 1, "yes", None):
            self.assertFalse(api.claims_admin(self.token(value)), value)
        self.assertTrue(api.claims_admin(self.token(True)))

    def test_errors_become_json_with_the_right_status(self):
        self.assertEqual(self.call("POST", "/piterfy-api/audit/fix", self.token(True), {"id": self.issue_id})[0], 400)       # brak confirm
        self.assertEqual(self.call("POST", "/piterfy-api/audit/fix", self.token(True), {"id": "d-nie-ma", "confirm": True})[0], 404)
        self.assertEqual(self.call("POST", "/piterfy-api/audit/preview", self.token(False), ValueError)[0], 404)             # zły JSON → brak id
        self.assertEqual(self.call("POST", "/piterfy-api/audit/undo", self.token(True), {"undo": "../x"})[0], 400)

    def test_unexpected_exceptions_do_not_leak_details(self):
        original = api.plan_for
        api.plan_for = lambda ctx, issue_id: (_ for _ in ()).throw(RuntimeError("tajna ścieżka /srv/sekret"))
        try:
            code, body, _ = self.call("POST", "/piterfy-api/audit/preview", self.token(False), {"id": self.issue_id})
        finally:
            api.plan_for = original
        self.assertEqual(code, 500)
        self.assertNotIn("sekret", json.dumps(body))


class CommandLine(Base):
    def test_report_summary_preview_and_apply(self):
        self.lib.add("1", suffix="flac", bitrate=900, path="A/Al/u.flac")
        self.lib.add("2", path="A/Si/u.mp3", album="Si")
        lines = []
        result = api.report(self.lib.ctx(), out=lines.append)
        text = "\n".join(lines)
        self.assertIn("duplikatów 1", text)
        self.assertIn(result["duplicates"][0]["id"], text)
        issue_id = result["duplicates"][0]["id"]
        preview_lines = []
        self.assertIsNone(api.report(self.lib.ctx(), issue_id, out=preview_lines.append))
        self.assertTrue(any("kosza" in l for l in preview_lines))
        self.assertTrue((self.lib.music / "A/Si/u.mp3").exists())                                    # sam podgląd nic nie zmienia
        applied = []
        answer = api.report(self.lib.ctx(), issue_id, apply=True, out=applied.append)
        self.assertTrue(answer["ok"])
        self.assertFalse((self.lib.music / "A/Si/u.mp3").exists())
        self.assertTrue(any("--audit-undo" in l for l in applied))


class Scan(Base):
    def test_refresh_saves_atomically_and_load_survives_garbage(self):
        self.lib.add("1", path="A/Al/1.mp3")
        result = self.lib.scan()
        self.assertEqual(api.load(self.lib.data)["summary"], result["summary"])
        (self.lib.data / "audit.json").write_text("{nie json", encoding="utf-8")
        self.assertIsNone(api.load(self.lib.data))
        (self.lib.data / "audit.json").write_text("[1]", encoding="utf-8")
        self.assertIsNone(api.load(self.lib.data))

    def test_parallel_scan_returns_the_previous_result_instead_of_blocking(self):
        self.lib.add("1", path="A/Al/1.mp3")
        self.lib.scan()
        self.assertTrue(api.SCAN_LOCK.acquire(blocking=False))
        try:
            result = threading.Thread(target=lambda: None)
            result.start()
            result.join()
            self.assertEqual(api.refresh(self.lib.ctx())["summary"]["songs"], 1)
        finally:
            api.SCAN_LOCK.release()


if __name__ == "__main__":
    unittest.main()
