import json
import tempfile
import unittest
from datetime import date, timedelta
from pathlib import Path

import discovery_learn
import why

TODAY = date(2026, 11, 28)


def track_key(artist, title):
    return f"{discovery_learn.fold(artist)}|{discovery_learn.fold(title)}"


artist_key = discovery_learn.default_artist_key


def entry(artist="Lil Pump", title="Gucci Gang", via="Taco Hemingway", pool="new", status="done", days=3, **extra):
    base = {"artist": artist, "title": title, "status": status, "via": via, "pool": pool,
            "date": (TODAY - timedelta(days=days)).isoformat()}
    base.update(extra)
    return base


def state_with(*entries, **extra):
    history = {track_key(e["artist"], e["title"]): e for e in entries}
    base = {"history": history, "artist_tags": {artist_key("Lil Pump"): {"tags": {"pop rap": 90, "seen live": 99, "atlanta": 40, "trap": 30}}}}
    base.update(extra)
    return base


def song(artist="Lil Pump", title="Gucci Gang", **extra):
    base = {"id": "S1", "artist": artist, "title": title, "path": f"{artist}/{title}.mp3"}
    base.update(extra)
    return base


def ask(state, s=None, learner=None, auto=None, song_id="S1"):
    return why.answer(song_id, s if s is not None else song(), state, learner, track_key, artist_key, auto)


class Discovery(unittest.TestCase):
    def test_reason_names_seed_tags_and_pool(self):
        code, body = ask(state_with(entry()))
        self.assertEqual(code, 200)
        self.assertEqual(body["source"], "discovery")
        self.assertEqual(body["reason"], "Podobne do Taco Hemingway · pop rap · atlanta · nowy wykonawca")
        self.assertEqual(body["via"], "Taco Hemingway")
        self.assertEqual(body["pool"], "new")
        self.assertEqual(body["tags"], ["pop rap", "atlanta", "trap"])          # bez „seen live”
        self.assertEqual(body["date"], (TODAY - timedelta(days=3)).isoformat())
        self.assertEqual(body["actions"], {"less": "rate1", "more": "star"})
        self.assertEqual((body["v"], body["id"]), (1, "S1"))

    def test_familiar_pool_text(self):
        body = ask(state_with(entry(pool="familiar")))[1]
        self.assertIn("wykonawca, którego już masz", body["reason"])

    def test_missing_via_and_tags_still_gives_a_sentence(self):
        s = state_with(entry(via=None, pool=None))
        s["artist_tags"] = {}
        body = ask(s)[1]
        self.assertEqual(body["reason"], "Dobrane przez discover do Twojego gustu")
        self.assertIsNone(body["via"])
        self.assertEqual(body["tags"], [])

    def test_match_by_song_id_when_artist_differs(self):
        e = entry(artist="Inny zapis", title="Inny tytuł", song_id="S1")
        code, body = ask(state_with(e), song(artist="Lil Pump", title="Gucci Gang"))
        self.assertEqual((code, body["source"]), (200, "discovery"))

    def test_album_artist_is_tried(self):
        s = song(artist="Lil Pump feat. Ktoś", albumArtist="Lil Pump")
        self.assertEqual(ask(state_with(entry()), s)[0], 200)

    def test_only_present_discoveries_count(self):
        for status in ("trashed", "notfound", "failed", "fake"):
            self.assertEqual(ask(state_with(entry(status=status)))[0], 404, status)
        self.assertEqual(ask(state_with(entry(status="pending")))[0], 200)

    def test_learned_factors_are_mentioned_only_when_ready_and_good(self):
        history = {}
        for i in range(40):
            history[f"g{i}"] = entry(artist=f"A{i}", title=f"T{i}", via="Taco Hemingway", days=60, verdict="liked")
            history[f"b{i}"] = entry(artist=f"B{i}", title=f"U{i}", via="Inny wzór", days=60, verdict="disliked")
        history[track_key("Lil Pump", "Gucci Gang")] = entry()
        state = {"history": history, "artist_tags": {}}
        learner = discovery_learn.build(history, {}, TODAY, artist_key)
        self.assertTrue(learner.ready)
        self.assertGreater(learner.via_factor("Taco Hemingway"), 1.1)
        body = ask(state, learner=learner)[1]
        self.assertIn("wzór, który zwykle Ci się podoba", body["reason"])
        # wzór, który się nie sprawdził, i brak gotowego uczenia: nic o czynnikach
        history[track_key("Lil Pump", "Gucci Gang")] = entry(via="Inny wzór")
        self.assertNotIn("zwykle", ask(state, learner=learner)[1]["reason"])
        self.assertNotIn("zwykle", ask(state, learner=discovery_learn.build({}, {}, TODAY, artist_key))[1]["reason"])
        self.assertNotIn("zwykle", ask(state, learner=None)[1]["reason"])

    def test_good_tag_factor_is_mentioned(self):
        history, tags = {}, {}
        for i in range(40):
            history[f"g{i}"] = entry(artist=f"Dobry{i}", title=f"T{i}", via=f"Wzór {i}", days=60, verdict="liked")
            tags[artist_key(f"Dobry{i}")] = {"tags": {"pop rap": 90}}
            history[f"b{i}"] = entry(artist=f"Zly{i}", title=f"U{i}", via=f"Zły wzór {i}", days=60, verdict="disliked")
            tags[artist_key(f"Zly{i}")] = {"tags": {"metal": 90}}
        tags[artist_key("Lil Pump")] = {"tags": {"pop rap": 90}}
        history[track_key("Lil Pump", "Gucci Gang")] = entry(via="Nowy wzór")
        learner = discovery_learn.build(history, tags, TODAY, artist_key)
        self.assertGreater(learner.tag_factor("Lil Pump"), 1.1)
        body = ask({"history": history, "artist_tags": tags}, learner=learner)[1]
        self.assertIn("gatunek, który zwykle Ci pasuje", body["reason"])


class ChartsAndGames(unittest.TestCase):
    def test_chart_entry_with_rank_in_via(self):
        body = ask(state_with(entry(via="Top 100 Polska #12", chart="Top 100 Polska", pool="chart")))[1]
        self.assertEqual((body["source"], body["reason"], body["pool"]), ("chart", "Z listy Top 100 Polska (#12)", "chart"))
        self.assertEqual(body["tags"], [])

    def test_chart_entry_rank_from_state_when_via_has_none(self):
        s = state_with(entry(via="inne", chart="Top 100 Polska", pool="chart"), charts={"Top 100 Polska": {"ranks": {"S1": 7}}})
        self.assertEqual(ask(s)[1]["reason"], "Z listy Top 100 Polska (#7)")

    def test_game_entry(self):
        body = ask(state_with(entry(via="Soundtrack: Elden Ring #3", chart="Soundtrack: Elden Ring", pool="chart")))[1]
        self.assertEqual((body["source"], body["reason"]), ("game", "Soundtrack: Elden Ring"))

    def test_song_already_in_library_on_a_chart(self):
        s = {"history": {}, "charts": {"Top 100 Polska": {"ids": ["S1", "S2"], "ranks": {"S1": 4}}}}
        body = ask(s)[1]
        self.assertEqual((body["source"], body["reason"]), ("chart", "Z listy Top 100 Polska (#4)"))

    def test_removed_chart_is_ignored(self):
        s = {"history": {}, "charts": {"Top 100 Polska": {"ids": ["S1"], "removed": True}}}
        self.assertEqual(ask(s)[0], 404)

    def test_game_membership(self):
        s = {"history": {}, "games": {"Stardew Valley": {"ids": ["S1"]}}}
        self.assertEqual(ask(s)[1]["reason"], "Soundtrack: Stardew Valley")


class Podcasts(unittest.TestCase):
    def pod(self, show="Easy German"):
        return song(artist=show, title="Odcinek 1", album=show, path=f"Podcasty/{show}/ep1.mp3")

    def test_plain_episode(self):
        body = ask({"history": {}}, self.pod())[1]
        self.assertEqual((body["source"], body["reason"]), ("podcast", "Odcinek podcastu: Easy German"))

    def test_trial_show_carries_the_pick_reason(self):
        auto = {"shows": [{"name": "Easy German", "status": "trial", "reason": "podobny do: Slow German", "category": "language learning",
                           "added": "2026-11-20T10:00:00"}]}
        body = ask({"history": {}}, self.pod(), auto=auto)[1]
        self.assertEqual(body["reason"], "Podcast na próbę: Easy German — podobny do: Slow German")
        self.assertEqual(body["tags"], ["language learning"])
        self.assertEqual(body["date"], "2026-11-20")

    def test_kept_show(self):
        auto = {"shows": [{"name": "Easy German", "status": "kept"}]}
        self.assertEqual(ask({"history": {}}, self.pod(), auto=auto)[1]["reason"], "Podcast dobrany do Twojego gustu: Easy German")

    def test_podcast_genre_counts_too(self):
        s = song(artist="X", title="Y", album="Audycja", genre="Podcast", path="inne/miejsce.mp3")
        self.assertEqual(ask({"history": {}}, s)[1]["source"], "podcast")


class Mixes(unittest.TestCase):
    def test_mix_membership(self):
        s = {"history": {}, "mixes": {"Chill Mix": {"ids": ["S1"]}, "W drodze": {"ids": ["S1", "S9"]}, "Dark Mix": {"ids": ["S5"]}}}
        body = ask(s)[1]
        self.assertEqual((body["source"], body["reason"]), ("mix", "W miksie „Chill Mix”, „W drodze”"))

    def test_three_mixes_are_summarised(self):
        s = {"history": {}, "mixes": {n: {"ids": ["S1"]} for n in ("A", "B", "C")}}
        self.assertTrue(ask(s)[1]["reason"].endswith("i innych"))

    def test_discovery_wins_over_mix(self):
        s = state_with(entry(), mixes={"Chill Mix": {"ids": ["S1"]}})
        self.assertEqual(ask(s)[1]["source"], "discovery")

    def test_removed_mix_is_ignored(self):
        self.assertEqual(ask({"history": {}, "mixes": {"Chill Mix": {"ids": ["S1"], "removed": True}}})[0], 404)


class Edge(unittest.TestCase):
    def test_unknown_song_is_404(self):
        code, body = ask(state_with(entry()), song(artist="Ktoś", title="Nie ten"))
        self.assertEqual(code, 404)
        self.assertIn("error", body)

    def test_missing_song_or_state(self):
        self.assertEqual(why.answer("S1", None, {}, None, track_key, artist_key)[0], 404)
        self.assertEqual(why.answer("S1", song(), None, None, track_key, artist_key)[0], 404)
        self.assertEqual(why.answer("S1", song(), {"history": "x", "charts": [], "mixes": 5}, None, track_key, artist_key)[0], 404)

    def test_broken_artist_key_does_not_raise(self):
        def boom(_):
            raise ValueError("x")
        code, body = why.answer("S1", song(), state_with(entry()), None, track_key, boom)
        self.assertEqual((code, body["tags"]), (200, []))

    def test_body_is_json_serialisable(self):
        self.assertEqual(json.loads(json.dumps(ask(state_with(entry()))[1]))["id"], "S1")


class FakeApi:
    def __init__(self, song):
        self.song, self.routes, self.calls = song, [], []

    def navidrome_get(self, url, path, auth):
        self.calls.append((url, path, auth))
        return self.song

    def register(self, method, pattern, function):
        self.routes.append((method, pattern, function))


class FakeHandler:
    navidrome_url = "http://nd"
    headers = {"X-ND-Authorization": "Bearer t"}

    def __init__(self):
        self.sent = None

    def send(self, code, body, ctype, headers):
        self.sent = (code, json.loads(body), ctype, headers)


class Route(unittest.TestCase):
    def test_route_uses_cached_state_and_navidrome_song(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "state.json").write_text(json.dumps(state_with(entry())), encoding="utf-8")
            api = FakeApi(song())
            why.register_routes(api, tmp, track_key, artist_key)
            method, pattern, function = api.routes[0]
            self.assertEqual((method, pattern), ("GET", r"/piterfy-api/why/([^/]+)"))
            handler = FakeHandler()

            class Match:
                @staticmethod
                def group(_):
                    return "S1"
            function(handler, Match, "ola")
            code, body, ctype, headers = handler.sent
            self.assertEqual((code, ctype), (200, "application/json"))
            self.assertEqual(body["source"], "discovery")
            self.assertEqual(api.calls[0], ("http://nd", "/api/song/S1", "Bearer t"))
            self.assertIn("max-age", headers["Cache-Control"])

    def test_route_404_for_unknown_session_or_missing_state(self):
        with tempfile.TemporaryDirectory() as tmp:
            api = FakeApi(None)
            why.register_routes(api, tmp, track_key, artist_key)
            handler = FakeHandler()

            class Match:
                @staticmethod
                def group(_):
                    return "S1"
            api.routes[0][2](handler, Match, "ola")
            self.assertEqual(handler.sent[0], 404)
            self.assertEqual(handler.sent[3]["Cache-Control"], "no-cache")

    def test_cache_reloads_only_when_the_file_changes(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "state.json"
            path.write_text("{}", encoding="utf-8")
            cache = why.Cache(tmp, artist_key, today=lambda: TODAY)
            cache.refresh()
            first = cache.state
            cache.refresh()
            self.assertIs(cache.state, first)
            path.write_text(json.dumps({"history": {}}), encoding="utf-8")
            import os
            os.utime(path, (path.stat().st_atime + 5, path.stat().st_mtime + 5))
            cache.refresh()
            self.assertIsNot(cache.state, first)

    def test_corrupt_state_keeps_the_previous_one(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "state.json"
            path.write_text(json.dumps({"history": {}}), encoding="utf-8")
            cache = why.Cache(tmp, artist_key, today=lambda: TODAY)
            cache.refresh()
            good = cache.state
            path.write_text("{nie json", encoding="utf-8")
            import os
            os.utime(path, (path.stat().st_atime + 5, path.stat().st_mtime + 5))
            cache.refresh()
            self.assertIs(cache.state, good)


if __name__ == "__main__":
    unittest.main()
