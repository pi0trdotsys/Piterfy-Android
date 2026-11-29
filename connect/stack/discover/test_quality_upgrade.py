import shutil
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

import quality_upgrade as qu

NOW = datetime(2026, 11, 30, 2, 0, tzinfo=timezone.utc)
MUSIC = Path("/music")
CFG = qu.config({"DISCOVER_UPGRADE": "1"}, ["flac", "mp3"])


def key_of(artist, title):
    return f"{artist.casefold()}|{title.casefold()}"


def artist_of(song):
    return song.get("artist") or ""


def song(sid, title="Utwór", artist="Artysta", ext="mp3", kbps=128, duration=200.0, starred=False, rating=0, plays=0, path=None,
         size=None, created=None, album="Album"):
    path = path or f"{artist}/{album}/{title}.{ext}"
    return {"id": sid, "title": title, "artist": artist, "album": album, "suffix": ext, "bitRate": kbps, "duration": duration,
            "starred": starred, "rating": rating, "playCount": plays, "path": path, "libraryPath": "/music",
            "size": size if size is not None else int(duration * kbps * 125) if kbps else int(duration * 60000),
            "createdAt": (created or NOW - timedelta(days=100)).isoformat()}


def plan(songs, spectrum=None, attempts=None, cfg=CFG, limit=None, now=NOW, podcast=lambda s: False):
    return qu.plan(songs, spectrum or {}, attempts or {}, now, cfg, MUSIC, podcast, key_of, artist_of, limit)


class Care(unittest.TestCase):
    def test_who_is_cared_about(self):
        self.assertEqual(qu.care(song("1"), 3)[0], False)
        self.assertEqual(qu.care(song("1", plays=2), 3)[0], False)
        self.assertEqual(qu.care(song("1", plays=3), 3)[0], True)
        self.assertEqual(qu.care(song("1", starred=True), 3)[0], True)
        self.assertEqual(qu.care(song("1", rating=4), 3)[0], True)
        self.assertEqual(qu.care(song("1", rating=3), 3)[0], False)

    def test_weight_grows_with_signals(self):
        weak = qu.care(song("1", plays=3), 3)[1]
        strong = qu.care(song("1", starred=True, rating=5, plays=30), 3)[1]
        self.assertGreater(strong, weak + 5)

    def test_min_plays_setting(self):
        self.assertEqual(qu.care(song("1", plays=5), 10)[0], False)
        self.assertEqual(qu.care(song("1", plays=10), 10)[0], True)


class Classify(unittest.TestCase):
    def test_low_bitrate_lossy(self):
        for kbps in (96, 128, 160):
            verdict = qu.classify(song("1", kbps=kbps), None, CFG)
            self.assertEqual(verdict["tier"], "lowbit", kbps)
            self.assertEqual(verdict["need"], 224)
        self.assertIsNone(qu.classify(song("1", kbps=192), None, CFG))
        self.assertIsNone(qu.classify(song("1", kbps=320), None, CFG))

    def test_fake_flac_counts_as_its_source(self):
        spec = {"verdict": "fake", "source_kbps": 128, "cutoff": 16000}
        verdict = qu.classify(song("1", ext="flac", kbps=900), spec, CFG)
        self.assertEqual(verdict["tier"], "fake")
        self.assertEqual(verdict["eff"]["score"], 128)
        self.assertIn("16.0 kHz", verdict["reason"])
        self.assertIn("128", verdict["reason"])

    def test_transcoded_mp3(self):
        verdict = qu.classify(song("1", kbps=320), {"verdict": "transcoded", "source_kbps": 128}, CFG)
        self.assertEqual(verdict["tier"], "fake")
        self.assertEqual(verdict["need"], 224)

    def test_good_files_are_left_alone(self):
        self.assertIsNone(qu.classify(song("1", ext="flac", kbps=900), {"verdict": "ok"}, CFG))
        self.assertIsNone(qu.classify(song("1", ext="flac", kbps=900), {"verdict": "suspect"}, CFG))
        self.assertIsNone(qu.classify(song("1", ext="flac", kbps=900), {"verdict": "upsampled"}, CFG))
        self.assertIsNone(qu.classify(song("1", kbps=256), {"verdict": "ok"}, CFG))

    def test_lossless_tier_is_opt_in_and_needs_lossless_first(self):
        on = qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_LOSSLESS": "1"}, ["flac", "mp3"])
        self.assertEqual(qu.classify(song("1", kbps=320), None, on)["tier"], "lossless")
        self.assertEqual(qu.classify(song("1", kbps=320), None, on)["need"], qu.LOSSLESS_SCORE)
        self.assertIsNone(qu.classify(song("1", kbps=320), None, CFG))                       # domyślnie wyłączone
        mp3_first = qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_LOSSLESS": "1"}, ["mp3", "flac"])
        self.assertIsNone(qu.classify(song("1", kbps=320), None, mp3_first))

    def test_unknown_bitrate_is_not_a_candidate(self):
        self.assertIsNone(qu.classify(song("1", kbps=0), None, CFG))

    def test_fake_is_worse_than_low_bitrate_at_the_same_score(self):
        fake = qu.classify(song("1", ext="flac", kbps=900), {"verdict": "fake", "source_kbps": 128}, CFG)
        low = qu.classify(song("2", kbps=128), None, CFG)
        self.assertGreater(fake["gap"], low["gap"])


class Paths(unittest.TestCase):
    def test_relative_path(self):
        self.assertEqual(qu.relative_path(song("1", path="A/B/c.mp3"), MUSIC), "A/B/c.mp3")
        self.assertEqual(qu.relative_path({"path": "/music/X/y.mp3"}, MUSIC), "X/y.mp3")
        self.assertIsNone(qu.relative_path({"path": "/elsewhere/y.mp3"}, MUSIC))
        self.assertIsNone(qu.relative_path({"path": ""}, MUSIC))


class Plan(unittest.TestCase):
    def test_order_by_value_and_limit(self):
        songs = [song("a", "Zwykły", plays=3), song("b", "Ulubiony", starred=True, rating=5, plays=40), song("c", "Środek", starred=True)]
        ids = [c["id"] for c in plan(songs)]
        self.assertEqual(ids, ["b", "c", "a"])
        self.assertEqual([c["id"] for c in plan(songs, limit=2)], ["b", "c"])

    def test_only_liked_and_only_bad_quality(self):
        songs = [song("a", plays=1), song("b", starred=True, kbps=320), song("c", starred=True, kbps=128)]
        self.assertEqual([c["id"] for c in plan(songs)], ["c"])

    def test_podcasts_and_files_outside_the_library_are_skipped(self):
        songs = [song("a", starred=True), song("b", starred=True, path="/elsewhere/x.mp3"), song("c", starred=True, title="Odcinek")]
        result = plan(songs, podcast=lambda s: s["title"] == "Odcinek")
        self.assertEqual([c["id"] for c in result], ["a"])

    def test_managed_discoveries_need_a_real_like(self):
        songs = [song("a", plays=3, title="Odkrycie"), song("b", starred=True, title="Gwiazdka"), song("c", plays=3, title="Zwykłe")]
        result = qu.plan(songs, {}, {}, NOW, qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_MIN_PLAYS": "1"}, ["flac", "mp3"]), MUSIC,
                         lambda s: False, key_of, artist_of, managed={"a", "b"})
        self.assertEqual(sorted(c["id"] for c in result), ["a", "b", "c"])          # a ma 3 odsłuchania = polubione
        low = [song("d", plays=1, title="Ledwo")]
        cfg1 = qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_MIN_PLAYS": "1"}, ["flac", "mp3"])
        self.assertEqual(len(qu.plan(low, {}, {}, NOW, cfg1, MUSIC, lambda s: False, key_of, artist_of)), 1)
        self.assertEqual(qu.plan(low, {}, {}, NOW, cfg1, MUSIC, lambda s: False, key_of, artist_of, managed={"d"}), [])

    def test_same_track_on_two_albums_only_once(self):
        songs = [song("a", starred=True, album="Singiel"), song("b", starred=True, plays=20, album="Składanka")]
        result = plan(songs)
        self.assertEqual(len(result), 1)
        self.assertEqual(result[0]["id"], "b")                      # cenniejszy egzemplarz

    def test_spectrum_is_looked_up_by_relative_path(self):
        s = song("a", ext="flac", kbps=900, starred=True)
        spec = {s["path"]: {"verdict": "fake", "source_kbps": 128, "cutoff": 16000}}
        self.assertEqual(plan([s], spec)[0]["tier"], "fake")
        self.assertEqual(plan([s], {})[0:1], [])

    def test_attempt_memory(self):
        s = song("a", starred=True)
        key = key_of("Artysta", "Utwór")
        recent = (NOW - timedelta(days=3)).isoformat()
        old = (NOW - timedelta(days=40)).isoformat()
        self.assertEqual(plan([s], attempts={key: {"date": recent, "outcome": "notfound", "tries": 1}}), [])
        self.assertEqual(len(plan([s], attempts={key: {"date": old, "outcome": "notfound", "tries": 1}})), 1)
        self.assertEqual(plan([s], attempts={key: {"date": old, "outcome": "failed", "tries": qu.MAX_TRIES}}), [])   # za dużo prób
        self.assertEqual(plan([s], attempts={key: {"date": old, "outcome": "replaced", "tries": 1}}), [])           # 180 dni po podmianie
        self.assertEqual(len(plan([s], attempts={key: {"date": (NOW - timedelta(days=200)).isoformat(), "outcome": "replaced", "tries": 1}})), 1)

    def test_replaced_but_still_fake_is_retried_after_a_week_with_other_user(self):
        s = song("a", ext="flac", kbps=900, starred=True)
        spec = {s["path"]: {"verdict": "fake", "source_kbps": 128}}
        key = key_of("Artysta", "Utwór")
        entry = {"date": (NOW - timedelta(days=8)).isoformat(), "outcome": "replaced", "tries": 1, "bad_users": ["zly"]}
        result = plan([s], spec, {key: entry})
        self.assertEqual(len(result), 1)
        self.assertEqual(result[0]["avoid_users"], ["zly"])
        self.assertTrue(result[0]["prefer_lossy"])                  # po złej kopii bezpieczniej wysokie MP3

    def test_garbage_input_is_tolerated(self):
        self.assertEqual(plan([None, {}, {"id": 1}], None, None), [])
        self.assertEqual(qu.plan(None, None, None, NOW, CFG, MUSIC, lambda s: False, key_of, artist_of), [])


class Options(unittest.TestCase):
    def cand(self, **kw):
        c = {"tier": "lowbit", "need": 224, "duration": 200.0, "avoid_users": [], "prefer_lossy": False}
        c.update(kw)
        return c

    def opt(self, user, ext="mp3", bitrate=320, length=200, size=8_000_000, rank=(0,)):
        return {"user": user, "file": f"x/{user}.{ext}", "ext": ext, "bitrate": bitrate, "length": length, "size": size, "rank": rank}

    def test_only_strictly_better_files(self):
        options = [self.opt("a", bitrate=128), self.opt("b", bitrate=192), self.opt("c", bitrate=256), self.opt("d", bitrate=320)]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(), CFG)], ["d", "c"])

    def test_need_follows_the_current_file(self):
        self.assertEqual([o["user"] for o in qu.filter_options([self.opt("a", bitrate=256)], self.cand(need=300), CFG)], [])

    def test_length_must_match(self):
        options = [self.opt("a", length=200), self.opt("b", length=203.5), self.opt("c", length=215), self.opt("d", length=None)]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(), CFG)], ["a", "d"])

    def test_bad_users_are_avoided(self):
        options = [self.opt("zly"), self.opt("dobry")]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(avoid_users=["zly"]), CFG)], ["dobry"])

    def test_lossless_first_unless_prefer_lossy(self):
        options = [self.opt("mp3", bitrate=320), self.opt("flac", ext="flac", bitrate=None, size=30_000_000)]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(), CFG)], ["flac", "mp3"])
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(prefer_lossy=True), CFG)], ["mp3", "flac"])

    def test_lossless_tier_takes_only_lossless(self):
        options = [self.opt("mp3", bitrate=320), self.opt("flac", ext="flac", bitrate=None)]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(tier="lossless", need=1000), CFG)], ["flac"])

    def test_bitrate_is_estimated_from_size_and_length(self):
        self.assertEqual(qu.option_kbps({"size": 8_000_000, "length": 200}), 320)
        self.assertEqual(qu.option_kbps({"bitrate": 256, "size": 1, "length": 200}), 256)
        self.assertEqual(qu.option_kbps({"ext": "mp3"}), 0)
        unknown = self.opt("u", bitrate=None, size=0, length=None)
        self.assertEqual(qu.filter_options([unknown], self.cand(), CFG), [])           # nie da się zweryfikować

    def test_rank_breaks_ties(self):
        options = [self.opt("slow", rank=(1,)), self.opt("fast", rank=(0,))]
        self.assertEqual([o["user"] for o in qu.filter_options(options, self.cand(), CFG)], ["fast", "slow"])


class Verify(unittest.TestCase):
    CAND = {"tier": "lowbit", "need": 224, "duration": 200.0}

    def test_good_file(self):
        self.assertEqual(qu.verify_new(song("n", kbps=320), self.CAND, CFG), (True, "ok"))
        self.assertTrue(qu.verify_new(song("n", ext="flac", kbps=900), self.CAND, CFG)[0])

    def test_not_better_enough(self):
        ok, why = qu.verify_new(song("n", kbps=192), self.CAND, CFG)
        self.assertFalse(ok)
        self.assertIn("nie jest wystarczająco lepszy", why)

    def test_wrong_length(self):
        ok, why = qu.verify_new(song("n", kbps=320, duration=230), self.CAND, CFG)
        self.assertFalse(ok)
        self.assertIn("długość", why)

    def test_truncated_file(self):
        ok, why = qu.verify_new(song("n", kbps=320, size=100_000), self.CAND, CFG)
        self.assertFalse(ok)
        self.assertIn("mały", why)

    def test_missing_size(self):
        n = song("n", kbps=320)
        n["size"] = 0
        self.assertFalse(qu.verify_new(n, self.CAND, CFG)[0])

    def test_lossless_tier_demands_lossless(self):
        cand = {"tier": "lossless", "need": 1000, "duration": 200.0}
        self.assertFalse(qu.verify_new(song("n", kbps=320), cand, CFG)[0])
        self.assertTrue(qu.verify_new(song("n", ext="flac", kbps=900), cand, CFG)[0])


class FindNew(unittest.TestCase):
    def same(self, a, b):
        return key_of(a["artist"], a["title"]) == key_of(b["artist"], b["title"])

    def test_only_new_copies_of_the_same_track(self):
        old = song("old")
        since = NOW - timedelta(hours=1)
        songs = [old, song("other", title="Inny", created=NOW), song("preexisting", created=NOW - timedelta(days=30)),
                 song("new1", kbps=256, created=NOW), song("new2", kbps=320, created=NOW)]
        found = qu.find_new_song(songs, old, since, self.same)
        self.assertEqual(found["id"], "new2")                     # lepsza jakość wygrywa

    def test_nothing_new(self):
        old = song("old")
        self.assertIsNone(qu.find_new_song([old, song("x", title="Inny", created=NOW)], old, NOW - timedelta(hours=1), self.same))
        self.assertIsNone(qu.find_new_song([], old, NOW, self.same))

    def test_fresh_id_counts_even_with_an_old_created_date(self):
        old = song("old")
        songs = [old, song("preexisting", created=NOW - timedelta(days=30)), song("brandnew", kbps=320, created=NOW - timedelta(days=400))]
        known = {"old", "preexisting"}
        found = qu.find_new_song(songs, old, NOW - timedelta(hours=1), self.same, known_ids=known)
        self.assertEqual(found["id"], "brandnew")                  # id nieznane przed partią: to ten plik, choć data starsza
        self.assertIsNone(qu.find_new_song([old, song("preexisting", created=NOW - timedelta(days=30))], old, NOW - timedelta(hours=1),
                                           self.same, known_ids=known))

    def test_podcasts_are_ignored(self):
        old = song("old")
        found = qu.find_new_song([old, song("p", created=NOW)], old, NOW - timedelta(hours=1), self.same, lambda s: s["id"] == "p")
        self.assertIsNone(found)


class Playlists(unittest.TestCase):
    def test_position_is_kept(self):
        updates = qu.playlist_updates([{"id": "p1", "name": "Rower", "ids": ["a", "old", "b"], "mine": True},
                                       {"id": "p2", "name": "Nie to", "ids": ["a", "b"], "mine": True}], "old", "new")
        self.assertEqual(len(updates), 1)
        self.assertEqual(updates[0]["after"], ["a", "new", "b"])
        self.assertEqual(updates[0]["before"], ["a", "old", "b"])

    def test_new_already_on_the_list_is_not_duplicated(self):
        updates = qu.playlist_updates([{"id": "p", "name": "x", "ids": ["new", "a", "old"], "mine": True}], "old", "new")
        self.assertEqual(updates[0]["after"], ["new", "a"])

    def test_other_users_playlists_are_skipped(self):
        self.assertEqual(qu.playlist_updates([{"id": "p", "name": "x", "ids": ["old"], "mine": False}], "old", "new"), [])

    def test_same_id_twice(self):
        updates = qu.playlist_updates([{"id": "p", "name": "x", "ids": ["old", "a", "old"], "mine": True}], "old", "new")
        self.assertEqual(updates[0]["after"], ["new", "a"])


class FakeNavi:
    """Atrapa Navidrome dla `swap`: zapisuje wywołania; `fail` wskazuje, które ma się wysypać."""

    def __init__(self, playlists, fail=None, trash_ok=True):
        self.calls, self.fail, self.lists, self.trash_ok = [], fail or {}, {p["id"]: list(p["ids"]) for p in playlists}, trash_ok
        self.meta = {p["id"]: p for p in playlists}

    def ctx(self):
        def maybe(name, *args):
            self.calls.append((name,) + args)
            if self.fail.get(name) == args or self.fail.get(name) is True:
                raise RuntimeError(f"{name} się wysypało")

        def set_playlist(pid, ids):
            maybe("set_playlist", pid, tuple(ids))
            self.lists[pid] = list(ids)

        def trash(song_id):
            self.calls.append(("trash", song_id))
            if self.fail.get("trash") is True:
                raise RuntimeError("kosz")
            return self.trash_ok or song_id != "old"
        return {"star": lambda i: maybe("star", i), "set_rating": lambda i, r: maybe("set_rating", i, r),
                "playlists": lambda: [{**m, "ids": list(self.lists[m["id"]])} for m in self.meta.values()],
                "set_playlist": set_playlist, "trash": trash, "log": lambda m: None}


class Swap(unittest.TestCase):
    OLD = {"id": "old", "starred": True, "rating": 5, "playCount": 7}
    NEW = {"id": "new"}
    PLAYLISTS = [{"id": "p1", "name": "Rower", "ids": ["a", "old", "b"], "mine": True},
                 {"id": "p2", "name": "Wieczór", "ids": ["old"], "mine": True}]

    def test_success_moves_annotations_then_trashes_old(self):
        navi = FakeNavi(self.PLAYLISTS)
        result = qu.swap(navi.ctx(), self.OLD, self.NEW, {})
        self.assertEqual(result["outcome"], "replaced")
        self.assertEqual(result["playlists"], ["Rower", "Wieczór"])
        names = [c[0] for c in navi.calls]
        self.assertEqual(names, ["star", "set_rating", "set_playlist", "set_playlist", "trash"])
        self.assertEqual(navi.calls[-1], ("trash", "old"))               # stary plik dopiero na końcu
        self.assertEqual(navi.calls[1], ("set_rating", "new", 5))
        self.assertEqual(navi.lists, {"p1": ["a", "new", "b"], "p2": ["new"]})

    def test_unstarred_unrated_track_only_moves_playlists(self):
        navi = FakeNavi([])
        self.assertTrue(qu.swap(navi.ctx(), {"id": "old"}, self.NEW, {})["ok"])
        self.assertEqual([c[0] for c in navi.calls], ["trash"])

    def test_playlist_failure_rolls_back_and_trashes_the_new_file(self):
        navi = FakeNavi(self.PLAYLISTS, fail={"set_playlist": ("p2", ("new",))})
        result = qu.swap(navi.ctx(), self.OLD, self.NEW, {})
        self.assertFalse(result["ok"])
        self.assertEqual(result["outcome"], "annotations-failed")
        self.assertEqual(navi.lists, {"p1": ["a", "old", "b"], "p2": ["old"]})          # wszystko jak było
        self.assertIn(("trash", "new"), navi.calls)
        self.assertNotIn(("trash", "old"), navi.calls)                                  # stary plik nietknięty

    def test_star_failure_changes_nothing(self):
        navi = FakeNavi(self.PLAYLISTS, fail={"star": True})
        result = qu.swap(navi.ctx(), self.OLD, self.NEW, {})
        self.assertEqual(result["outcome"], "annotations-failed")
        self.assertEqual(navi.lists, {"p1": ["a", "old", "b"], "p2": ["old"]})
        self.assertNotIn(("trash", "old"), navi.calls)
        self.assertIn(("trash", "new"), navi.calls)

    def test_old_file_that_cannot_be_trashed_rolls_everything_back(self):
        navi = FakeNavi(self.PLAYLISTS, trash_ok=False)
        result = qu.swap(navi.ctx(), self.OLD, self.NEW, {})
        self.assertEqual(result["outcome"], "trash-failed")
        self.assertEqual(navi.lists, {"p1": ["a", "old", "b"], "p2": ["old"]})
        self.assertEqual(navi.calls[-1], ("trash", "new"))

    def test_trash_exception_is_handled_too(self):
        navi = FakeNavi(self.PLAYLISTS, fail={"trash": True})
        result = qu.swap(navi.ctx(), self.OLD, self.NEW, {})
        self.assertFalse(result["ok"])
        self.assertEqual(navi.lists, {"p1": ["a", "old", "b"], "p2": ["old"]})


class ReplaceOnDisk(unittest.TestCase):
    """Podmiana na prawdziwych plikach w katalogach tymczasowych: stary plik trafia do kosza (nie ginie), nowy zostaje w bibliotece."""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.music, self.trash = self.tmp / "music", self.tmp / "trash"
        for folder in (self.music, self.trash):
            folder.mkdir()
        (self.music / "A").mkdir()
        self.old = self.music / "A" / "Utwor.mp3"
        self.new = self.music / "A" / "Utwor.1.mp3"
        self.old.write_bytes(b"stary" * 100)
        self.new.write_bytes(b"nowy" * 100)
        self.files = {"old": self.old, "new": self.new}

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def move_to_trash(self, song_id):
        source = self.files[song_id]
        if self.music not in source.parents or not source.is_file():
            return False
        target = self.trash / source.relative_to(self.music)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.move(source, target)
        return True

    def ctx(self, navi):
        ctx = navi.ctx()
        ctx["trash"] = self.move_to_trash
        return ctx

    def test_success_keeps_new_and_moves_old_to_trash(self):
        navi = FakeNavi([{"id": "p", "name": "P", "ids": ["old"], "mine": True}])
        self.assertTrue(qu.swap(self.ctx(navi), {"id": "old", "starred": True}, {"id": "new"}, {})["ok"])
        self.assertTrue(self.new.is_file())
        self.assertFalse(self.old.exists())
        self.assertEqual((self.trash / "A" / "Utwor.mp3").read_bytes(), b"stary" * 100)      # nic nie skasowane

    def test_failure_keeps_old_and_moves_new_to_trash(self):
        navi = FakeNavi([{"id": "p", "name": "P", "ids": ["old"], "mine": True}], fail={"set_playlist": True})
        self.assertFalse(qu.swap(self.ctx(navi), {"id": "old", "starred": False}, {"id": "new"}, {})["ok"])
        self.assertTrue(self.old.is_file())
        self.assertEqual(self.old.read_bytes(), b"stary" * 100)
        self.assertFalse(self.new.exists())
        self.assertTrue((self.trash / "A" / "Utwor.1.mp3").is_file())

    def test_file_outside_the_library_is_never_touched(self):
        outside = self.tmp / "poza.mp3"
        outside.write_bytes(b"x")
        self.files["old"] = outside
        navi = FakeNavi([])
        result = qu.swap(self.ctx(navi), {"id": "old"}, {"id": "new"}, {})
        self.assertEqual(result["outcome"], "trash-failed")
        self.assertTrue(outside.is_file())


class State(unittest.TestCase):
    def test_record_counts_tries_and_remembers_bad_users(self):
        state = {}
        qu.record(state, "k", "bad-download", NOW, bad_users=["a"], reason="x")
        entry = qu.record(state, "k", "bad-download", NOW + timedelta(days=1), bad_users=["b", "a"])
        self.assertEqual(entry["tries"], 2)
        self.assertEqual(entry["bad_users"], ["a", "b"])
        self.assertEqual(entry["first"], NOW.isoformat(timespec="seconds"))
        self.assertEqual(state["quality_upgrade"]["k"]["outcome"], "bad-download")

    def test_prune_drops_old_and_broken_entries(self):
        state = {"quality_upgrade": {"old": {"date": (NOW - timedelta(days=500)).isoformat()}, "ok": {"date": NOW.isoformat()},
                                     "broken": "x", "nodate": {}}}
        qu.prune(state, NOW)
        self.assertEqual(set(state["quality_upgrade"]), {"ok"})

    def test_prune_caps_the_table(self):
        state = {"quality_upgrade": {f"k{i}": {"date": (NOW - timedelta(minutes=i)).isoformat()} for i in range(qu.KEEP_MAX + 20)}}
        qu.prune(state, NOW)
        self.assertEqual(len(state["quality_upgrade"]), qu.KEEP_MAX)
        self.assertIn("k0", state["quality_upgrade"])

    def test_due_once_a_day_after_the_hour(self):
        t = 1_800_000_000.0
        self.assertFalse(qu.due({}, t, 2, 1))                            # za wcześnie w nocy
        self.assertTrue(qu.due({}, t, 2, 2))
        self.assertTrue(qu.due({}, t, 2, 7))
        self.assertFalse(qu.due({}, t, 2, 8))                            # po oknie nocnym czeka do jutra
        self.assertTrue(qu.due({}, t, 22, 1))                            # okno przez północ
        self.assertFalse(qu.due({"quality_upgrade_checked": t - 3600}, t, 2, 5))
        self.assertTrue(qu.due({"quality_upgrade_checked": t - 25 * 3600}, t, 2, 5))
        self.assertFalse(qu.due({"quality_upgrade_checked": t - 25 * 3600}, t, 2, 15))

    def test_config_defaults_and_overrides(self):
        off = qu.config({})
        self.assertFalse(off["enabled"])                                   # domyślnie wyłączone
        self.assertEqual((off["per_run"], off["min_plays"], off["hour"], off["notify"], off["lossless"]), (3, 3, 2, True, False))
        on = qu.config({"DISCOVER_UPGRADE": "1", "DISCOVER_UPGRADE_PER_RUN": "5", "DISCOVER_UPGRADE_MIN_PLAYS": "10",
                        "DISCOVER_UPGRADE_NOTIFY": "0", "DISCOVER_UPGRADE_HOUR": "26", "DISCOVER_UPGRADE_LOSSLESS": "1"})
        self.assertEqual((on["enabled"], on["per_run"], on["min_plays"], on["notify"], on["hour"], on["lossless"]),
                         (True, 5, 10, False, 2, True))
        self.assertEqual(qu.config({"DISCOVER_UPGRADE_PER_RUN": "abc"})["per_run"], 3)

    def test_describe_and_summary(self):
        cand = plan([song("a", starred=True, plays=9)])[0]
        text = qu.describe(cand)
        self.assertIn("Artysta — Utwór", text)
        self.assertIn("MP3 128 kb/s", text)
        self.assertIn("9× grane", text)
        lines = qu.summary([{"artist": "A", "title": "T", "outcome": "replaced", "before": "mp3 128 kb/s", "after": "flac"},
                            {"artist": "B", "title": "U", "outcome": "notfound"}])
        self.assertIn("✅ A — T: mp3 128 kb/s → flac", lines)
        self.assertTrue(any("nie znalazłem" in line for line in lines))
        self.assertTrue(any("kosz" in line for line in lines))


if __name__ == "__main__":
    unittest.main()
