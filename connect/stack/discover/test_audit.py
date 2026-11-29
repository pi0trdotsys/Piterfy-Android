import os
import tempfile
import unittest
from pathlib import Path

import audit


def song(sid, title="Utwór", artist="Artysta", album="Album", album_id=None, path=None, suffix="mp3", bitrate=320, size=8_000_000,
         duration=200.0, **extra):
    base = {"id": sid, "title": title, "artist": artist, "albumArtist": artist, "album": album, "albumId": album_id or f"al-{album}",
            "path": path or f"{artist}/{album}/{title}.{suffix}", "libraryPath": "", "suffix": suffix, "bitRate": bitrate, "size": size,
            "duration": duration, "hasCoverArt": True}
    base.update(extra)
    return base


class Folding(unittest.TestCase):
    def test_fold_ignores_case_diacritics_and_ampersand(self):
        self.assertEqual(audit.fold("Młody Matczak"), audit.fold("mlody matczak"))
        self.assertEqual(audit.fold("Simon & Garfunkel"), audit.fold("Simon and Garfunkel"))
        self.assertEqual(audit.fold("Sigur Rós"), "sigur ros")
        self.assertEqual(audit.fold("  A--B!! "), "a b")
        self.assertEqual(audit.fold(None), "")

    def test_library_rel_strips_the_library_prefix(self):
        self.assertEqual(audit.library_rel({"path": "/music/A/B.mp3", "libraryPath": "/music"}), "A/B.mp3")
        self.assertEqual(audit.library_rel({"path": "A/B.mp3"}), "A/B.mp3")


class Titles(unittest.TestCase):
    def test_feat_and_remaster_do_not_make_another_song(self):
        a = audit.split_title("Utwór (feat. Ktoś)")
        b = audit.split_title("Utwór - 2011 Remaster")
        c = audit.split_title("Utwór [Remastered 2009]")
        d = audit.split_title("Utwór (Album Version)")
        self.assertEqual({a, b, c, d}, {("utwor", frozenset())})

    def test_other_versions_are_other_songs(self):
        self.assertEqual(audit.split_title("Utwór (Live at Wembley)"), ("utwor", frozenset({"live"})))
        self.assertEqual(audit.split_title("Utwór (Acoustic)")[1], frozenset({"acoustic"}))
        self.assertEqual(audit.split_title("Utwór (Instrumental)")[1], frozenset({"instrumental"}))
        self.assertEqual(audit.split_title("Utwór - Live")[1], frozenset({"live"}))
        mix1, mix2 = audit.split_title("Utwór (Skrillex Remix)")[1], audit.split_title("Utwór (Diplo Remix)")[1]
        self.assertTrue(mix1 and mix2 and mix1 != mix2)          # różni remikserzy to różne utwory
        self.assertEqual(audit.split_title("Utwór (Sped Up)")[0], "utwor")

    def test_unknown_brackets_stay_in_the_title(self):
        self.assertEqual(audit.split_title("Utwór (Intro)"), ("utwor intro", frozenset()))
        self.assertNotEqual(audit.split_title("Utwór (Intro)")[0], audit.split_title("Utwór")[0])

    def test_dash_inside_a_real_title_is_kept(self):
        self.assertEqual(audit.split_title("Artysta - Utwór"), ("artysta utwor", frozenset()))


class Duplicates(unittest.TestCase):
    def test_same_song_in_two_formats_is_a_group_and_the_better_file_is_kept(self):
        flac = song("1", suffix="flac", bitrate=900, size=30_000_000, path="A/Al/u.flac")
        mp3 = song("2", suffix="mp3", bitrate=128, size=4_000_000, path="A/Single/u.mp3", album="Single", duration=201.5)
        groups = audit.find_duplicates([flac, mp3])
        self.assertEqual(len(groups), 1)
        self.assertEqual(groups[0]["keep"], "1")
        self.assertEqual({t["id"] for t in groups[0]["tracks"]}, {"1", "2"})
        self.assertEqual(set(groups[0]["tracks"][0]), {"id", "path", "format", "bitrate", "size", "plays", "starred", "rating"})

    def test_live_remix_and_acoustic_versions_are_not_duplicates(self):
        songs = [song("1", "Utwór"), song("2", "Utwór (Live)", path="x/2.mp3"), song("3", "Utwór (Acoustic)", path="x/3.mp3"),
                 song("4", "Utwór (Diplo Remix)", path="x/4.mp3"), song("5", "Utwór (Skrillex Remix)", path="x/5.mp3")]
        self.assertEqual(audit.find_duplicates(songs), [])

    def test_different_length_or_artist_is_not_a_duplicate(self):
        self.assertEqual(audit.find_duplicates([song("1"), song("2", path="b.mp3", duration=215)]), [])
        self.assertEqual(audit.find_duplicates([song("1"), song("2", artist="Inny", path="b.mp3")]), [])

    def test_feat_in_the_title_or_artist_still_matches(self):
        a = song("1", "Utwór (feat. Gość)", artist="Artysta feat. Gość", path="a.mp3")
        b = song("2", "Utwór", artist="Artysta", path="b.mp3")
        self.assertEqual(len(audit.find_duplicates([a, b])), 1)

    def test_same_file_twice_and_missing_duration_are_ignored(self):
        self.assertEqual(audit.find_duplicates([song("1", path="same.mp3"), song("2", path="same.mp3")]), [])
        self.assertEqual(audit.find_duplicates([song("1", duration=0), song("2", path="b.mp3", duration=0)]), [])

    def test_fake_flac_loses_to_a_real_mp3(self):
        fake = song("1", suffix="flac", bitrate=900, size=30_000_000, path="a.flac")
        real = song("2", suffix="mp3", bitrate=320, size=8_000_000, path="b.mp3")
        spectrum = {"a.flac": {"verdict": "fake", "source_kbps": 128}}
        self.assertEqual(audit.find_duplicates([fake, real])[0]["keep"], "1")                 # bez analizy widma FLAC wygrywa
        self.assertEqual(audit.find_duplicates([fake, real], spectrum)[0]["keep"], "2")        # z analizą wygrywa prawdziwy MP3

    def test_equal_quality_prefers_the_played_and_starred_copy(self):
        a = song("1", path="a.mp3")
        b = song("2", path="b.mp3", playCount=9, starred=True)
        self.assertEqual(audit.find_duplicates([a, b])[0]["keep"], "2")

    def test_groups_are_sorted_by_wasted_space_and_ids_are_stable(self):
        small = [song("1", "Mały", path="m1.mp3", size=1_000_000), song("2", "Mały", path="m2.mp3", size=1_000_000)]
        big = [song("3", "Duży", path="d1.mp3", size=9_000_000), song("4", "Duży", path="d2.mp3", size=9_000_000)]
        first = audit.find_duplicates(small + big)
        again = audit.find_duplicates(list(reversed(small + big)))
        self.assertEqual([g["id"] for g in first], [g["id"] for g in again])
        self.assertEqual([g["tracks"][0]["path"] for g in first][0][:1], "d")                 # największa strata pierwsza
        self.assertTrue(first[0]["id"].startswith("d-"))

    def test_three_copies_form_one_group(self):
        songs = [song(str(i), path=f"c{i}.mp3", duration=200 + i) for i in range(3)]
        groups = audit.find_duplicates(songs)
        self.assertEqual(len(groups), 1)
        self.assertEqual(len(groups[0]["tracks"]), 3)


class Covers(unittest.TestCase):
    def test_album_without_any_cover_is_reported(self):
        songs = [song("1", album="Bez", hasCoverArt=False, trackNumber=1), song("2", album="Bez", hasCoverArt=False, path="x/2.mp3"),
                 song("3", album="Z okładką")]
        found = audit.find_no_cover(songs)
        self.assertEqual(len(found), 1)
        self.assertEqual((found[0]["album"], found[0]["tracks"], found[0]["suggest"]), ("Bez", 2, "fetchart"))
        self.assertEqual(set(found[0]), {"id", "album", "artist", "albumId", "tracks", "suggest"})

    def test_one_track_with_art_is_enough(self):
        songs = [song("1", album="A", hasCoverArt=False), song("2", album="A", hasCoverArt=True, path="x/2.mp3")]
        self.assertEqual(audit.find_no_cover(songs), [])


class Tags(unittest.TestCase):
    def test_artist_spelling_variants_suggest_the_majority_with_diacritics(self):
        songs = [song("1", artist="Młody Matczak", path="a/1.mp3"), song("2", artist="Młody Matczak", path="a/2.mp3"),
                 song("3", artist="Mlody Matczak", path="a/3.mp3")]
        issues = [i for i in audit.build_audit(songs)["tag_issues"] if i["type"] == "artist_variant"]
        self.assertTrue(any(i["suggest"] == {"field": "artist", "from": "Mlody Matczak", "to": "Młody Matczak"} and i["items"] == ["3"]
                            for i in issues))

    def test_tie_prefers_the_accented_and_properly_cased_spelling(self):
        counter = {"Mlody Matczak": 1, "Młody Matczak": 1, "mlody matczak": 1}
        self.assertEqual(audit.canonical_spelling(counter), "Młody Matczak")
        self.assertEqual(audit.canonical_spelling({"AC DC": 2, "AC/DC": 2}), "AC/DC")

    def test_ampersand_and_case_variants(self):
        songs = [song("1", artist="Simon & Garfunkel", path="a/1.mp3"), song("2", artist="Simon and Garfunkel", path="a/2.mp3"),
                 song("3", artist="Simon & Garfunkel", path="a/3.mp3")]
        issues = audit.spelling_variants(songs, "artist", "artist", "Wykonawca")
        self.assertEqual([(i["suggest"]["from"], i["suggest"]["to"]) for i in issues], [("Simon and Garfunkel", "Simon & Garfunkel")])

    def test_separator_only_differences_get_no_automatic_fix(self):
        songs = [song("1", "Jeden", artist="David Guetta • Sia", path="a/1.mp3"), song("2", "Dwa", artist="David Guetta • Sia", path="a/2.mp3"),
                 song("3", "Trzy", artist="David Guetta, Sia", path="a/3.mp3"), song("4", "Cztery", artist="AC/DC", path="a/4.mp3"),
                 song("5", "Pięć", artist="AC DC", path="a/5.mp3"), song("6", "Sześć", artist="AC DC", path="a/6.mp3")]
        issues = audit.spelling_variants(songs, "artist", "artist", "Wykonawca")
        self.assertEqual(len(issues), 2)
        self.assertTrue(all(i["suggest"] is None and "separatora" in i["detail"] for i in issues))
        self.assertEqual(audit.build_audit(songs)["summary"]["fixable"], 0)

    def test_different_artists_are_not_variants(self):
        songs = [song("1", artist="Taco Hemingway"), song("2", artist="Taco Hemingway feat. Quebo", path="b.mp3")]
        self.assertEqual(audit.spelling_variants(songs, "artist", "artist", "Wykonawca"), [])

    def test_album_variants_are_checked_per_album_artist(self):
        songs = [song("1", artist="A", album="Wolność", path="a/1.mp3"), song("2", artist="A", album="Wolnosc", path="a/2.mp3"),
                 song("3", artist="A", album="Wolność", path="a/3.mp3"),
                 song("4", artist="B", album="Wolnosc", path="b/1.mp3")]
        issues = audit.spelling_variants(songs, "album", "album", "Album")
        self.assertEqual([(i["type"], i["suggest"]["field"], i["suggest"]["to"], i["items"]) for i in issues],
                         [("album_variant", "album", "Wolność", ["2"])])

    def test_unknown_values_have_no_suggestion(self):
        songs = [song("1", artist="Unknown Artist", path="u/1.mp3"), song("2", album="[unknown]", path="u/2.mp3"),
                 song("3", artist="", path="u/3.mp3")]
        issues = audit.find_unknown(songs)
        self.assertTrue(issues)
        self.assertTrue(all(i["type"] == "unknown_tag" and i["suggest"] is None for i in issues))

    def test_compilation_split_into_many_albums_suggests_various_artists(self):
        folder = "Składanka"
        songs = [song(str(i), artist=f"Artysta {i}", album="Hity", album_id=f"id{i}", path=f"{folder}/{i}.mp3") for i in range(4)]
        issues = audit.find_missing_albumartist(songs)
        self.assertEqual(len(issues), 1)
        self.assertEqual(issues[0]["type"], "missing_albumartist")
        self.assertEqual(issues[0]["suggest"], {"field": "albumartist", "from": "", "to": "Various Artists"})

    def test_split_with_different_album_artists_suggests_the_common_one(self):
        songs = [song(str(i), artist="Jeden", album="Płyta", album_id=f"id{i}", path=f"Jeden/Płyta/{i}.mp3", albumArtist=f"Jeden {i}")
                 for i in range(3)]
        issue = audit.find_missing_albumartist(songs)[0]
        self.assertEqual((issue["type"], issue["suggest"]["to"]), ("missing_albumartist", "Jeden"))
        self.assertIn("na 3 albumy", issue["detail"])

    def test_split_with_the_same_album_artist_gets_no_false_promise(self):
        songs = [song(str(i), album="Płyta", album_id=f"id{i}", path=f"A/Płyta/{i}.mp3") for i in range(5)]
        issue = audit.find_missing_albumartist(songs)[0]
        self.assertEqual((issue["type"], issue["suggest"]), ("album_variant", None))
        self.assertIn("na 5 albumów", issue["detail"])

    def test_polish_plural(self):
        self.assertEqual([audit.plural(n, "album", "albumy", "albumów") for n in (1, 2, 4, 5, 12, 22, 25)],
                         ["album", "albumy", "albumy", "albumów", "albumów", "albumy", "albumów"])

    def test_proper_albums_are_left_alone(self):
        songs = [song(str(i), path=f"A/Al/{i}.mp3") for i in range(5)]
        self.assertEqual(audit.find_missing_albumartist(songs), [])


class Build(unittest.TestCase):
    def test_shape_and_summary(self):
        songs = [song("1", suffix="flac", bitrate=900, path="A/Al/u.flac"), song("2", path="A/Si/u.mp3", album="Si", duration=200.5),
                 song("3", "Inny", album="Bez", hasCoverArt=False, path="A/Bez/3.mp3")]
        result = audit.build_audit(songs, now=1_800_000_000)
        self.assertEqual(result["v"], 1)
        self.assertEqual(set(result), {"v", "generated", "summary", "duplicates", "no_cover", "tag_issues"})
        self.assertEqual((result["summary"]["duplicates"], result["summary"]["no_cover"]), (1, 1))
        self.assertEqual(result["summary"]["fixable"], 2)
        self.assertEqual(result["duplicates"][0]["keep"], "1")

    def test_podcasts_and_missing_files_are_ignored(self):
        songs = [song("1", path="Podcasty/Audycja/1.mp3"), song("2", path="Podcasty/Audycja/2.mp3"),
                 song("3", missing=True, path="a/3.mp3"), song("4", path="a/4.mp3", missing=False)]
        result = audit.build_audit(songs)
        self.assertEqual(result["summary"]["songs"], 1)
        self.assertEqual(result["summary"]["duplicates"], 0)

    def test_lists_are_capped_but_the_summary_counts_everything(self):
        songs = [song(str(i), f"T{i}", path=f"a/{i}.mp3", album=f"Al{i}", hasCoverArt=False) for i in range(audit.LIST_CAP + 20)]
        result = audit.build_audit(songs)
        self.assertEqual(len(result["no_cover"]), audit.LIST_CAP)
        self.assertEqual(result["summary"]["no_cover"], audit.LIST_CAP + 20)

    def test_empty_library(self):
        result = audit.build_audit([])
        self.assertEqual(result["summary"], {"duplicates": 0, "no_cover": 0, "tag_issues": 0, "fixable": 0, "songs": 0})

    def test_find_issue(self):
        result = audit.build_audit([song("1", path="a/1.mp3"), song("2", path="a/2.mp3")])
        issue_id = result["duplicates"][0]["id"]
        self.assertEqual(audit.find_issue(result, issue_id)[0], "duplicate")
        self.assertEqual(audit.find_issue(result, "d-nie-ma"), (None, None))
        self.assertEqual(audit.find_issue(None, "x"), (None, None))


class DuplicatePlans(unittest.TestCase):
    def setUp(self):
        self.keep = song("1", suffix="flac", bitrate=900, path="A/Al/u.flac")
        self.lose = song("2", path="A/Si/u.mp3", album="Si", starred=True, rating=5)
        self.third = song("3", path="A/Co/u.mp3", album="Co", bitrate=128)
        self.issue = audit.find_duplicates([self.keep, self.lose, self.third])[0]
        self.live = {s["id"]: s for s in (self.keep, self.lose, self.third)}

    def test_annotations_and_playlists_move_before_the_trash(self):
        playlists = [{"id": "p1", "name": "Ulubione", "ids": ["2"]}, {"id": "p2", "name": "Inna", "ids": ["9"]},
                     {"id": "p3", "name": "Już ma", "ids": ["1", "3"]}]
        ops = [a["op"] for a in audit.plan_duplicate(self.issue, self.live, playlists)]
        self.assertEqual(ops, ["star", "rating", "playlist_add", "trash", "trash"])
        actions = audit.plan_duplicate(self.issue, self.live, playlists)
        self.assertEqual([a["playlist"] for a in actions if a["op"] == "playlist_add"], ["p1"])
        self.assertEqual({a["path"] for a in actions if a["op"] == "trash"}, {"A/Si/u.mp3", "A/Co/u.mp3"})
        self.assertNotIn("A/Al/u.flac", {a.get("path") for a in actions})

    def test_nothing_is_carried_when_the_kept_copy_already_has_it(self):
        self.live["1"].update(starred=True, rating=5)
        ops = [a["op"] for a in audit.plan_duplicate(self.issue, self.live, [])]
        self.assertEqual(ops, ["trash", "trash"])

    def test_at_most_five_files_per_fix(self):
        songs = [song(str(i), path=f"c{i}.mp3", duration=200 + i * 0.1, bitrate=100 + i) for i in range(9)]
        issue = audit.find_duplicates(songs)[0]
        actions = audit.plan_duplicate(issue, {s["id"]: s for s in songs}, [])
        self.assertEqual(len([a for a in actions if a["op"] == "trash"]), audit.MAX_TRASH_PER_FIX)

    def test_missing_kept_copy_or_copies_are_errors(self):
        with self.assertRaises(ValueError):
            audit.plan_duplicate(self.issue, {"2": self.lose}, [])
        with self.assertRaises(ValueError):
            audit.plan_duplicate(self.issue, {"1": self.keep}, [])

    def test_descriptions_are_polish_sentences_for_every_op(self):
        for action in audit.plan_duplicate(self.issue, self.live, [{"id": "p", "name": "Mix", "ids": ["2"]}]):
            text = audit.describe(action, trash_days=30)
            self.assertTrue(text.endswith((".", ")")) or "." in text, text)
        trash = next(a for a in audit.plan_duplicate(self.issue, self.live, []) if a["op"] == "trash")
        self.assertIn("30 dni", audit.describe(trash, 30))


class TagAndCoverPlans(unittest.TestCase):
    def test_only_files_that_still_have_the_old_value_are_changed(self):
        live = [song("1", artist="Mlody", path="a/1.mp3"), song("2", artist="Młody", path="a/2.mp3")]
        issue = {"suggest": {"field": "artist", "from": "Mlody", "to": "Młody"}}
        action = audit.plan_tags(issue, live)[0]
        self.assertEqual((action["files"], action["field"]), (["a/1.mp3"], "artist"))

    def test_albumartist_reads_the_album_artist_field(self):
        live = [song("1", artist="X", path="a/1.mp3", albumArtist="Stary")]
        action = audit.plan_tags({"suggest": {"field": "albumartist", "from": "Stary", "to": "Nowy"}}, live)[0]
        self.assertEqual(action["files"], ["a/1.mp3"])

    def test_rejects_unsafe_or_missing_suggestions(self):
        live = [song("1", path="a/1.mp3")]
        for suggest in (None, {"field": "title", "from": "a", "to": "b"}, {"field": "artist", "from": "Artysta", "to": ""},
                        {"field": "artist", "from": "Artysta", "to": "zły\nznak"}, {"field": "artist", "from": "Artysta", "to": "x" * 300}):
            with self.assertRaises(ValueError, msg=str(suggest)):
                audit.plan_tags({"suggest": suggest}, live)
        with self.assertRaises(ValueError):
            audit.plan_tags({"suggest": {"field": "artist", "from": "Zmieniony", "to": "X"}}, live)

    def test_tag_files_are_limited(self):
        live = [song(str(i), path=f"a/{i}.mp3") for i in range(60)]
        action = audit.plan_tags({"suggest": {"field": "artist", "from": "Artysta", "to": "Nowy"}}, live)[0]
        self.assertEqual(len(action["files"]), audit.MAX_TAG_FILES_PER_FIX)

    def test_cover_needs_a_single_album_folder(self):
        issue = {"album": "Al", "artist": "A"}
        ok = audit.plan_cover(issue, [song("1", path="A/Al/1.mp3"), song("2", path="A/Al/2.mp3")])
        self.assertEqual((ok[0]["op"], ok[0]["folder"]), ("cover", "A/Al"))
        with self.assertRaises(ValueError):
            audit.plan_cover(issue, [song("1", path="A/Al/1.mp3"), song("2", path="B/Al/2.mp3")])
        with self.assertRaises(ValueError):
            audit.plan_cover(issue, [song("1", path="1.mp3")])            # utwór luzem w katalogu głównym
        with self.assertRaises(ValueError):
            audit.plan_cover(issue, [])


class PathSafety(unittest.TestCase):
    def test_rejects_traversal_absolute_and_odd_paths(self):
        with tempfile.TemporaryDirectory() as folder:
            for bad in ("../x.mp3", "a/../../x.mp3", "/etc/passwd", "\\windows\\x", "C:\\x.mp3", "a\0b.mp3", "", ".", "./a.mp3", None):
                with self.assertRaises(ValueError, msg=repr(bad)):
                    audit.safe_rel(folder, bad)

    def test_accepts_normal_paths_even_if_they_do_not_exist_yet(self):
        with tempfile.TemporaryDirectory() as folder:
            path = audit.safe_rel(folder, "A/Album/utwór.mp3")
            self.assertEqual(path, Path(folder).resolve() / "A/Album/utwór.mp3")

    def test_rejects_symlink_escape(self):
        with tempfile.TemporaryDirectory() as outer:
            library, secret = Path(outer) / "lib", Path(outer) / "secret"
            library.mkdir()
            secret.mkdir()
            (secret / "x.mp3").write_bytes(b"x")
            os.symlink(secret, library / "link")
            with self.assertRaises(ValueError):
                audit.safe_rel(library, "link/x.mp3")

    def test_tag_value_rules(self):
        self.assertTrue(audit.valid_tag_value("Młody Matczak"))
        for bad in ("", None, "a\nb", "x" * 201):
            self.assertFalse(audit.valid_tag_value(bad))


if __name__ == "__main__":
    unittest.main()
