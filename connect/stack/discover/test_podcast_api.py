import json
import re
import tempfile
import threading
import unittest
import urllib.parse
from pathlib import Path

import podcast_api
import transcript_translate as tt
import transcripts as tr
from test_episode_chapters import chap, tag, text_frame

REL = "Podcasty/Tech/odc1.mp3"
REL_PLAIN = "Podcasty/Tech/odc2.mp3"
EN = "The new processor is faster than the old one and the battery lasts all day, which is the story of this episode."


class Api:
    """Atrapa profile_api: zapamiętuje trasy z flagą `auth` i odpowiada jak Navidrome tylko na token „Bearer …”."""

    def __init__(self, songs):
        self.routes, self.songs = [], songs

    def register(self, method, pattern, function, auth=True):
        self.routes.append((method, pattern, function, auth))

    def navidrome_get(self, url, path, auth):
        if not auth.startswith("Bearer "):
            return None
        if path.startswith("/api/song/"):
            return self.songs.get(urllib.parse.unquote(path.rsplit("/", 1)[1]))
        return None

    @staticmethod
    def library_key(song):
        return song["path"]


class Handler:
    def __init__(self, path, auth="Bearer t"):
        self.path, self.navidrome_url, self.headers, self.sent = path, "http://nd", {"X-ND-Authorization": auth}, None

    def send(self, code, body="", ctype="", headers=None):
        self.sent = (code, json.loads(body), headers or {})


class FakeTranslator:
    def __init__(self):
        self.calls = []

    def answer(self, rel, size, transcript, lang):
        self.calls.append((rel, lang, len(transcript["segments"])))
        return {"lang": lang, "status": "pending", "lines": [{"i": 0, "text": "częściowo"}]}


def timed(rows, language="pl"):
    return {"v": 1, "language": language, "timed": True, "segments": [{"s": s, "e": e, "t": t} for s, e, t in rows]}


class Routes(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.music, self.data = root / "music", root / "data"
        (self.music / "Podcasty" / "Tech").mkdir(parents=True)
        mp3 = tag(4, [text_frame("TIT2", "Odcinek", 4), chap("c1", 0, 60_000, "Wstęp", 4), chap("c2", 60_000, 120_000, "Reklama", 4),
                      chap("c3", 120_000, 0xFFFFFFFF, "Rozmowa", 4)]) + b"\xff\xfb\x90\x00" * 100
        (self.music / REL).write_bytes(mp3)
        (self.music / REL_PLAIN).write_bytes(b"\xff\xfb\x90\x00" * 100)
        self.songs = {"S1": {"id": "S1", "path": REL, "duration": 900.0}, "S2": {"id": "S2", "path": REL_PLAIN, "duration": 600},
                      "S3": {"id": "S3", "path": "Podcasty/Tech/brak.mp3"}}
        self.api = Api(self.songs)
        self.translator = FakeTranslator()
        podcast_api.register_routes(self.api, self.music, self.data, translator=self.translator)

    def tearDown(self):
        self.tmp.cleanup()

    def call(self, path, auth="Bearer t"):
        for method, pattern, function, needs_auth in self.api.routes:
            m = re.fullmatch(pattern, path.split("?", 1)[0])
            if m and method == "GET":
                handler = Handler(path, auth)
                function(handler, m, "user")
                return handler.sent
        raise AssertionError("brak trasy " + path)

    def save_transcript(self, rel, data):
        tr.save(tr.directory(self.data), rel, (self.music / rel).stat().st_size, data, "Tytuł", "Kanał")

    # rejestracja

    def test_three_routes_with_auth_and_no_clash_with_transcript_routes(self):
        self.assertEqual([(m, p, a) for m, p, _, a in self.api.routes], [
            ("GET", r"/piterfy-api/transcript/([^/]+)/translate", True),
            ("GET", r"/piterfy-api/podcast/([^/]+)/chapters", True),
            ("GET", r"/piterfy-api/podcast/([^/]+)/skips", True)])
        for pattern in (r"/piterfy-api/transcript/([^/]+)", r"/piterfy-api/transcript/search"):
            self.assertIsNone(re.fullmatch(pattern, "/piterfy-api/transcript/S1/translate"))

    def test_invalid_token_is_not_served(self):
        for path in ("/piterfy-api/podcast/S1/chapters", "/piterfy-api/podcast/S1/skips", "/piterfy-api/transcript/S1/translate?lang=pl"):
            self.assertEqual(self.call(path, auth="")[0], 404)

    def test_unknown_song_is_404_everywhere(self):
        for path in ("/piterfy-api/podcast/NIE/chapters", "/piterfy-api/podcast/NIE/skips", "/piterfy-api/transcript/NIE/translate"):
            self.assertEqual(self.call(path)[0], 404, path)

    # rozdziały

    def test_chapters_contract(self):
        code, body, headers = self.call("/piterfy-api/podcast/S1/chapters")
        self.assertEqual(code, 200)
        self.assertEqual(body, {"chapters": [{"start": 0.0, "title": "Wstęp", "end": 60.0, "source": "id3"},
                                              {"start": 60.0, "title": "Reklama", "end": 120.0, "source": "id3"},
                                              {"start": 120.0, "title": "Rozmowa", "end": 900.0, "source": "id3"}]})
        self.assertIn("Cache-Control", headers)

    def test_chapters_without_any_authored_source_come_from_the_transcript(self):
        import random
        rng, segments, t = random.Random(5), [], 0.0
        pools = ["bramkarz piłkarz mecz trener liga stadion bramka drużyna", "mąka cukier piekarnik ciasto przepis masło drożdże kuchnia",
                 "rząd premier ustawa sejm wybory partia koalicja opozycja", "procesor pamięć grafika laptop wydajność bateria ekran system"]
        for pool in pools:
            for _ in range(45):
                segments.append((t, t + 9.5, " ".join(rng.choice(pool.split()) for _ in range(8)).capitalize() + "."))
                t += 10
        self.save_transcript(REL_PLAIN, timed(segments))
        code, body, _ = self.call("/piterfy-api/podcast/S2/chapters")
        self.assertEqual(code, 200)
        chapters = body["chapters"]
        self.assertTrue(4 <= len(chapters) <= 12, chapters)
        self.assertTrue(all(c["source"] == "transcript" and c["title"] for c in chapters))
        self.assertEqual(chapters[0]["start"], 0.0)
        # automatyczne rozdziały nigdy nie są uznawane za reklamy (tytuł to słowa kluczowe rozmowy, nie decyzja autora)
        self.assertEqual(self.call("/piterfy-api/podcast/S2/skips")[1]["segments"], [])

    def test_chapters_empty_when_missing(self):
        self.assertEqual(self.call("/piterfy-api/podcast/S2/chapters")[:2], (200, {"chapters": []}))
        self.assertEqual(self.call("/piterfy-api/podcast/S3/chapters")[:2], (200, {"chapters": []}))   # plik zniknął, utwór jeszcze w bazie

    # reklamy

    def test_skips_from_chapters(self):
        code, body, _ = self.call("/piterfy-api/podcast/S1/skips")
        self.assertEqual(code, 200)
        self.assertEqual(body["status"], "ready")
        self.assertEqual(body["segments"], [{"start": 60.0, "end": 120.0, "kind": "sponsor", "confidence": 0.9, "source": "chapter"}])

    def test_skips_from_transcript(self):
        self.save_transcript(REL_PLAIN, timed([
            (0, 30, "Witamy w odcinku o telefonach i laptopach, dużo dziś ciekawych tematów dla was."),
            (30, 45, "Sponsorem tego odcinka jest firma Acme, świetny hosting dla programistów."),
            (45, 70, "Wpisz kod rabatowy PITER, link w opisie odcinka."),
            (70, 100, "Wracamy do tematu, procesory i baterie.")]))
        body = self.call("/piterfy-api/podcast/S2/skips")[1]
        self.assertEqual((body["status"], [(s["start"], s["end"], s["source"]) for s in body["segments"]]), ("ready", [(30.0, 70.0, "transcript")]))

    def test_skips_none_without_data_and_ready_without_ads(self):
        self.assertEqual(self.call("/piterfy-api/podcast/S2/skips")[:2], (200, {"status": "none", "segments": []}))
        self.save_transcript(REL_PLAIN, timed([(0, 30, "Zwykła rozmowa o niczym szczególnym, ale za to długa i ciekawa."),
                                               (30, 60, "Dalszy ciąg rozmowy o tym samym temacie, bez żadnych reklam.")]))
        self.assertEqual(self.call("/piterfy-api/podcast/S2/skips")[:2], (200, {"status": "ready", "segments": []}))

    def test_skips_missing_file_is_404(self):
        self.assertEqual(self.call("/piterfy-api/podcast/S3/skips")[0], 404)

    def test_skips_pending_while_the_same_episode_is_being_computed(self):
        # blokada odcinka jest w domknięciu trasy — wywołujemy ją z drugiego wątku w trakcie obliczeń
        import ad_skips
        gate, entered = threading.Event(), threading.Event()
        original = ad_skips.cached_analysis

        def slow(*args, **kwargs):
            entered.set()
            gate.wait(5)
            return original(*args, **kwargs)
        ad_skips.cached_analysis = slow
        try:
            first = []
            worker = threading.Thread(target=lambda: first.append(self.call("/piterfy-api/podcast/S1/skips")))
            worker.start()
            self.assertTrue(entered.wait(5))
            self.assertEqual(self.call("/piterfy-api/podcast/S1/skips")[:2], (200, {"status": "pending", "segments": []}))
            gate.set()
            worker.join(5)
        finally:
            ad_skips.cached_analysis = original
        self.assertEqual(first[0][1]["status"], "ready")

    # tłumaczenie

    def test_translate_passes_transcript_and_language_to_translator(self):
        self.save_transcript(REL, timed([(0, 10, EN), (10, 20, EN)]))
        code, body, headers = self.call("/piterfy-api/transcript/S1/translate?lang=de")
        self.assertEqual((code, body["lang"], body["status"], body["lines"]), (200, "de", "pending", [{"i": 0, "text": "częściowo"}]))
        self.assertEqual(self.translator.calls, [(REL, "de", 2)])
        self.assertEqual(headers["Cache-Control"], "no-cache")

    def test_translate_defaults_to_polish_and_rejects_bad_language(self):
        self.save_transcript(REL, timed([(0, 10, EN)]))
        self.call("/piterfy-api/transcript/S1/translate")
        self.assertEqual(self.translator.calls[0][1], "pl")
        code, body, _ = self.call("/piterfy-api/transcript/S1/translate?lang=../x")
        self.assertEqual(code, 400)
        self.assertIn("error", body)

    def test_translate_without_transcript_is_unavailable_not_an_error(self):
        self.assertEqual(self.call("/piterfy-api/transcript/S2/translate?lang=pl")[:2], (200, {"lang": "pl", "status": "unavailable", "lines": []}))
        self.assertEqual(self.translator.calls, [])

    def test_translate_end_to_end_with_real_translator_and_fake_engine(self):
        class Engine:
            name = "fake"

            def translate(self, texts, source, target):
                return [f"PL:{t[:12]}" for t in texts]
        self.save_transcript(REL, timed([(0, 10, EN), (10, 20, EN + " Second.")], "en"))
        jobs = []
        real = tt.Translator(self.data / "tr", backends=[Engine()], config={"enabled": True, "max_chars": 10**6, "daily_chars": 0, "pace": 0},
                             submit=jobs.append, sleep=lambda s: None)
        api = Api(self.songs)
        podcast_api.register_routes(api, self.music, self.data, translator=real)
        self.api = api
        self.assertEqual(self.call("/piterfy-api/transcript/S1/translate?lang=pl")[1]["status"], "pending")
        jobs.pop()()
        body = self.call("/piterfy-api/transcript/S1/translate?lang=pl")[1]
        self.assertEqual((body["status"], [x["i"] for x in body["lines"]]), ("ready", [0, 1]))
        self.assertEqual(set(body), {"lang", "status", "lines"})


if __name__ == "__main__":
    unittest.main()
