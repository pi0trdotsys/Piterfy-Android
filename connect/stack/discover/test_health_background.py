"""Praca w tle na karcie „Stan serwera” (health_background.py): kolejki, tętno workerów, zapis dysku DJ, Last.fm, obciążenie."""
import json
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE / "beets"))

import health  # noqa: E402
import health_alerts  # noqa: E402
import health_background as hb  # noqa: E402

NOW = 1_800_000_000.0
MIN = 60.0
HOUR = 3600.0


def status(at=NOW - 20, heartbeat=NOW - 5, progress=NOW - 10, backlog=0, cpu=100.0, cpu_at_progress=99.0):
    return {"worker": "djfeatures", "at": at, "heartbeat_at": heartbeat, "progress_at": progress, "cpu_s": cpu,
            "cpu_at_progress": cpu_at_progress, "queue": 0, "backlog": backlog, "results": 2000}


def readings(features=None, queue=None, **extra):
    out = {"workers": {"features": {"queue": queue or {"count": 0, "oldest_at": None}, "status": features}}}
    out.update(extra)
    return out


def by_code(alerts):
    return {a["code"]: a for a in alerts}


class Workers(unittest.TestCase):
    def test_idle_worker_is_ok_and_says_so(self):
        items, alerts = hb.evaluate(readings(features=status()), NOW)
        self.assertEqual(alerts, [])
        self.assertEqual(items[0]["label"], "Praca w tle · Analiza DJ")
        self.assertEqual(items[0]["level"], "ok")
        self.assertIn("bezczynna", items[0]["value"])

    def test_no_reports_and_no_queue_shows_nothing(self):
        self.assertEqual(hb.evaluate(readings(features=None), NOW), ([], []))

    def test_queue_age_thresholds(self):
        for age, level in ((10 * MIN, None), (31 * MIN, "warn"), (2 * HOUR, "warn"), (4 * HOUR, "crit")):
            queue = {"count": 7, "oldest_at": NOW - age}
            items, alerts = hb.evaluate(readings(features=status(backlog=7), queue=queue), NOW)
            if level is None:
                self.assertNotIn("features_queue_old", by_code(alerts))
            else:
                self.assertEqual(by_code(alerts)["features_queue_old"]["level"], level, age)
                self.assertEqual(items[0]["level"], level)

    def test_queue_item_text_mentions_count_and_age(self):
        queue = {"count": 54, "oldest_at": NOW - 4 * HOUR}
        items, _ = hb.evaluate(readings(features=status(backlog=54), queue=queue), NOW)
        self.assertIn("kolejka 54", items[0]["value"])
        self.assertIn("4 godz.", items[0]["value"])

    def test_spinning_without_progress_is_called_a_loop(self):
        # incydent: 3 doby na 100% rdzenia, zero wyników
        s = status(progress=NOW - 4 * HOUR, backlog=900, cpu=14_400 + 100, cpu_at_progress=100.0)
        items, alerts = hb.evaluate(readings(features=s), NOW)
        a = by_code(alerts)["features_stalled"]
        self.assertEqual(a["level"], "crit")
        self.assertIn("kręci się", a["title"])
        self.assertIn("zrestartuj", a["detail"])
        self.assertIn("kręci się bez postępu", items[0]["value"])

    def test_standing_still_without_cpu_is_not_called_a_loop(self):
        s = status(progress=NOW - 45 * MIN, backlog=10, cpu=200.0, cpu_at_progress=199.0)
        _, alerts = hb.evaluate(readings(features=s), NOW)
        a = by_code(alerts)["features_stalled"]
        self.assertEqual(a["level"], "warn")
        self.assertIn("nic nie liczy", a["title"])

    def test_old_progress_without_backlog_is_idle_not_stall(self):
        s = status(progress=NOW - 10 * HOUR, backlog=0)
        self.assertNotIn("features_stalled", by_code(hb.evaluate(readings(features=s), NOW)[1]))

    def test_silent_report_and_silent_loop(self):
        _, alerts = hb.evaluate(readings(features=status(at=NOW - 20 * MIN)), NOW)
        self.assertEqual(by_code(alerts)["features_silent"]["level"], "warn")
        _, alerts = hb.evaluate(readings(features=status(heartbeat=NOW - 2 * HOUR)), NOW)
        self.assertEqual(by_code(alerts)["features_silent"]["level"], "crit")

    def test_fresh_worker_raises_no_alert(self):
        s = status(backlog=5, progress=NOW - 20)
        queue = {"count": 5, "oldest_at": NOW - 90}
        items, alerts = hb.evaluate(readings(features=s, queue=queue), NOW)
        self.assertEqual(alerts, [])
        self.assertEqual(items[0]["level"], "ok")

    def test_each_listed_worker_gets_its_own_item(self):
        r = {"workers": {k: {"queue": {"count": 0, "oldest_at": None}, "status": status()} for k in ("features", "peaks", "audit")}}
        items, _ = hb.evaluate(r, NOW)
        self.assertEqual([i["label"] for i in items],
                         ["Praca w tle · Analiza DJ", "Praca w tle · Fale dźwięku", "Praca w tle · Audyt biblioteki"])


class Dj(unittest.TestCase):
    def dj(self, samples, at=NOW - 30, loop_at=NOW - 3, rate=None):
        return {"at": at, "write_kbps": samples[-1] if samples else rate, "samples": samples, "loop_at": loop_at,
                "lastfm_blocked_until": 0, "lastfm_denied": 0}

    def test_steady_heavy_writes_warn(self):
        items, alerts = hb.evaluate(readings(dj=self.dj([400.0] * 10)), NOW)
        self.assertEqual(by_code(alerts)["dj_write_heavy"]["level"], "warn")
        self.assertIn("400 KB/s", items[0]["value"])

    def test_a_single_spike_or_short_history_is_ignored(self):
        self.assertNotIn("dj_write_heavy", by_code(hb.evaluate(readings(dj=self.dj([5.0] * 9 + [900.0])), NOW)[1]))
        self.assertNotIn("dj_write_heavy", by_code(hb.evaluate(readings(dj=self.dj([400.0] * 5)), NOW)[1]))

    def test_quiet_dj_shows_the_rate_only(self):
        items, alerts = hb.evaluate(readings(dj=self.dj([3.0] * 12)), NOW)
        self.assertEqual(alerts, [])
        self.assertEqual(items[0]["label"], "Praca w tle · Proces DJ")
        self.assertIn("3 KB/s", items[0]["value"])

    def test_silent_dj_and_stuck_loop(self):
        self.assertEqual(by_code(hb.evaluate(readings(dj=self.dj([3.0], at=NOW - 2 * HOUR)), NOW)[1])["dj_silent"]["level"], "crit")
        self.assertEqual(by_code(hb.evaluate(readings(dj=self.dj([3.0], loop_at=NOW - 30 * MIN)), NOW)[1])["dj_loop_silent"]["level"], "warn")

    def test_missing_dj_file_means_no_item(self):
        self.assertEqual(hb.evaluate(readings(dj=None), NOW), ([], []))


class LastFm(unittest.TestCase):
    def test_blocked_key_is_a_warning_with_the_end_of_the_pause(self):
        entries = [{"source": "discover", "blocked_until": NOW + 3 * HOUR, "last_code": 403}]
        items, alerts = hb.evaluate(readings(lastfm=entries), NOW)
        self.assertEqual(items[0]["label"], "Praca w tle · Last.fm")
        self.assertIn("odrzuca klucz (403), pauza do", items[0]["value"])
        self.assertEqual(by_code(alerts)["lastfm_denied"]["level"], "warn")
        self.assertIn("LASTFM_API_KEY", by_code(alerts)["lastfm_denied"]["detail"])

    def test_expired_or_absent_block_shows_nothing(self):
        self.assertEqual(hb.evaluate(readings(lastfm=[{"blocked_until": NOW - 5, "last_code": 403}]), NOW), ([], []))
        self.assertEqual(hb.evaluate(readings(lastfm=[]), NOW), ([], []))

    def test_dj_side_block_counts_too(self):
        items, _ = hb.evaluate(readings(lastfm=[{"source": "dj", "blocked_until": NOW + HOUR}]), NOW)
        self.assertIn("403", items[0]["value"])


class Load(unittest.TestCase):
    def test_levels(self):
        for load15, level in ((1.1, "ok"), (7.5, "warn"), (13.0, "crit")):
            items, alerts = hb.evaluate(readings(load={"load1": 1, "load5": 1, "load15": load15, "cpus": 8}), NOW)
            self.assertEqual(items[0]["level"], level, load15)
            self.assertEqual(bool(alerts), level != "ok")


class Integration(unittest.TestCase):
    def test_health_evaluate_adds_items_and_raises_the_status(self):
        r = {"background": readings(features=status(progress=NOW - 4 * HOUR, backlog=3, cpu=15_000, cpu_at_progress=10.0))}
        result = health.evaluate(r, NOW)
        self.assertEqual(result["status"], "crit")
        self.assertIn("features_stalled", [a["code"] for a in result["alerts"]])
        self.assertTrue(any(i["label"].startswith("Praca w tle") for i in result["items"]))

    def test_without_background_readings_nothing_changes(self):
        self.assertFalse([i for i in health.evaluate({}, NOW)["items"] if i["label"].startswith("Praca w tle")])

    def test_a_crit_background_alert_reaches_the_notifier(self):
        r = {"background": readings(features=status(progress=NOW - 4 * HOUR, backlog=3, cpu=15_000, cpu_at_progress=10.0))}
        result = health.evaluate(r, NOW)
        state, action = health_alerts.decide(None, result, NOW, level="crit", repeat_h=6, confirm=1)
        self.assertEqual(action["kind"], "alert")
        subject, body = health_alerts.format_message(action, result, NOW)
        self.assertIn("kręci się", body)


class Reading(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__("shutil").rmtree(self.tmp, True))

    def put_req(self, folder, name, at):
        path = Path(self.tmp) / "beets" / folder / "queue"
        path.mkdir(parents=True, exist_ok=True)
        (path / f"{name}.req").write_text(json.dumps({"path": "x.mp3", "at": at}))

    def test_read_queue_returns_count_and_oldest_and_deletes_nothing(self):
        self.put_req("features", "a", NOW - 100)
        self.put_req("features", "b", NOW - 5000)
        queue = hb.read_queue(Path(self.tmp) / "beets" / "features" / "queue")
        self.assertEqual(queue, {"count": 2, "oldest_at": NOW - 5000})
        self.assertEqual(len(os.listdir(Path(self.tmp) / "beets" / "features" / "queue")), 2)

    def test_old_requests_are_not_deleted_by_the_reader(self):
        self.put_req("peaks", "old", 1.0)        # dawno po terminie, workery by ją skasowały; czytnik nie rusza
        hb.read_queue(Path(self.tmp) / "beets" / "peaks" / "queue")
        self.assertTrue((Path(self.tmp) / "beets" / "peaks" / "queue" / "old.req").exists())

    def test_missing_or_broken_files_are_harmless(self):
        self.assertEqual(hb.read_queue(Path(self.tmp) / "nope"), {"count": 0, "oldest_at": None})
        broken = Path(self.tmp) / "beets" / "features"
        broken.mkdir(parents=True)
        (broken / "worker-status.json").write_text("{nie json")
        out = hb.read(self.tmp, {"SPECTRUM_FILE": str(Path(self.tmp) / "beets" / "spectrum.json")})
        self.assertIsNone(out["workers"]["features"]["status"])

    def test_read_collects_status_dj_and_lastfm_files(self):
        base = Path(self.tmp) / "beets"
        (base / "features").mkdir(parents=True)
        (base / "features" / "worker-status.json").write_text(json.dumps(status()))
        (Path(self.tmp) / "dj-state").mkdir()
        (Path(self.tmp) / "dj-state" / "status.json").write_text(json.dumps({"at": NOW, "samples": [1.0], "lastfm_blocked_until": NOW + HOUR}))
        data = Path(self.tmp) / "data"
        data.mkdir()
        (data / "lastfm-status.json").write_text(json.dumps({"blocked_until": NOW + HOUR, "last_code": 403}))
        out = hb.read(data, {"SPECTRUM_FILE": str(base / "spectrum.json")})
        self.assertEqual(out["workers"]["features"]["status"]["worker"], "djfeatures")
        self.assertEqual(out["dj"]["samples"], [1.0])
        self.assertEqual({e["source"] for e in out["lastfm"]}, {"discover", "dj"})

    def test_report_survives_a_broken_background_reader(self):
        original = hb.read
        hb.read = lambda *a, **k: (_ for _ in ()).throw(RuntimeError("boom"))
        try:
            self.assertIsNone(health.read_background(self.tmp, {}))
        finally:
            hb.read = original


if __name__ == "__main__":
    unittest.main()
