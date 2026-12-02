"""Last.fm odrzuca klucz: rekomendacje idą z Deezera, alarm to ostrzeżenie, a po pauzie idzie jedno zapytanie testowe."""
import io
import sys
import unittest
import urllib.error
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent.parent / "discovery"))   # report_formatter (jak w test_heartbeat)

import discover as d  # noqa: E402
import health  # noqa: E402
import health_alerts as ha  # noqa: E402
import lastfm_fallback as fb  # noqa: E402

NOW = datetime(2026, 12, 2, 12, 0).timestamp()


class FakeLastFm:
    """Egzemplarz z interfejsem LastFm; stan wyłącznika jest klasowy, jak w discover.LastFm."""
    blocked = False
    answers = {}
    calls = []
    block_on_call = False

    @classmethod
    def is_blocked(cls):
        return cls.blocked

    def _go(self, method, *args):
        FakeLastFm.calls.append(method)
        if FakeLastFm.block_on_call:
            FakeLastFm.blocked = True       # wyłącznik zadziałał w środku tego wywołania
            return []
        return FakeLastFm.answers.get(method, [])

    def similar_tracks(self, a, t):
        return self._go("similar_tracks", a, t)

    def similar_artists(self, a):
        return self._go("similar_artists", a)

    def top_tracks(self, a, n):
        return self._go("top_tracks", a, n)


class FakeDeezer:
    def __init__(self):
        self.calls = []

    def similar_tracks(self, a, t):
        self.calls.append("similar_tracks")
        return []

    def similar_artists(self, a):
        self.calls.append("similar_artists")
        return [("Zastępczy", 0.9)]

    def top_tracks(self, a, n):
        self.calls.append("top_tracks")
        return [("Hit", 200)]


class RecommenderTest(unittest.TestCase):
    def setUp(self):
        FakeLastFm.blocked, FakeLastFm.answers, FakeLastFm.calls, FakeLastFm.block_on_call = False, {}, [], False
        self.deezer = FakeDeezer()

    def make(self, key="klucz"):
        return fb.Recommender(FakeLastFm, self.deezer, key)

    def test_uses_lastfm_while_it_works(self):
        FakeLastFm.answers = {"similar_artists": [("Z Last.fm", 0.8)]}
        r = self.make()
        self.assertEqual(r.name, "Last.fm")
        self.assertEqual(r.similar_artists("x"), [("Z Last.fm", 0.8)])
        self.assertEqual(self.deezer.calls, [])

    def test_switches_to_deezer_when_blocked_or_without_key(self):
        FakeLastFm.blocked = True
        r = self.make()
        self.assertEqual(r.name, "Deezer")
        self.assertEqual(r.similar_artists("x"), [("Zastępczy", 0.9)])
        self.assertEqual(FakeLastFm.calls, [])                   # w pauzie nie pytamy Last.fm ani razu
        FakeLastFm.blocked = False
        no_key = self.make(key="")
        self.assertEqual(no_key.name, "Deezer")
        self.assertEqual(no_key.top_tracks("x", 5), [("Hit", 200)])

    def test_legitimately_empty_answer_stays_empty(self):
        r = self.make()                                         # Last.fm działa, ale nie zna wykonawcy
        self.assertEqual(r.similar_artists("nieznany"), [])
        self.assertEqual(self.deezer.calls, [])

    def test_breaker_tripping_mid_call_falls_back_for_that_call(self):
        FakeLastFm.block_on_call = True
        r = self.make()
        self.assertEqual(r.similar_artists("x"), [("Zastępczy", 0.9)])
        self.assertEqual(r.similar_artists("y"), [("Zastępczy", 0.9)])
        self.assertEqual(FakeLastFm.calls, ["similar_artists"])  # Last.fm zapytane tylko raz, potem pauza

    def test_deezer_interface_is_compatible_and_never_raises_for_missing_features(self):
        deezer = d.Deezer()
        deezer.call = lambda path, **kw: {}                      # sieć niedostępna: pustka, nie wyjątek
        self.assertEqual(deezer.similar_tracks("a", "b"), [])
        self.assertEqual(deezer.similar_artists("a"), [])
        self.assertEqual(deezer.top_tracks("a", 5), [])
        for method in ("similar_tracks", "similar_artists", "top_tracks"):
            self.assertTrue(hasattr(d.LastFm, method) and hasattr(d.Deezer, method), method)

    def test_engine_name(self):
        self.assertEqual(fb.engine_name("klucz", False), "Last.fm")
        self.assertEqual(fb.engine_name("klucz", True), "Deezer")
        self.assertEqual(fb.engine_name("", False), "Deezer")


def forbidden(code=403):
    return urllib.error.HTTPError("https://ws.audioscrobbler.com/2.0/", code, "Forbidden", {}, io.BytesIO(b""))


class ProbeAfterPauseTest(unittest.TestCase):
    """Po pauzie idzie JEDNO zapytanie testowe; kolejna odmowa od razu zakłada nową pauzę (bez lawiny 3 prób co okno)."""

    def setUp(self):
        self.saved = (d.http, d.time.sleep, d.time.time, d.LASTFM_API_KEY, d.LASTFM_USER, d.log, d.lastfm_status.save,
                      d.LastFm.denied, d.LastFm.blocked_until, d.LastFm.probing, d.LastFm.last_code)
        self.clock = [1_000_000.0]
        d.time.time = lambda: self.clock[0]
        d.time.sleep = lambda _: None
        d.LASTFM_API_KEY = "klucz"
        d.log = lambda *a, **k: None
        d.lastfm_status.save = lambda *a, **k: True
        d.LastFm.denied, d.LastFm.blocked_until, d.LastFm.probing, d.LastFm.last_code = 0, 0.0, False, None
        self.requests = 0

    def tearDown(self):
        (d.http, d.time.sleep, d.time.time, d.LASTFM_API_KEY, d.LASTFM_USER, d.log, d.lastfm_status.save,
         d.LastFm.denied, d.LastFm.blocked_until, d.LastFm.probing, d.LastFm.last_code) = self.saved

    def deny(self):
        def fake(*a, **k):
            self.requests += 1
            raise forbidden()
        d.http = fake

    def test_one_probe_per_window(self):
        self.deny()
        for _ in range(10):
            d.LastFm().call("m")
        self.assertEqual(self.requests, d.LastFm.BLOCK_AFTER)    # pierwsza seria: 3 odmowy i pauza
        self.assertTrue(d.LastFm.is_blocked())
        self.clock[0] += d.LastFm.BLOCK_FOR_S + 1                 # pauza minęła
        self.assertFalse(d.LastFm.is_blocked())
        for _ in range(10):
            d.LastFm().call("m")
        self.assertEqual(self.requests, d.LastFm.BLOCK_AFTER + 1)  # tylko jedno zapytanie testowe, potem znów pauza
        self.assertTrue(d.LastFm.is_blocked())

    def test_key_working_again_clears_the_probe(self):
        self.deny()
        for _ in range(3):
            d.LastFm().call("m")
        self.clock[0] += d.LastFm.BLOCK_FOR_S + 1
        d.http = lambda *a, **k: {"similarartists": {}}
        d.LastFm().call("m")
        self.assertFalse(d.LastFm.probing)
        self.assertFalse(d.LastFm.is_blocked())

    def test_guards_skip_silently_when_blocked(self):
        d.LastFm.blocked_until = self.clock[0] + 3600

        def never(*a, **k):
            raise AssertionError("nie wolno pytać Last.fm w pauzie")
        d.http = never
        d.LASTFM_USER = "ja"
        self.assertEqual(d.lastfm_scrobbles(datetime(2026, 12, 1)), [])
        cache = {}
        self.assertEqual(d.lookup_artist_tags(cache, ["Artysta"], 5), 0)
        self.assertEqual(cache, {})                               # puste odpowiedzi nie psują pamięci tagów
        state = {}
        d.refresh_artist_tags(state, [{"artist": "Artysta"}])
        self.assertNotIn("artist_tags", state)
        d.refresh_yearago({}, force=True)                         # nie rzuca i nie pyta


class HealthLevelTest(unittest.TestCase):
    DENIED = {"ok": 5, "fail": 6, "streak": 6, "last_error": "geo.getTopTracks: HTTP Error 403: Forbidden", "last_error_at": NOW - 7200}

    def good(self, api):
        return {"library": {"exists": True, "separate_mount": True, "writable": True, "total_bytes": 400 * health.GB,
                            "free_bytes": 200 * health.GB, "files": 2000},
                "discover": {"last_run": datetime(2026, 12, 1, 4, 0).isoformat(), "mixes_checked": NOW - 3600,
                             "charts_checked": NOW - 3600, "games_checked": NOW - 600,
                             "stats_generated": datetime(2026, 12, 2, 10, 0).isoformat(),
                             "intervals": {"run": 72, "mixes": 24, "charts": 12, "games": 6, "stats": 6}},
                "alerts": {}, "api": api, "lastfm_configured": True, "expect_separate": False,
                "backup": {"at": datetime(2026, 12, 2, 3, 0).isoformat(), "ok": True, "bytes": 3 * health.GB, "target": "nas"}}

    def test_denied_key_with_working_deezer_is_only_a_warning(self):
        deezer = {"ok": 40, "fail": 0, "streak": 0, "last_error": None, "last_error_at": None}
        r = health.evaluate(self.good({"lastfm": self.DENIED, "deezer": deezer}), NOW)
        self.assertEqual(r["status"], "warn")
        alert = next(a for a in r["alerts"] if a["code"] == "lastfm_fallback")
        self.assertEqual(alert["level"], "warn")
        self.assertIn("używam Deezera", alert["title"])
        self.assertIn("LASTFM_API_KEY", alert["detail"])
        self.assertTrue(alert["quiet"])
        self.assertNotIn("lastfm_down", [a["code"] for a in r["alerts"]])

    def test_denied_key_without_deezer_calls_yet_is_also_a_warning(self):
        r = health.evaluate(self.good({"lastfm": self.DENIED}), NOW)
        self.assertEqual(r["status"], "warn")

    def test_both_sources_failing_stays_critical(self):
        deezer = {"ok": 3, "fail": 9, "streak": 9, "last_error": "timed out", "last_error_at": NOW - 60}
        r = health.evaluate(self.good({"lastfm": self.DENIED, "deezer": deezer}), NOW)
        self.assertEqual(r["status"], "crit")
        self.assertIn("lastfm_down", [a["code"] for a in r["alerts"]])

    def test_ordinary_outage_is_not_downgraded(self):
        timeout = dict(self.DENIED, last_error="artist.getSimilar: timed out")
        r = health.evaluate(self.good({"lastfm": timeout}), NOW)
        self.assertEqual(r["status"], "crit")
        self.assertIn("lastfm_down", [a["code"] for a in r["alerts"]])

    def test_background_duplicate_is_removed(self):
        alerts = [{"code": "lastfm_fallback"}, {"code": "lastfm_denied"}, {"code": "x"}]
        self.assertEqual([a["code"] for a in fb.dedupe(alerts)], ["lastfm_fallback", "x"])
        self.assertEqual(len(fb.dedupe([{"code": "lastfm_denied"}])), 1)       # sam alarm z pracy w tle zostaje

    def test_is_denied(self):
        self.assertTrue(fb.is_denied("artist.getTopTags: HTTP Error 403: Forbidden"))
        self.assertTrue(fb.is_denied("HTTP Error 401: Unauthorized"))
        self.assertFalse(fb.is_denied("HTTP Error 500: Internal Server Error"))
        self.assertFalse(fb.is_denied(None))


class QuietAlertTest(unittest.TestCase):
    QUIET = {"level": "warn", "code": "lastfm_fallback", "title": "Last.fm odrzuca klucz", "quiet": True}
    LOUD = {"level": "warn", "code": "disk", "title": "Dysk"}

    def run_decide(self, alerts, steps=3, hours_apart=7):
        prev, actions, now = {}, [], 1_000_000.0
        for _ in range(steps):
            prev, action = ha.decide(prev, {"status": "warn", "alerts": alerts}, now, level="warn", repeat_h=6, confirm=1)
            actions.append(action["kind"] if action else None)
            now += hours_apart * 3600
        return actions

    def test_quiet_alert_is_sent_once_without_reminders(self):
        self.assertEqual(self.run_decide([self.QUIET]), ["alert", None, None])

    def test_normal_alert_still_repeats(self):
        self.assertEqual(self.run_decide([self.LOUD]), ["alert", "repeat", "repeat"])

    def test_quiet_does_not_silence_a_loud_one(self):
        self.assertEqual(self.run_decide([self.QUIET, self.LOUD]), ["alert", "repeat", "repeat"])


if __name__ == "__main__":
    unittest.main()
