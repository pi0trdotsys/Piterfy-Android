import json
import re
import tempfile
import unittest

import services_api
import services_status as ss

NOW = 1_800_000_000


class Api:
    def __init__(self):
        self.routes = []

    def register(self, method, pattern, function, auth=True):
        self.routes.append((method, pattern, function, auth))


class Handler:
    def __init__(self):
        self.sent = None

    def send(self, code, body="", ctype="", headers=None):
        self.sent = (code, json.loads(body), headers or {})


class Routes(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.api = Api()

    def get(self, **kwargs):
        options = dict(now=lambda: NOW, env={"TELEGRAM_BOT_TOKEN": "t", "TELEGRAM_CHAT_ID": "1", "LASTFM_API_KEY": "k"}, api={}, background={})
        options.update(kwargs)
        services_api.register_routes(self.api, self.tmp.name, **options)
        (method, pattern, function, auth), = self.api.routes
        self.assertEqual((method, auth), ("GET", True))      # trasa wymaga tokenu Navidrome
        self.assertTrue(re.fullmatch(pattern, "/piterfy-api/services"))
        handler = Handler()
        function(handler, re.fullmatch(pattern, "/piterfy-api/services"), "ala")
        return handler.sent

    def test_contract_shape(self):
        ss.record("telegram", False, "HTTP 401 Unauthorized", code=401, now=NOW - 5)
        ss.record("telegram", False, "HTTP 401 Unauthorized", code=401, now=NOW - 4)
        code, body, headers = self.get()
        self.assertEqual(code, 200)
        self.assertEqual(body["at"], NOW)
        self.assertEqual(headers.get("Cache-Control"), "no-cache")
        by_id = {s["id"]: s for s in body["services"]}
        tg = by_id["telegram"]
        for key in ("id", "name", "role", "state", "last_ok", "last_error", "error_code", "streak", "fallback", "using_fallback"):
            self.assertIn(key, tg)
        self.assertEqual((tg["state"], tg["error_code"], tg["streak"]), ("warn", 401, 2))

    def test_lists_only_configured_services(self):
        _, body, _ = self.get(env={})
        ids = [s["id"] for s in body["services"]]
        self.assertIn("navidrome", ids)
        self.assertNotIn("telegram", ids)
        self.assertNotIn("lastfm", ids)

    def test_lastfm_rows_come_from_the_api_counters(self):
        api = {"lastfm": {"ok": 0, "fail": 3, "streak": 3, "last_error": "HTTP Error 403: Forbidden", "last_error_at": NOW - 1},
               "deezer": {"ok": 5, "fail": 0, "streak": 0, "last_ok_at": NOW - 1}}
        _, body, _ = self.get(api=api)
        lastfm = next(s for s in body["services"] if s["id"] == "lastfm")
        self.assertEqual((lastfm["state"], lastfm["using_fallback"], lastfm["error_code"]), ("warn", True, 403))

    def test_dj_voice_comes_through_the_background_readings(self):
        bg = {"dj": {"voice": {"ok": 1, "fail": 0, "streak": 0, "last_ok_at": NOW - 9}}}
        _, body, _ = self.get(background=bg)
        voice = next(s for s in body["services"] if s["id"] == "edge_tts")
        self.assertEqual((voice["state"], voice["last_ok"]), ("ok", NOW - 9))

    def test_empty_registry_still_answers(self):
        code, body, _ = self.get(env={})
        self.assertEqual(code, 200)
        self.assertTrue(body["services"])


if __name__ == "__main__":
    unittest.main()
