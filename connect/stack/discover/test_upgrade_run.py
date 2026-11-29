import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

import quality_upgrade as qu
import upgrade_run as ur

NOW = datetime(2026, 11, 30, 2, 0, tzinfo=timezone.utc)
CFG = qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_PER_RUN": "3"}, ["flac", "mp3"])


def song(sid, title, artist="Artysta", ext="mp3", kbps=128, duration=200.0, starred=True, rating=0, plays=0, created=None, size=None):
    return {"id": sid, "title": title, "artist": artist, "album": "Album", "suffix": ext, "bitRate": kbps, "duration": duration,
            "starred": starred, "rating": rating, "playCount": plays, "path": f"{artist}/Album/{title}.{ext}", "libraryPath": "/music",
            "size": size if size is not None else int(duration * (kbps or 480) * 125),
            "createdAt": (created or NOW - timedelta(days=100)).isoformat()}


class World:
    """Atrapa całego otoczenia `run_batch`: Navidrome, slskd, beets i kosz."""

    def __init__(self, songs, found=None, outcome=None, imports=None, playlists=None, free=200.0, search_error=None, empty=()):
        self.songs = {s["id"]: dict(s) for s in songs}
        self.found = found or {}                  # tytuł → {"user", "ext", ...} dla pobrania; brak = nie ma w Soulseek
        self.outcome = outcome or {}              # tytuł → "done" albo "failed"
        self.imports = imports or {}              # tytuł → nowy utwór dodany po skanie
        self.lists = {p["id"]: list(p["ids"]) for p in (playlists or [])}
        self.playlist_meta = {p["id"]: p for p in (playlists or [])}
        self.free, self.search_error, self.empty = free, search_error, set(empty)
        self.calls, self.logs, self.notes, self.trashed = [], [], [], []
        self.pending = []

    def ctx(self):
        w = self

        def search(cand):
            w.calls.append(("search", cand["title"]))
            if w.search_error:
                raise RuntimeError(w.search_error)
            if cand["title"] in w.empty:
                return {**cand, "status": "notfound", "empty": True, "options": []}
            hit = w.found.get(cand["title"])
            if not hit:
                return {**cand, "status": "notfound", "empty": False, "options": []}
            return {**cand, "status": "pending", "empty": False, "user": hit["user"], "ext": hit["ext"], "options": [hit], "tried": [hit["user"]]}

        def wait(jobs):
            w.calls.append(("wait", len(jobs)))
            for job in jobs:
                job["status"] = w.outcome.get(job["title"], "done")

        def rescan():
            w.calls.append(("rescan",))
            for title, new in list(w.imports.items()):
                if any(j["title"] == title for j in w.pending_done):
                    w.songs[new["id"]] = dict(new)

        w.pending_done = []
        orig_wait = wait

        def wait2(jobs):
            orig_wait(jobs)
            w.pending_done = [j for j in jobs if j["status"] == "done"]

        def trash(song_id):
            w.calls.append(("trash", song_id))
            if song_id not in w.songs:
                return False
            del w.songs[song_id]
            w.trashed.append(song_id)
            return True

        def playlists():
            return [{**w.playlist_meta[pid], "ids": list(ids)} for pid, ids in w.lists.items()]

        def set_playlist(pid, ids):
            w.calls.append(("set_playlist", pid, tuple(ids)))
            w.lists[pid] = list(ids)

        return {"cfg": CFG, "log": lambda m: w.logs.append(m), "now": lambda: NOW, "songs": lambda: [dict(s) for s in w.songs.values()],
                "spectrum": lambda: {}, "music_dir": Path("/music"), "is_podcast": lambda s: False,
                "key_of": lambda a, t: f"{a.casefold()}|{t.casefold()}", "artist_of": lambda s: s["artist"],
                "same_track": lambda a, b: (a["artist"], a["title"]) == (b["artist"], b["title"]),
                "free_gb": lambda: w.free, "min_free_gb": 20.0, "search": search, "preview": lambda c: [f"{c['artist']} {c['title']}".lower()],
                "wait": wait2, "wait_import": lambda jobs: w.calls.append(("wait_import", len(jobs))), "rescan": rescan,
                "sleep": lambda s: None, "star": lambda i: w.calls.append(("star", i)),
                "set_rating": lambda i, r: w.calls.append(("set_rating", i, r)), "playlists": playlists, "set_playlist": set_playlist,
                "trash": trash, "notify": lambda subject, body: w.notes.append((subject, body))}

    def run(self, state=None, execute=True):
        out = []
        state = {} if state is None else state
        result = ur.run_batch(self.ctx(), state, execute=execute, out=out.append)
        return result, state, out


def good(sid, title, kbps=320, ext="mp3", duration=200.0, created=None):
    return song(sid, title, kbps=kbps, ext=ext, duration=duration, starred=False, plays=0, created=created or NOW)


class Batch(unittest.TestCase):
    def test_successful_upgrade_end_to_end(self):
        old = song("old", "Ulubiony", rating=5, plays=12)
        world = World([old], found={"Ulubiony": {"user": "dobry", "ext": "mp3"}}, imports={"Ulubiony": good("new", "Ulubiony")},
                      playlists=[{"id": "p", "name": "Rower", "ids": ["x", "old", "y"], "mine": True}])
        state = {"history": {"k": {"artist": "Artysta", "title": "Ulubiony", "song_id": "old", "status": "done", "quality": "ok"}}}
        result, state, out = world.run(state)
        row = result["results"][0]
        self.assertEqual(row["outcome"], "replaced")
        self.assertEqual(row["after"], "mp3 320 kb/s")
        self.assertEqual(world.lists["p"], ["x", "new", "y"])
        self.assertIn(("star", "new"), world.calls)
        self.assertIn(("set_rating", "new", 5), world.calls)
        self.assertEqual(world.trashed, ["old"])                               # tylko stary plik
        self.assertIn("new", world.songs)
        entry = state["quality_upgrade"]["artysta|ulubiony"]
        self.assertEqual((entry["outcome"], entry["old_id"], entry["new_id"], entry["carried_plays"]), ("replaced", "old", "new", 12))
        history = state["history"]["k"]
        self.assertEqual((history["song_id"], history["carried_plays"]), ("new", 12))        # historia wskazuje nowy plik
        self.assertNotIn("quality", history)
        self.assertEqual(world.notes[0][0], "🎚 Lepsza jakość: 1 utworów")
        self.assertIn("mp3 128 kb/s → mp3 320 kb/s", world.notes[0][1])
        # rescan po pobraniu i drugi po podmianie, kosz dopiero po wszystkich zmianach na nowym pliku
        calls = [c[0] for c in world.calls]
        self.assertEqual(calls.count("rescan"), 2)
        self.assertLess(calls.index("set_playlist"), calls.index("trash"))

    def test_dry_run_touches_nothing(self):
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}})
        result, state, out = world.run(execute=False)
        self.assertEqual(world.calls, [])
        self.assertEqual(state, {})
        self.assertEqual(len(result["chosen"]), 1)
        text = "\n".join(out)
        self.assertIn("Kandydaci na lepszą jakość: 1", text)
        self.assertIn("MP3 128 kb/s", text)
        self.assertIn("zapytania w Soulseek", text)
        self.assertIn("To tylko podgląd", text)

    def test_nothing_to_do(self):
        world = World([song("a", "Dobry", kbps=320), song("b", "Niekochany", starred=False)])
        result, state, out = world.run()
        self.assertEqual(result["candidates"], 0)
        self.assertEqual(world.calls, [])

    def test_not_found_is_remembered_but_silence_is_not(self):
        world = World([song("a", "Brak"), song("b", "Cisza")], empty=["Cisza"])
        result, state, out = world.run()
        self.assertEqual(state["quality_upgrade"]["artysta|brak"]["outcome"], "notfound")
        self.assertNotIn("artysta|cisza", state["quality_upgrade"])             # nikt nie odpowiedział: nie zapisujemy próby
        self.assertEqual(world.trashed, [])
        self.assertEqual(world.notes, [])

    def test_soulseek_down_stops_the_batch_without_recording(self):
        world = World([song("a", "X")], search_error="slskd nie jest połączony")
        result, state, out = world.run()
        self.assertNotIn("quality_upgrade", state)
        self.assertEqual(world.trashed, [])

    def test_failed_download(self):
        world = World([song("a", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, outcome={"Ulubiony": "failed"})
        result, state, out = world.run()
        self.assertEqual(result["results"][0]["outcome"], "failed")
        self.assertEqual(state["quality_upgrade"]["artysta|ulubiony"]["outcome"], "failed")
        self.assertEqual(world.trashed, [])
        self.assertIn("a", world.songs)

    def test_file_that_never_arrives(self):
        world = World([song("a", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}})
        result, state, out = world.run()
        self.assertEqual(result["results"][0]["outcome"], "no-import")
        self.assertEqual(world.trashed, [])

    def test_bad_download_is_trashed_and_old_stays(self):
        bad = good("new", "Ulubiony", kbps=192)                                  # za mało lepszy
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "oszust", "ext": "mp3"}}, imports={"Ulubiony": bad})
        result, state, out = world.run()
        self.assertEqual(result["results"][0]["outcome"], "bad-download")
        self.assertEqual(world.trashed, ["new"])                                 # nowy do kosza
        self.assertIn("old", world.songs)                                        # stary nietknięty
        entry = state["quality_upgrade"]["artysta|ulubiony"]
        self.assertEqual(entry["bad_users"], ["oszust"])

    def test_wrong_length_is_rejected(self):
        wrong = good("new", "Ulubiony", duration=260.0)
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, imports={"Ulubiony": wrong})
        result, state, out = world.run()
        self.assertEqual(result["results"][0]["outcome"], "bad-download")
        self.assertIn("old", world.songs)

    def test_playlist_failure_keeps_the_old_file(self):
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, imports={"Ulubiony": good("new", "Ulubiony")},
                      playlists=[{"id": "p", "name": "Rower", "ids": ["old"], "mine": True}])
        ctx = world.ctx()
        ctx["set_playlist"] = lambda pid, ids: (_ for _ in ()).throw(RuntimeError("Navidrome nie przyjął"))
        state = {}
        out = []
        result = ur.run_batch(ctx, state, True, out.append)
        self.assertEqual(result["results"][0]["outcome"], "annotations-failed")
        self.assertIn("old", world.songs)
        self.assertEqual(world.trashed, ["new"])
        self.assertEqual(world.lists["p"], ["old"])

    def test_new_file_with_an_old_created_date_is_still_recognised(self):
        new = good("new", "Ulubiony", created=NOW - timedelta(days=400))
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, imports={"Ulubiony": new})
        result, state, out = world.run()
        self.assertEqual(result["results"][0]["outcome"], "replaced")
        self.assertEqual(world.trashed, ["old"])

    def test_unliked_discovery_is_left_to_the_normal_cleanup(self):
        world = World([song("d", "Odkrycie", starred=False, plays=1)])
        ctx = world.ctx()
        ctx["cfg"] = {**CFG, "min_plays": 1}
        state = {"history": {"k": {"song_id": "d", "artist": "Artysta", "title": "Odkrycie", "status": "done"}}}
        result = ur.run_batch(ctx, state, True, lambda m: None)
        self.assertEqual(result["candidates"], 0)
        self.assertEqual(world.calls, [])

    def test_limit_per_run_and_value_order(self):
        songs = [song(f"s{i}", f"T{i}", plays=3 + i, starred=False) for i in range(6)]
        world = World(songs)
        result, state, out = world.run()
        searched = [c[1] for c in world.calls if c[0] == "search"]
        self.assertEqual(len(searched), 3)
        self.assertEqual(searched, ["T5", "T4", "T3"])                           # najcenniejsze najpierw

    def test_low_disk_space_blocks_downloads(self):
        world = World([song("a", "Ulubiony")], free=5.0)
        result, state, out = world.run()
        self.assertEqual(world.calls, [])
        self.assertIn("Za mało miejsca", "\n".join(out))

    def test_notification_can_be_switched_off(self):
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, imports={"Ulubiony": good("new", "Ulubiony")})
        ctx = world.ctx()
        ctx["cfg"] = {**CFG, "notify": False}
        ur.run_batch(ctx, {}, True, lambda m: None)
        self.assertEqual(world.notes, [])
        self.assertEqual(world.trashed, ["old"])

    def test_upgrade_in_place_keeps_annotations_untouched(self):
        old = song("same", "Ulubiony", rating=5)
        world = World([old], found={"Ulubiony": {"user": "u", "ext": "mp3"}})
        original_rescan = world.ctx()["rescan"]
        ctx = world.ctx()

        def rescan():
            ctx_calls = world.calls.append(("rescan",))
            world.songs["same"] = {**world.songs["same"], "bitRate": 320, "size": 8_000_000}
        ctx["rescan"] = rescan
        state = {}
        result = ur.run_batch(ctx, state, True, lambda m: None)
        self.assertEqual(result["results"][0]["outcome"], "replaced")
        self.assertEqual(world.trashed, [])                                       # nic nie trafia do kosza
        self.assertNotIn(("star", "same"), world.calls)

    def test_old_file_deleted_meanwhile_is_left_alone(self):
        world = World([song("old", "Ulubiony")], found={"Ulubiony": {"user": "u", "ext": "mp3"}}, imports={"Ulubiony": good("new", "Ulubiony")})
        ctx = world.ctx()
        base = ctx["wait"]

        def wait(jobs):
            base(jobs)
            world.songs.pop("old")                                                # użytkownik usunął ręcznie
        ctx["wait"] = wait
        result = ur.run_batch(ctx, {}, True, lambda m: None)
        self.assertEqual(result["results"][0]["outcome"], "aborted")
        self.assertEqual(world.trashed, [])

    def test_second_run_does_not_repeat_a_fresh_failure(self):
        world = World([song("a", "Brak")])
        state = {}
        world.run(state)
        world.calls.clear()
        world.run(state)
        self.assertEqual(world.calls, [])                                         # po „notfound” czeka 30 dni


class History(unittest.TestCase):
    def test_carry_history_moves_the_pointer_and_adds_plays(self):
        state = {"history": {"a": {"song_id": "old", "quality": "fake", "carried_plays": 2}, "b": {"song_id": "other"}, "c": "śmieć"}}
        ur._carry_history(state, "old", "new", 5)
        self.assertEqual(state["history"]["a"], {"song_id": "new", "carried_plays": 7})
        self.assertEqual(state["history"]["b"], {"song_id": "other"})

    def test_carry_history_without_plays(self):
        state = {"history": {"a": {"song_id": "old", "quality": "fake"}}}
        ur._carry_history(state, "old", "new", 0)
        self.assertEqual(state["history"]["a"], {"song_id": "new"})


if __name__ == "__main__":
    unittest.main()
