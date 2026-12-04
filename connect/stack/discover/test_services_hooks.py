"""Haki rejestru usług w kodzie, który i tak rozmawia z usługami (translate, health_alerts, discover), oraz wpięcie w kartę „Stan serwera”."""
import io
import json
import os
import smtplib
import sys
import tempfile
import unittest
import urllib.error

import health
import health_alerts
import services_status as ss
import translate

NOW = 1_800_000_000.0


class Response(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


class Translation(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)

    def test_backend_success_and_failure_are_recorded_per_engine(self):
        original = translate._request
        self.addCleanup(setattr, translate, "_request", original)
        translate._request = lambda *a, **k: {"translatedText": ["cześć"]}
        translate.LibreTranslate("http://lt").translate(["hello"], "en", "pl")
        translate._request = lambda *a, **k: (_ for _ in ()).throw(translate.BackendError("HTTP Error 403: Forbidden"))
        with self.assertRaises(translate.BackendError):
            translate.LibreTranslate("http://lt").translate(["hello"], "en", "pl")
        row = ss.snapshot()["tr_libretranslate"]
        self.assertEqual((row["ok"], row["fail"], row["error_code"]), (1, 1, 403))

    def test_mymemory_quota_is_recorded_as_429(self):
        original = translate._request
        self.addCleanup(setattr, translate, "_request", original)
        translate._request = lambda *a, **k: {"quotaFinished": True, "responseStatus": 429, "responseDetails": "QUOTA FINISHED"}
        with self.assertRaises(translate.BackendError):
            translate.MyMemory().translate(["hello"], "en", "pl")
        self.assertEqual(ss.snapshot()["tr_mymemory"]["error_code"], 429)

    def test_value_errors_from_callers_do_not_count_as_backend_failures(self):
        with self.assertRaises(ValueError):
            translate.translate_lines([], "pl", backends=[])
        self.assertEqual(ss.snapshot(), {})


class Telegram(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)

    def test_success(self):
        opener = lambda request, timeout=None: Response(b'{"ok": true}')     # noqa: E731
        self.assertEqual(health_alerts.send_telegram("hi", "tok", "1", opener), (True, None))
        self.assertEqual(ss.snapshot()["telegram"]["ok"], 1)

    def test_unauthorized_token_is_recorded_with_code_401_and_without_the_token(self):
        def opener(request, timeout=None):
            raise urllib.error.HTTPError("https://api.telegram.org/botSEKRET/sendMessage", 401, "Unauthorized", {},
                                         io.BytesIO(b'{"description": "Unauthorized"}'))
        ok, error = health_alerts.send_telegram("hi", "SEKRET", "1", opener)
        self.assertFalse(ok)
        row = ss.snapshot()["telegram"]
        self.assertEqual((row["error_code"], row["streak"]), (401, 1))
        self.assertNotIn("SEKRET", row["last_error"])

    def test_missing_settings_are_not_a_service_failure(self):
        self.assertFalse(health_alerts.send_telegram("hi", "", "")[0])
        self.assertEqual(ss.snapshot(), {})


class DiscoverHooks(unittest.TestCase):
    def setUp(self):
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))   # report_formatter
        import discover
        self.d = discover
        ss.reset()
        self.addCleanup(ss.reset)
        self.saved = (discover.http, discover.NAVIDROME_USER, discover.NAVIDROME_PASSWORD, discover.log, discover.MAIL_TO,
                      discover.smtp_settings, discover.smtplib.SMTP)
        self.addCleanup(self.restore)
        discover.log = lambda *a, **k: None

    def restore(self):
        d = self.d
        d.http, d.NAVIDROME_USER, d.NAVIDROME_PASSWORD, d.log, d.MAIL_TO, d.smtp_settings, d.smtplib.SMTP = self.saved

    def navidrome(self, reply=None, error=None):
        d = self.d
        d.NAVIDROME_USER, d.NAVIDROME_PASSWORD = "u", "p"

        def http(*a, **k):
            if error:
                raise error
            return {"subsonic-response": reply}
        d.http = http
        return d.Navidrome()

    def test_navidrome_success_failure_and_wrong_password(self):
        self.navidrome({"status": "ok"}).call("ping")
        self.assertEqual(ss.snapshot()["navidrome"]["ok"], 1)
        with self.assertRaises(urllib.error.URLError):
            self.navidrome(error=urllib.error.URLError("Connection refused")).call("ping")
        with self.assertRaises(RuntimeError):
            self.navidrome({"status": "failed", "error": {"code": 40, "message": "Wrong username or password"}}).call("ping")
        row = ss.snapshot()["navidrome"]
        self.assertEqual((row["ok"], row["fail"], row["error_code"]), (1, 2, 40))
        self.assertTrue(ss.is_denied(row))

    def test_slskd_check_records_the_login_state(self):
        d = self.d
        saved = d.Slskd
        self.addCleanup(setattr, d, "Slskd", saved)

        class Down:
            def api(self, *a, **k):
                raise urllib.error.URLError("refused")
        d.Slskd = Down
        d.check_slskd({})
        self.assertEqual(ss.snapshot()["slskd"]["fail"], 1)

        class Up:
            def api(self, *a, **k):
                return {"isLoggedIn": True}
        d.Slskd = Up
        d.check_slskd({})
        self.assertEqual(ss.snapshot()["slskd"]["ok"], 1)

    def test_mail_failure_records_the_smtp_code(self):
        d = self.d
        d.MAIL_TO = "a@b.pl"
        d.smtp_settings = lambda: {"host": "smtp", "user": "u", "password": "p", "tls": "off"}

        class Smtp:
            def __init__(self, *a, **k):
                pass

            def __enter__(self):
                return self

            def __exit__(self, *a):
                return False

            def login(self, *a):
                raise smtplib.SMTPAuthenticationError(535, b"bad credentials")
        d.smtplib.SMTP = Smtp
        self.assertFalse(d.send_mail("temat", "treść", html_body="<p>treść</p>"))
        row = ss.snapshot()["mail"]
        self.assertEqual((row["fail"], row["error_code"]), (1, 535))
        self.assertTrue(ss.is_denied(row))

    def test_refresh_services_restores_probes_and_writes_the_file(self):
        d = self.d
        saved = (d.DATA_DIR, d.services_probe.run, os.environ.get("SERVICES_PROBE"))

        def restore():
            d.DATA_DIR, d.services_probe.run = saved[0], saved[1]
            if saved[2] is None:
                os.environ.pop("SERVICES_PROBE", None)
            else:
                os.environ["SERVICES_PROBE"] = saved[2]
        self.addCleanup(restore)
        with tempfile.TemporaryDirectory() as folder:
            from pathlib import Path
            d.DATA_DIR = Path(folder)
            ss.save(folder, {"mail": {"ok": 3, "fail": 0, "streak": 0, "last_ok_at": NOW, "last_error_at": None,
                                      "last_error": None, "error_code": None}}, NOW)
            calls = []
            d.services_probe.run = lambda *a, **k: calls.append(a)
            os.environ["SERVICES_PROBE"] = "1"
            state = {}
            d.NAVIDROME_USER = d.NAVIDROME_PASSWORD = ""      # bez Navidrome: tylko testy sieciowe
            d.refresh_services(state)
            self.assertEqual(len(calls), 1)
            self.assertIn("services_probe_at", state)
            self.assertEqual(ss.snapshot()["mail"]["ok"], 3)            # przywrócone z dysku
            d.refresh_services(state)
            self.assertEqual(len(calls), 1)                              # drugi raz < 30 min: bez testu
            os.environ["SERVICES_PROBE"] = "0"
            state["services_probe_at"] = 0
            d.refresh_services(state)
            self.assertEqual(len(calls), 1)                              # SERVICES_PROBE=0 wyłącza test

    def test_refresh_services_survives_a_broken_probe(self):
        d = self.d
        saved = d.services_probe.run
        self.addCleanup(setattr, d.services_probe, "run", saved)

        def boom(*a, **k):
            raise RuntimeError("test się wywrócił")
        d.services_probe.run = boom
        d.refresh_services({})        # nie rzuca


class HealthCard(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)

    def readings(self, services):
        return {"library": None, "discover": {"intervals": {}}, "alerts": {}, "api": {}, "lastfm_configured": False,
                "backup": {"at": NOW, "ok": True}, "services": services}

    def services(self, rows, env=None):
        return ss.build({"rows": rows, "api": {}, "env": env or {"TELEGRAM_BOT_TOKEN": "t", "TELEGRAM_CHAT_ID": "1"},
                         "lastfm_blocked_until": 0, "voice": None, "feeds": None}, NOW)

    def test_card_gets_the_group_and_the_alerts(self):
        down = {"ok": 0, "fail": 2, "streak": 2, "last_ok_at": None, "last_error_at": NOW, "last_error": "HTTP 401 Unauthorized",
                "error_code": 401}
        result = health.evaluate(self.readings(self.services({"telegram": down})), NOW)
        self.assertIn("services", result)
        self.assertTrue(any(i["label"] == "Usługi zewnętrzne" and i["level"] == "warn" for i in result["items"]))
        alert = next(a for a in result["alerts"] if a["code"] == "service_telegram_denied")
        self.assertIn("TELEGRAM_BOT_TOKEN", alert["detail"])
        self.assertEqual(result["status"], "warn")

    def test_healthy_services_add_one_ok_item_and_no_alert(self):
        ok = {"ok": 4, "fail": 0, "streak": 0, "last_ok_at": NOW, "last_error_at": None, "last_error": None, "error_code": None}
        result = health.evaluate(self.readings(self.services({"telegram": ok, "navidrome": ok})), NOW)
        self.assertFalse([a for a in result["alerts"] if a["code"].startswith("service")])
        self.assertTrue(any(i["label"] == "Usługi zewnętrzne" and i["level"] == "ok" for i in result["items"]))

    def test_without_the_readings_the_card_is_unchanged(self):
        result = health.evaluate({"library": None, "discover": {"intervals": {}}, "alerts": {}, "api": {}, "lastfm_configured": False,
                                  "backup": {"at": NOW, "ok": True}}, NOW)
        self.assertNotIn("services", result)
        self.assertFalse(any(i["label"] == "Usługi zewnętrzne" for i in result["items"]))

    def test_report_survives_a_broken_registry(self):
        saved = ss.build
        self.addCleanup(setattr, ss, "build", saved)
        ss.build = lambda *a, **k: (_ for _ in ()).throw(RuntimeError("zepsuty rejestr"))
        with tempfile.TemporaryDirectory() as music, tempfile.TemporaryDirectory() as data:
            result = health.report(music, data, now=NOW, env={}, probe=False)
        self.assertNotIn("services", result)

    def test_quiet_warnings_are_not_repeated_on_telegram(self):
        down = {"ok": 0, "fail": 2, "streak": 2, "last_ok_at": None, "last_error_at": NOW, "last_error": "HTTP 401 Unauthorized",
                "error_code": 401}
        result = health.evaluate(self.readings(self.services({"telegram": down})), NOW)
        prev, action = health_alerts.decide({}, result, NOW, level="warn", repeat_h=6, confirm=1)
        self.assertEqual(action["kind"], "alert")
        prev, action = health_alerts.decide(prev, result, NOW + 7 * 3600, level="warn", repeat_h=6, confirm=1)
        self.assertIsNone(action)                      # quiet: bez przypomnienia co 6 h
        self.assertIn("service_telegram_denied", prev["codes"])


if __name__ == "__main__":
    unittest.main()
