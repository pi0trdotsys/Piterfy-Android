import os
import sys
import unittest
from datetime import date
from pathlib import Path
from unittest import mock


def load_discover():
    sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))  # report_formatter
    import discover
    return discover


def response(user, *files, slot=True, queue=0):
    return {"username": user, "hasFreeUploadSlot": slot, "queueLength": queue, "uploadSpeed": 1000, "files": list(files)}


def sfile(name, ext, bitrate=None, length=200, size=8_000_000):
    return {"filename": f"Muzyka\\Artysta\\{name}.{ext}", "extension": ext, "bitRate": bitrate, "length": length, "size": size}


class FileOptions(unittest.TestCase):
    """file_options z nowymi, opcjonalnymi kluczami kandydata (upgrade jakości) — bez nich zachowuje się jak dotąd."""

    @classmethod
    def setUpClass(cls):
        cls.d = load_discover()

    def cand(self, **extra):
        return {"artist": "Artysta", "title": "Utwór", "duration": 200.0, **extra}

    def responses(self):
        return [response("flac", sfile("Utwór", "flac", length=200, size=30_000_000)),
                response("mp3-320", sfile("Utwór", "mp3", bitrate=320, length=200)),
                response("mp3-256", sfile("Utwór", "mp3", bitrate=256, length=200)),
                response("mp3-192", sfile("Utwór", "mp3", bitrate=192, length=200)),
                response("inna-dlugosc", sfile("Utwór", "mp3", bitrate=320, length=214))]

    def users(self, options):
        return {o["user"] for o in options}

    def test_default_behaviour_is_unchanged(self):
        options = self.d.file_options(self.responses(), self.cand())
        self.assertEqual(self.users(options), {"flac", "mp3-320", "mp3-256", "inna-dlugosc"})      # 192 < MIN_BITRATE, 214 s mieści się w ±15 s

    def test_options_carry_bitrate_and_length(self):
        option = next(o for o in self.d.file_options(self.responses(), self.cand()) if o["user"] == "mp3-320")
        self.assertEqual((option["bitrate"], option["length"], option["ext"]), (320, 200, "mp3"))

    def test_overrides(self):
        options = self.d.file_options(self.responses(), self.cand(formats=["mp3"], min_bitrate=300, len_tol=3))
        self.assertEqual(self.users(options), {"mp3-320"})
        self.assertEqual(self.users(self.d.file_options(self.responses(), self.cand(min_bitrate=0, formats=["mp3"], len_tol=3))),
                         {"mp3-320", "mp3-256", "mp3-192"})


class CarriedPlays(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.d = load_discover()

    def review(self, plays, carried, starred=False):
        d = self.d

        class Nd:
            def call(self, endpoint, **params):
                return {"song": {"id": "s", "playCount": plays, "userRating": 0, "starred": "2026-01-01" if starred else None}}

            def real_path(self, song_id):
                raise RuntimeError("brak pliku")

        entry = {"artist": "A", "title": "T", "status": "done", "date": date.today().isoformat(), "song_id": "s"}
        if carried:
            entry["carried_plays"] = carried
        with mock.patch.object(d, "load_spectrum", return_value={}):
            liked, trashed, fakes = d.review_discoveries(Nd(), {"k": entry})
        return entry, liked

    def test_carried_plays_count_towards_liked(self):
        entry, liked = self.review(plays=0, carried=4)
        self.assertEqual(entry["verdict"], "liked")
        self.assertEqual(entry["plays"], 4)
        self.assertEqual(len(liked), 1)

    def test_without_carried_plays_nothing_changes(self):
        entry, liked = self.review(plays=0, carried=0)
        self.assertNotIn("verdict", entry)
        self.assertNotIn("plays", entry)

    def test_carried_plays_add_to_new_ones(self):
        entry, _ = self.review(plays=1, carried=2)
        self.assertEqual((entry["plays"], entry["verdict"]), (3, "liked"))


class Cli(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.d = load_discover()

    def test_flag_dry_run_and_yes(self):
        d = self.d
        for argv, execute in ((["discover.py", "--quality-upgrade"], False), (["discover.py", "--quality-upgrade", "--yes"], True)):
            with mock.patch.object(sys, "argv", argv), mock.patch.object(d, "load_state", return_value={}), \
                    mock.patch.object(d, "save_state") as save, mock.patch.object(d.upgrade_run, "report") as report:
                d.main()
            report.assert_called_once()
            self.assertEqual(report.call_args.kwargs["execute"], execute)
            self.assertEqual(save.called, execute)

    def test_report_is_a_dry_run_that_never_touches_soulseek(self):
        d = self.d
        songs = [{"id": "1", "title": "Ulubiony", "artist": "Artysta", "album": "A", "suffix": "mp3", "bitRate": 128, "duration": 200,
                  "starred": True, "playCount": 9, "path": "Artysta/A/Ulubiony.mp3", "libraryPath": str(d.MUSIC_DIR)},
                 {"id": "2", "title": "Dobry", "artist": "Artysta", "album": "A", "suffix": "mp3", "bitRate": 320, "duration": 200,
                  "starred": True, "path": "Artysta/A/Dobry.mp3", "libraryPath": str(d.MUSIC_DIR)}]
        lines = []
        with mock.patch.object(d, "Navidrome", return_value=object()), mock.patch.object(d, "Slskd", side_effect=AssertionError("Soulseek!")), \
                mock.patch.object(d, "all_native_songs", return_value=songs), mock.patch.object(d, "load_spectrum", return_value={}):
            result = d.upgrade_run.report({}, execute=False, out=lines.append)
        text = "\n".join(lines)
        self.assertEqual(result["candidates"], 1)
        self.assertIn("WYŁĄCZONY", text)                                   # domyślnie wyłączone
        self.assertIn("Artysta — Ulubiony", text)
        self.assertIn("zapytania w Soulseek", text)
        self.assertIn("To tylko podgląd", text)
        self.assertNotIn("Dobry", text)

    def test_refresh_does_nothing_unless_enabled(self):
        d = self.d
        with mock.patch.dict(os.environ, {}, clear=False), mock.patch.object(d.upgrade_run, "build_ctx") as build:
            os.environ.pop("DISCOVER_UPGRADE", None)
            d.upgrade_run.refresh({}, force=True)
        build.assert_not_called()

    def test_refresh_runs_once_when_enabled_and_survives_errors(self):
        d = self.d
        state = {}
        with mock.patch.dict(os.environ, {"DISCOVER_UPGRADE": "1"}), mock.patch.object(d.upgrade_run, "build_ctx", side_effect=RuntimeError("boom")), \
                mock.patch.object(d, "log"):
            d.upgrade_run.refresh(state, force=True)                        # błąd nie wychodzi na zewnątrz
        self.assertIn("quality_upgrade_checked", state)
        self.assertLess(state["quality_upgrade_checked"], 10 ** 12)


if __name__ == "__main__":
    unittest.main()
