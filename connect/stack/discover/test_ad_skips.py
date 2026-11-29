import json
import tempfile
import unittest
from pathlib import Path

import ad_skips as ads


def transcript(rows, timed=True):
    """rows: [(start, end, text)] → ujednolicona transkrypcja."""
    return {"v": 1, "language": "pl", "timed": timed, "segments": [{"s": s, "e": e, "t": t} for s, e, t in rows]}


TALK = "Rozmawiamy dzisiaj o tym, jak działa nowy procesor i dlaczego jest taki szybki w testach."


class FromChapters(unittest.TestCase):
    def chapters(self, *items):
        out = []
        for index, (start, title) in enumerate(items):
            end = items[index + 1][0] if index + 1 < len(items) else None
            out.append({"start": start, "title": title, "end": end})
        return out

    def test_sponsor_titles_in_polish_and_english(self):
        titles = ["Reklama", "Sponsor odcinka", "Ad break", "Blok reklamowy", "Partner odcinka", "Patronite", "Wsparcie", "Sponsored message",
                  "Mid-roll ads"]
        for title in titles:
            got = ads.from_chapters(self.chapters((0, "Wstęp"), (100, title), (160, "Rozmowa")))
            self.assertEqual([(s["start"], s["end"], s["source"]) for s in got], [(100.0, 160.0, "chapter")], title)
            self.assertEqual(got[0]["confidence"], 0.9)

    def test_automatic_chapters_from_the_transcript_are_never_ads(self):
        chapters = [{"start": 0, "title": "Reklama, sponsor", "end": 60, "source": "transcript"},
                    {"start": 60, "title": "Reklama", "end": 120, "source": "notes"}]
        got = ads.from_chapters(chapters)
        self.assertEqual([(s["start"], s["end"]) for s in got], [(60.0, 120.0)])

    def test_normal_chapters_are_left_alone(self):
        got = ads.from_chapters(self.chapters((0, "Wstęp"), (60, "Wywiad z gościem"), (600, "Partnerzy biznesowi gościa"), (900, "Podsumowanie")))
        self.assertEqual(got, [])

    def test_kind_promo_for_support_titles(self):
        self.assertEqual(ads.from_chapters(self.chapters((0, "Patronite"), (30, "Rozmowa")))[0]["kind"], "promo")
        self.assertEqual(ads.from_chapters(self.chapters((0, "Sponsor"), (30, "Rozmowa")))[0]["kind"], "sponsor")

    def test_length_limits(self):
        self.assertEqual(ads.from_chapters(self.chapters((0, "Reklama"), (5, "Rozmowa"))), [])         # za krótkie
        self.assertEqual(ads.from_chapters(self.chapters((0, "Reklama"), (400, "Rozmowa"))), [])       # za długie: to nie reklama

    def test_last_chapter_uses_duration(self):
        chapters = [{"start": 0, "title": "Rozmowa", "end": 900}, {"start": 900, "title": "Reklama", "end": None}]
        self.assertEqual(ads.from_chapters(chapters), [])
        self.assertEqual(ads.from_chapters(chapters, duration=960)[0]["end"], 960.0)

    def test_intro_and_outro_are_low_confidence_and_typed(self):
        got = ads.from_chapters(self.chapters((0, "Intro"), (20, "Rozmowa"), (1000, "Outro")), duration=1030)
        self.assertEqual([(s["kind"], s["confidence"]) for s in got], [("intro", 0.7), ("outro", 0.7)])


class FromTranscript(unittest.TestCase):
    def test_sponsor_block_is_found(self):
        rows = [(0, 20, TALK), (20, 40, TALK),
                (40, 50, "Sponsorem tego odcinka jest firma Acme, która robi świetne hostingi."),
                (50, 70, "Wejdź na stronę acme kropka pl i wpisz kod rabatowy PITER, a dostaniesz 20 procent rabatu."),
                (70, 80, "Link w opisie odcinka."),
                (80, 100, TALK)]
        got = ads.from_transcript(transcript(rows))
        self.assertEqual(len(got), 1)
        self.assertEqual((got[0]["start"], got[0]["end"], got[0]["kind"], got[0]["source"]), (40.0, 80.0, "sponsor", "transcript"))
        self.assertGreaterEqual(got[0]["confidence"], ads.MIN_CONFIDENCE)

    def test_english_promo_code(self):
        rows = [(0, 30, "Welcome back to the show."),
                (30, 45, "This episode is brought to you by Acme. Use promo code SHOW for fifteen percent off your first order."),
                (45, 60, "Go to acme dot com slash show."),
                (60, 90, "Okay so today we are talking about kernels.")]
        got = ads.from_transcript(transcript(rows))
        self.assertEqual([(s["start"], s["end"], s["kind"]) for s in got], [(30.0, 60.0, "sponsor")])

    def test_patron_thanks_is_promo(self):
        rows = [(1000, 1020, TALK), (1020, 1035, "Dzięki wsparciu naszych patronów na Patronite możemy robić ten podcast dalej."),
                (1035, 1050, "Postaw nam kawę, link w opisie odcinka.")]
        got = ads.from_transcript(transcript(rows))
        self.assertEqual([(s["kind"], s["start"], s["end"]) for s in got], [("promo", 1020.0, 1050.0)])

    def test_single_weak_or_lone_strong_mention_is_not_enough(self):
        self.assertEqual(ads.from_transcript(transcript([(0, 30, TALK), (30, 60, "Zerknijcie na link w opisie odcinka."), (60, 90, TALK)])), [])
        lone = [(0, 30, TALK), (30, 60, "Sponsorem tego odcinka jest, jak co tydzień, nasza własna ciekawość, nic więcej nie reklamujemy."),
                (60, 90, TALK)]
        self.assertEqual(ads.from_transcript(transcript(lone)), [])

    def test_talk_about_advertising_does_not_trigger(self):
        rows = [(0, 20, "Reklama w internecie to dziś wielki biznes, a reklama telewizyjna traci."), (20, 40, "Reklama kontekstowa bywa skuteczna."),
                (40, 60, "Mówimy o rabatach na bilety kolejowe, rabat dla studentów to jedno.")]
        self.assertEqual(ads.from_transcript(transcript(rows)), [])

    def test_far_apart_hits_are_not_merged(self):
        rows = [(0, 15, "Sponsorem tego odcinka jest Acme."), (15, 30, "Wpisz kod rabatowy PITER."), (300, 315, TALK),
                (600, 615, "Sponsorem dzisiejszego odcinka jest Beta."), (615, 630, "Użyj kodu BETA, kod rabatowy działa do końca miesiąca.")]
        got = ads.from_transcript(transcript(rows))
        self.assertEqual([(s["start"], s["end"]) for s in got], [(0.0, 30.0), (600.0, 630.0)])

    def test_too_short_and_too_long_blocks_are_dropped(self):
        short = [(0, 3, "Sponsorem tego odcinka jest Acme."), (3, 6, "Kod rabatowy PITER.")]
        self.assertEqual(ads.from_transcript(transcript(short)), [])
        long_ = [(0, 100, "Sponsorem tego odcinka jest Acme."), (100, 200, "Kod rabatowy PITER i promo code PITER.")]
        self.assertEqual(ads.from_transcript(transcript(long_)), [])

    def test_untimed_or_missing_transcript(self):
        self.assertEqual(ads.from_transcript(transcript([(0, 20, "Sponsorem tego odcinka jest Acme. Kod rabatowy.")], timed=False)), [])
        self.assertEqual(ads.from_transcript(None), [])
        self.assertEqual(ads.from_transcript({"timed": True, "segments": [{"t": "bez czasu"}, "śmieć"]}), [])

    def test_clamped_to_duration(self):
        rows = [(0, 20, "Sponsorem tego odcinka jest Acme."), (20, 50, "Kod rabatowy PITER, link w opisie.")]
        got = ads.from_transcript(transcript(rows), duration=40)
        self.assertEqual(got[0]["end"], 40.0)

    def test_segment_without_end_gets_a_default(self):
        rows = [{"s": 0, "t": "Sponsorem tego odcinka jest Acme."}, {"s": 4, "t": "Kod rabatowy PITER, link w opisie, kropka pl."},
                {"s": 8, "t": TALK}]
        got = ads.from_transcript({"timed": True, "segments": rows})
        self.assertEqual(len(got), 1)


class Merge(unittest.TestCase):
    def test_chapter_beats_overlapping_transcript_segment(self):
        chapter = [{"start": 100, "end": 160, "kind": "sponsor", "confidence": 0.9, "source": "chapter"}]
        trans = [{"start": 105, "end": 150, "kind": "sponsor", "confidence": 0.8, "source": "transcript"},
                 {"start": 400, "end": 430, "kind": "promo", "confidence": 0.8, "source": "transcript"}]
        got = ads.merge(chapter, trans)
        self.assertEqual([(s["start"], s["source"]) for s in got], [(100, "chapter"), (400, "transcript")])

    def test_results_are_sorted_and_filtered_by_confidence(self):
        low = {"start": 5, "end": 20, "kind": "intro", "confidence": 0.5, "source": "chapter"}
        high = {"start": 50, "end": 70, "kind": "sponsor", "confidence": 0.9, "source": "chapter"}
        self.assertEqual(ads.merge([high, low], []), [high])


class Analyse(unittest.TestCase):
    def test_none_without_any_data(self):
        self.assertEqual(ads.analyse([], None), {"status": "none", "segments": []})
        self.assertEqual(ads.analyse([], transcript([(0, 20, TALK)], timed=False)), {"status": "none", "segments": []})

    def test_ready_with_data_but_no_ads(self):
        self.assertEqual(ads.analyse([], transcript([(0, 20, TALK), (20, 40, TALK)])), {"status": "ready", "segments": []})

    def test_ready_with_chapters_only(self):
        chapters = [{"start": 0, "title": "Wstęp", "end": 60}, {"start": 60, "title": "Reklama", "end": 120}]
        result = ads.analyse(chapters, None)
        self.assertEqual((result["status"], len(result["segments"])), ("ready", 1))

    def test_response_shape(self):
        chapters = [{"start": 0, "title": "Reklama", "end": 60}]
        seg = ads.analyse(chapters, None)["segments"][0]
        self.assertEqual(set(seg), {"start", "end", "kind", "confidence", "source"})
        self.assertIn(seg["kind"], ("sponsor", "promo", "intro", "outro"))
        self.assertTrue(0 <= seg["confidence"] <= 1)


class Cache(unittest.TestCase):
    def test_result_is_cached_and_recomputed_when_input_changes(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / "skips"
            chapters = [{"start": 0, "title": "Reklama", "end": 60}]
            first = ads.cached_analysis(folder, "Podcasty/A/x.mp3", 100, chapters, None, 600)
            self.assertEqual(len(first["segments"]), 1)
            self.assertEqual(len(list(folder.glob("*.json"))), 1)
            self.assertEqual(ads.cached_analysis(folder, "Podcasty/A/x.mp3", 100, chapters, None, 600), first)
            changed = ads.cached_analysis(folder, "Podcasty/A/x.mp3", 100, [{"start": 0, "title": "Wstęp", "end": 60}], None, 600)
            self.assertEqual(changed["segments"], [])

    def test_unwritable_folder_does_not_break(self):
        with tempfile.TemporaryDirectory() as tmp:
            blocker = Path(tmp) / "plik"
            blocker.write_text("x")
            result = ads.cached_analysis(blocker / "skips", "Podcasty/A/x.mp3", 1, [{"start": 0, "title": "Reklama", "end": 60}], None, None)
            self.assertEqual(len(result["segments"]), 1)


FIXTURE = Path(__file__).parent / "testdata" / "raport_ads.json"


class RealRaport(unittest.TestCase):
    """Prawdziwe fragmenty transkryptów „Raportu o stanie świata” (RSS podcast:transcript): prośba o wsparcie na Patronite w pierwszych
    dwóch minutach oraz kilkuminutowy blok „Najhojniejsi patroni raportu to: …” z listą firm, w środku albo na końcu odcinka."""

    @classmethod
    def setUpClass(cls):
        cls.episodes = json.loads(FIXTURE.read_text(encoding="utf-8"))["episodes"]

    def found(self, episode):
        return ads.from_transcript({"timed": True, "segments": episode["segments"]}, episode["duration"])

    def test_every_episode_gives_the_expected_blocks(self):
        for episode in self.episodes:
            got = self.found(episode)
            self.assertEqual(len(got), len(episode["expected"]), (episode["title"], got))
            for seg, (start, end) in zip(got, episode["expected"]):
                self.assertAlmostEqual(seg["start"], start, delta=6, msg=episode["title"])
                self.assertAlmostEqual(seg["end"], end, delta=6, msg=episode["title"])
                self.assertEqual((seg["source"], seg["kind"]), ("transcript", "promo"))
                self.assertGreaterEqual(seg["confidence"], ads.MIN_CONFIDENCE)

    def test_the_sponsor_list_is_one_long_block_not_cut_at_180_seconds(self):
        episode = next(e for e in self.episodes if e["title"].endswith("28 listopada 2026"))
        block = self.found(episode)[-1]
        self.assertGreater(block["end"] - block["start"], 380)

    def test_content_around_the_blocks_is_not_cut(self):
        episode = next(e for e in self.episodes if e["title"].endswith("28 listopada 2026"))
        got = self.found(episode)
        inside = lambda t: any(s["start"] <= t <= s["end"] for s in got)  # noqa: E731
        self.assertFalse(inside(2881.5))      # „Profesor … była gościem raportu” (koniec rozmowy przed blokiem)
        self.assertFalse(inside(3420))        # początek następnego tematu (COP31) tuż po bloku
        self.assertFalse(inside(160))         # wiadomości o cłach zaraz po prośbie o wsparcie
        self.assertFalse(inside(998))         # „partnerów” w rozmowie o cłach
        self.assertFalse(inside(5420))        # „sponsora rozwiązania konfliktu” w rozmowie

    def test_block_ending_at_the_very_end_of_the_episode_includes_the_closing_thanks(self):
        episode = next(e for e in self.episodes if e["title"].startswith("Raport o książkach"))
        self.assertAlmostEqual(self.found(episode)[-1]["end"], episode["duration"], delta=1)

    def test_episode_without_ads_has_no_false_positives(self):
        episode = next(e for e in self.episodes if "sztucznej inteligencji" in e["title"])
        self.assertEqual(self.found(episode), [])


class Helpers(unittest.TestCase):
    def test_domain_detection(self):
        for text in ("Beckpolitzer.com Marcin Bujko", "sprawdź na odo24.pl.", "www.wayman Software", "raportostanieświata.pl"):
            self.assertTrue(ads._row_points(text)[2], text)
        for text in ("To zdanie kończy się kropką.Dalej", "Pan Kowalski mówi o cłach.", "wersja 2.0 jest lepsza"):
            self.assertFalse(ads._row_points(text)[2], text)

    def test_trim_to_sentences_with_the_phrase(self):
        raw = "Wiadomości o cłach i o Chinach. Zapraszam na patronite.pl. Wracamy do wiadomości o cłach."
        row = (100.0, 130.0, raw)
        self.assertGreater(ads._trim_first(row), 100.0)
        self.assertLess(ads._trim_last(row), 130.0)
        self.assertTrue(100.0 < ads._trim_first(row) < ads._trim_last(row) < 130.0)
        self.assertEqual(ads._trim_first((0, 4, "Zapraszam na patronite.pl.")), 0)        # krótki segment: bez docinania

    def test_closing_thanks_is_found_within_a_few_segments_only(self):
        rows = [(0, 10, "a"), (10, 20, "Firma X, www.x.pl."), (20, 30, "opis"), (30, 40, "Dziękuję bardzo. To dzięki Państwu mamy raport.")]
        self.assertEqual(ads._closing_end(rows, 1), 3)
        far = [(0, 10, "a"), (10, 20, "Firma X"), (20, 30, "x"), (30, 40, "x"), (40, 50, "x"), (50, 60, "x"), (60, 70, "Dziękuję bardzo.")]
        self.assertIsNone(ads._closing_end(far, 1))
        gap = [(0, 10, "a"), (10, 20, "Firma X"), (60, 70, "Dziękuję bardzo.")]
        self.assertIsNone(ads._closing_end(gap, 1))

    def test_short_patron_request_is_detected_but_a_mention_of_patrons_in_chat_is_not(self):
        rows = [(0, 30, TALK), (30, 40, "Nasze programy powstają dzięki dobrowolnym wpłatom słuchaczy."),
                (40, 50, "Jeśli chcesz dołączyć do grona patronów, zapraszamy na patronite.pl."), (50, 80, TALK)]
        got = ads.from_transcript(transcript(rows))
        self.assertEqual([(s["start"], s["end"]) for s in got], [(30.0, 50.0)])
        chat = [(0, 30, TALK), (30, 50, "Jego patron, święty Jerzy, jest czczony w całej Anglii i w wielu miastach Europy."), (50, 80, TALK)]
        self.assertEqual(ads.from_transcript(transcript(chat)), [])


if __name__ == "__main__":
    unittest.main()
