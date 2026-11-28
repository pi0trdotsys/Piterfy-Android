import json
import tempfile
import types
import unittest
from datetime import datetime, timezone
from pathlib import Path

import diskbudget as db
import diskrun

GB = db.GB
DAY = db.DAY
NOW = 1_795_000_000.0          # jedna z dób w 2026 r. (stały „zegar” testów)


def iso(ts):
    return datetime.fromtimestamp(ts, timezone.utc).isoformat().replace("+00:00", "Z")


def days_ago(n, extra=0):
    return NOW - n * DAY - extra


def series(deltas_gb, start_free_gb=200.0, hour=3600):
    """Próbki: jedna na dobę o tej samej porze, wolne miejsce maleje o kolejne `deltas_gb` (ujemne = zwolnienie)."""
    free, out = start_free_gb, []
    first = NOW - (len(deltas_gb)) * DAY
    out.append([int(first), int(free * GB), int(500 * GB)])
    for i, d in enumerate(deltas_gb, 1):
        free -= d
        out.append([int(first + i * DAY), int(free * GB), int(500 * GB)])
    return out


class Time(unittest.TestCase):
    def test_parse_iso_handles_navidrome_nanoseconds_and_naive_values(self):
        self.assertEqual(db.parse_iso("2026-11-20T09:28:09.928020052Z"), datetime(2026, 11, 20, 9, 28, 9, 928020, tzinfo=timezone.utc).timestamp())
        self.assertEqual(db.parse_iso("2026-11-20T09:28:09Z"), datetime(2026, 11, 20, 9, 28, 9, tzinfo=timezone.utc).timestamp())
        self.assertEqual(db.parse_iso("2026-11-20"), datetime(2026, 11, 20, tzinfo=timezone.utc).timestamp())
        self.assertEqual(db.parse_iso(1234), 1234.0)
        for bad in (None, "", "to nie data", [], {}):
            self.assertIsNone(db.parse_iso(bad))


class Samples(unittest.TestCase):
    def test_add_sample_respects_the_gap(self):
        rows = db.add_sample([], NOW, 100 * GB, 500 * GB)
        self.assertEqual(len(rows), 1)
        self.assertEqual(len(db.add_sample(rows, NOW + 600, 99 * GB, 500 * GB)), 1)          # za wcześnie
        self.assertEqual(len(db.add_sample(rows, NOW + 3600, 99 * GB, 500 * GB)), 2)

    def test_garbage_samples_are_dropped(self):
        rows = db.clean_samples([[1, 2, 3], ["x", 2, 3], [1, 2], "nie", None, [5, 6, 7, 8]])
        self.assertEqual(rows, [[1, 2, 3], [5, 6, 7]])
        self.assertEqual(db.clean_samples("nie lista"), [])

    def test_compact_keeps_hourly_recent_daily_older_and_drops_ancient(self):
        rows = [[int(NOW - 3 * DAY + h * 3600), 100 * GB, 500 * GB] for h in range(24)]                 # 24 próbki z 3 dni temu
        old_rows = [[int(NOW - 30 * DAY + h * 3600), 90 * GB + h, 500 * GB] for h in range(24)]          # 24 próbki sprzed 30 dni
        rows += old_rows
        rows += [[int(NOW - 200 * DAY), 80 * GB, 500 * GB]]                                              # starsze niż 90 dni
        out = db.compact(rows, NOW)
        self.assertEqual(len([r for r in out if r[0] >= NOW - 14 * DAY]), 24)
        old = [r for r in out if r[0] < NOW - 14 * DAY]
        self.assertEqual(len(old), len({r[0] // DAY for r in old_rows}))                                  # jedna na dobę (UTC)
        self.assertEqual(old[-1][1], 90 * GB + 23)                                                        # ostatnia próbka doby
        self.assertEqual(out, sorted(out))

    def test_daily_free_takes_the_last_sample_of_each_day_within_the_window(self):
        rows = [[int(NOW - 2 * DAY), 120 * GB, 500 * GB], [int(NOW - 2 * DAY + 50), 119 * GB, 500 * GB],
                [int(NOW - 1 * DAY), 118 * GB, 500 * GB], [int(NOW - 40 * DAY), 150 * GB, 500 * GB]]
        got = db.daily_free(rows, NOW)
        self.assertEqual([f for _d, f in got], [119 * GB, 118 * GB])


class Growth(unittest.TestCase):
    def test_gathering_until_enough_days(self):
        g = db.growth(series([2, 2, 2]), NOW)
        self.assertEqual(g["state"], "gathering")
        self.assertIsNone(g["rate"])
        self.assertEqual(g["need"], db.MIN_DELTAS + 1)
        self.assertEqual(db.growth([], NOW)["state"], "gathering")

    def test_steady_growth(self):
        g = db.growth(series([2.0] * 10), NOW)
        self.assertEqual(g["state"], "growing")
        self.assertAlmostEqual(g["rate"] / GB, 2.0, places=3)

    def test_one_big_burst_does_not_move_the_median(self):
        g = db.growth(series([2, 2, 2, 60, 2, 2, 2, 2, 2]), NOW)
        self.assertAlmostEqual(g["rate"] / GB, 2.0, places=3)

    def test_deletions_do_not_look_like_negative_growth(self):
        g = db.growth(series([3, 3, -40, 3, 3, -5, 3, 3, 3]), NOW)           # sprzątanie zwolniło miejsce dwa razy
        self.assertAlmostEqual(g["rate"] / GB, 3.0, places=3)

    def test_stable_library(self):
        g = db.growth(series([0.05, -0.02, 0.1, 0.0, 0.03, -0.01, 0.04]), NOW)
        self.assertEqual(g["state"], "stable")
        self.assertIsNone(db.days_until_full(100 * GB, g["rate"]))

    def test_intermittent_growth_is_not_called_stable(self):
        g = db.growth(series([0, 0, 0, 0, 0, 0, 0, 0, 10, 10, 0]), NOW)      # mediana 0, ale dwie duże dostawy
        self.assertEqual(g["state"], "growing")
        self.assertGreater(g["rate"] / GB, 0.5)

    def test_samples_outside_the_window_are_ignored(self):
        old = [[int(NOW - 60 * DAY - i * DAY), (900 + i) * GB, 1000 * GB] for i in range(10)]
        g = db.growth(old + series([1.0] * 8), NOW)
        self.assertAlmostEqual(g["rate"] / GB, 1.0, places=3)

    def test_days_until_full(self):
        self.assertAlmostEqual(db.days_until_full(100 * GB, 2 * GB), 50.0)
        self.assertEqual(db.days_until_full(0, 2 * GB), 0.0)
        self.assertIsNone(db.days_until_full(100 * GB, None))
        self.assertIsNone(db.days_until_full(100 * GB, 0.1 * GB))


def song(sid, path, size=100 * 1024 ** 2, created=None, plays=0, play_date=None, starred=False, rating=0, genre="Pop", **extra):
    row = {"id": sid, "path": path, "libraryPath": "/music", "size": size, "createdAt": iso(created if created is not None else days_ago(40)),
           "genre": genre, "title": f"t{sid}", "artist": f"a{sid}"}
    if plays:
        row["playCount"] = plays
    if play_date is not None:
        row["playDate"] = iso(play_date)
    if starred:
        row["starred"] = True
    if rating:
        row["rating"] = rating
    row.update(extra)
    return row


def entry(sid, date_ago=40, chart=None, status="done", artist="A"):
    e = {"artist": artist, "title": f"t{sid}", "date": datetime.fromtimestamp(NOW - date_ago * DAY, timezone.utc).date().isoformat(),
         "status": status, "song_id": sid}
    if chart:
        e["chart"] = chart
    return e


class Breakdown(unittest.TestCase):
    def test_areas_by_song_id(self):
        history = {"k1": entry("s1"), "k2": entry("s2", chart="Top 100 Polska"), "k3": entry("s3", chart="Soundtrack: Minecraft"),
                   "k4": {"artist": "x", "title": "y", "status": "done"}, "k5": "nie wpis"}
        self.assertEqual(db.areas_by_song_id(history), {"s1": "discoveries", "s2": "charts", "s3": "games"})

    def test_breakdown_sums_sizes_and_recent_additions(self):
        history = {"k1": entry("s1"), "k2": entry("s2", chart="Top 100 Polska"), "k3": entry("s3", chart="Soundtrack: Elden Ring")}
        songs = [song("s1", "A/x.flac", 10 * GB, created=days_ago(3)), song("s2", "B/y.mp3", 2 * GB, created=days_ago(30)),
                 song("s3", "C/z.mp3", 1 * GB, created=days_ago(1)),
                 song("p1", "Podcasty/Show/ep.mp3", 4 * GB, created=days_ago(2), genre="Podcast"),
                 song("p2", "Podcasty/Show/old.mp3", 5 * GB, created=days_ago(50), genre="Podcast"),
                 song("o1", "Moje/a.flac", 7 * GB, created=days_ago(100)), song("o2", "Moje/b.flac", 1 * GB, created=days_ago(5)),
                 song("bez-daty", "Moje/c.flac", 1 * GB, createdAt="")]
        got = db.breakdown(songs, history, NOW)
        a = got["areas"]
        self.assertEqual((a["discoveries"]["bytes"], a["discoveries"]["recent_bytes"], a["discoveries"]["files"]), (10 * GB, 10 * GB, 1))
        self.assertEqual((a["charts"]["bytes"], a["charts"]["recent_bytes"]), (2 * GB, 0))
        self.assertEqual((a["games"]["bytes"], a["games"]["recent_files"]), (1 * GB, 1))
        self.assertEqual((a["podcasts"]["bytes"], a["podcasts"]["recent_bytes"], a["podcasts"]["files"]), (9 * GB, 4 * GB, 2))
        self.assertEqual((a["other"]["bytes"], a["other"]["recent_bytes"], a["other"]["files"]), (9 * GB, 1 * GB, 3))
        self.assertEqual(got["total_bytes"], 31 * GB)
        self.assertEqual(got["files"], 8)

    def test_podcast_detected_by_folder_even_without_genre(self):
        got = db.breakdown([song("p", "Podcasty/X/e.mp3", 1 * GB, genre="Speech")], {}, NOW)
        self.assertEqual(got["areas"]["podcasts"]["files"], 1)

    def test_broken_sizes_count_as_zero(self):
        got = db.breakdown([song("x", "a.mp3", size="nie liczba"), song("y", "b.mp3", size=None)], {}, NOW)
        self.assertEqual(got["total_bytes"], 0)
        self.assertEqual(got["files"], 2)


class Need(unittest.TestCase):
    def test_no_need_above_the_threshold(self):
        self.assertEqual(db.space_need(100 * GB, 500 * GB), 0)
        self.assertEqual(db.space_need(60 * GB, 500 * GB), 0)           # 12 % to 60 GB
        self.assertEqual(db.space_need(None, 500 * GB), 0)
        self.assertEqual(db.space_need(10 * GB, 0), 0)

    def test_percentage_threshold_and_target(self):
        # 500 GB: próg 12 % = 60 GB, cel = 17 % = 85 GB
        self.assertEqual(db.space_need(50 * GB, 500 * GB), 35 * GB)

    def test_absolute_threshold_on_a_small_disk(self):
        # 200 GB: 35 GB to 17,5 %, ale poniżej 40 GB; cel = max(34 GB, 40 + 10 GB) = 50 GB
        self.assertEqual(db.space_need(35 * GB, 200 * GB), 15 * GB)

    def test_trigger_is_the_larger_of_both_limits(self):
        self.assertEqual(db.trigger_free_bytes(500 * GB, 12, 40), 60 * GB)
        self.assertEqual(db.trigger_free_bytes(200 * GB, 12, 40), 40 * GB)

    def test_target_is_never_below_the_trigger(self):
        for total in (100, 300, 477, 2000):
            for free in range(1, int(total * 0.2), 3):
                need = db.space_need(free * GB, total * GB)
                if need:
                    self.assertGreater(free * GB + need, db.trigger_free_bytes(total * GB, 12, 40))


class Protection(unittest.TestCase):
    def test_protected_cases(self):
        old = song("a", "x.mp3")
        self.assertFalse(db.is_protected(old, set(), NOW))
        self.assertTrue(db.is_protected(song("b", "x.mp3", starred=True), set(), NOW))
        self.assertTrue(db.is_protected(song("c", "x.mp3", rating=3), set(), NOW))
        self.assertTrue(db.is_protected(song("d", "x.mp3", plays=2), set(), NOW))
        self.assertFalse(db.is_protected(song("e", "x.mp3", plays=1), set(), NOW))
        self.assertFalse(db.is_protected(song("f", "x.mp3", rating=2), set(), NOW))
        self.assertTrue(db.is_protected(old, {"a"}, NOW))
        self.assertTrue(db.is_protected(song("g", "x.mp3", created=days_ago(6)), set(), NOW))
        self.assertFalse(db.is_protected(song("h", "x.mp3", created=days_ago(8)), set(), NOW))
        self.assertFalse(db.is_protected(song("i", "x.mp3", createdAt=""), set(), NOW))        # brak daty: nie świeże


SHOWS = [{"name": "Gadu", "keep": 30}, {"name": "Nielubiany", "keep": 30}, {"name": "Krótki", "keep": 10}]


def episode(path, date_ago=60, status="done", fetched_ago=None):
    return {"file": path, "date": datetime.fromtimestamp(NOW - date_ago * DAY, timezone.utc).date().isoformat(), "title": "T",
            "status": status, "fetched": datetime.fromtimestamp(NOW - (fetched_ago or date_ago) * DAY, timezone.utc).date().isoformat()}


class Plan(unittest.TestCase):
    def setUp(self):
        self.songs = [
            song("pl1", "Podcasty/Gadu/1.mp3", 3 * GB, plays=1, play_date=days_ago(5), genre="Podcast"),          # odsłuchany: tier 1
            song("pl2", "Podcasty/Gadu/2.mp3", 1 * GB, plays=1, play_date=days_ago(5), genre="Podcast"),          # odsłuchany, mniejszy
            song("pl3", "Podcasty/Gadu/3.mp3", 5 * GB, plays=1, play_date=days_ago(1), genre="Podcast"),          # odsłuchany wczoraj: za wcześnie
            song("pl4", "Podcasty/Gadu/4.mp3", 2 * GB, plays=2, play_date=days_ago(9), genre="Podcast"),          # 2 odsłuchy: chroniony
            song("old", "Podcasty/Gadu/old.mp3", 2 * GB, created=days_ago(45), genre="Podcast"),                  # nieodsłuchany > keep: tier 2
            song("new", "Podcasty/Gadu/new.mp3", 2 * GB, created=days_ago(3), genre="Podcast"),                   # świeży: chroniony
            song("kr", "Podcasty/Krótki/k.mp3", 1 * GB, created=days_ago(12), genre="Podcast"),                   # > keep 10: tier 2
            song("n1", "Podcasty/Nielubiany/1.mp3", 1 * GB, created=days_ago(20), genre="Podcast"),               # najnowszy: zostaje
            song("n2", "Podcasty/Nielubiany/2.mp3", 1 * GB, created=days_ago(21), genre="Podcast"),               # drugi najnowszy: zostaje
            song("n3", "Podcasty/Nielubiany/3.mp3", 1 * GB, created=days_ago(22), genre="Podcast"),               # tier 3
            song("n4", "Podcasty/Nielubiany/4.mp3", 1 * GB, created=days_ago(23), genre="Podcast"),               # tier 3
            song("d1", "Art1/Al/1.flac", 40 * 1024 ** 2, created=days_ago(30)),                                  # odkrycie, nieodsłuchane
            song("d2", "Art2/Al/1.flac", 40 * 1024 ** 2, created=days_ago(60)),
            song("d3", "Art3/Al/1.flac", 40 * 1024 ** 2, created=days_ago(20)),
            song("d4", "Art4/Al/1.flac", 40 * 1024 ** 2, created=days_ago(10)),                                  # za młode (< 14 dni)
            song("d5", "Art5/Al/1.flac", 40 * 1024 ** 2, created=days_ago(30), plays=1),                         # odsłuchane: zostaje
            song("d6", "Art6/Al/1.flac", 40 * 1024 ** 2, created=days_ago(30), starred=True),                    # z gwiazdką: zostaje
            song("d7", "Art7/Al/1.flac", 40 * 1024 ** 2, created=days_ago(30)),                                  # na playliście użytkownika
            song("c1", "Art8/Al/1.mp3", 10 * 1024 ** 2, created=days_ago(25)),                                   # z listy przebojów
            song("g1", "Game/Ost/1.mp3", 10 * 1024 ** 2, created=days_ago(25)),                                  # soundtrack
            song("o1", "Moje/a.flac", 50 * 1024 ** 2, created=days_ago(300)),                                    # własna biblioteka: nigdy
        ]
        self.history = {f"k{i}": entry(sid, date_ago=d) for i, (sid, d) in enumerate(
            [("d1", 30), ("d2", 60), ("d3", 20), ("d4", 10), ("d5", 30), ("d6", 30), ("d7", 30)])}
        self.history["kc"] = entry("c1", date_ago=25, chart="Top 100 Polska")
        self.history["kg"] = entry("g1", date_ago=25, chart="Soundtrack: Elden Ring")
        self.podcast_state = {
            "Gadu": {"episodes": {"g1": episode("Podcasty/Gadu/1.mp3"), "g2": episode("Podcasty/Gadu/2.mp3"), "g3": episode("Podcasty/Gadu/3.mp3"),
                                  "g4": episode("Podcasty/Gadu/4.mp3"), "go": episode("Podcasty/Gadu/old.mp3"),
                                  "gn": episode("Podcasty/Gadu/new.mp3", date_ago=3)}},
            "Krótki": {"episodes": {"k": episode("Podcasty/Krótki/k.mp3", date_ago=12)}},
            "Nielubiany": {"episodes": {f"n{i}": episode(f"Podcasty/Nielubiany/{i}.mp3", date_ago=19 + i) for i in range(1, 5)}},
        }
        self.taste = {"Nielubiany": {"label": "disliked", "score": -0.6}, "Gadu": {"label": "liked", "score": 0.5}}

    def plan(self, need, **kw):
        args = dict(songs=self.songs, history=self.history, podcast_state=self.podcast_state, shows=SHOWS, taste_shows=self.taste,
                    protected_ids={"d7"}, now=NOW, music_dir="/music", unplayed_days=14)
        args.update(kw)
        return db.plan_cleanup(need, **args)

    def ids(self, plan):
        return [i["song_id"] for i in plan["items"]]

    def test_everything_eligible_in_tier_order(self):
        plan = self.plan(10 ** 15)
        self.assertFalse(plan["enough"])
        ids = self.ids(plan)
        self.assertEqual(ids[:2], ["pl1", "pl2"])                                   # tier 1, największy pierwszy
        self.assertEqual(set(ids[2:4]), {"old", "kr"})                              # tier 2 (starszy nieodsłuchany pierwszy)
        self.assertEqual(ids[2], "old")
        self.assertEqual(set(ids[4:6]), {"n3", "n4"})                               # tier 3
        self.assertEqual(set(ids[6:]), {"d1", "d2", "d3", "c1", "g1"})              # tier 4
        self.assertEqual([i["tier"] for i in plan["items"]], [1, 1, 2, 2, 3, 3, 4, 4, 4, 4, 4])

    def test_never_touches_protected_or_foreign_files(self):
        ids = set(self.ids(self.plan(10 ** 15)))
        for sid in ("pl3", "pl4", "new", "n1", "n2", "d4", "d5", "d6", "d7", "o1"):
            self.assertNotIn(sid, ids, sid)

    def test_stops_when_enough_is_freed(self):
        plan = self.plan(3 * GB)
        self.assertTrue(plan["enough"])
        self.assertEqual(self.ids(plan), ["pl1"])
        plan = self.plan(3 * GB + 1)
        self.assertEqual(self.ids(plan), ["pl1", "pl2"])
        self.assertEqual(plan["freed"], 4 * GB)

    def test_zero_need_gives_an_empty_plan(self):
        plan = self.plan(0)
        self.assertEqual((plan["items"], plan["enough"]), ([], True))
        self.assertGreater(plan["eligible"], 0)

    def test_value_of_orders_discoveries_least_valuable_first(self):
        values = {"k0": 5.0, "k1": -1.0, "k2": 0.0}                          # d1: lubiany wykonawca, d2: nielubiany, d3: neutralny
        plan = self.plan(10 ** 15, value_of=lambda e: {"d1": 5.0, "d2": -1.0, "d3": 0.0, "c1": 9.0, "g1": 9.0}[e["song_id"]])
        tier4 = [i["song_id"] for i in plan["items"] if i["tier"] == 4]
        self.assertEqual(tier4[:3], ["d2", "d3", "d1"])
        self.assertEqual(set(tier4[3:]), {"c1", "g1"})
        self.assertTrue(values)

    def test_ties_prefer_older_then_larger(self):
        plan = self.plan(10 ** 15)
        tier4 = [i["song_id"] for i in plan["items"] if i["tier"] == 4]
        self.assertEqual(tier4[0], "d2")                                      # 60 dni, najstarszy
        self.assertLess(tier4.index("d1"), tier4.index("d3"))                 # 30 dni przed 20 dniami

    def test_reasons_are_filled_and_paths_resolved(self):
        plan = self.plan(10 ** 15)
        for item in plan["items"]:
            self.assertTrue(item["reason"])
            self.assertTrue(item["path"].startswith("/music/"))
        by_id = {i["song_id"]: i for i in plan["items"]}
        self.assertIn("Gadu", by_id["pl1"]["reason"])
        self.assertIn("od 45 dni", by_id["old"]["reason"])
        self.assertEqual(by_id["c1"]["area"], "charts")
        self.assertEqual(by_id["g1"]["area"], "games")
        self.assertEqual(by_id["pl1"]["kind"], "podcast")
        self.assertEqual(by_id["pl1"]["ref"], {"show": "Gadu", "guid": "g1"})
        self.assertEqual(by_id["d1"]["kind"], "history")

    def test_unplayed_days_cutoff_is_configurable(self):
        ids = set(self.ids(self.plan(10 ** 15, unplayed_days=5)))
        self.assertIn("d4", ids)
        ids = set(self.ids(self.plan(10 ** 15, unplayed_days=45)))
        self.assertNotIn("d1", ids)
        self.assertIn("d2", ids)

    def test_episodes_already_deleted_or_missing_in_navidrome_are_ignored(self):
        self.podcast_state["Gadu"]["episodes"]["g1"]["status"] = "deleted"
        self.podcast_state["Gadu"]["episodes"]["gx"] = episode("Podcasty/Gadu/nie-ma.mp3")
        ids = self.ids(self.plan(10 ** 15))
        self.assertNotIn("pl1", ids)

    def test_history_entries_without_a_live_status_are_ignored(self):
        self.history["k0"]["status"] = "trashed"
        self.assertNotIn("d1", self.ids(self.plan(10 ** 15)))

    def test_robust_against_missing_state(self):
        plan = db.plan_cleanup(10 * GB, self.songs, None, None, None, None, set(), NOW, "/music")
        self.assertEqual(plan["items"], [])
        plan = db.plan_cleanup(10 * GB, [], {}, {}, [], {}, set(), NOW, "/music")
        self.assertEqual((plan["eligible"], plan["enough"]), (0, False))

    def test_describe_plan_lists_tiers_and_examples(self):
        text = "\n".join(db.describe_plan(self.plan(10 ** 15), limit=3))
        self.assertIn("kwalifikuje się", text)
        self.assertIn("za mało", text)
        self.assertIn("kolejnych", text)
        self.assertEqual(db.describe_plan(None), ["Nic do zrobienia."])


class Execute(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.music, self.trash = root / "music", root / "trash"
        for rel in ("Podcasty/Gadu/1.mp3", "Podcasty/Gadu/2.mp3", "Art/Al/1.flac", "Art/Al/2.flac"):
            path = self.music / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"x" * 100)
        self.outside = root / "poza.mp3"
        self.outside.write_bytes(b"y")
        self.state = {"podcasts": {"Gadu": {"episodes": {"g1": {"status": "done", "file": "Podcasty/Gadu/1.mp3"}}}},
                      "history": {"k1": {"artist": "A", "title": "T", "status": "done", "song_id": "s1", "verdict": None}}}

    def item(self, rel, kind, ref, size=100):
        return {"path": str(self.music / rel), "kind": kind, "ref": ref, "bytes": size, "tier": 1, "area": "x", "reason": "r",
                "song_id": "id", "title": "", "artist": ""}

    def test_moves_files_updates_state_and_removes_empty_folders(self):
        plan = {"items": [self.item("Podcasty/Gadu/1.mp3", "podcast", {"show": "Gadu", "guid": "g1"}),
                          self.item("Art/Al/1.flac", "history", "k1")]}
        result = db.execute(plan, self.state, self.music, self.trash, NOW, log=lambda *_: None, reserve=0)
        self.assertEqual((result["moved"], result["freed"], result["errors"], result["stopped"]), (2, 200, 0, None))
        self.assertFalse((self.music / "Podcasty/Gadu/1.mp3").exists())
        self.assertTrue((self.trash / "Podcasty/Gadu/1.mp3").is_file())
        self.assertTrue((self.trash / "Art/Al/1.flac").is_file())
        self.assertTrue((self.music / "Podcasty/Gadu/2.mp3").exists())          # sąsiedni plik zostaje
        episode = self.state["podcasts"]["Gadu"]["episodes"]["g1"]
        self.assertEqual((episode["status"], episode["deleted_by"]), ("deleted", "budget"))
        entry = self.state["history"]["k1"]
        self.assertEqual((entry["status"], entry["verdict"]), ("trashed", "trash-budget"))
        self.assertIn("budget_trashed", entry)
        self.assertTrue((self.music / "Art/Al/2.flac").exists())

    def test_empty_album_folder_disappears_but_never_the_music_dir(self):
        plan = {"items": [self.item("Art/Al/1.flac", "history", "k1"), self.item("Art/Al/2.flac", "history", "nie-ma")]}
        db.execute(plan, self.state, self.music, self.trash, NOW, log=lambda *_: None, reserve=0)
        self.assertFalse((self.music / "Art").exists())
        self.assertTrue(self.music.is_dir())

    def test_refuses_files_outside_the_library_and_missing_files(self):
        plan = {"items": [{**self.item("x", "history", "k1"), "path": str(self.outside)},
                          self.item("nie/ma.mp3", "history", "k1")]}
        result = db.execute(plan, self.state, self.music, self.trash, NOW, log=lambda *_: None, reserve=0)
        self.assertEqual((result["moved"], result["errors"]), (0, 2))
        self.assertTrue(self.outside.exists())
        self.assertEqual(self.state["history"]["k1"]["status"], "done")

    def test_stops_when_the_trash_disk_would_run_out(self):
        plan = {"items": [self.item("Art/Al/1.flac", "history", "k1")]}
        logged = []
        result = db.execute(plan, self.state, self.music, self.trash, NOW, log=logged.append, reserve=10 ** 18)
        self.assertEqual((result["moved"], result["stopped"]), (0, "kosz"))
        self.assertTrue(logged)
        self.assertTrue((self.music / "Art/Al/1.flac").exists())

    def test_oserror_from_the_mover_counts_as_an_error_and_continues(self):
        calls = []

        def mover(path, music, trash):
            calls.append(path)
            if len(calls) == 1:
                raise OSError("dysk tylko do odczytu")
            return db.trash_file(path, music, trash)
        plan = {"items": [self.item("Art/Al/1.flac", "history", "k1"), self.item("Art/Al/2.flac", "history", "k2")]}
        result = db.execute(plan, self.state, self.music, self.trash, NOW, log=lambda *_: None, reserve=0, mover=mover)
        self.assertEqual((result["moved"], result["errors"]), (1, 1))

    def test_existing_target_in_trash_is_not_overwritten(self):
        target = self.trash / "Art/Al/1.flac"
        target.parent.mkdir(parents=True)
        target.write_bytes(b"stary")
        self.assertTrue(db.trash_file(self.music / "Art/Al/1.flac", self.music, self.trash))
        self.assertEqual(target.read_bytes(), b"stary")
        self.assertEqual(len(list(target.parent.iterdir())), 2)

    def test_trash_room_reports_free_bytes(self):
        self.assertGreater(db.trash_room(self.trash), 0)
        self.assertGreater(db.trash_room(self.trash / "jeszcze" / "nie" / "ma"), 0)


class Tick(unittest.TestCase):
    """Cały cykl na atrapach: zapis próbek i rekordu, podział na obszary, sprzątanie i powiadomienia."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.data, self.music, self.trash = root / "data", root / "music", root / "trash"
        self.data.mkdir()
        self.usage = (500 * GB, 500 * GB)
        self.notes, self.rescans, self.logs = [], [], []
        self.songs = []
        for i in range(3):
            rel = f"Podcasty/Gadu/{i}.mp3"
            path = self.music / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"x")
            self.songs.append({"id": f"p{i}", "path": rel, "libraryPath": str(self.music), "size": 5 * GB, "genre": "Podcast",
                               "createdAt": iso(days_ago(60)), "playCount": 1, "playDate": iso(days_ago(20)), "title": "t", "artist": "a"})
        self.state = {"podcasts": {"Gadu": {"episodes": {f"g{i}": {"status": "done", "file": f"Podcasty/Gadu/{i}.mp3",
                                                                    "date": "2026-01-01"} for i in range(3)}}}}
        self.cfg = {"autoclean": True, "soft_pct": 12, "soft_gb": 40, "target_pct": 5, "unplayed_days": 14, "notify": True}
        self.fail_songs = False

    def songs_fn(self):
        if self.fail_songs:
            raise OSError("Navidrome nie odpowiada")
        return self.songs

    def ctx(self):
        return {"data_dir": self.data, "music_dir": self.music, "trash_dir": self.trash, "cfg": self.cfg, "log": self.logs.append,
                "usage": lambda: self.usage, "songs": self.songs_fn, "protected_ids": lambda: set(),
                "shows": lambda: [{"name": "Gadu", "keep": 30}], "value_of": None,
                "notify": lambda subject, body: self.notes.append((subject, body)), "rescan": lambda: self.rescans.append(1)}

    def test_plenty_of_space_records_the_forecast_and_does_nothing_else(self):
        self.usage = (300 * GB, 500 * GB)
        out = db.tick(self.ctx(), self.state, now=NOW)
        record = out["record"]
        self.assertEqual(record["state"], "gathering")
        self.assertEqual(record["free_bytes"], 300 * GB)
        self.assertEqual(record["areas"]["podcasts"]["files"], 3)
        self.assertIsNone(out["plan"])
        self.assertEqual(self.notes, [])
        self.assertTrue((self.data / "disk-samples.json").is_file())
        saved = json.loads((self.data / "disk-budget.json").read_text())
        self.assertEqual(saved["autoclean"]["trigger_free_bytes"], 60 * GB)
        self.assertTrue(saved["autoclean"]["enabled"])

    def test_areas_are_cached_for_a_day(self):
        self.usage = (300 * GB, 500 * GB)
        calls = []
        ctx = self.ctx()
        ctx["songs"] = lambda: calls.append(1) or self.songs
        db.tick(ctx, self.state, now=NOW)
        db.tick(ctx, self.state, now=NOW + 3600)
        self.assertEqual(len(calls), 1)
        db.tick(ctx, self.state, now=NOW + 2 * DAY)
        self.assertEqual(len(calls), 2)
        db.tick(ctx, self.state, now=NOW + 2 * DAY + 3600, force=True)
        self.assertEqual(len(calls), 3)

    def test_low_space_cleans_and_notifies(self):
        self.usage = (50 * GB, 500 * GB)                         # 10 % < 12 %, cel 85 GB, trzeba 35 GB
        out = db.tick(self.ctx(), self.state, now=NOW)
        self.assertEqual(out["plan"]["need"], 35 * GB)
        self.assertFalse(out["plan"]["enough"])                  # kandydatów jest tylko 15 GB
        self.assertEqual(out["result"]["moved"], 3)
        self.assertEqual(len(self.rescans), 1)
        self.assertTrue((self.trash / "Podcasty/Gadu/0.mp3").is_file())
        self.assertFalse(any((self.music / "Podcasty").rglob("*.mp3")))
        self.assertEqual(self.state["podcasts"]["Gadu"]["episodes"]["g0"]["status"], "deleted")
        self.assertEqual(len(self.notes), 2)                     # sprzątanie + „nie ma już czego usunąć”
        self.assertIn("Zwolniłem", self.notes[0][0])
        self.assertIn("przeniosłem do kosza 3 plików", self.notes[0][1])
        self.assertIn("prawie pełny", self.notes[1][0])
        self.assertEqual(out["record"]["autoclean"]["moved"], 3)

    def test_warning_about_nothing_left_is_sent_once_a_day(self):
        self.usage = (50 * GB, 500 * GB)
        self.songs = []                                           # nic do sprzątania
        db.tick(self.ctx(), self.state, now=NOW)
        db.tick(self.ctx(), self.state, now=NOW + 3600)
        self.assertEqual(len(self.notes), 1)
        db.tick(self.ctx(), self.state, now=NOW + 2 * DAY)
        self.assertEqual(len(self.notes), 2)

    def test_notifications_can_be_switched_off(self):
        self.usage = (50 * GB, 500 * GB)
        self.cfg["notify"] = False
        db.tick(self.ctx(), self.state, now=NOW)
        self.assertEqual(self.notes, [])

    def test_autoclean_off_only_forecasts(self):
        self.usage = (50 * GB, 500 * GB)
        self.cfg["autoclean"] = False
        out = db.tick(self.ctx(), self.state, now=NOW)
        self.assertIsNone(out["plan"])
        self.assertTrue((self.music / "Podcasty/Gadu/0.mp3").exists())
        self.assertFalse(out["record"]["autoclean"]["enabled"])

    def test_dry_run_writes_and_moves_nothing(self):
        self.usage = (50 * GB, 500 * GB)
        out = db.tick(self.ctx(), self.state, now=NOW, write=False)
        self.assertEqual(len(out["plan"]["items"]), 3)
        self.assertIsNone(out["result"])
        self.assertTrue((self.music / "Podcasty/Gadu/0.mp3").exists())
        self.assertEqual(list(self.data.iterdir()), [])
        self.assertEqual((self.notes, self.rescans), ([], []))
        self.assertEqual(self.state["podcasts"]["Gadu"]["episodes"]["g0"]["status"], "done")

    def test_need_override_cleans_even_with_plenty_of_space(self):
        self.usage = (300 * GB, 500 * GB)
        out = db.tick(self.ctx(), self.state, now=NOW, need_override=4 * GB)
        self.assertEqual(out["result"]["moved"], 1)
        self.assertEqual(out["plan"]["need"], 4 * GB)
        self.assertEqual(self.notes, [])                       # ręczne sprzątanie nie wysyła powiadomień
        self.cfg["autoclean"] = False
        out = db.tick(self.ctx(), self.state, now=NOW + 3600, need_override=4 * GB)      # ręczne sprzątanie działa też przy wyłączonym automacie
        self.assertEqual(out["result"]["moved"], 1)

    def test_navidrome_failure_still_gives_a_forecast(self):
        self.usage = (50 * GB, 500 * GB)
        self.fail_songs = True
        out = db.tick(self.ctx(), self.state, now=NOW)
        self.assertEqual(out["record"]["free_bytes"], 50 * GB)
        self.assertIsNone(out["plan"])
        self.assertTrue(any("nie pobrałem" in line for line in self.logs))
        self.assertNotIn("areas", out["record"])

    def test_unknown_disk_usage_returns_nothing(self):
        self.usage = None
        out = db.tick(self.ctx(), self.state, now=NOW)
        self.assertEqual(out, {"record": None, "plan": None, "result": None})

    def test_forecast_appears_after_enough_days_of_samples(self):
        samples = series([2.0] * 8, start_free_gb=300)
        db.save_json(self.data / "disk-samples.json", samples)
        self.usage = (samples[-1][1], 500 * GB)
        out = db.tick(self.ctx(), self.state, now=NOW + 600)
        record = out["record"]
        self.assertEqual(record["state"], "growing")
        self.assertAlmostEqual(record["rate_bytes_per_day"] / GB, 2.0, places=2)
        self.assertAlmostEqual(record["days_until_full"], samples[-1][1] / GB / 2.0, places=1)

    def test_corrupted_files_are_replaced(self):
        (self.data / "disk-samples.json").write_text("{nie json")
        (self.data / "disk-budget.json").write_text("[]")
        self.usage = (300 * GB, 500 * GB)
        out = db.tick(self.ctx(), self.state, now=NOW)
        self.assertEqual(out["record"]["free_bytes"], 300 * GB)


class Messages(unittest.TestCase):
    def test_cleanup_message_summarises_tiers(self):
        plan = {"items": [{"tier": 1, "bytes": 3 * GB}, {"tier": 4, "bytes": 1 * GB}], "enough": True, "eligible": 4 * GB}
        subject, body = db.cleanup_message(50 * GB, 500 * GB, plan, {"moved": 2, "freed": 4 * GB, "stopped": None})
        self.assertIn("Zwolniłem", subject)
        self.assertIn("odsłuchane odcinki podcastów: 1", body)
        self.assertIn("nieodsłuchane odkrycia", body)
        self.assertIn("To nie jest kasowanie na stałe", body)

    def test_short_message_mentions_what_is_still_eligible(self):
        subject, body = db.short_message(10 * GB, 500 * GB, {"eligible": 0})
        self.assertIn("prawie pełny", subject)
        self.assertIn("2%", body)


class Config(unittest.TestCase):
    def test_defaults(self):
        self.assertEqual(diskrun.config({}), {"autoclean": True, "soft_pct": 12.0, "soft_gb": 40.0, "target_pct": 5.0,
                                              "unplayed_days": 14, "notify": True})

    def test_overrides_and_garbage(self):
        cfg = diskrun.config({"DISCOVER_DISK_AUTOCLEAN": "0", "DISCOVER_DISK_SOFT_PCT": "20", "DISCOVER_DISK_SOFT_GB": "abc",
                              "DISCOVER_DISK_UNPLAYED_DAYS": "7", "DISCOVER_DISK_NOTIFY": "0", "DISCOVER_DISK_TARGET_PCT": "8"})
        self.assertEqual((cfg["autoclean"], cfg["soft_pct"], cfg["soft_gb"], cfg["unplayed_days"], cfg["notify"], cfg["target_pct"]),
                         (False, 20.0, 40.0, 7, False, 8.0))

    def test_managed_playlists_are_told_from_user_playlists(self):
        d = types.SimpleNamespace(mixes=types.SimpleNamespace(COMMENT_PREFIX="Piterfy Mix"), PLAYLIST_NAME="Odkrywaj",
                                  DAILY_PLAYLIST="Odkrywaj")
        state = {"daily_playlists": [{"name": "Odkrywaj 12.10"}, "śmieć"]}
        managed = lambda p: diskrun.managed_playlist(p, state, d)          # noqa: E731
        self.assertTrue(managed({"name": "Happy Mix", "comment": "Piterfy Mix: coś"}))
        self.assertTrue(managed({"name": "Odkrywaj", "comment": ""}))
        self.assertTrue(managed({"name": "Odkrywaj 12.10", "comment": ""}))
        self.assertTrue(managed({"name": "Odkrywaj 30.11", "comment": ""}))
        self.assertTrue(managed({"name": "Cokolwiek", "comment": "Podobne do tego, czego słuchasz. Aktualizacja: 2026-11-01"}))
        self.assertFalse(managed({"name": "Na siłownię", "comment": ""}))
        self.assertFalse(managed({"name": "Moje ulubione", "comment": "Piterfy to super"}))
        self.assertFalse(managed({"name": "Odkrywca", "comment": None}))

    def test_user_playlist_song_ids_only_from_user_playlists(self):
        d = types.SimpleNamespace(mixes=types.SimpleNamespace(COMMENT_PREFIX="Piterfy Mix"), PLAYLIST_NAME="Odkrywaj",
                                  DAILY_PLAYLIST="", as_list=lambda x: x if isinstance(x, list) else ([] if x is None else [x]))

        class Nd:
            def call(self, endpoint, **params):
                if endpoint == "getPlaylists":
                    return {"playlists": {"playlist": [{"id": "1", "name": "Happy Mix", "comment": "Piterfy Mix: x"},
                                                       {"id": "2", "name": "Moja", "comment": ""}]}}
                self.asked = params["id"]
                return {"playlist": {"entry": [{"id": "s1"}, {"id": "s2"}, {"bez": "id"}]}}
        nd = Nd()
        self.assertEqual(diskrun.user_playlist_song_ids(nd, {}, d), {"s1", "s2"})
        self.assertEqual(nd.asked, "2")


if __name__ == "__main__":
    unittest.main()
