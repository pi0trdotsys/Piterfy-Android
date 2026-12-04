import io
import json
import unittest
import urllib.error

import services_probe as probe
import services_status as ss

NOW = 1_800_000_000.0


class Response(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


class Opener:
    """Atrapa urlopen: odpowiedzi wg fragmentu adresu; wyjątek zamiast odpowiedzi podnosi się."""

    def __init__(self, replies):
        self.replies, self.urls = replies, []

    def __call__(self, request, timeout=None):
        self.urls.append(request.full_url)
        for part, reply in self.replies.items():
            if part in request.full_url:
                if isinstance(reply, Exception):
                    raise reply
                return Response(json.dumps(reply).encode())
        raise AssertionError("nieoczekiwane zapytanie: " + request.full_url)


def forbidden(url="https://x"):
    return urllib.error.HTTPError(url, 403, "Forbidden", {}, None)


class Probe(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)
        self.api = []

    def run_probe(self, env, replies, last_seen=None, blocked=False):
        opener = Opener(replies)
        results = probe.run(env, NOW, last_seen, blocked, lambda n, ok, e=None: self.api.append((n, ok, e)), opener)
        return results, opener

    def test_telegram_getme_ok_and_never_sends_a_message(self):
        _, opener = self.run_probe({"TELEGRAM_BOT_TOKEN": "tok", "TELEGRAM_CHAT_ID": "1"},
                                   {"getMe": {"ok": True}, "deezer": {"data": []}})
        self.assertTrue(any(u.endswith("/getMe") for u in opener.urls))
        self.assertFalse(any("sendMessage" in u for u in opener.urls))
        self.assertEqual(ss.snapshot()["telegram"]["ok"], 1)

    def test_telegram_401_is_recorded_with_code(self):
        self.run_probe({"TELEGRAM_BOT_TOKEN": "tok", "TELEGRAM_CHAT_ID": "1"},
                       {"getMe": urllib.error.HTTPError("u", 401, "Unauthorized", {}, None), "deezer": {"data": []}})
        row = ss.snapshot()["telegram"]
        self.assertEqual((row["fail"], row["error_code"]), (1, 401))

    def test_token_never_leaks_into_the_error_text(self):
        self.run_probe({"TELEGRAM_BOT_TOKEN": "SEKRET", "TELEGRAM_CHAT_ID": "1"},
                       {"getMe": OSError("połączenie z https://api.telegram.org/botSEKRET/getMe"), "deezer": {"data": []}})
        self.assertNotIn("SEKRET", ss.snapshot()["telegram"]["last_error"])

    def test_skips_unconfigured_services(self):
        results, opener = self.run_probe({}, {"deezer": {"data": []}})
        self.assertEqual([r[0] for r in results], ["deezer"])
        self.assertEqual(len(opener.urls), 1)

    def test_libretranslate_and_ollama(self):
        env = {"LIBRETRANSLATE_URL": "http://lt/", "OLLAMA_URL": "http://ol", "OLLAMA_MODEL": "m"}
        self.run_probe(env, {"lt/languages": [], "ol/api/tags": forbidden("http://ol"), "deezer": {"data": []}})
        snap = ss.snapshot()
        self.assertEqual(snap["tr_libretranslate"]["ok"], 1)
        self.assertEqual(snap["tr_ollama"]["error_code"], 403)

    def test_ollama_without_model_is_not_probed(self):
        results, _ = self.run_probe({"OLLAMA_URL": "http://ol"}, {"deezer": {"data": []}})
        self.assertNotIn("tr_ollama", [r[0] for r in results])

    def test_lastfm_forbidden_goes_to_the_api_counters(self):
        self.run_probe({"LASTFM_API_KEY": "k"}, {"audioscrobbler": forbidden(), "deezer": {"data": []}})
        name, ok, error = next(x for x in self.api if x[0] == "lastfm")
        self.assertFalse(ok)
        self.assertIn("HTTP Error 403", error)

    def test_lastfm_api_error_code_is_a_failure_and_good_reply_is_not(self):
        self.run_probe({"LASTFM_API_KEY": "k"}, {"audioscrobbler": {"error": 10, "message": "Invalid API key"}, "deezer": {"data": []}})
        self.assertFalse(next(x for x in self.api if x[0] == "lastfm")[1])
        self.api.clear()
        self.run_probe({"LASTFM_API_KEY": "k"}, {"audioscrobbler": {"artists": {}}, "deezer": {"data": []}})
        self.assertTrue(next(x for x in self.api if x[0] == "lastfm")[1])

    def test_lastfm_in_pause_is_not_asked(self):
        results, opener = self.run_probe({"LASTFM_API_KEY": "k"}, {"deezer": {"data": []}}, blocked=True)
        self.assertNotIn("lastfm", [r[0] for r in results])
        self.assertFalse(any("audioscrobbler" in u for u in opener.urls))

    def test_recent_real_traffic_replaces_the_probe(self):
        seen = {"lastfm": NOW - 60, "deezer": NOW - 10}
        results, opener = self.run_probe({"LASTFM_API_KEY": "k"}, {}, last_seen=seen.get)
        self.assertEqual(results, [])
        self.assertEqual(opener.urls, [])

    def test_old_traffic_is_probed_again(self):
        seen = {"lastfm": NOW - probe.INTERVAL_S - 1, "deezer": NOW - probe.INTERVAL_S - 1}
        results, _ = self.run_probe({"LASTFM_API_KEY": "k"}, {"audioscrobbler": {"artists": {}}, "deezer": {"data": []}}, last_seen=seen.get)
        self.assertEqual(sorted(r[0] for r in results), ["deezer", "lastfm"])

    def test_deezer_error_object_is_a_failure(self):
        self.run_probe({}, {"deezer": {"error": {"type": "Exception", "message": "Quota limit exceeded", "code": 4}}})
        name, ok, error = self.api[0]
        self.assertEqual((name, ok), ("deezer", False))
        self.assertIn("Quota", error)

    def test_network_errors_never_raise(self):
        self.run_probe({"TELEGRAM_BOT_TOKEN": "t", "TELEGRAM_CHAT_ID": "1", "LIBRETRANSLATE_URL": "http://lt"},
                       {"getMe": urllib.error.URLError("dns"), "lt/languages": ValueError("zły json"), "deezer": OSError("timeout")})
        self.assertEqual(ss.snapshot()["telegram"]["fail"], 1)
        self.assertEqual(ss.snapshot()["tr_libretranslate"]["fail"], 1)


if __name__ == "__main__":
    unittest.main()
