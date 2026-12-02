import json
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

import notify_events as ne
import podcasts

NOW = 1_800_000_000
DAY = 86400


def iso(epoch):
    return datetime.fromtimestamp(epoch, timezone.utc).isoformat().replace("+00:00", "Z")


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.clock = [NOW]
        self.store = ne.Events(Path(self.tmp.name) / "notify-events.json", lambda: self.clock[0])
        self.settings = ne.default_settings()

    def ev(self, key, group="episode", at=NOW, show="Audycja", artist="Ala"):
        target = {"type": "episode", "id": "s1", "show": show} if group == "episode" else {"type": "album", "id": "a1", "artist": artist}
        return ne.make_event(group, key, "Tytuł", "Tekst", at, target)


class EventShape(Base):
    def test_ids_are_stable_and_distinct_per_group_and_key(self):
        self.assertEqual(ne.event_id("episode", "x"), ne.event_id("episode", "x"))
        self.assertNotEqual(ne.event_id("episode", "x"), ne.event_id("album", "x"))
        self.assertNotEqual(ne.event_id("episode", "x"), ne.event_id("episode", "y"))

    def test_title_is_clipped_to_sixty_characters(self):
        event = ne.make_event("album", "k", "T" * 200, "x" * 400, NOW, {"type": "album", "id": "1"})
        self.assertLessEqual(len(event["title"]), 60)
        self.assertLessEqual(len(event["text"]), ne.TEXT_MAX)

    def test_contract_fields(self):
        event = ne.episode_event("Raport", "Odcinek 5", "song9", NOW, "Podcasty/Raport/5.mp3")
        self.assertEqual(set(event), {"id", "group", "title", "text", "at", "target"})
        self.assertEqual(event["group"], "episode")
        self.assertEqual(event["target"], {"type": "episode", "id": "song9", "show": "Raport"})
        album = ne.album_event("Ala", "Płyta", 10, "alb1", NOW)
        self.assertEqual(album["target"], {"type": "album", "id": "alb1", "artist": "Ala"})
        play = ne.discovery_event("run1", 7, "pl1", "Odkrywaj", NOW)
        self.assertEqual((play["group"], play["target"]), ("discovery", {"type": "playlist", "id": "pl1"}))
        self.assertIn("7", play["text"])

    def test_radar_events_use_a_radar_id(self):
        event = ne.radar_event({"id": "123", "artist": "Ala", "title": "Nowa", "type": "ep", "released": "2026-11-30"}, NOW)
        self.assertEqual(event["target"]["id"], "radar:123")
        self.assertIn("EP", event["text"])


class Storage(Base):
    def test_add_deduplicates_by_id(self):
        self.assertEqual(self.store.add([self.ev("a"), self.ev("a"), self.ev("b")]), 2)
        self.assertEqual(self.store.add([self.ev("a")]), 0)
        self.assertEqual(len(self.store.snapshot()["events"]), 2)

    def test_retention_drops_events_older_than_fourteen_days(self):
        self.store.add([self.ev("old", at=NOW - 15 * DAY), self.ev("new", at=NOW - DAY)])
        self.assertEqual([e["id"] for e in self.store.snapshot()["events"]], [ne.event_id("episode", "new")])

    def test_store_is_capped(self):
        many = [self.ev(f"k{i}", at=NOW - i) for i in range(ne.MAX_EVENTS + 50)]
        self.store.add(many)
        events = self.store.snapshot()["events"]
        self.assertEqual(len(events), ne.MAX_EVENTS)
        self.assertEqual(events[-1]["at"], NOW)            # zostają najnowsze

    def test_corrupt_file_starts_empty(self):
        self.store.path.write_text("to nie jest json", encoding="utf-8")
        self.assertEqual(self.store.snapshot()["events"], [])
        self.assertEqual(self.store.add([self.ev("a")]), 1)

    def test_writes_are_atomic_files(self):
        self.store.add([self.ev("a")])
        self.assertFalse(self.store.path.with_name(self.store.path.name + ".tmp").exists())
        self.assertEqual(json.loads(self.store.path.read_text(encoding="utf-8"))["v"], 1)


class Feed(Base):
    def test_since_limit_and_ascending_order(self):
        self.store.add([self.ev("c", at=NOW - 10), self.ev("a", at=NOW - 30), self.ev("b", at=NOW - 20)])
        feed = self.store.feed(self.settings, since=0)
        self.assertEqual([e["at"] for e in feed], [NOW - 30, NOW - 20, NOW - 10])
        self.assertEqual([e["at"] for e in self.store.feed(self.settings, since=NOW - 30)], [NOW - 20, NOW - 10])   # ściśle po since
        self.assertEqual([e["at"] for e in self.store.feed(self.settings, since=0, limit=2)], [NOW - 30, NOW - 20])  # najstarsze najpierw

    def test_limit_is_clamped_to_fifty(self):
        self.store.add([self.ev(f"k{i}", at=NOW - i) for i in range(80)])
        self.assertEqual(len(self.store.feed(self.settings, limit=500)), 50)
        self.assertEqual(len(self.store.feed(self.settings, limit=0)), 1)

    def test_disabled_groups_are_filtered(self):
        self.store.add([self.ev("e"), self.ev("a", "album"), ne.discovery_event("r", 3, "p", "O", NOW)])
        self.settings["groups"]["album"] = False
        self.assertEqual({e["group"] for e in self.store.feed(self.settings)}, {"episode", "discovery"})

    def test_muted_shows_and_artists_are_filtered_case_insensitively(self):
        self.store.add([self.ev("e1", show="Raport o stanie świata"), self.ev("e2", show="Inna"),
                        self.ev("a1", "album", artist="Ala"), self.ev("a2", "album", artist="Ola")])
        self.settings["muted"] = {"shows": ["raport O stanie ŚWIATA"], "artists": ["ALA"]}
        feed = self.store.feed(self.settings)
        self.assertEqual({(e["group"], e["target"].get("show") or e["target"].get("artist")) for e in feed},
                         {("episode", "Inna"), ("album", "Ola")})

    def test_events_older_than_fourteen_days_never_appear(self):
        self.store.add([self.ev("old", at=NOW - 13 * DAY)])
        self.clock[0] = NOW + 2 * DAY                       # zdarzenie ma teraz 15 dni
        self.assertEqual(self.store.feed(self.settings), [])

    def test_feed_does_not_depend_on_the_user_being_online(self):
        self.store.add([self.ev("a", at=NOW - 5 * DAY)])
        self.assertEqual(len(self.store.feed(self.settings, since=0)), 1)                    # nowy użytkownik widzi zaległe zdarzenia


class Favorites(unittest.TestCase):
    def test_liked_or_often_played_and_never_disliked(self):
        state = {"podcast_taste": {"shows": {
            "A": {"label": "liked", "played_episodes": 0},
            "B": {"label": "neutral", "played_episodes": 2},
            "C": {"label": "neutral", "played_episodes": 1},
            "D": {"label": "unknown", "played_episodes": 0},
            "E": {"label": "disliked", "played_episodes": 9}}}}
        self.assertEqual(ne.favorite_shows(state), {"A", "B"})

    def test_no_taste_data_means_no_favorites(self):
        self.assertEqual(ne.favorite_shows({}), set())
        self.assertEqual(ne.favorite_shows(None), set())


class PendingEpisodes(Base):
    def test_event_appears_only_after_navidrome_lists_the_file(self):
        self.store.add_pending_episode("Audycja", "Odcinek 1", "Podcasty/Audycja/1.mp3")
        self.assertEqual(self.store.resolve_pending([], lambda s: s["path"]), 0)
        self.assertEqual(self.store.feed(self.settings), [])
        songs = [{"id": "song1", "path": "Podcasty/Audycja/1.mp3"}]
        self.assertEqual(self.store.resolve_pending(songs, lambda s: s["path"]), 1)
        event = self.store.feed(self.settings)[0]
        self.assertEqual((event["group"], event["target"]), ("episode", {"type": "episode", "id": "song1", "show": "Audycja"}))
        self.assertEqual(self.store.snapshot()["pending"], [])

    def test_resolving_twice_does_not_duplicate(self):
        self.store.add_pending_episode("Audycja", "O1", "Podcasty/Audycja/1.mp3")
        songs = [{"id": "s1", "path": "Podcasty/Audycja/1.mp3"}]
        self.store.resolve_pending(songs, lambda s: s["path"])
        self.store.add_pending_episode("Audycja", "O1", "Podcasty/Audycja/1.mp3")           # ten sam plik jeszcze raz
        self.assertEqual(self.store.resolve_pending(songs, lambda s: s["path"]), 0)
        self.assertEqual(len(self.store.snapshot()["events"]), 1)

    def test_unlisted_episodes_expire_without_an_event(self):
        self.store.add_pending_episode("Audycja", "O1", "Podcasty/Audycja/1.mp3")
        self.clock[0] = NOW + 4 * DAY
        self.store.resolve_pending([], lambda s: s["path"])
        self.assertEqual(self.store.snapshot()["pending"], [])
        self.assertEqual(self.store.snapshot()["events"], [])

    def test_event_time_is_the_download_time_not_the_resolve_time(self):
        self.store.add_pending_episode("Audycja", "O1", "Podcasty/Audycja/1.mp3")
        self.clock[0] = NOW + 3600
        self.store.resolve_pending([{"id": "s1", "path": "Podcasty/Audycja/1.mp3"}], lambda s: s["path"])
        self.assertEqual(self.store.snapshot()["events"][0]["at"], NOW)

    def test_a_broken_key_function_is_skipped(self):
        self.store.add_pending_episode("A", "t", "p.mp3")
        self.assertEqual(self.store.resolve_pending([{"id": "s"}], lambda s: s["path"]), 0)


class LibraryAlbums(Base):
    def song(self, album_id, artist, added, album="Płyta", n=1):
        return [{"id": f"{album_id}-{i}", "albumId": album_id, "artist": artist, "album": album, "createdAt": iso(added)} for i in range(n)]

    def test_first_pass_only_remembers_existing_albums(self):
        songs = self.song("a1", "Ala", NOW - 3600, n=3)
        self.assertEqual(self.store.scan_albums(songs, ["Ala"]), 0)
        self.assertEqual(self.store.snapshot()["seen_albums"], ["a1"])
        self.assertTrue(self.store.snapshot()["seeded"])

    def test_new_album_of_a_favorite_artist_makes_one_event(self):
        self.store.scan_albums(self.song("old", "Ala", NOW - 30 * DAY), ["Ala"])
        songs = self.song("old", "Ala", NOW - 30 * DAY) + self.song("new", "Ala", NOW - 3600, album="Świeża", n=4)
        self.assertEqual(self.store.scan_albums(songs, ["ala"]), 1)
        self.assertEqual(self.store.scan_albums(songs, ["ala"]), 0)
        event = self.store.feed(self.settings)[0]
        self.assertEqual(event["target"], {"type": "album", "id": "new", "artist": "Ala"})
        self.assertIn("4", event["text"])

    def test_other_artists_and_old_additions_are_ignored(self):
        self.store.scan_albums([], [])
        songs = self.song("x", "Ktoś", NOW - 3600) + self.song("y", "Ala", NOW - 10 * DAY)
        self.assertEqual(self.store.scan_albums(songs, ["Ala"]), 0)

    def test_podcasts_are_not_albums(self):
        self.store.scan_albums([], [])
        songs = [{"id": "p", "albumId": "pod", "artist": "Ala", "type": "podcast", "createdAt": iso(NOW - 10)}]
        self.assertEqual(self.store.scan_albums(songs, ["Ala"]), 0)


class Radar(Base):
    def items(self, n):
        return [{"id": str(i), "artist": "Ala", "title": f"Wydanie {i}", "type": "album", "released": "2026-11-30"} for i in range(n)]

    def test_few_releases_are_separate_events(self):
        self.assertEqual(self.store.add_radar(self.items(3), "run"), 3)

    def test_many_releases_collapse_into_a_summary(self):
        self.assertEqual(self.store.add_radar(self.items(9), "run"), ne.RADAR_EVENTS_PER_RUN + 1)
        summary = [e for e in self.store.snapshot()["events"] if e["title"].startswith("Nowe wydania")]
        self.assertEqual(len(summary), 1)
        self.assertIn("4", summary[0]["text"])

    def test_same_release_is_not_announced_twice(self):
        self.store.add_radar(self.items(2), "run1")
        self.assertEqual(self.store.add_radar(self.items(2), "run2"), 0)


class Settings(unittest.TestCase):
    def test_defaults(self):
        self.assertEqual(ne.default_settings(), {"groups": {"episode": True, "album": True, "discovery": True},
                                                 "muted": {"shows": [], "artists": []}})

    def test_partial_group_update_keeps_the_rest(self):
        new = ne.apply_update(ne.default_settings(), {"groups": {"album": False}})
        self.assertEqual(new["groups"], {"episode": True, "album": False, "discovery": True})

    def test_mute_one_show_and_unmute(self):
        on = ne.apply_update(ne.default_settings(), {"mute": {"type": "show", "name": "Raport", "on": True}})
        self.assertEqual(on["muted"]["shows"], ["Raport"])
        twice = ne.apply_update(on, {"mute": {"type": "show", "name": "raport", "on": True}})
        self.assertEqual(twice["muted"]["shows"], ["raport"])                       # bez duplikatu (zostaje ostatnia pisownia)
        off = ne.apply_update(twice, {"mute": {"type": "show", "name": "RAPORT", "on": False}})
        self.assertEqual(off["muted"]["shows"], [])

    def test_muted_lists_are_replaced_whole(self):
        new = ne.apply_update(ne.default_settings(), {"muted": {"artists": ["Ala", "Ola", "ala"]}})
        self.assertEqual(new["muted"]["artists"], ["Ala", "Ola"])

    def test_bad_input_is_rejected(self):
        for bad in ([], {"groups": {"nieznana": True}}, {"groups": {"album": "tak"}}, {"muted": {"shows": "X"}},
                    {"mute": {"type": "show", "name": "", "on": True}}, {"mute": {"type": "inna", "name": "X", "on": True}},
                    {"mute": {"type": "show", "name": "X"}}):
            with self.assertRaises(ne.SettingsError, msg=repr(bad)):
                ne.apply_update(ne.default_settings(), bad)

    def test_too_many_muted_names(self):
        with self.assertRaises(ne.SettingsError):
            ne.apply_update(ne.default_settings(), {"muted": {"shows": [f"n{i}" for i in range(ne.MAX_MUTED + 1)]}})

    def test_files_are_per_user_and_survive_garbage(self):
        with tempfile.TemporaryDirectory() as folder:
            ne.update_settings(folder, "ala", {"groups": {"album": False}})
            self.assertFalse(ne.load_settings(folder, "ala")["groups"]["album"])
            self.assertTrue(ne.load_settings(folder, "ola")["groups"]["album"])
            ne.user_file(folder, "ala").write_text("{{{", encoding="utf-8")
            self.assertEqual(ne.load_settings(folder, "ala"), ne.default_settings())


class SyncShowHook(unittest.TestCase):
    """podcasts.sync_show woła hak `on_new` dla każdego nowo pobranego odcinka; błąd haka niczego nie psuje."""

    def setUp(self):
        self.saved = (podcasts.fetch_feed, podcasts.download_episode, podcasts.save_cover, podcasts.transcripts.after_download,
                      podcasts.transcripts.backfill, podcasts.episode_chapters.after_download, podcasts.episode_chapters.backfill)
        episodes = [{"guid": f"g{i}", "title": f"Odcinek {i}", "date": datetime(2026, 11, 20 + i), "track": i, "description": ""}
                    for i in (1, 2)]
        podcasts.fetch_feed = lambda url: {"episodes": episodes, "meta": {"language": "pl"}, "cover": None}
        podcasts.download_episode = lambda show, episode, music_dir, log: f"Podcasty/Audycja/{episode['guid']}.mp3"
        podcasts.save_cover = lambda *a, **k: None
        podcasts.transcripts.after_download = lambda *a, **k: None
        podcasts.transcripts.backfill = lambda *a, **k: None
        podcasts.episode_chapters.after_download = lambda *a, **k: None
        podcasts.episode_chapters.backfill = lambda *a, **k: None

    def tearDown(self):
        (podcasts.fetch_feed, podcasts.download_episode, podcasts.save_cover, podcasts.transcripts.after_download,
         podcasts.transcripts.backfill, podcasts.episode_chapters.after_download, podcasts.episode_chapters.backfill) = self.saved

    def show(self):
        return {"name": "Audycja", "url": "https://x/feed", "last": 5, "keep": 30}

    def test_hook_runs_once_per_new_episode(self):
        calls = []
        got = podcasts.sync_show(self.show(), "/music", {}, lambda m: None,
                                 on_new=lambda show, ep, rel: calls.append((show["name"], ep["title"], rel)))
        self.assertEqual(got, 2)
        self.assertEqual(calls, [("Audycja", "Odcinek 1", "Podcasty/Audycja/g1.mp3"), ("Audycja", "Odcinek 2", "Podcasty/Audycja/g2.mp3")])

    def test_already_seen_episodes_do_not_call_the_hook(self):
        state, calls = {}, []
        podcasts.sync_show(self.show(), "/music", state, lambda m: None)
        podcasts.sync_show(self.show(), "/music", state, lambda m: None, on_new=lambda *a: calls.append(a))
        self.assertEqual(calls, [])

    def test_a_failing_hook_never_breaks_the_sync(self):
        logs = []

        def boom(*a):
            raise RuntimeError("magazyn padł")
        state = {}
        self.assertEqual(podcasts.sync_show(self.show(), "/music", state, logs.append, on_new=boom), 2)
        self.assertTrue(all(e["status"] == "done" for e in state["podcasts"]["Audycja"]["episodes"].values()))
        self.assertTrue(any("magazyn padł" in line for line in logs))

    def test_hook_feeds_the_store_end_to_end(self):
        with tempfile.TemporaryDirectory() as tmp:
            store = ne.Events(Path(tmp) / "e.json", lambda: NOW)
            podcasts.sync_show(self.show(), "/music", {}, lambda m: None,
                               on_new=lambda show, ep, rel: store.add_pending_episode(show["name"], ep["title"], rel))
            songs = [{"id": "s1", "path": "Podcasty/Audycja/g1.mp3"}, {"id": "s2", "path": "Podcasty/Audycja/g2.mp3"}]
            self.assertEqual(store.resolve_pending(songs, lambda s: s["path"]), 2)
            titles = {e["text"] for e in store.feed(ne.default_settings())}
            self.assertEqual(titles, {"Odcinek 1", "Odcinek 2"})


if __name__ == "__main__":
    unittest.main()
