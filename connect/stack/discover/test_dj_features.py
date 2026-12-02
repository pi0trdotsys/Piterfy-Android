import json
import os
import random
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE / "beets"))

import djfeatures_api as api  # noqa: E402  (bez numpy, jak w kontenerze discover)
import djfeatures_core as core  # noqa: E402
import mixes  # noqa: E402
import peaks  # noqa: E402

try:
    import numpy as np
    import djfeatures as dj
    HAVE_NUMPY = True
except ImportError:   # część czysta (core, trasa, miksy) działa i bez numpy
    HAVE_NUMPY = False

SR = 11025


# ── syntetyczne „piosenki”: perkusja + bas + akordy w zadanym tempie i tonacji ──

if HAVE_NUMPY:
    def _tone(freq, dur, harmonics=(1.0, 0.5, 0.25, 0.12), amp=0.2):
        t = np.arange(int(dur * SR)) / SR
        y = sum(a * np.sin(2 * np.pi * freq * (i + 1) * t) for i, a in enumerate(harmonics))
        env = np.minimum(1, np.minimum(t / 0.01, (dur - t) / 0.05))
        return (y * env * amp).astype(np.float32)

    def _drum(kind):
        rng = np.random.default_rng({"snare": 3, "hat": 4}.get(kind, 0))
        if kind == "kick":
            t = np.arange(int(0.18 * SR)) / SR
            f = 120 * np.exp(-t * 18) + 45
            return (np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t * 14) * 0.9).astype(np.float32)
        if kind == "snare":
            t = np.arange(int(0.14 * SR)) / SR
            return (rng.standard_normal(len(t)) * np.exp(-t * 28) * 0.5).astype(np.float32)
        t = np.arange(int(0.04 * SR)) / SR
        return (np.diff(rng.standard_normal(len(t)), prepend=0) * np.exp(-t * 90) * 0.25).astype(np.float32)

    def song(bpm, tonic=0, minor=False, seconds=45, drums=True, intro=0.0, outro=0.0):
        """Kick na 1 i 3, werbel na 2 i 4, hi-hat na ósemkach, bas i akordy (I–IV–V–I) w tonacji; wstęp i końcówka to cisza."""
        n = int(seconds * SR)
        x = np.zeros(n + SR, dtype=np.float32)
        beat = 60.0 / bpm
        scale = [0, 2, 3, 5, 7, 8, 10] if minor else [0, 2, 4, 5, 7, 9, 11]
        prog = [0, 5, 6, 0] if minor else [0, 3, 4, 0]
        kick, snare, hat = _drum("kick"), _drum("snare"), _drum("hat")

        def put(sig, at, gain=1.0):
            i = int(at * SR)
            if 0 <= i < n:
                x[i:i + len(sig)] += (sig * gain)[:max(0, len(x) - i)]
        for b in range(int(seconds / beat)):
            t = b * beat + intro
            if t >= seconds - outro:
                break
            if drums:
                put(kick if b % 4 in (0, 2) else snare, t) if b % 4 in (0, 1, 2, 3) else None
                put(hat, t)
                put(hat, t + beat / 2, 0.7)
            degree = prog[(b // 4) % 4]
            root = 48 + tonic + scale[degree % 7]
            if b % 4 == 0:
                for step in (0, 2, 4):
                    interval = (scale[(degree + step) % 7] - scale[degree % 7]) % 12
                    put(_tone(440.0 * 2 ** ((root + 12 + interval - 69) / 12), beat * 4 - 0.05, amp=0.12), t)
            put(_tone(440.0 * 2 ** ((root - 12 - 69) / 12), beat * 0.9, harmonics=(1, 0.3), amp=0.25), t)
        return x[:n]


# ── część czysta (bez numpy) ──

class Pure(unittest.TestCase):
    def test_camelot_codes_of_well_known_keys(self):
        cases = {(0, False): "8B", (9, True): "8A", (7, False): "9B", (4, True): "9A", (5, False): "7B", (2, True): "7A",
                 (6, False): "2B", (3, True): "2A", (11, False): "1B", (8, True): "1A", (10, False): "6B", (7, True): "6A"}
        for (pc, minor), code in cases.items():
            self.assertEqual(core.camelot(pc, minor), code, (pc, minor))

    def test_every_key_has_a_distinct_code_and_a_name(self):
        codes = {core.camelot(pc, minor) for pc in range(12) for minor in (False, True)}
        self.assertEqual(len(codes), 24)
        self.assertEqual(core.key_name("8B"), "C dur")
        self.assertEqual(core.key_name("8A"), "A moll")
        self.assertIsNone(core.key_name("13Z"))
        self.assertIsNone(core.key_name(None))

    def test_fold_bpm_octaves(self):
        self.assertEqual(core.fold_bpm(64), 128)
        self.assertEqual(core.fold_bpm(256), 128)
        self.assertEqual(core.fold_bpm(120), 120)
        self.assertIsNone(core.fold_bpm(0))
        self.assertIsNone(core.fold_bpm(float("nan")))

    def test_percentile_energy_uses_the_library_distribution(self):
        q = [i / 100 * 0.6 + 0.2 for i in range(101)]           # surowa energia 0,2…0,8 rozłożona równo
        self.assertEqual(core.percentile_energy(0.5, q), 0.5)
        self.assertEqual(core.percentile_energy(0.1, q), 0.0)
        self.assertEqual(core.percentile_energy(0.95, q), 1.0)
        self.assertEqual(core.percentile_energy(0.5, None), 0.5)      # bez rozkładu: surowa wartość
        self.assertEqual(core.percentile_energy(0.5, [0.5] * 101), 0.0)   # płaski rozkład nie dzieli przez zero
        self.assertIsNone(core.percentile_energy(None, q))

    def test_quantiles_need_enough_data(self):
        self.assertIsNone(core.quantiles_of([0.5] * 50))
        q = core.quantiles_of([i / 200 for i in range(200)])
        self.assertEqual(len(q), 101)
        self.assertEqual(q, sorted(q))
        self.assertAlmostEqual(q[50], 0.4975, places=3)

    def test_public_contract(self):
        raw = {"v": 1, "bpm": 128.0, "bpm_conf": 0.8123, "key": "8A", "key_conf": 0.4, "energy_raw": 0.6, "intro_s": 4.0,
               "outro_s": 2.5, "first_beat_s": 0.4, "duration": 200.0}
        pub = core.public(raw)
        self.assertEqual(set(pub), {"bpm", "bpm_conf", "key", "key_conf", "energy", "intro_s", "outro_s", "first_beat_s"})
        self.assertEqual((pub["bpm"], pub["bpm_conf"], pub["key"], pub["energy"]), (128.0, 0.81, "8A", 0.6))
        empty = core.public({"v": 1, "bpm": None, "bpm_conf": 0.0, "key": None, "key_conf": 0.0, "energy_raw": 0.1, "duration": 10})
        self.assertIsNone(empty["bpm"])
        self.assertIsNone(empty["key"])

    def test_valid_rejects_garbage(self):
        good = {"v": 1, "bpm": None, "bpm_conf": 0.0, "key": None, "key_conf": 0.0, "energy_raw": 0.3, "duration": 20.0}
        self.assertTrue(core.valid(good))
        for bad in (None, [], {**good, "v": 2}, {**good, "energy_raw": "x"}, {k: v for k, v in good.items() if k != "duration"}):
            self.assertFalse(core.valid(bad), bad)

    def test_core_does_not_import_numpy(self):
        out = subprocess.run([sys.executable, "-B", "-c",
                              "import sys; sys.path.insert(0, %r); import djfeatures_api, djfeatures_core; print('numpy' in sys.modules)"
                              % str(HERE)], capture_output=True, text=True, cwd=str(HERE))
        self.assertEqual(out.stdout.strip(), "False", out.stderr)


# ── analiza sygnału ──

@unittest.skipUnless(HAVE_NUMPY, "brak numpy")
class Tempo(unittest.TestCase):
    def test_tempo_is_accurate_in_the_dance_range(self):
        for bpm in (90, 100, 110, 120, 127.5, 128, 135, 140, 150, 160):
            r = dj.analyze(song(bpm, seconds=40))
            self.assertIsNotNone(r["bpm"], bpm)
            self.assertAlmostEqual(r["bpm"], bpm, delta=0.6, msg=f"{bpm}: {r['bpm']}")
            self.assertGreater(r["bpm_conf"], 0.5)

    def test_tempo_at_the_edges_may_be_an_octave_off_but_never_wrong(self):
        for bpm in (72, 80, 172, 178):
            r = dj.analyze(song(bpm, seconds=40))
            self.assertIsNotNone(r["bpm"], bpm)
            ratio = r["bpm"] / bpm
            self.assertTrue(min(abs(ratio - 1), abs(ratio - 2), abs(ratio - 0.5)) < 0.01, f"{bpm}: {r['bpm']}")
            self.assertTrue(70 <= r["bpm"] <= 180)

    def test_noise_and_silence_have_no_tempo_or_key(self):
        rng = np.random.default_rng(5)
        for _ in range(4):
            r = dj.analyze((rng.standard_normal(30 * SR) * 0.1).astype(np.float32))
            self.assertIsNone(r["bpm"])
            self.assertIsNone(r["key"])
        silent = dj.analyze(np.zeros(30 * SR, dtype=np.float32))
        self.assertEqual((silent["bpm"], silent["key"], silent["energy_raw"]), (None, None, 0.0))

    def test_short_clips_get_energy_only(self):
        r = dj.analyze(song(120, seconds=5))
        self.assertIsNone(r["bpm"])
        self.assertIsNone(r["key"])
        self.assertGreater(r["energy_raw"], 0.0)

    def test_first_beat_lands_on_the_grid_within_40_ms(self):
        for bpm, intro in ((90, 0.0), (120, 0.0), (126, 1.3), (128, 2.9), (140, 0.0)):
            r = dj.analyze(song(bpm, seconds=45, intro=intro))
            period = 60.0 / r["bpm"]
            diff = ((r["first_beat_s"] - intro + period / 2) % period) - period / 2
            self.assertLess(abs(diff), 0.04, f"{bpm}/{intro}: {r['first_beat_s']}")
            self.assertGreaterEqual(r["first_beat_s"], r["intro_s"] - 1e-6)

    def test_the_same_audio_gives_the_same_result(self):
        x = song(124, seconds=30)
        self.assertEqual(dj.analyze(x), dj.analyze(x.copy()))


@unittest.skipUnless(HAVE_NUMPY, "brak numpy")
class Key(unittest.TestCase):
    def test_keys_are_detected_for_most_of_the_circle(self):
        ok = wrong = 0
        for minor in (False, True):
            for tonic in range(12):
                r = dj.analyze(song(110, tonic=tonic, minor=minor, seconds=40))
                if r["key"] == core.camelot(tonic, minor):
                    ok += 1
                elif r["key"] is not None:
                    wrong += 1
        self.assertGreaterEqual(ok, 18, f"trafione {ok} z 24")
        self.assertLessEqual(wrong, 4, f"błędne {wrong}")

    def test_known_keys(self):
        self.assertEqual(dj.analyze(song(124, tonic=0, seconds=40))["key"], "8B")
        self.assertEqual(dj.analyze(song(124, tonic=7, seconds=40))["key"], "9B")
        self.assertEqual(dj.analyze(song(124, tonic=9, minor=True, seconds=40))["key"], "8A")

    def test_chords_without_drums_still_have_a_key(self):
        r = dj.analyze(song(100, tonic=2, drums=False, seconds=40))
        self.assertEqual(r["key"], "10B")

    def test_detuned_music_is_still_recognised(self):
        x = song(120, tonic=0, seconds=40)
        shifted = np.interp(np.arange(len(x)) * 1.0145, np.arange(len(x)), x).astype(np.float32)   # ok. +25 centów
        self.assertEqual(dj.analyze(shifted)["key"], "8B")


@unittest.skipUnless(HAVE_NUMPY, "brak numpy")
class EnergyIntroOutro(unittest.TestCase):
    def test_louder_brighter_denser_music_has_more_energy(self):
        quiet = dj.analyze(song(124, seconds=40) * 0.03)["energy_raw"]
        normal = dj.analyze(song(124, seconds=40))["energy_raw"]
        loud = dj.analyze(np.clip(song(124, seconds=40) * 2.5, -1, 1))["energy_raw"]
        sparse = dj.analyze(song(70, seconds=40, drums=False))["energy_raw"]
        self.assertLess(quiet, normal)
        self.assertLess(normal, loud)
        self.assertLess(sparse, normal)
        for value in (quiet, normal, loud, sparse):
            self.assertTrue(0.0 <= value <= 1.0)

    def test_intro_and_outro_are_measured(self):
        r = dj.analyze(song(124, seconds=70, intro=8.0, outro=6.0))
        self.assertAlmostEqual(r["intro_s"], 8.0, delta=0.4)
        self.assertAlmostEqual(r["outro_s"], 6.0, delta=0.5)
        plain = dj.analyze(song(124, seconds=40))
        self.assertLess(plain["intro_s"], 0.5)
        self.assertLess(plain["outro_s"], 0.8)

    def test_intro_and_outro_are_capped(self):
        r = dj.analyze(song(124, seconds=170, intro=90.0, outro=70.0))
        self.assertLessEqual(r["intro_s"], 60.0)
        self.assertLessEqual(r["outro_s"], 60.0)

    def test_long_tracks_are_analysed_from_a_middle_window(self):
        r = dj.analyze(song(128, seconds=400))
        self.assertAlmostEqual(r["bpm"], 128, delta=0.6)
        self.assertIsNone(r["first_beat_s"])        # faza ma sens tylko dla okna od początku utworu


# ── pamięć podręczna, pracownik, rozkład energii ──

def fake_result(energy=0.5, duration=200.0):
    return {"v": 1, "bpm": 120.0, "bpm_conf": 0.9, "key": "8B", "key_conf": 0.5, "energy_raw": energy, "intro_s": 2.0,
            "outro_s": 3.0, "first_beat_s": 0.5, "duration": duration}


@unittest.skipUnless(HAVE_NUMPY, "brak numpy")
class WorkerTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root, True)
        self.music, self.dir = self.root / "music", self.root / "features"
        (self.music / "A").mkdir(parents=True)
        (self.music / "Podcasty" / "Audycja").mkdir(parents=True)
        for name in ("A/a.flac", "A/b.mp3", "A/readme.txt", "Podcasty/Audycja/ep.mp3"):
            (self.music / name).write_bytes(b"x" * 10)
        self.calls, self.logs = [], []

        def fake(path):
            self.calls.append(Path(path).name)
            if Path(path).name == "b.mp3":
                raise ValueError("uszkodzony")
            return fake_result()
        self.worker = dj.Worker(self.music, self.dir, self.logs.append, compute_fn=fake)

    def test_backlog_skips_podcasts_and_non_audio_and_marks_broken_files(self):
        self.worker.scan_library()
        self.assertEqual(sorted(rel for _, rel in self.worker.todo), ["A/a.flac", "A/b.mp3"])
        while self.worker.step():
            pass
        self.assertEqual(sorted(self.calls), ["a.flac", "b.mp3"])
        key_a = self.worker.key_for("A/a.flac")
        self.assertIsNotNone(core.load_result(self.dir, key_a))
        self.assertTrue(peaks.is_bad(self.dir, self.worker.key_for("A/b.mp3")))
        self.assertTrue(any("uszkodzony" in line for line in self.logs))
        self.calls.clear()
        self.worker.scan_library()
        self.assertEqual(self.worker.todo, [])                 # policzone i uszkodzone nie wracają
        self.assertEqual(self.calls, [])

    def test_requests_go_before_the_backlog_and_podcasts_only_on_request(self):
        self.worker.scan_library()
        key = self.worker.key_for("Podcasty/Audycja/ep.mp3")
        peaks.enqueue(self.dir, key, "Podcasty/Audycja/ep.mp3")
        self.assertTrue(self.worker.step())
        self.assertEqual(self.calls, ["ep.mp3"])
        self.assertIsNotNone(core.load_result(self.dir, key))
        self.assertFalse(peaks.is_queued(self.dir, key))

    def test_request_for_a_vanished_file_is_dropped(self):
        key = peaks.cache_key("A/gone.flac", 1, 1)
        peaks.enqueue(self.dir, key, "A/gone.flac")
        self.assertTrue(self.worker.step())
        self.assertFalse(peaks.is_queued(self.dir, key))
        self.assertEqual(self.calls, [])

    def test_scan_prunes_results_of_replaced_files_but_keeps_the_distribution_file(self):
        self.worker.scan_library()
        while self.worker.step():
            pass
        (self.dir / "energy-dist.json").write_text(json.dumps({"v": 1, "n": 5, "q": list(range(101))}))
        stale = self.dir / "0123456789abcdef01234567.json"
        stale.write_text(json.dumps(fake_result()))
        self.worker.scan_library()
        self.assertFalse(stale.exists())
        self.assertTrue((self.dir / "energy-dist.json").exists())

    def test_empty_library_never_prunes_the_cache(self):
        self.worker.scan_library()
        while self.worker.step():
            pass
        for path in list(self.music.rglob("*")):
            if path.is_file():
                path.unlink()
        before = sorted(p.name for p in self.dir.glob("*.json"))
        self.worker.scan_library()
        self.assertEqual(sorted(p.name for p in self.dir.glob("*.json")), before)

    def test_distribution_is_rebuilt_from_results_and_normalises_energy(self):
        self.dir.mkdir(parents=True)
        for i in range(150):
            peaks.save_result(self.dir, f"{i:024x}", fake_result(energy=0.2 + 0.4 * i / 149))
        peaks.save_result(self.dir, "f" * 24, fake_result(energy=0.99, duration=20))     # krótka próbka nie liczy się
        q = dj.rebuild_distribution(self.dir)
        self.assertEqual(len(q), 101)
        self.assertEqual(dj.load_quantiles(self.dir), q)
        self.assertAlmostEqual(q[0], 0.2, places=3)
        self.assertAlmostEqual(q[100], 0.6, places=3)
        self.assertAlmostEqual(core.percentile_energy(0.4, q), 0.5, delta=0.02)

    def test_distribution_needs_a_hundred_tracks(self):
        self.dir.mkdir(parents=True)
        for i in range(30):
            peaks.save_result(self.dir, f"{i:024x}", fake_result())
        self.assertIsNone(dj.rebuild_distribution(self.dir))
        self.assertIsNone(dj.load_quantiles(self.dir))

    def test_disabled_by_environment(self):
        os.environ["DJ_FEATURES"] = "0"
        self.addCleanup(os.environ.pop, "DJ_FEATURES", None)
        self.assertIsNone(dj.start_background(str(self.music), str(self.dir), log=self.logs.append))


# ── trasa i pomocniki discovera ──

class ApiTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root, True)
        self.music, self.dir = self.root / "music", self.root / "features"
        (self.music / "A").mkdir(parents=True)
        (self.music / "A" / "t.flac").write_bytes(b"audio")
        (self.music / "A" / "u.flac").write_bytes(b"audio2")

    def key(self, rel):
        st = (self.music / rel).stat()
        return peaks.cache_key(rel, st.st_mtime, st.st_size)

    def test_lookup_states(self):
        self.assertEqual(api.lookup(self.dir, self.music, "")[0], "missing")
        self.assertEqual(api.lookup(self.dir, self.music, "A/nie-ma.flac")[0], "missing")
        state, key = api.lookup(self.dir, self.music, "A/t.flac")
        self.assertEqual((state, key), ("pending", self.key("A/t.flac")))
        peaks.save_result(self.dir, key, fake_result())
        state, value = api.lookup(self.dir, self.music, "A/t.flac")
        self.assertEqual((state, value["bpm"], value["key"]), ("ok", 120.0, "8B"))
        peaks.mark_bad(self.dir, self.key("A/u.flac"))
        self.assertEqual(api.lookup(self.dir, self.music, "A/u.flac")[0], "bad")

    def test_batch_queues_missing_once_and_lists_pending(self):
        paths = {"1": "A/t.flac", "2": "A/u.flac", "3": "A/zniknal.flac"}
        peaks.save_result(self.dir, self.key("A/t.flac"), fake_result())
        first = api.answer_batch(self.dir, self.music, paths)
        self.assertEqual(first["v"], 1)
        self.assertEqual(list(first["features"]), ["1"])
        self.assertEqual(first["pending"], ["2"])                # nieistniejący plik w ogóle się nie pojawia
        self.assertTrue(peaks.is_queued(self.dir, self.key("A/u.flac")))
        again = api.answer_batch(self.dir, self.music, paths)
        self.assertEqual(len(list((self.dir / "queue").glob("*.req"))), 1)      # bez dublowania
        self.assertEqual(again["pending"], ["2"])

    def test_batch_uses_the_library_distribution_for_energy(self):
        self.dir.mkdir(parents=True)
        (self.dir / "energy-dist.json").write_text(json.dumps({"v": 1, "n": 500, "q": [i / 100 * 0.4 for i in range(101)]}))
        peaks.save_result(self.dir, self.key("A/t.flac"), fake_result(energy=0.2))
        self.assertEqual(api.answer_batch(self.dir, self.music, {"1": "A/t.flac"})["features"]["1"]["energy"], 0.5)

    def test_single_answers(self):
        self.assertEqual(api.answer_one(self.dir, self.music, "A/nie-ma.flac", "9")[0], 404)
        code, body, headers = api.answer_one(self.dir, self.music, "A/t.flac", "1")
        self.assertEqual((code, body, headers["Retry-After"]), (202, {"pending": True}, "15"))
        peaks.save_result(self.dir, self.key("A/t.flac"), fake_result())
        code, body, headers = api.answer_one(self.dir, self.music, "A/t.flac", "1")
        self.assertEqual((code, body["id"], body["bpm"], headers["Cache-Control"].startswith("private")), (200, "1", 120.0, True))
        peaks.mark_bad(self.dir, self.key("A/u.flac"))
        self.assertEqual(api.answer_one(self.dir, self.music, "A/u.flac", "2")[0], 404)

    def test_features_dir_defaults_next_to_spectrum_json(self):
        saved = {k: os.environ.pop(k, None) for k in ("FEATURES_DIR", "SPECTRUM_FILE")}
        self.addCleanup(lambda: [os.environ.__setitem__(k, v) for k, v in saved.items() if v is not None])
        os.environ["SPECTRUM_FILE"] = "/app/beets/spectrum.json"
        self.assertEqual(api.features_dir(), Path("/app/beets/features"))
        os.environ["FEATURES_DIR"] = "/tmp/x"
        self.assertEqual(api.features_dir(), Path("/tmp/x"))

    def test_song_lookup_for_mixes(self):
        peaks.save_result(self.dir, self.key("A/t.flac"), fake_result())
        lookup = api.song_lookup(self.music, self.dir)
        self.assertEqual(lookup({"path": "/music/A/t.flac", "libraryPath": "/music"})["key"], "8B")
        self.assertIsNone(lookup({"path": "/music/A/u.flac", "libraryPath": "/music"}))      # jeszcze nieobliczony
        self.assertIsNone(lookup({}))

    def test_features_for_never_queues(self):
        self.assertIsNone(api.features_for("A/t.flac", self.music, self.dir))
        self.assertFalse((self.dir / "queue").exists())


class FakeHandler:
    navidrome_url = "http://nd"

    def __init__(self, body=None, token="Bearer t"):
        self.headers = {"X-ND-Authorization": token}
        self.body, self.sent = body, []

    def read_json(self, limit=65536):
        if isinstance(self.body, Exception):
            raise self.body
        return self.body

    def send(self, code, body=b"", ctype="", headers=None):
        self.sent.append((code, json.loads(body), headers or {}))


class SongPathsAndRoutes(unittest.TestCase):
    def setUp(self):
        import profile_api
        self.pa = profile_api
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root, True)
        self.music = self.root / "music"
        (self.music / "A").mkdir(parents=True)
        for name in ("a", "b", "c"):
            (self.music / "A" / f"{name}.flac").write_bytes(name.encode() * 5)
        self.songs = {n: {"id": n, "path": f"/music/A/{n}.flac", "libraryPath": "/music"} for n in "abc"}
        before = list(profile_api.EXTRA)
        self.addCleanup(lambda: profile_api.EXTRA.__setitem__(slice(None), before))
        self.saved_get, self.saved_env = profile_api.navidrome_get, os.environ.get("FEATURES_DIR")
        os.environ["FEATURES_DIR"] = str(self.root / "features")

        def restore():
            profile_api.navidrome_get = self.saved_get
            os.environ.pop("FEATURES_DIR", None)
            if self.saved_env is not None:
                os.environ["FEATURES_DIR"] = self.saved_env
        self.addCleanup(restore)
        self.requests = []

    def serve(self, batch_supported=True, valid_session=True):
        def fake(url, path, auth):
            self.requests.append(path)
            if not valid_session:
                return None
            if path.startswith("/api/song?"):
                if not batch_supported:
                    return list(self.songs.values())[:2]       # filtr po wielu id zignorowany: dostajemy cokolwiek
                wanted = [p.split("=", 1)[1] for p in path.split("&") if p.startswith("id=")]
                return [self.songs[i] for i in wanted if i in self.songs]
            return self.songs.get(path.rsplit("/", 1)[-1])
        self.pa.navidrome_get = fake

    def test_song_paths_use_one_batch_request(self):
        self.serve()
        found = api.song_paths(self.pa, FakeHandler(), ["a", "b", "zzz", "a"])
        self.assertEqual(found, {"a": "A/a.flac", "b": "A/b.flac"})
        self.assertEqual(len(self.requests), 2)       # zbiorcze + jedno pojedyncze dla nieznanego „zzz”

    def test_song_paths_fall_back_to_single_lookups(self):
        self.serve(batch_supported=False)
        found = api.song_paths(self.pa, FakeHandler(), ["a", "b", "c"])
        self.assertEqual(set(found), {"a", "b", "c"})
        self.assertEqual(self.requests[-1], "/api/song/c")

    def test_song_paths_expired_session_is_none(self):
        self.serve(valid_session=False)
        self.assertIsNone(api.song_paths(self.pa, FakeHandler(), ["a", "b"]))

    def test_single_lookups_are_capped(self):
        self.serve()
        api.song_paths(self.pa, FakeHandler(), [f"x{i}" for i in range(100)])
        self.assertLessEqual(len(self.requests), 1 + api.SINGLE_LOOKUPS)

    def test_routes_register_with_the_right_verbs(self):
        api.register_routes(self.pa, self.music)
        (post, post_pattern, _, post_auth), (get, get_pattern, _, get_auth) = self.pa.EXTRA[-2:]
        self.assertEqual((post, post_auth, get, get_auth), ("POST", True, "GET", True))
        self.assertTrue(post_pattern.fullmatch("/piterfy-api/features"))
        self.assertTrue(get_pattern.fullmatch("/piterfy-api/features/abc"))
        self.assertFalse(get_pattern.fullmatch("/piterfy-api/features/a/b"))

    def test_batch_route_answers_and_validates(self):
        self.serve()
        api.register_routes(self.pa, self.music)
        batch = self.pa.EXTRA[-2][2]
        handler = FakeHandler({"ids": ["a", "b", "zzz"]})
        batch(handler, None, "piotr")
        code, body, headers = handler.sent[0]
        self.assertEqual(code, 200)
        self.assertEqual(sorted(body["pending"]), ["a", "b"])
        self.assertEqual(headers["Retry-After"], "15")
        for bad in ({"ids": []}, {"ids": "a"}, {}, [], {"ids": ["a"] * 201}, ValueError("zły JSON"), {"ids": [{"x": 1}]}):
            handler = FakeHandler(bad)
            batch(handler, None, "piotr")
            self.assertEqual(handler.sent[0][0], 400, bad)
        self.serve(valid_session=False)
        handler = FakeHandler({"ids": ["a"]})
        batch(handler, None, "piotr")
        self.assertEqual(handler.sent[0][0], 404)

    def test_single_route(self):
        self.serve()
        api.register_routes(self.pa, self.music)
        verb, pattern, single, _ = self.pa.EXTRA[-1]
        handler = FakeHandler()
        single(handler, pattern.fullmatch("/piterfy-api/features/a"), "piotr")
        single(handler, pattern.fullmatch("/piterfy-api/features/zzz"), "piotr")
        self.assertEqual([s[0] for s in handler.sent], [202, 404])


# ── miksy po energii ──

def song_row(i, energy, bpm=120, **extra):
    return {"id": f"s{i}", "title": f"t{i}", "artist": f"a{i}", "genre": "pop", "duration": 200, "_e": energy, "_b": bpm, **extra}


def feature_of(song):
    return None if song.get("_e") is None else {"energy": song["_e"], "bpm": song.get("_b")}


class EnergyCurve(unittest.TestCase):
    def setUp(self):
        rng = random.Random(7)
        self.songs = [song_row(i, round(rng.random(), 3)) for i in range(40)]

    def energies(self, ordered):
        return [s["_e"] for s in ordered]

    def split_mean(self, values):
        half = len(values) // 2
        return sum(values[:half]) / half, sum(values[half:]) / (len(values) - half)

    def test_rise_starts_calm_and_ends_lively(self):
        out = mixes.energy_curve(self.songs, feature_of, "rise", random.Random(1))
        first, second = self.split_mean(self.energies(out))
        self.assertLess(first, second - 0.2)
        self.assertEqual(sorted(s["id"] for s in out), sorted(s["id"] for s in self.songs))

    def test_fall_is_the_mirror(self):
        out = mixes.energy_curve(self.songs, feature_of, "fall", random.Random(1))
        first, second = self.split_mean(self.energies(out))
        self.assertGreater(first, second + 0.2)

    def test_arc_peaks_in_the_middle(self):
        out = self.energies(mixes.energy_curve(self.songs, feature_of, "arc", random.Random(1)))
        quarter = len(out) // 4
        middle = sum(out[quarter:3 * quarter]) / (2 * quarter)
        ends = (sum(out[:quarter]) + sum(out[-quarter:])) / (2 * quarter)
        self.assertGreater(middle, ends + 0.15)

    def test_steady_keeps_neighbours_close(self):
        out = self.energies(mixes.energy_curve(self.songs, feature_of, "steady", random.Random(1)))
        shuffled = self.energies(self.songs)
        jump = lambda values: sum(abs(a - b) for a, b in zip(values, values[1:])) / (len(values) - 1)
        self.assertLess(jump(out), jump(shuffled) / 2)

    def test_too_few_known_energies_keeps_the_old_order(self):
        songs = [song_row(i, None if i % 2 else 0.5) for i in range(20)]      # tylko połowa zna energię (< 70 %)
        self.assertIsNone(mixes.energy_curve(songs, feature_of, "rise", random.Random(1)))
        self.assertIsNone(mixes.energy_curve(self.songs, lambda s: None, "rise", random.Random(1)))
        self.assertIsNone(mixes.energy_curve([], feature_of, "rise", random.Random(1)))

    def test_a_few_unknown_tracks_are_still_placed(self):
        songs = [song_row(i, None if i in (3, 9) else i / 20) for i in range(20)]
        out = mixes.energy_curve(songs, feature_of, "rise", random.Random(1))
        self.assertEqual(len(out), 20)
        self.assertEqual(len({s["id"] for s in out}), 20)

    def test_broken_lookup_never_breaks_the_mix(self):
        def boom(song):
            raise RuntimeError("cache")
        self.assertIsNone(mixes.energy_curve(self.songs, boom, "rise", random.Random(1)))

    def test_similar_tempo_is_preferred_between_equal_energies(self):
        songs = [song_row(i, 0.5, bpm=60 + 3 * i) for i in range(20)]
        out = mixes.energy_curve(songs, feature_of, "steady", random.Random(2), noise=0.0)
        bpms = [s["_b"] for s in out]
        self.assertLess(sum(abs(a - b) for a, b in zip(bpms, bpms[1:])) / 19, 10)

    def test_the_four_context_mixes_have_curves_and_regular_mixes_do_not(self):
        by = {m.name: m.curve for m in mixes.MIXES}
        self.assertEqual((by["Poranek"], by["Skupienie"], by["Wieczór"], by["W drodze"]), ("rise", "steady", "fall", "arc"))
        self.assertEqual(by["Happy Mix"], "")


class PickWithEnergy(unittest.TestCase):
    def pool(self, n=60):
        rng = random.Random(3)
        return [{"id": f"s{i}", "title": f"t{i}", "artist": f"a{i}", "albumArtist": f"a{i}", "genre": "pop", "genres": [{"name": "pop"}],
                 "duration": 200, "year": 2020, "_e": round(rng.random(), 3), "_b": 100 + i} for i in range(n)]

    def test_curved_mix_is_ordered_when_features_exist(self):
        mix = mixes.Mix("Test DJ opadający", "x", genres=("pop",), curve="fall")     # unikalna nazwa: _compiled cachuje wzorce po nazwie
        songs = self.pool()
        ids = mixes.pick(mix, songs, rng=random.Random(1), energy=feature_of)
        by = {s["id"]: s["_e"] for s in songs}
        values = [by[i] for i in ids]
        half = len(values) // 2
        self.assertGreater(sum(values[:half]) / half, sum(values[half:]) / (len(values) - half) + 0.15)

    def test_without_features_the_mix_is_shuffled_as_before(self):
        mix = mixes.Mix("Test DJ narastający", "x", genres=("pop",), curve="rise")
        songs = self.pool()
        a = mixes.pick(mix, songs, rng=random.Random(1))
        b = mixes.pick(mix, songs, rng=random.Random(1), energy=lambda s: None)
        self.assertEqual(a, b)

    def test_regular_mix_ignores_energy_and_keeps_the_same_ids(self):
        mix = mixes.Mix("Test DJ zwykły", "x", genres=("pop",))
        songs = self.pool()
        plain = mixes.pick(mix, songs, rng=random.Random(1))
        with_energy = mixes.pick(mix, songs, rng=random.Random(1), energy=feature_of)
        self.assertEqual(plain, with_energy)


# ── ffmpeg: prawdziwe dekodowanie ──

@unittest.skipUnless(HAVE_NUMPY and shutil.which("ffmpeg"), "brak numpy albo ffmpeg")
@unittest.skipUnless(HAVE_NUMPY, "wymaga numpy")
class IsolationAndWatchdog(unittest.TestCase):
    """Zapętlona analiza nie może zatrzymać kolejki na stałe (incydent 29.11: wątek kręcił się na 100% rdzenia ponad dwie doby)."""

    def test_timeout_becomes_a_value_error_and_kills_the_child(self):
        seen = {}

        def fake_run(cmd, **kw):
            seen.update(cmd=cmd, timeout=kw.get("timeout"))
            raise subprocess.TimeoutExpired(cmd, kw.get("timeout"))
        original = dj.subprocess.run
        dj.subprocess.run = fake_run
        try:
            with self.assertRaises(ValueError) as ctx:
                dj.compute("/music/x.flac", timeout=7)
        finally:
            dj.subprocess.run = original
        self.assertEqual(seen["timeout"], 7)
        self.assertIn("--analyze", seen["cmd"])
        self.assertIn("7 s", str(ctx.exception))

    def test_child_failure_message_is_passed_on(self):
        original = dj.subprocess.run
        dj.subprocess.run = lambda cmd, **kw: subprocess.CompletedProcess(cmd, 2, b"", b"brak dzwieku w pliku\n")
        try:
            with self.assertRaises(ValueError) as ctx:
                dj.compute("/music/x.flac")
        finally:
            dj.subprocess.run = original
        self.assertIn("brak dzwieku", str(ctx.exception))

    def test_child_result_is_parsed(self):
        original = dj.subprocess.run
        dj.subprocess.run = lambda cmd, **kw: subprocess.CompletedProcess(cmd, 0, b'{"v": 1, "bpm": 120.0}', b"")
        try:
            self.assertEqual(dj.compute("/music/x.flac")["bpm"], 120.0)
        finally:
            dj.subprocess.run = original

    def test_watchdog_exits_only_after_a_long_silence(self):
        worker = dj.Worker("/music", tempfile.mkdtemp(), lambda m: None, compute_fn=lambda p: {})
        clock = {"t": 1000.0}
        worker.heartbeat = 1000.0
        exits, logs = [], []
        ticks = iter([100, 100, 100])             # co tyle „sekund” mija przy każdym śnie strażnika

        def sleep(_):
            clock["t"] += next(ticks)
        dj.watch(worker, log=logs.append, stall_s=250, every=60, exit_fn=exits.append, sleep=sleep, now=lambda: clock["t"])
        self.assertEqual(exits, [3])              # po 300 s ciszy (> 250) proces się kończy
        self.assertTrue(any("nie odpowiada" in line for line in logs))

    def test_watchdog_stays_quiet_while_the_worker_lives(self):
        worker = dj.Worker("/music", tempfile.mkdtemp(), lambda m: None, compute_fn=lambda p: {})
        clock = {"t": 0.0}
        exits, steps = [], {"n": 0}

        def sleep(_):
            clock["t"] += 100
            worker.heartbeat = clock["t"]          # wątek żyje
            steps["n"] += 1
            if steps["n"] > 20:
                raise StopIteration
        with self.assertRaises(StopIteration):
            dj.watch(worker, stall_s=250, exit_fn=exits.append, sleep=sleep, now=lambda: clock["t"])
        self.assertEqual(exits, [])


class FfmpegIntegration(unittest.TestCase):
    def make(self, expr, name, seconds=30):
        path = Path(self.dir) / name
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"aevalsrc={expr}:s=22050:d={seconds}", "-ac", "1", str(path)],
                       check=True)
        return path

    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir, True)

    def test_click_track_through_the_real_decoder(self):
        path = self.make("'if(lt(mod(t,0.5),0.012),0.8*sin(2*PI*900*t),0)'", "click120.wav")     # 120 BPM
        r = dj.compute(path)
        self.assertAlmostEqual(r["bpm"], 120.0, delta=0.6)
        self.assertGreater(r["bpm_conf"], 0.5)

    def test_chord_through_the_real_decoder(self):
        path = self.make("'0.2*(sin(2*PI*261.63*t)+sin(2*PI*329.63*t)+sin(2*PI*392*t))'", "cmaj.wav")
        self.assertEqual(dj.compute(path)["key"], "8B")

    def test_garbage_file_raises(self):
        bad = Path(self.dir) / "x.mp3"
        bad.write_bytes(b"to nie jest dzwiek")
        with self.assertRaises((ValueError, OSError)):
            dj.compute(bad)


if __name__ == "__main__":
    unittest.main()
