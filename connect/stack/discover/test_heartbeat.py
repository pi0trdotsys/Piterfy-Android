import io
import json
import tempfile
import unittest
import urllib.error

import heartbeat as hb

SECRET = "abcdef123456SECRET"
WORKER = f"https://piterfy-heartbeat.example.workers.dev/ping/{SECRET}"
HC = "https://hc-ping.com/11111111-2222-3333-4444-555555555555"
KUMA = "https://kuma.example.com/api/push/AbCdEf?status=up&msg=OK"


class Response(io.BytesIO):
    def __init__(self, status=200):
        super().__init__(b"OK")
        self.status = status

    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.close()


class Settings(unittest.TestCase):
    def test_off_without_url_or_with_a_bad_one(self):
        self.assertIsNone(hb.settings({}))
        self.assertIsNone(hb.settings({"DISCOVER_HEARTBEAT_URL": "  "}))
        self.assertIsNone(hb.settings({"DISCOVER_HEARTBEAT_URL": "ftp://x/y"}))
        self.assertIsNone(hb.settings({"DISCOVER_HEARTBEAT_URL": "nie-adres"}))

    def test_defaults_and_style_detection(self):
        cfg = hb.settings({"DISCOVER_HEARTBEAT_URL": WORKER})
        self.assertEqual((cfg["style"], cfg["every_min"], cfg["stall_h"], cfg["token"]), ("worker", 5, 6, ""))
        self.assertEqual(hb.settings({"DISCOVER_HEARTBEAT_URL": HC})["style"], "healthchecks")
        self.assertEqual(hb.settings({"DISCOVER_HEARTBEAT_URL": KUMA})["style"], "kuma")

    def test_explicit_style_numbers_and_garbage(self):
        cfg = hb.settings({"DISCOVER_HEARTBEAT_URL": HC, "DISCOVER_HEARTBEAT_STYLE": "KUMA", "DISCOVER_HEARTBEAT_EVERY_MIN": "0",
                           "DISCOVER_HEARTBEAT_STALL_H": "abc", "DISCOVER_HEARTBEAT_TOKEN": " t "})
        self.assertEqual((cfg["style"], cfg["every_min"], cfg["stall_h"], cfg["token"]), ("kuma", 1, 6, "t"))
        self.assertEqual(hb.settings({"DISCOVER_HEARTBEAT_URL": HC, "DISCOVER_HEARTBEAT_STYLE": "dziwny"})["style"], "healthchecks")


class BuildRequest(unittest.TestCase):
    def cfg(self, url, **kw):
        return {**hb.settings({"DISCOVER_HEARTBEAT_URL": url}), **kw}

    def test_healthchecks_success_and_fail(self):
        self.assertEqual(hb.build_request(self.cfg(HC), "ok")[0], HC)
        self.assertEqual(hb.build_request(self.cfg(HC), "fail", "dysk")[0], HC + "/fail?msg=dysk")
        self.assertEqual(hb.build_request(self.cfg(HC + "/"), "fail")[0], HC + "/fail")

    def test_kuma_keeps_existing_query_and_sets_status(self):
        url = hb.build_request(self.cfg("https://k.example/api/push/AbC"), "fail", "x y")[0]
        self.assertEqual(url, "https://k.example/api/push/AbC?status=down&msg=x+y")
        self.assertIn("status=up", hb.build_request(self.cfg("https://k.example/api/push/AbC"), "ok")[0])

    def test_worker_status_values(self):
        self.assertEqual(hb.build_request(self.cfg(WORKER), "ok")[0], WORKER + "?status=ok")
        self.assertEqual(hb.build_request(self.cfg(WORKER), "fail", "brak dysku")[0], WORKER + "?status=fail&msg=brak+dysku")

    def test_token_header_and_message_trimmed(self):
        url, headers = hb.build_request(self.cfg(WORKER, token="TT"), "fail", "x" * 500)
        self.assertEqual(headers["X-Heartbeat-Token"], "TT")
        self.assertLess(len(url), len(WORKER) + 150)
        self.assertNotIn("X-Heartbeat-Token", hb.build_request(self.cfg(WORKER), "ok")[1])


class Ping(unittest.TestCase):
    def setUp(self):
        self.cfg = hb.settings({"DISCOVER_HEARTBEAT_URL": WORKER, "DISCOVER_HEARTBEAT_TOKEN": "TOKEN-VALUE-1"})

    def test_success(self):
        seen = {}

        def opener(request, timeout):
            seen.update(url=request.full_url, method=request.get_method(), timeout=timeout)
            return Response(200)
        result = hb.ping(self.cfg, "ok", "", opener)
        self.assertTrue(result["ok"])
        self.assertEqual((result["http"], result["host"]), (200, "piterfy-heartbeat.example.workers.dev"))
        self.assertEqual((seen["method"], seen["timeout"]), ("GET", hb.TIMEOUT_S))

    def test_http_error_never_raises_and_hides_the_url(self):
        def opener(request, timeout):
            raise urllib.error.HTTPError(request.full_url, 503, "x", {}, io.BytesIO(b""))
        result = hb.ping(self.cfg, "ok", "", opener)
        self.assertEqual((result["ok"], result["http"], result["error"]), (False, 503, "HTTP 503"))

    def test_non_2xx_without_exception(self):
        result = hb.ping(self.cfg, "ok", "", lambda r, timeout: Response(404))
        self.assertFalse(result["ok"])
        self.assertEqual(result["error"], "HTTP 404")

    def test_network_errors_never_leak_secrets(self):
        def opener(request, timeout):
            raise urllib.error.URLError(f"nie ma sieci {request.full_url} {SECRET} TOKEN-VALUE-1")
        result = hb.ping(self.cfg, "ok", "", opener)
        self.assertFalse(result["ok"])
        self.assertNotIn(SECRET, json.dumps(result))
        self.assertNotIn("TOKEN-VALUE-1", json.dumps(result))

    def test_any_exception_is_swallowed(self):
        def opener(request, timeout):
            raise RuntimeError("boom")
        self.assertFalse(hb.ping(self.cfg, "ok", "", opener)["ok"])


class Status(unittest.TestCase):
    def test_ok_and_crit(self):
        self.assertEqual(hb.decide_status("ok", "", 1000.0, 1100.0), ("ok", "ok"))
        self.assertEqual(hb.decide_status("warn", "kopie", 1000.0, 1100.0), ("ok", "kopie"))
        self.assertEqual(hb.decide_status("crit", "Brak katalogu biblioteki", 1000.0, 1100.0), ("fail", "Brak katalogu biblioteki"))

    def test_stalled_loop_is_a_failure(self):
        status, message = hb.decide_status("ok", "", 0.0, 7 * 3600, stall_h=6)
        self.assertEqual(status, "fail")
        self.assertIn("7 godz.", message)
        self.assertEqual(hb.decide_status("ok", "", 0.0, 5 * 3600, stall_h=6)[0], "ok")

    def test_no_loop_yet_is_not_a_failure(self):
        self.assertEqual(hb.decide_status("ok", "", None, 99999999.0)[0], "ok")

    def test_summary_takes_the_first_critical_alert(self):
        result = {"alerts": [{"level": "warn", "title": "a"}, {"level": "crit", "title": "Dysk"}, {"level": "crit", "title": "b"}]}
        self.assertEqual(hb.summary_of(result), "Dysk")
        self.assertEqual(hb.summary_of({"alerts": []}), "")
        self.assertEqual(hb.summary_of(None), "")


class Records(unittest.TestCase):
    def test_failures_count_and_last_ok_are_kept(self):
        r1 = hb.next_record(None, {"ok": True, "http": 200, "error": None, "host": "h"}, "ok", 100.0)
        self.assertEqual((r1["last_ok"], r1["failures"]), (100.0, 0))
        r2 = hb.next_record(r1, {"ok": False, "http": 502, "error": "HTTP 502", "host": "h"}, "ok", 400.0)
        self.assertEqual((r2["last_ok"], r2["failures"], r2["ok"]), (100.0, 1, False))
        r3 = hb.next_record(r2, {"ok": False, "http": None, "error": "x", "host": "h"}, "ok", 700.0)
        self.assertEqual(r3["failures"], 2)
        r4 = hb.next_record(r3, {"ok": True, "http": 200, "error": None, "host": "h"}, "ok", 1000.0)
        self.assertEqual((r4["last_ok"], r4["failures"]), (1000.0, 0))

    def test_write_and_read_roundtrip_and_missing_file(self):
        with tempfile.TemporaryDirectory() as folder:
            self.assertIsNone(hb.read_status(folder))
            hb.write_status(folder, {"ok": True})
            self.assertEqual(hb.read_status(folder), {"ok": True})
            with open(f"{folder}/{hb.STATUS_FILE}", "w") as f:
                f.write("{uszkodzony")
            self.assertIsNone(hb.read_status(folder))


class BeatFlow(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.logs, self.sent, self.status = [], [], ("ok", "")
        self.clock = [1000.0]
        hb.LOOP["at"] = None
        self.cfg = hb.settings({"DISCOVER_HEARTBEAT_URL": WORKER})

        def opener(request, timeout):
            self.sent.append(request.full_url)
            if self.fail:
                raise urllib.error.URLError("brak sieci")
            return Response(200)
        self.fail = False
        self.beat = hb.Beat(self.cfg, self.folder.name, lambda: self.status, self.logs.append, opener, lambda: self.clock[0])

    def test_ok_ping_is_recorded_and_logged_once(self):
        self.beat.once()
        self.beat.once()
        self.assertEqual(len(self.sent), 2)
        self.assertEqual(len([m for m in self.logs if "działa" in m]), 1)
        record = hb.read_status(self.folder.name)
        self.assertTrue(record["ok"])
        self.assertEqual(record["last_ok"], 1000.0)

    def test_crit_health_sends_a_failure_ping(self):
        self.status = ("crit", "Brak katalogu biblioteki")
        self.beat.once()
        self.assertIn("status=fail", self.sent[0])
        self.assertEqual(hb.read_status(self.folder.name)["status_sent"], "fail")

    def test_failed_ping_is_logged_without_the_url_and_counted(self):
        self.fail = True
        self.beat.once()
        self.clock[0] += 300
        self.beat.once()
        record = hb.read_status(self.folder.name)
        self.assertEqual((record["ok"], record["failures"]), (False, 2))
        self.assertEqual(len([m for m in self.logs if "nie udał" in m]), 1)
        self.assertTrue(all(SECRET not in m for m in self.logs))
        self.fail = False
        self.beat.once()
        self.assertIn("działa", self.logs[-1])

    def test_a_broken_health_probe_still_sends_ok(self):
        def boom():
            raise OSError("dysk")
        beat = hb.Beat(self.cfg, self.folder.name, boom, self.logs.append, lambda r, timeout: Response(200), lambda: 5.0)
        self.assertTrue(beat.once()["ok"])


class InDiscover(unittest.TestCase):
    """discover.heartbeat_health: stan serwera dla wątku pulsu liczony tą samą drogą co karta „Stan serwera”."""

    def setUp(self):
        import os
        import sys
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))   # report_formatter
        import discover
        self.d = discover
        self.saved = discover.health.report
        self.addCleanup(lambda: setattr(discover.health, "report", self.saved))

    def test_crit_report_becomes_a_failure_with_the_first_critical_title(self):
        self.d.health.report = lambda *a, **k: {"status": "crit", "alerts": [{"level": "warn", "title": "kopie"},
                                                                            {"level": "crit", "title": "Brak katalogu biblioteki muzyki"}]}
        status, summary = self.d.heartbeat_health()
        self.assertEqual((status, summary), ("crit", "Brak katalogu biblioteki muzyki"))
        self.assertEqual(hb.decide_status(status, summary, None, 0.0)[0], "fail")

    def test_warning_only_stays_ok(self):
        self.d.health.report = lambda *a, **k: {"status": "warn", "alerts": [{"level": "warn", "title": "kopie"}]}
        status, summary = self.d.heartbeat_health()
        self.assertEqual(hb.decide_status(status, summary, None, 0.0), ("ok", "ok"))


if __name__ == "__main__":
    unittest.main()
