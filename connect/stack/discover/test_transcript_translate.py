import tempfile
import threading
import unittest
from pathlib import Path

import transcript_translate as tt
import translate

EN = ("The new processor is faster than the old one and the battery lasts all day, and that is the whole story of this "
      "episode about phones and laptops.")


def transcript(texts, language="en", empties=()):
    segments = []
    for index, text in enumerate(texts):
        segments.append({"s": index * 10.0, "e": index * 10.0 + 9, "t": "" if index in empties else text})
    return {"v": 1, "language": language, "timed": True, "segments": segments}


class Fake:
    """Atrapa silnika: „[pl] tekst”; może zawieść po `fail_after` wywołaniach."""
    name = "fake"

    def __init__(self, fail_after=None):
        self.calls, self.fail_after = [], fail_after

    def translate(self, texts, source, target):
        if self.fail_after is not None and len(self.calls) >= self.fail_after:
            raise translate.BackendError("limit")
        self.calls.append((list(texts), source, target))
        return [f"[{target}] {t}" for t in texts]


class Pure(unittest.TestCase):
    def test_clean_lang(self):
        self.assertEqual(tt.clean_lang(None), "pl")
        self.assertEqual(tt.clean_lang(" EN "), "en")
        self.assertEqual(tt.clean_lang("pt-br"), "pt-br")
        for bad in ("polski", "p", "pl;rm", "../x", "1a"):
            with self.assertRaises(ValueError):
                tt.clean_lang(bad)

    def test_segment_rows_keep_original_indexes_and_skip_empty(self):
        rows = tt.segment_rows(transcript(["a", "b", "c", "d"], empties=(1,)))
        self.assertEqual(rows, [(0, "a"), (2, "c"), (3, "d")])
        self.assertEqual(tt.segment_rows(None), [])
        self.assertEqual(tt.segment_rows({"segments": ["śmieć", {"t": None}, {"t": "  spacje   w  środku "}]}), [(2, "spacje w środku")])

    def test_source_language_prefers_declared(self):
        rows = tt.segment_rows(transcript([EN]))
        self.assertEqual(tt.source_language({"language": "en-US"}, rows), "en")
        self.assertEqual(tt.source_language({"language": "pl_PL"}, rows), "pl")
        self.assertEqual(tt.source_language({"language": ""}, rows), "en")   # wykryty po tekście
        self.assertEqual(tt.source_language({}, [(0, "12345")]), "")

    def test_plan(self):
        rows = [(0, "a" * 300), (1, "b" * 300)]
        verdict, groups = tt.plan(rows, "en", "pl", 1000)
        self.assertEqual((verdict, groups), ("ok", [[0], [1]]))
        self.assertEqual(tt.plan(rows, "pl", "pl", 1000)[0], "unavailable")
        self.assertEqual(tt.plan(rows, "en", "pl", 100)[1], "too-long")
        self.assertEqual(tt.plan([], "en", "pl", 100)[0], "unavailable")
        self.assertEqual(tt.plan(rows, "", "pl", 1000)[0], "ok")           # nieznany język: silnik wykryje sam

    def test_lines_of_sorted_numerically(self):
        self.assertEqual(tt.lines_of({"10": "x", "2": "y", "3": ""}), [{"i": 2, "text": "y"}, {"i": 10, "text": "x"}])

    def test_settings(self):
        self.assertEqual(tt.settings({}), {"enabled": True, "max_chars": 120000, "daily_chars": 200000, "pace": 0.5})
        got = tt.settings({"TRANSLATE_PODCASTS": "0", "TRANSLATE_PODCAST_MAX_CHARS": "50", "TRANSLATE_PODCAST_DAILY_CHARS": "x",
                           "TRANSLATE_PODCAST_PACE": "0"})
        self.assertEqual((got["enabled"], got["max_chars"], got["daily_chars"], got["pace"]), (False, 50, 200000, 0.0))


class Flow(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.folder = Path(self.tmp.name)
        self.now = [1_800_000_000.0]
        self.texts = [f"{EN} Part {n}." for n in range(5)]

    def tearDown(self):
        self.tmp.cleanup()

    def translator(self, backend=None, **config):
        base = {"enabled": True, "max_chars": 100000, "daily_chars": 0, "pace": 0.0}
        base.update(config)
        self.jobs = []
        return tt.Translator(self.folder, backends=[backend or Fake()] if backend is not False else [], config=base,
                             submit=lambda job: self.jobs.append(job), clock=lambda: self.now[0], sleep=lambda s: None)

    def run_jobs(self):
        while self.jobs:
            self.jobs.pop(0)()

    def test_pending_then_ready_with_original_indexes(self):
        t = self.translator()
        first = t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts, empties=(1,)), "pl")
        self.assertEqual((first["lang"], first["status"], first["lines"]), ("pl", "pending", []))
        self.assertEqual(len(self.jobs), 1)
        self.run_jobs()
        ready = t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts, empties=(1,)), "pl")
        self.assertEqual(ready["status"], "ready")
        self.assertEqual([line["i"] for line in ready["lines"]], [0, 2, 3, 4])           # pusty segment 1 pominięty, indeksy zachowane
        self.assertEqual(ready["lines"][0]["text"], f"[pl] {self.texts[0]}")
        self.assertEqual(set(ready["lines"][0]), {"i", "text"})
        self.assertEqual(self.jobs, [])                                                    # gotowe: nic więcej nie wchodzi do kolejki

    def test_ready_comes_from_cache_without_calling_the_engine(self):
        backend = Fake()
        t = self.translator(backend)
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.run_jobs()
        calls = len(backend.calls)
        again = self.translator(backend)                     # nowy proces: cache z dysku
        self.assertEqual(again.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))["status"], "ready")
        self.assertEqual((len(backend.calls), again.jobs if hasattr(again, "jobs") else []), (calls, []))

    def test_duplicate_requests_do_not_start_two_jobs(self):
        t = self.translator()
        for _ in range(3):
            self.assertEqual(t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))["status"], "pending")
        self.assertEqual(len(self.jobs), 1)

    def test_languages_are_cached_separately(self):
        t = self.translator()
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts), "pl")
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts), "de")
        self.assertEqual(len(self.jobs), 2)
        self.run_jobs()
        self.assertEqual(t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts), "de")["lines"][0]["text"][:4], "[de]")

    def test_partial_progress_is_returned_and_resumed_after_failure(self):
        backend = Fake(fail_after=2)
        t = self.translator(backend)
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.run_jobs()
        partial = t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.assertEqual(partial["status"], "pending")
        self.assertEqual([line["i"] for line in partial["lines"]], [0, 1, 2, 3])   # dwie paczki po dwa segmenty
        self.assertEqual(self.jobs, [])                       # po porażce czekamy RETRY_SECONDS, nie męczymy silnika
        self.now[0] += tt.RETRY_SECONDS + 1
        backend.fail_after = None
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.run_jobs()
        final = t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.assertEqual((final["status"], [line["i"] for line in final["lines"]]), ("ready", [0, 1, 2, 3, 4]))
        self.assertEqual(len(backend.calls), 3)                   # po wznowieniu tylko brakująca paczka
        translated = [call[0][0] for call in backend.calls]
        self.assertEqual(len(translated), len(set(translated)))   # żaden segment nie tłumaczony dwa razy

    def test_gives_up_after_repeated_failures_without_progress(self):
        t = self.translator(Fake(fail_after=0))
        for _ in range(tt.GIVE_UP_FAILURES):
            t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
            self.run_jobs()
            self.now[0] += tt.RETRY_SECONDS + 1
        self.assertEqual(t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))["status"], "unavailable")
        self.assertEqual(self.jobs, [])
        self.now[0] += tt.GIVE_UP_SECONDS + 1
        self.assertEqual(t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))["status"], "pending")

    def test_unavailable_cases(self):
        t = self.translator()
        self.assertEqual(t.answer("p", 1, transcript(self.texts, language="pl"), "pl"), {"lang": "pl", "status": "unavailable", "lines": []})
        self.assertEqual(t.answer("p", 1, {"segments": []}, "pl")["status"], "unavailable")
        self.assertEqual(self.translator(False).answer("p", 1, transcript(self.texts))["status"], "unavailable")      # brak silnika
        self.assertEqual(self.translator(max_chars=50).answer("p", 1, transcript(self.texts))["status"], "unavailable")  # za długi
        self.assertEqual(self.translator(enabled=False).answer("p", 1, transcript(self.texts))["status"], "unavailable")
        self.assertEqual(self.jobs, [])

    def test_bad_language_raises_value_error(self):
        with self.assertRaises(ValueError):
            self.translator().answer("p", 1, transcript(self.texts), "../../etc")

    def test_daily_budget_pauses_until_tomorrow(self):
        t = self.translator(daily_chars=len(self.texts[0]) + len(self.texts[1]) + 5)   # starcza na pierwszą paczkę
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.run_jobs()
        partial = t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.assertEqual((partial["status"], len(partial["lines"])), ("pending", 2))
        self.assertEqual(self.jobs, [])
        self.now[0] += 86400 + 120                             # następna doba: budżet odnowiony
        t.answer("Podcasty/A/x.mp3", 10, transcript(self.texts))
        self.assertEqual(len(self.jobs), 1)

    def test_engine_gets_detected_source_and_target(self):
        backend = Fake()
        t = self.translator(backend)
        t.answer("p", 1, transcript(self.texts, language="en-GB"), "pl")
        self.run_jobs()
        self.assertEqual({(c[1], c[2]) for c in backend.calls}, {("en", "pl")})

    def test_batches_stay_within_engine_limit(self):
        backend = Fake()
        t = self.translator(backend)
        t.answer("p", 1, transcript([EN] * 20))
        self.run_jobs()
        self.assertTrue(all(sum(len(x) for x in call[0]) <= translate.BATCH_CHARS + len(call[0]) for call in backend.calls))
        self.assertGreater(len(backend.calls), 5)

    def test_corrupt_cache_is_ignored(self):
        t = self.translator()
        path = tt.cache_path(self.folder, "p", 1, "pl")
        path.write_text("nie json")
        self.assertEqual(t.answer("p", 1, transcript(self.texts))["status"], "pending")


class Threaded(unittest.TestCase):
    def test_background_thread_finishes_the_job(self):
        with tempfile.TemporaryDirectory() as tmp:
            t = tt.Translator(Path(tmp), backends=[Fake()], config={"enabled": True, "max_chars": 10**6, "daily_chars": 0, "pace": 0.0})
            texts = [f"{EN} {n}" for n in range(6)]
            self.assertEqual(t.answer("p", 1, transcript(texts))["status"], "pending")
            deadline = threading.Event()
            for _ in range(200):
                if t.answer("p", 1, transcript(texts))["status"] == "ready":
                    break
                deadline.wait(0.02)
            self.assertEqual(t.answer("p", 1, transcript(texts))["status"], "ready")


if __name__ == "__main__":
    unittest.main()
