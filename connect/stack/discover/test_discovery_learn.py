import unittest
from datetime import date, timedelta

import discovery_learn as dl

TODAY = date(2026, 11, 28)


def entry(artist="Artysta", via="Wzór A", verdict=None, plays=0, age=40, status="done", pool=None, chart=None):
    e = {"artist": artist, "title": "t", "status": status, "date": (TODAY - timedelta(days=age)).isoformat(), "via": via}
    if verdict:
        e["verdict"] = verdict
    if plays:
        e["plays"] = plays
    if pool:
        e["pool"] = pool
    if chart:
        e["chart"] = chart
    return e


def history(rows):
    return {f"k{i}": e for i, e in enumerate(rows)}


def many(n, **kw):
    return [entry(**kw) for _ in range(n)]


class Points(unittest.TestCase):
    def test_verdicts(self):
        self.assertEqual(dl.entry_points({"verdict": "liked"}), 1.0)
        self.assertEqual(dl.entry_points({"verdict": "trash-rated"}), -2.0)
        self.assertEqual(dl.entry_points({"verdict": "trash-unplayed"}), -0.5)
        self.assertEqual(dl.entry_points({"verdict": "disliked"}), -1.0)
        self.assertEqual(dl.entry_points({"verdict": "dziwny"}), 0.0)

    def test_weak_positive_for_played_without_verdict(self):
        self.assertEqual(dl.entry_points({"plays": 1}), dl.WEAK_PLAY_POINTS)
        self.assertEqual(dl.entry_points({"plays": 2}), dl.WEAK_PLAY_POINTS)
        self.assertEqual(dl.entry_points({"plays": 0}), 0.0)
        self.assertEqual(dl.entry_points({}), 0.0)

    def test_verdict_wins_over_plays(self):
        self.assertEqual(dl.entry_points({"verdict": "liked", "plays": 9}), 1.0)
        self.assertEqual(dl.entry_points({"verdict": "trash-rated", "plays": 1}), -2.0)

    def test_garbage_plays_is_ignored(self):
        self.assertEqual(dl.entry_points({"plays": "x"}), 0.0)
        self.assertEqual(dl.entry_points({"plays": None}), 0.0)


class Mature(unittest.TestCase):
    def test_only_decided_non_chart_entries_old_enough(self):
        rows = [entry(age=40), entry(age=29), entry(age=40, status="pending"), entry(age=40, status="fake"),
                entry(age=40, chart="Top"), entry(age=40, status="trashed")]
        got = dl.mature_entries(history(rows), TODAY)
        self.assertEqual(len(got), 2)

    def test_broken_entries_do_not_crash(self):
        bad = {"a": "x", "b": {"status": "done", "date": "zły"}, "c": {"status": "done"}, "d": None}
        self.assertEqual(dl.mature_entries(bad, TODAY), [])
        self.assertEqual(dl.mature_entries(None, TODAY), [])


class Tags(unittest.TestCase):
    def test_top_tags_drops_noise_and_ranks(self):
        got = dl.top_tags({"tags": {"rap": 100, "seen live": 90, "polish": 50, "trap": 40, "x": 30, "y": 20, "z": 10}})
        self.assertEqual(got, ["rap", "polish", "trap", "x", "y"])

    def test_top_tags_survives_garbage(self):
        for bad in (None, {}, {"tags": None}, {"tags": []}, {"tags": {"a": "b"}}, "x"):
            self.assertEqual(dl.top_tags(bad), [])


class Factors(unittest.TestCase):
    def good_bad_history(self):
        return history(many(10, via="Dobry wzór", verdict="liked") + many(10, via="Zły wzór", verdict="trash-unplayed") +
                       many(6, via="Średni", verdict=None) + many(6, via="Średni", verdict="liked") +
                       many(40, via="Tło", verdict=None))

    def test_good_source_up_bad_source_down(self):
        learner = dl.build(self.good_bad_history(), today=TODAY)
        self.assertTrue(learner.ready)
        self.assertGreater(learner.via_factor("Dobry wzór"), 1.2)
        self.assertLess(learner.via_factor("Zły wzór"), 0.9)

    def test_factor_ignores_case_and_diacritics(self):
        learner = dl.build(self.good_bad_history(), today=TODAY)
        self.assertEqual(learner.via_factor("DOBRY wzor"), learner.via_factor("Dobry wzór"))

    def test_clamped(self):
        rows = many(300, via="Super", verdict="liked") + many(60, via="Tło", verdict="trash-rated")
        learner = dl.build(history(rows), today=TODAY)
        self.assertLessEqual(learner.via_factor("Super"), dl.VIA_CLAMP[1])
        self.assertGreaterEqual(learner.via_factor("Tło"), dl.VIA_CLAMP[0])

    def test_too_few_samples_means_neutral(self):
        rows = many(3, via="Rzadki", verdict="liked") + many(80, via="Tło")
        learner = dl.build(history(rows), today=TODAY)
        self.assertEqual(learner.via_factor("Rzadki"), 1.0)
        self.assertEqual(learner.via_factor("Nieznany"), 1.0)

    def test_not_ready_without_enough_decided_entries(self):
        learner = dl.build(history(many(20, via="X", verdict="liked")), today=TODAY)
        self.assertFalse(learner.ready)
        self.assertEqual(learner.noise, dl.NOISE_DEFAULT)
        self.assertEqual(learner.via_factor("X"), 1.0)
        self.assertEqual(learner.tag_factor("Artysta"), 1.0)

    def test_ready_lowers_the_noise(self):
        learner = dl.build(history(many(dl.MIN_TOTAL, via="X")), today=TODAY)
        self.assertTrue(learner.ready)
        self.assertEqual(learner.noise, dl.NOISE_READY)

    def test_young_unreacted_entries_are_not_negative(self):
        rows = many(70, via="X", verdict="liked", age=40) + many(60, via="Świeży", verdict=None, age=5)
        learner = dl.build(history(rows), today=TODAY)
        self.assertEqual(learner.total, 70)
        self.assertNotIn("swiezy", learner.via)

    def test_weak_play_lifts_a_source(self):
        plain = dl.build(history(many(60, via="Tło") + many(10, via="X")), today=TODAY)
        played = dl.build(history(many(60, via="Tło") + many(10, via="X", plays=1)), today=TODAY)
        self.assertGreater(played.via_factor("X"), plain.via_factor("X"))

    def test_deterministic(self):
        a = dl.build(self.good_bad_history(), today=TODAY)
        b = dl.build(self.good_bad_history(), today=TODAY)
        self.assertEqual(a.via, b.via)


class TagFactor(unittest.TestCase):
    def setUp(self):
        self.cache = {"rapper": {"tags": {"hip hop": 100, "polish": 60}}, "rocker": {"tags": {"rock": 100, "polish": 50}},
                      "nowy": {"tags": {"hip hop": 90}}, "mix": {"tags": {"hip hop": 90, "rock": 80}},
                      "nieznany": {"tags": {"jazz": 90}}}
        rows = (many(10, artist="Rapper", verdict="liked") + many(10, artist="Rocker", verdict="trash-unplayed") +
                many(50, artist="Inny"))
        self.learner = dl.build(history(rows), self.cache, today=TODAY)

    def test_liked_tag_up_disliked_tag_down(self):
        self.assertGreater(self.learner.tag_factor("Nowy"), 1.0)
        self.assertLessEqual(self.learner.tag_factor("Nowy"), dl.TAG_CLAMP[1])

    def test_mixed_tags_use_geometric_mean(self):
        up, down = self.learner.tags["hip hop"]["factor"], self.learner.tags["rock"]["factor"]
        expected = (up * down) ** 0.5
        self.assertAlmostEqual(self.learner.tag_factor("Mix"), min(1.4, max(0.7, expected)), places=6)

    def test_unknown_artist_or_tags_are_neutral(self):
        self.assertEqual(self.learner.tag_factor("Nieznany"), 1.0)
        self.assertEqual(self.learner.tag_factor("Kogoś nie ma w cache"), 1.0)

    def test_score_factor_multiplies(self):
        rows = many(10, via="Dobry", artist="Rapper", verdict="liked") + many(60, artist="Inny")
        learner = dl.build(history(rows), self.cache, today=TODAY)
        self.assertAlmostEqual(learner.score_factor("Dobry", "Nowy"), learner.via_factor("Dobry") * learner.tag_factor("Nowy"))

    def test_missing_tag_cache_is_fine(self):
        learner = dl.build(history(many(80, verdict="liked")), None, today=TODAY)
        self.assertEqual(learner.tag_factor("Ktoś"), 1.0)

    def test_custom_artist_key(self):
        cache = {"KLUCZ:rapper": {"tags": {"hip hop": 100}}}
        learner = dl.build(history(many(10, artist="Rapper", verdict="liked") + many(60)), cache, today=TODAY,
                           artist_key=lambda a: "KLUCZ:" + a.lower())
        self.assertIn("hip hop", learner.tags)


class FamilyShare(unittest.TestCase):
    def test_too_few_samples_keeps_base(self):
        share, why = dl.family_share({"new": {"n": 39, "success": 5}, "familiar": {"n": 80, "success": 40}}, 0.3)
        self.assertEqual(share, 0.3)
        self.assertIn("za mało", why)

    def test_familiar_better_raises_the_share(self):
        share, why = dl.family_share({"new": {"n": 100, "success": 5}, "familiar": {"n": 100, "success": 20}}, 0.3)
        self.assertGreater(share, 0.3)
        self.assertLessEqual(share, dl.SHARE_CLAMP[1])
        self.assertIn("znani", why)

    def test_new_better_lowers_the_share(self):
        share, why = dl.family_share({"new": {"n": 100, "success": 25}, "familiar": {"n": 100, "success": 5}}, 0.3)
        self.assertLess(share, 0.3)
        self.assertGreaterEqual(share, dl.SHARE_CLAMP[0])
        self.assertIn("nowi", why)

    def test_clamped_both_ways(self):
        high, _ = dl.family_share({"new": {"n": 400, "success": 1}, "familiar": {"n": 400, "success": 300}}, 0.55)
        low, _ = dl.family_share({"new": {"n": 400, "success": 300}, "familiar": {"n": 400, "success": 1}}, 0.2)
        self.assertEqual(high, dl.SHARE_CLAMP[1])
        self.assertEqual(low, dl.SHARE_CLAMP[0])

    def test_equal_rates_keep_base(self):
        share, _ = dl.family_share({"new": {"n": 100, "success": 10}, "familiar": {"n": 100, "success": 10}}, 0.3)
        self.assertAlmostEqual(share, 0.3, places=6)

    def test_adapt_off(self):
        share, why = dl.family_share({"new": {"n": 100, "success": 5}, "familiar": {"n": 100, "success": 50}}, 0.3, adapt=False)
        self.assertEqual(share, 0.3)
        self.assertIn("wyłączona", why)

    def test_no_positive_outcome_keeps_base(self):
        share, _ = dl.family_share({"new": {"n": 100, "success": 0}, "familiar": {"n": 100, "success": 0}}, 0.3)
        self.assertEqual(share, 0.3)

    def test_empty_or_garbage_pools(self):
        self.assertEqual(dl.family_share({}, 0.3)[0], 0.3)
        self.assertEqual(dl.family_share({"new": {}, "familiar": None}, 0.3)[0], 0.3)

    def test_build_uses_only_mature_pool_entries(self):
        rows = many(60, pool="familiar", plays=1, age=40) + many(60, pool="new", age=40) + many(200, pool="familiar", verdict="liked", age=5)
        learner = dl.build(history(rows), today=TODAY, base_share=0.3)
        self.assertEqual(learner.pools["familiar"]["n"], 60)
        self.assertGreater(learner.share, 0.3)

    def test_build_young_pools_keep_base(self):
        rows = many(100, pool="familiar", verdict="liked", age=5) + many(100, pool="new", age=5)
        learner = dl.build(history(rows), today=TODAY, base_share=0.3)
        self.assertEqual(learner.share, 0.3)


class Summary(unittest.TestCase):
    def test_lines_for_not_ready_and_ready(self):
        cold = dl.build(history(many(5)), today=TODAY)
        self.assertIn("za mało", cold.summary_lines()[0])
        warm = dl.build(history(many(10, via="Dobry", verdict="liked") + many(10, via="Zły", verdict="trash-unplayed") + many(50)), today=TODAY)
        text = "\n".join(warm.summary_lines())
        self.assertIn("wzory, które trafiają", text)
        self.assertIn("wzory, które chybiają", text)
        self.assertIn("Udział znanych", text)


class FakeNd:
    def __init__(self, known=()):
        self.known = set(known)

    def known_artists(self):
        return self.known

    def find_song(self, artist, title):
        return None


class DiscoverIntegration(unittest.TestCase):
    """Połączenie z discover.py: pick_tracks z learnerem i bilans wykonawców ze słabym plusem."""

    @classmethod
    def setUpClass(cls):
        import os
        import sys
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))  # report_formatter
        import discover
        cls.d = discover

    def setUp(self):
        d = self.d
        self.saved = (d.log, d.TRACKS_PER_RUN, d.MAX_PER_ARTIST, d.FAMILIAR_SHARE)
        d.log = lambda message: None
        d.TRACKS_PER_RUN, d.MAX_PER_ARTIST, d.FAMILIAR_SHARE = 10, 2, 0.3

    def tearDown(self):
        d = self.d
        d.log, d.TRACKS_PER_RUN, d.MAX_PER_ARTIST, d.FAMILIAR_SHARE = self.saved

    def cand(self, i, via, familiar=False, score=1.0):
        artist = f"{'Znany' if familiar else 'Nowy'} {i}"
        return {"key": f"k{i}", "artist": artist, "title": f"Tytuł {i}", "score": score, "best": score, "via": via, "duration": None}

    def test_artist_feedback_counts_weak_plus_and_verdicts(self):
        h = {"a": entry(artist="Ala", verdict="liked"), "b": entry(artist="Ala", plays=1), "c": entry(artist="Bob", verdict="trash-unplayed"),
             "d": entry(artist="Ala feat. X", plays=2)}
        points = self.d.artist_feedback(h)
        self.assertAlmostEqual(points["ala"], 1.0 + 0.3 + 0.3)
        self.assertAlmostEqual(points["bob"], -0.5)

    def test_learner_prefers_a_proven_source(self):
        rows = many(12, via="Dobry wzór", verdict="liked") + many(12, via="Zły wzór", verdict="trash-unplayed") + many(60)
        learner = dl.build(history(rows), today=TODAY, base_share=0.3)
        cands = [self.cand(i, "Dobry wzór" if i % 2 else "Zły wzór") for i in range(40)]
        import random
        random.seed(7)
        jobs = self.d.pick_tracks(FakeNd(), None, cands, [], {}, True, learner)
        good = sum(1 for j in jobs if j["via"] == "Dobry wzór")
        self.assertGreater(good, len(jobs) - good)

    def test_without_learner_behaviour_is_still_valid(self):
        cands = [self.cand(i, "Wzór") for i in range(30)]
        jobs = self.d.pick_tracks(FakeNd(), None, cands, [], {}, True)
        self.assertEqual(len(jobs), 10)

    def test_tag_lookups_respect_the_limit_and_the_cache(self):
        d = self.d
        calls = []

        class FakeLastFm:
            def call(self, method, **kw):
                calls.append(kw["artist"])
                return {"toptags": {"tag": [{"name": "Rap", "count": 100}, {"name": "Polish", "count": 40}]}}

        saved = (d.LASTFM_API_KEY, d.LastFm)
        d.LASTFM_API_KEY, d.LastFm = "klucz", FakeLastFm
        try:
            cache = {"stary": {"at": "2026-11-01", "tags": {"jazz": 50}}}
            done = d.lookup_artist_tags(cache, ["Stary", "Ala", "Ala feat. X", "Bob", "Cesia", "Dan"], 2)
            self.assertEqual(done, 2)
            self.assertEqual(calls, ["Ala", "Bob"])                       # cache pominięty, duplikat Ali raz
            self.assertEqual(cache["ala"]["tags"], {"rap": 100, "polish": 40})
            self.assertEqual(d.lookup_artist_tags(cache, ["Ala", "Bob"], 5), 0)
            self.assertEqual(d.lookup_artist_tags(cache, ["Eli"], 0), 0)
            d.LASTFM_API_KEY = ""
            self.assertEqual(d.lookup_artist_tags(cache, ["Eli"], 5), 0)  # bez klucza Last.fm nic nie robi
        finally:
            d.LASTFM_API_KEY, d.LastFm = saved

    def test_build_learner_uses_the_state_cache_and_respects_learn_off(self):
        d = self.d
        rows = many(12, artist="Rapper", via="Dobry", verdict="liked") + many(60, artist="Inny")
        state = {"artist_tags": {"rapper": {"at": "2026-11-01", "tags": {"hip hop": 100}}}}
        saved = d.LEARN
        try:
            d.LEARN = 1
            learner, used = d.build_learner(state, history(rows), lookups=0)
            self.assertEqual(used, 0)
            self.assertTrue(learner.ready)
            self.assertGreater(learner.via_factor("Dobry"), 1.0)
            d.LEARN = 0
            off, _ = d.build_learner(state, history(rows), lookups=0)
            self.assertFalse(off.ready)
            self.assertEqual(off.via_factor("Dobry"), 1.0)
            self.assertEqual(off.noise, dl.NOISE_DEFAULT)
        finally:
            d.LEARN = saved

    def test_learner_share_controls_the_number_of_familiar_tracks(self):
        known = {self.d.norm(f"Znany {i}") for i in range(40)}
        cands = [self.cand(i, "Wzór", familiar=True) for i in range(40)] + [self.cand(100 + i, "Wzór") for i in range(40)]
        learner = dl.build(history([]), today=TODAY, base_share=0.3)
        for share, expected in ((0.6, 6), (0.15, 2)):
            learner.share = share
            jobs = self.d.pick_tracks(FakeNd(known), None, [dict(c) for c in cands], [], {}, True, learner)
            self.assertEqual(sum(1 for j in jobs if j["pool"] == "familiar"), expected)


if __name__ == "__main__":
    unittest.main()
