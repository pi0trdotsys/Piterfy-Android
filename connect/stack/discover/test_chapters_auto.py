import random
import unittest

import chapters_auto as ca

TOPICS = {
    "football": "bramkarz piłkarz mecz trener liga stadion bramka drużyna napastnik obrońca sędzia kibice puchar mistrzostwa transfer",
    "cooking": "mąka cukier piekarnik ciasto przepis masło drożdże kuchnia składniki szklanka patelnia sos zupa piec smażyć mieszać",
    "politics": "rząd premier ustawa sejm wybory partia koalicja opozycja minister senat prezydent poseł budżet reforma kampania",
    "tech": "procesor pamięć karta grafika laptop układ wydajność bateria ekran system aktualizacja oprogramowanie serwer sieć kabel",
}
COMMON = "dzisiaj mówimy właśnie sposób wiele ludzi czasem zawsze często dlatego jeszcze naprawdę"


def sentence(rng, topic):
    words = TOPICS[topic].split()
    chosen = [rng.choice(words) for _ in range(7)] + [rng.choice(COMMON.split()) for _ in range(3)]
    rng.shuffle(chosen)
    return " ".join(chosen).capitalize() + "."


def build(order, per_topic=45, seg=10.0, pause_at=(), seed=7):
    """Transkrypcja z czasami: kolejne tematy po `per_topic` segmentów po `seg` sekund."""
    rng, segments, t = random.Random(seed), [], 0.0
    for topic in order:
        for _ in range(per_topic):
            segments.append({"s": t, "e": t + seg - 0.5, "t": sentence(rng, topic)})
            t += seg
        if topic in pause_at:
            t += 4.0
    return {"v": 1, "language": "pl", "timed": True, "segments": segments}


class Segment(unittest.TestCase):
    def test_topics_become_chapters_near_the_real_switches(self):
        tr = build(["football", "cooking", "politics", "tech"], per_topic=45)       # 4 × 450 s = 1800 s
        chapters = ca.segment(tr, 1800)
        self.assertGreaterEqual(len(chapters), 4)
        self.assertEqual(chapters[0]["start"], 0.0)
        starts = [c["start"] for c in chapters]
        for switch in (450, 900, 1350):
            self.assertTrue(any(abs(s - switch) <= 40 for s in starts), (switch, starts))

    def test_titles_use_the_keywords_of_each_topic(self):
        tr = build(["football", "cooking", "politics", "tech"])
        chapters = ca.segment(tr, 1800)
        by_start = {round(c["start"] / 450): c["title"].lower() for c in chapters}
        for index, topic in enumerate(["football", "cooking", "politics", "tech"]):
            title = by_start.get(index)
            self.assertIsNotNone(title, (index, chapters))
            self.assertTrue(any(w[:4] in title for w in TOPICS[topic].split()), (topic, title))

    def test_count_is_between_four_and_twelve_for_normal_episodes(self):
        for order in (["football", "cooking"] * 3, ["football", "cooking", "politics", "tech"] * 3):
            tr = build(order, per_topic=30)
            total = tr["segments"][-1]["e"]
            count = len(ca.segment(tr, total))
            self.assertTrue(4 <= count <= 12, (len(order), count))

    def test_start_of_first_chapter_is_zero_and_starts_increase(self):
        chapters = ca.segment(build(["football", "cooking", "politics", "tech"]), 1800)
        starts = [c["start"] for c in chapters]
        self.assertEqual(starts[0], 0.0)
        self.assertEqual(starts, sorted(set(starts)))
        self.assertTrue(all(c["title"] for c in chapters))

    def test_nothing_for_untimed_short_or_tiny_transcripts(self):
        self.assertEqual(ca.segment(None), [])
        tr = build(["football", "cooking"])
        self.assertEqual(ca.segment({**tr, "timed": False}, 900), [])
        self.assertEqual(ca.segment(build(["football"], per_topic=20), 200), [])         # 200 s: za krótko
        self.assertEqual(ca.segment({"timed": True, "segments": [{"s": 0, "e": 5, "t": "krótki tekst"}]}, 1000), [])
        self.assertEqual(ca.segment({"timed": True, "segments": ["śmieć", {"t": "bez czasu"}]}, 1000), [])

    def test_pause_in_speech_helps_to_choose_the_boundary(self):
        base = build(["football", "cooking"], per_topic=45, pause_at=("football",))
        chapters = ca.segment(base, 900)
        self.assertTrue(any(abs(c["start"] - 454) <= 30 for c in chapters))

    def test_ads_do_not_take_part_in_chapters_or_titles(self):
        tr = build(["football", "cooking", "politics", "tech"])
        ad = ["Najhojniejsi patroni raportu to: firma Alfa Sklep, www.alfa.pl.", "Beta Hotel Spa oferujący pobyty, hotelbeta.com.",
              "Gamma Software tworzy oprogramowanie, www.gamma.pl.", "Delta Kancelaria prawna, delta-prawo.pl.",
              "Epsilon Studio projektuje strony, epsilon.com.pl.", "Zeta Drukarnia, zeta.eu.", "Eta Akademia, eta.pl.",
              "Dziękuję bardzo. To dzięki Państwu mamy raport."]
        inserted = [{"s": 900 + 5.0 * i, "e": 900 + 5.0 * i + 4.5, "t": text} for i, text in enumerate(ad)]
        segments = [x for x in tr["segments"] if x["s"] < 900] + inserted + [
            {**x, "s": x["s"] + 40, "e": x["e"] + 40} for x in tr["segments"] if x["s"] >= 900]
        chapters = ca.segment({**tr, "segments": segments}, 1840)
        self.assertTrue(chapters)
        text = " ".join(c["title"].lower() for c in chapters)
        for word in ("alfa", "patroni", "hotel", "gamma", "kancelaria"):
            self.assertNotIn(word, text)

    def test_thin_chapters_are_merged_into_the_previous_one(self):
        rows = [(0, 100, "a"), (100, 120, "b"), (120, 400, "c")]
        merged = ca.merge_thin([rows[:1], rows[1:2], rows[2:]])
        self.assertEqual([len(p) for p in merged], [2, 1])
        first_thin = ca.merge_thin([[(0, 10, "x")], [(10, 200, "y")]])
        self.assertEqual(len(first_thin), 1)

    def test_target_count(self):
        self.assertEqual(ca.target_count(200), 0)
        self.assertEqual(ca.target_count(400), 2)
        self.assertEqual(ca.target_count(900), 4)
        self.assertEqual(ca.target_count(3600), 9)
        self.assertEqual(ca.target_count(20000), 12)

    def test_foreign_language_titles_use_the_episode_words(self):
        rng = random.Random(1)
        pools = {"a": "pelota jugador partido entrenador campeonato portero estadio", "b": "harina azúcar horno receta mantequilla levadura cocina"}
        segments, t = [], 0.0
        for topic in ("a", "b", "a", "b"):
            for _ in range(40):
                words = [rng.choice(pools[topic].split()) for _ in range(8)]
                segments.append({"s": t, "e": t + 9.5, "t": " ".join(words).capitalize() + "."})
                t += 10
        chapters = ca.segment({"timed": True, "language": "es", "segments": segments}, t)
        self.assertTrue(chapters)
        joined = " ".join(c["title"].lower() for c in chapters)
        self.assertTrue("pelota" in joined or "harina" in joined or "partido" in joined or "receta" in joined)


if __name__ == "__main__":
    unittest.main()
