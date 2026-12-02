"""Podłączenie kanału „nowości” w discover.py: odcinki, radar i albumy, odkrycie gotowe, rejestracja tras."""
import os
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent.parent / "discovery"))   # report_formatter (jak w test_heartbeat)

import discover as d  # noqa: E402
import notify_events as ne  # noqa: E402


def iso(delta_hours):
    return (datetime.now(timezone.utc) - timedelta(hours=delta_hours)).isoformat().replace("+00:00", "Z")


class Wiring(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        names = ["DATA_DIR", "Navidrome", "all_native_songs", "Deezer", "save_state", "podcast_learn", "load_podcast_shows",
                 "PODCASTS_FILE", "log", "podcast_space_ok"]
        self.saved = {n: getattr(d, n) for n in names}
        self.saved_radar = (d.radar.refresh, d.radar.load)
        self.saved_pod = (d.podcasts.sync_show, d.podcasts.cleanup)
        d.DATA_DIR = Path(self.tmp.name)
        d.log = lambda *a, **k: None
        d.save_state = lambda state: None
        self.addCleanup(self.restore)

    def restore(self):
        for name, value in self.saved.items():
            setattr(d, name, value)
        d.radar.refresh, d.radar.load = self.saved_radar
        d.podcasts.sync_show, d.podcasts.cleanup = self.saved_pod

    def events(self):
        return ne.Events(Path(self.tmp.name) / "notify-events.json")

    def feed(self):
        return self.events().feed(ne.default_settings(), since=0)

    # ── odcinki ──
    def test_only_favorite_shows_become_pending_and_then_events(self):
        marker = Path(self.tmp.name) / "podcasts.txt"
        marker.write_text("x", encoding="utf-8")
        d.PODCASTS_FILE = marker
        d.load_podcast_shows = lambda: [{"name": "Lubiana", "url": "u1", "last": 3, "keep": 7}, {"name": "Obca", "url": "u2", "last": 3, "keep": 7}]

        def fake_sync(show, music_dir, state, log, free_ok=None, episodes=None, on_new=None):
            on_new(show, {"title": f"Nowy odcinek {show['name']}"}, f"Podcasty/{show['name']}/1.mp3")
            return 1
        d.podcasts.sync_show = fake_sync
        d.podcasts.cleanup = lambda *a, **k: 0
        d.podcast_learn = lambda state, songs: 0

        class Nd:
            def rescan(self):
                pass
        d.Navidrome = Nd
        songs = []
        d.all_native_songs = lambda nd: songs
        state = {"podcast_taste": {"shows": {"Lubiana": {"label": "liked", "played_episodes": 3}, "Obca": {"label": "neutral", "played_episodes": 0}}}}
        d.refresh_podcasts(state, force=True)
        pending = self.events().snapshot()["pending"]
        self.assertEqual([p["show"] for p in pending], ["Lubiana"])
        self.assertEqual(self.feed(), [])                                           # Navidrome jeszcze nie widzi pliku
        songs.append({"id": "song7", "path": "Podcasty/Lubiana/1.mp3"})             # kolejny przebieg: plik jest już na liście
        d.refresh_podcasts(state, force=True)
        items = self.feed()
        self.assertEqual([(e["group"], e["target"]["id"], e["target"]["show"]) for e in items], [("episode", "song7", "Lubiana")])

    # ── radar i albumy ──
    def radar_songs(self):
        return [{"id": "s1", "albumId": "old", "artist": "Ala", "album": "Stara", "playCount": 50, "starred": True, "createdAt": iso(24 * 90)},
                {"id": "s2", "albumId": "old2", "artist": "Ola", "album": "Inna", "playCount": 0, "createdAt": iso(24 * 90)}]

    def run_radar(self, state, songs, items, known=()):
        d.Navidrome = lambda: object()
        d.all_native_songs = lambda nd: songs
        d.Deezer = lambda: type("Dz", (), {"call": staticmethod(lambda *a, **k: {})})()
        d.radar.load = lambda data_dir: [{"id": i} for i in known]
        d.radar.refresh = lambda *a, **k: items
        d.refresh_radar(state, force=True)

    def test_first_radar_pass_announces_nothing_and_later_passes_only_new_favorites(self):
        state = {}
        item = {"id": "100", "artist": "Ala", "title": "Nowa płyta", "type": "album", "released": "2026-12-01", "status": "new"}
        self.run_radar(state, self.radar_songs(), [item])
        self.assertEqual(self.feed(), [])                                           # pierwszy przebieg: tylko zapamiętanie
        self.assertTrue(self.events().snapshot()["seeded"])
        fresh = [item, {"id": "200", "artist": "Obcy", "title": "X", "type": "ep", "released": "2026-12-01", "status": "new"}]
        self.run_radar(state, self.radar_songs(), fresh, known=["100"])             # 100 znane, 200 nowe, ale nie od ulubionego
        self.assertEqual(self.feed(), [])
        brand_new = {"id": "300", "artist": "Ala", "title": "Singiel", "type": "single", "released": "2026-12-02", "status": "new"}
        self.run_radar(state, self.radar_songs(), [item, brand_new], known=["100"])
        got = self.feed()
        self.assertEqual([(e["group"], e["target"]["id"]) for e in got], [("album", "radar:300")])

    def test_new_library_album_of_a_favorite_artist(self):
        state = {"radar_checked": 1}
        self.run_radar(state, self.radar_songs(), [])                              # zasiew
        songs = self.radar_songs() + [{"id": "s3", "albumId": "fresh", "artist": "Ala", "album": "Świeża", "playCount": 0, "createdAt": iso(2)}]
        self.run_radar(state, songs, [])
        got = self.feed()
        self.assertEqual([(e["group"], e["target"]) for e in got], [("album", {"type": "album", "id": "fresh", "artist": "Ala"})])

    def test_an_error_in_the_store_never_breaks_the_radar(self):
        real = ne.Events.scan_albums

        def boom(self, *a, **k):
            raise OSError("dysk pełny")
        ne.Events.scan_albums = boom
        try:
            state = {}
            self.run_radar(state, self.radar_songs(), [])
            self.assertTrue(state.get("radar_checked"))
        finally:
            ne.Events.scan_albums = real

    # ── odkrycie gotowe ──
    def test_update_playlist_returns_the_playlist_id(self):
        class Nd:
            def find_song(self, artist, title):
                return "song1"

            def call(self, method, **params):
                if method == "getPlaylists":
                    return {"playlists": {"playlist": [{"id": "pl9", "name": d.PLAYLIST_NAME}]}}
                return {}
        history = {"k": {"status": "done", "artist": "A", "title": "T", "date": "2026-12-01"}}
        self.assertEqual(d.update_playlist(Nd(), history), "pl9")
        self.assertIsNone(d.update_playlist(Nd(), {}))

    def test_discovery_event_helper_is_one_per_run(self):
        store = d.notify_store()
        run = "2026-12-02T04:00:00"
        event = ne.discovery_event(run, 5, "pl9", d.PLAYLIST_NAME, 1_800_000_000)
        self.assertEqual(store.add([event]), 1)
        self.assertEqual(store.add([ne.discovery_event(run, 6, "pl9", d.PLAYLIST_NAME, 1_800_000_999)]), 0)   # ten sam przebieg

    # ── trasy ──
    def test_routes_are_registered_with_the_server(self):
        source = (HERE / "discover.py").read_text(encoding="utf-8")
        self.assertIn("notify_api.register_routes(profile_api, DATA_DIR, log)", source)
        self.assertLess(source.index("lang_api.register_routes"), source.index("notify_api.register_routes"))


if __name__ == "__main__":
    unittest.main()
