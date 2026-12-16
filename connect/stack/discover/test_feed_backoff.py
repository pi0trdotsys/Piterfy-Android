"""Martwy kanał RSS nie może być odpytywany przy każdym przebiegu ani zapisywać tego samego błędu w logu co kilka godzin."""
import sys
import tempfile
import unittest
import urllib.error
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
sys.path.insert(0, str(Path(__file__).resolve().parent.parent.parent / "discovery"))   # report_formatter (jak w test_heartbeat)
import discover as d  # noqa: E402
import feed_backoff as fb  # noqa: E402

H = 3600


class Backoff(unittest.TestCase):
    def test_first_failure_retries_after_three_hours(self):
        entry = fb.on_failure(None, 1000, "timeout")
        self.assertEqual((entry["n"], entry["next"]), (1, 1000 + 3 * H))

    def test_delays_double_up_to_a_day(self):
        entry = None
        delays = []
        for _ in range(6):
            entry = fb.on_failure(entry, 0, "timeout")
            delays.append(entry["next"] // H)
        self.assertEqual(delays, [3, 6, 12, 24, 24, 24])

    def test_missing_feed_waits_a_day_at_once(self):
        entry = fb.on_failure(None, 0, "HTTP Error 404: Not Found")
        self.assertEqual(entry["next"], 24 * H)
        self.assertEqual(fb.on_failure(None, 0, "HTTP Error 410: Gone")["next"], 24 * H)
        self.assertEqual(fb.on_failure(None, 0, "HTTP Error 500: x")["next"], 3 * H)

    def test_should_try_respects_wait_and_force(self):
        entry = fb.on_failure(None, 0, "x")
        self.assertFalse(fb.should_try(entry, 3 * H - 1))
        self.assertTrue(fb.should_try(entry, 3 * H))
        self.assertTrue(fb.should_try(entry, 1, force=True))
        self.assertTrue(fb.should_try(None, 0))

    def test_logs_first_failure_then_once_a_day(self):
        entry = fb.on_failure(None, 0, "x")
        self.assertTrue(fb.should_log(entry, 0))
        fb.mark_logged(entry, 0)
        entry = fb.on_failure(entry, 3 * H, "x")
        self.assertFalse(fb.should_log(entry, 3 * H))
        self.assertTrue(fb.should_log(entry, 24 * H))

    def test_keeps_first_failure_time_and_truncates_error(self):
        entry = fb.on_failure(None, 50, "e" * 500)
        again = fb.on_failure(entry, 99, "e")
        self.assertEqual(again["first"], 50)
        self.assertEqual(len(entry["error"]), 200)


class RefreshWiring(unittest.TestCase):
    """refresh_podcasts: martwy kanał jest pomijany, reszta działa, a powrót kanału zeruje licznik."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        names = ("PODCASTS_FILE", "load_podcast_shows", "Navidrome", "all_native_songs", "podcast_learn", "save_state", "log", "notify_store")
        self.saved = {n: getattr(d, n) for n in names}
        self.saved_pod = (d.podcasts.sync_show, d.podcasts.cleanup)
        self.saved_tr = d.time.time
        self.addCleanup(self.restore)
        marker = Path(self.tmp.name) / "podcasts.txt"
        marker.write_text("x", encoding="utf-8")
        d.PODCASTS_FILE = marker
        d.load_podcast_shows = lambda: [{"name": "Martwy", "url": "u1", "last": 3, "keep": 7}, {"name": "Zywy", "url": "u2", "last": 3, "keep": 7}]
        d.Navidrome = lambda: object()
        d.all_native_songs = lambda nd: []
        d.podcast_learn = lambda state, songs: 0
        d.save_state = lambda state: None
        self.logs, self.asked, self.dead = [], [], True
        d.log = lambda *a, **k: self.logs.append(" ".join(str(x) for x in a))

        def fake_sync(show, music_dir, state, log, free_ok=None, episodes=None, on_new=None):
            self.asked.append(show["name"])
            if show["name"] == "Martwy" and self.dead:
                raise urllib.error.URLError("HTTP Error 404: Not Found")
            return 0
        d.podcasts.sync_show = fake_sync
        d.podcasts.cleanup = lambda *a, **k: 0

    def restore(self):
        for name, value in self.saved.items():
            setattr(d, name, value)
        d.podcasts.sync_show, d.podcasts.cleanup = self.saved_pod
        d.time.time = self.saved_tr

    def run_at(self, state, now, force=False):
        d.time.time = lambda: now
        self.asked.clear()
        self.logs.clear()
        d.refresh_podcasts(state, force=force)

    def test_dead_feed_is_skipped_and_logged_once(self):
        state = {}
        self.run_at(state, 1000, force=True)
        self.assertEqual(self.asked, ["Martwy", "Zywy"])
        self.assertEqual(sum("Martwy" in line for line in self.logs), 1)
        self.run_at(state, 1000 + 4 * H, force=True)     # force: ręczne odświeżenie pyta zawsze, ale log nie powtarza błędu
        self.assertEqual(sum("Martwy" in line for line in self.logs), 0)
        self.run_at(state, 1000 + 8 * H)                 # zwykły przebieg (po oknie 3 h): martwy kanał jeszcze czeka
        self.assertEqual(self.asked, ["Zywy"])

    def test_recovered_feed_clears_its_entry(self):
        state = {}
        self.run_at(state, 1000, force=True)
        self.assertIn("Martwy", state["podcast_feed_errors"])
        self.dead = False
        self.run_at(state, 1000 + 25 * H)
        self.assertEqual(self.asked, ["Martwy", "Zywy"])
        self.assertNotIn("Martwy", state["podcast_feed_errors"])


class Rescan(unittest.TestCase):
    """rescan: nie startuje skanu, gdy Navidrome już skanuje (błąd „already scanning”), tylko czeka."""

    def setUp(self):
        self.saved = (d.time.sleep, d.log)
        d.time.sleep = lambda _: None
        d.log = lambda *a, **k: None
        self.addCleanup(lambda: (setattr(d.time, "sleep", self.saved[0]), setattr(d, "log", self.saved[1])))

    def navidrome(self, statuses, start_error=None):
        nd = d.Navidrome.__new__(d.Navidrome)
        nd.calls, queue = [], list(statuses)

        def call(action, **params):
            nd.calls.append(action)
            if action == "startScan":
                if start_error:
                    raise RuntimeError(start_error)
                return {}
            return {"scanStatus": {"scanning": queue.pop(0) if queue else False}}
        nd.call = call
        return nd

    def test_waits_for_running_scan_before_starting_its_own(self):
        nd = self.navidrome([True, True, False, False])
        nd.rescan()
        self.assertEqual(nd.calls[:3], ["getScanStatus"] * 3)
        self.assertEqual(nd.calls.count("startScan"), 1)
        self.assertLess(nd.calls.index("getScanStatus", 2), nd.calls.index("startScan"))

    def test_idle_navidrome_starts_scan_at_once(self):
        nd = self.navidrome([False, False])
        nd.rescan()
        self.assertEqual(nd.calls[:2], ["getScanStatus", "startScan"])

    def test_race_on_start_is_not_an_error(self):
        nd = self.navidrome([False, False], start_error="already scanning")
        nd.rescan()
        self.assertEqual(nd.calls.count("startScan"), 1)

    def test_other_start_failure_gives_up_quietly(self):
        nd = self.navidrome([False], start_error="HTTP 500")
        nd.rescan()
        self.assertEqual(nd.calls, ["getScanStatus", "startScan"])


if __name__ == "__main__":
    unittest.main()
