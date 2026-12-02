"""Odmowa klucza Last.fm (401/403) nie może zasypywać serwisu setkami zapytań dziennie."""
import io
import sys
import unittest
import urllib.error
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent.parent / "discovery"))   # report_formatter (jak w test_heartbeat)
import discover as d  # noqa: E402


def denied(code=403):
    return urllib.error.HTTPError("https://ws.audioscrobbler.com/2.0/", code, "Forbidden", {}, io.BytesIO(b""))


class LastFmBreaker(unittest.TestCase):
    def setUp(self):
        self.saved = (d.http, d.time.sleep, d.LASTFM_API_KEY, d.LastFm.denied, d.LastFm.blocked_until)
        self.saved_log = d.log
        self.calls = 0
        d.time.sleep = lambda _: None
        d.LASTFM_API_KEY = "klucz"
        d.LastFm.denied, d.LastFm.blocked_until = 0, 0.0
        d.log = lambda *a, **k: None

    def tearDown(self):
        d.http, d.time.sleep, d.LASTFM_API_KEY, d.LastFm.denied, d.LastFm.blocked_until = self.saved
        d.log = self.saved_log

    def fail_with(self, error):
        def fake(*a, **k):
            self.calls += 1
            raise error
        d.http = fake

    def test_stops_asking_after_repeated_forbidden(self):
        self.fail_with(denied())
        for _ in range(10):
            d.LastFm().call("artist.getSimilar", artist="x")     # nowy egzemplarz przy każdym wyszukiwaniu, jak w kodzie
        self.assertEqual(self.calls, d.LastFm.BLOCK_AFTER)

    def test_other_errors_do_not_block(self):
        self.fail_with(urllib.error.URLError("timeout"))
        for _ in range(6):
            d.LastFm().call("artist.getSimilar", artist="x")
        self.assertEqual(self.calls, 6)

    def test_success_resets_the_counter(self):
        self.fail_with(denied())
        for _ in range(2):
            d.LastFm().call("m")
        d.http = lambda *a, **k: {"similartracks": {}}
        d.LastFm().call("m")
        self.assertEqual(d.LastFm.denied, 0)

    def test_denials_are_written_for_the_health_card(self):
        import json
        import tempfile
        folder = tempfile.mkdtemp()
        saved = d.DATA_DIR
        d.DATA_DIR = Path(folder)
        try:
            self.fail_with(denied())
            for _ in range(3):
                d.LastFm().call("m")
            data = json.loads((Path(folder) / "lastfm-status.json").read_text())
            self.assertEqual(data["last_code"], 403)
            self.assertGreater(data["blocked_until"], 0)
            d.LastFm.blocked_until = 0.0
            d.http = lambda *a, **k: {"similartracks": {}}
            d.LastFm().call("m")                                       # poprawna odpowiedź czyści stan
            data = json.loads((Path(folder) / "lastfm-status.json").read_text())
            self.assertIsNone(data["last_code"])
            self.assertEqual(data["denied"], 0)
        finally:
            d.DATA_DIR = saved
            __import__("shutil").rmtree(folder, True)

    def test_block_expires(self):
        self.fail_with(denied())
        for _ in range(3):
            d.LastFm().call("m")
        d.LastFm.blocked_until = 0.0
        d.LastFm().call("m")
        self.assertEqual(self.calls, 4)


if __name__ == "__main__":
    unittest.main()
