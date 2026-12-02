"""Tętno wątków tła beets (beets/workerstatus.py) i status Last.fm discovera (lastfm_status.py)."""
import json
import sys
import tempfile
import threading
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE / "beets"))

import lastfm_status  # noqa: E402
import peaks  # noqa: E402
import workerstatus as ws  # noqa: E402

try:
    import djfeatures as dj  # wymaga numpy, jak w kontenerze beets
    HAVE_NUMPY = True
except ImportError:
    HAVE_NUMPY = False


class Clock:
    def __init__(self, t=1000.0, cpu=10.0):
        self.t, self.c = t, cpu

    def now(self):
        return self.t

    def cpu(self):
        return self.c


class TrackerTest(unittest.TestCase):
    def test_idle_counts_as_progress_but_a_backlog_does_not(self):
        clock = Clock()
        tracker = ws.Tracker(now=clock.now, cpu=clock.cpu)
        clock.t, clock.c = 5000.0, 4000.0            # minęło dużo czasu i CPU, nic nie policzono
        busy = tracker.snapshot("djfeatures", queue=2, backlog=10)
        self.assertEqual(busy["progress_at"], 1000.0)
        self.assertEqual(busy["cpu_at_progress"], 10.0)
        self.assertEqual(busy["cpu_s"], 4000.0)
        idle = tracker.snapshot("djfeatures", queue=0, backlog=0)
        self.assertEqual(idle["progress_at"], 5000.0)    # nic nie czeka: bezczynność nie jest przestojem
        self.assertEqual(idle["cpu_at_progress"], 4000.0)

    def test_progress_remembers_the_cpu_of_that_moment(self):
        clock = Clock()
        tracker = ws.Tracker(now=clock.now, cpu=clock.cpu)
        clock.t, clock.c = 2000.0, 50.0
        tracker.progress()
        clock.t, clock.c = 9000.0, 9999.0
        snap = tracker.snapshot("peaks", 1, 1, results=7, heartbeat_at=8999.0)
        self.assertEqual((snap["progress_at"], snap["cpu_at_progress"], snap["results"], snap["heartbeat_at"]), (2000.0, 50.0, 7, 8999.0))


class FilesTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__("shutil").rmtree(self.dir, True))

    def test_atomic_write_and_read_roundtrip(self):
        self.assertTrue(ws.write(self.dir, {"worker": "x", "queue": 3}))
        self.assertEqual(ws.read(self.dir)["queue"], 3)
        self.assertFalse((Path(self.dir) / "worker-status.json.tmp").exists())

    def test_write_failure_is_swallowed(self):
        blocker = Path(self.dir) / "plik"
        blocker.write_text("")
        self.assertFalse(ws.write(blocker / "pod", {"a": 1}))       # „katalog” jest plikiem

    def test_read_of_garbage_is_none(self):
        (Path(self.dir) / "worker-status.json").write_text("[1,2]")
        self.assertIsNone(ws.read(self.dir))

    def test_count_files_skips_named_files(self):
        for name in ("a.json", "b.json", "energy-dist.json", "c.bad"):
            (Path(self.dir) / name).write_text("{}")
        self.assertEqual(ws.count_files(self.dir, ".json", skip=("energy-dist.json",)), 2)
        self.assertEqual(ws.count_files(Path(self.dir) / "brak", ".json"), 0)

    def test_reporter_writes_immediately_and_survives_errors(self):
        calls = {"n": 0}
        stop = threading.Event()

        def build():
            calls["n"] += 1
            if calls["n"] == 2:
                raise RuntimeError("boom")
            return {"worker": "t", "n": calls["n"]}

        logs = []

        def sleep(_):
            if calls["n"] >= 3:
                stop.set()
                threading.Event().wait(5)      # wątek demona kończy się razem z testem
        thread = ws.start_reporter(self.dir, build, every=0.0, log=logs.append, sleep=sleep)
        self.assertTrue(stop.wait(5))
        self.assertTrue(thread.daemon)
        self.assertEqual(ws.read(self.dir)["worker"], "t")
        self.assertTrue(any("boom" in line for line in logs))


class PeaksWorkerTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__("shutil").rmtree(self.root, True))
        self.music = Path(self.root) / "music"
        self.music.mkdir()
        self.out = Path(self.root) / "peaks"

    def test_status_counts_queue_and_results(self):
        peaks.enqueue(self.out, "k1", "a.mp3")
        peaks.enqueue(self.out, "k2", "b.mp3")
        (self.out / "r1.json").write_text("{}")
        worker = peaks.Worker(self.music, self.out, log=lambda m: None, compute_fn=lambda p: {"v": 1})
        snap = worker.status()
        self.assertEqual((snap["worker"], snap["queue"], snap["backlog"], snap["results"]), ("peaks", 2, 2, 1))
        self.assertIsNotNone(snap["heartbeat_at"])

    def test_processing_a_file_marks_progress(self):
        (self.music / "a.mp3").write_bytes(b"x")
        clock = Clock()
        worker = peaks.Worker(self.music, self.out, log=lambda m: None, compute_fn=lambda p: {"v": 1})
        worker.tracker = ws.Tracker(now=clock.now, cpu=clock.cpu)
        clock.t = 4000.0
        self.assertTrue(worker.process("k", "a.mp3"))
        self.assertEqual(worker.tracker.progress_at, 4000.0)


@unittest.skipUnless(HAVE_NUMPY, "wymaga numpy")
class DjWorkerTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__("shutil").rmtree(self.root, True))
        self.music = Path(self.root) / "music"
        self.music.mkdir()
        self.out = Path(self.root) / "features"

    def test_status_reports_backlog_results_and_heartbeat(self):
        worker = dj.Worker(self.music, self.out, log=lambda m: None, compute_fn=lambda p: {"v": 1})
        worker.todo = [("a", "a.flac"), ("b", "b.flac"), ("c", "c.flac")]
        peaks.enqueue(self.out, "k", "x.flac")
        self.out.mkdir(parents=True, exist_ok=True)
        (self.out / "r.json").write_text("{}")
        (self.out / "energy-dist.json").write_text("{}")
        snap = worker.status()
        self.assertEqual((snap["worker"], snap["queue"], snap["backlog"], snap["results"]), ("djfeatures", 1, 4, 1))
        self.assertAlmostEqual(snap["heartbeat_at"], worker.heartbeat, delta=0.1)

    def test_a_handled_request_counts_as_progress(self):
        clock = Clock()
        worker = dj.Worker(self.music, self.out, log=lambda m: None, compute_fn=lambda p: {"v": 1})
        worker.tracker = ws.Tracker(now=clock.now, cpu=clock.cpu)
        peaks.enqueue(self.out, "k", "gone.flac")          # pliku nie ma: prośba jest obsłużona bez liczenia
        clock.t = 7000.0
        self.assertTrue(worker.step())
        self.assertEqual(worker.tracker.progress_at, 7000.0)


class LastFmStatusTest(unittest.TestCase):
    def test_save_writes_the_state(self):
        folder = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__("shutil").rmtree(folder, True))
        self.assertTrue(lastfm_status.save(folder, 2, 5000.0, 403, now=100.0))
        data = json.loads((Path(folder) / "lastfm-status.json").read_text())
        self.assertEqual((data["denied"], data["blocked_until"], data["last_code"], data["at"]), (2, 5000.0, 403, 100.0))

    def test_unwritable_directory_is_ignored(self):
        self.assertFalse(lastfm_status.save("/proc/nie-ma-takiego", 1, 0, 403))


if __name__ == "__main__":
    unittest.main()
