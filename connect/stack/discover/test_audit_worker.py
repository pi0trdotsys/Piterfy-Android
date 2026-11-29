import hashlib
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "beets"))
import audit  # noqa: E402
import audit_worker as aw  # noqa: E402

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 6000
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 6000


class FakeBackend:
    """Tagi i obrazy w pamięci (prawdziwy `mediafile` jest tylko w kontenerze beets)."""

    def __init__(self):
        self.tags, self.images, self.fail_write = {}, {}, set()

    def read(self, path, field):
        return self.tags.get(Path(path), {}).get(field, "")

    def write(self, path, field, value):
        if Path(path) in self.fail_write:
            raise OSError("zapis niemożliwy")
        self.tags.setdefault(Path(path), {})[field] = value

    def image(self, path):
        return self.images.get(Path(path))


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name).resolve()
        self.music, self.bridge = root / "music", root / "audit"
        (self.music / "A" / "Al").mkdir(parents=True)
        self.backend = FakeBackend()
        self.fetched = []
        self.responses = {}
        self.worker = aw.Worker(self.music, self.bridge, log=lambda m: None, backend=self.backend, fetch=self.fetch)

    def tearDown(self):
        self.tmp.cleanup()

    def fetch(self, url, timeout=15, limit=aw.IMAGE_LIMIT):
        self.fetched.append(url)
        for prefix, body in self.responses.items():
            if url.startswith(prefix):
                if isinstance(body, Exception):
                    raise body
                return body
        raise OSError("brak sieci")

    def file(self, rel, **tags):
        path = self.music / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"audio")
        self.backend.tags[path] = dict(tags)
        return path


class Tags(Base):
    def test_changes_only_files_with_the_old_value_and_keeps_a_backup(self):
        a = self.file("A/Al/1.mp3", artist="Mlody")
        b = self.file("A/Al/2.mp3", artist="Mlody")
        c = self.file("A/Al/3.mp3", artist="Ktoś inny")
        out = self.worker.handle({"op": "tags", "token": "tok12345", "field": "artist", "from": "Mlody", "to": "Młody",
                                  "files": ["A/Al/1.mp3", "A/Al/2.mp3", "A/Al/3.mp3"]})
        self.assertEqual((out["ok"], out["changed"], out["skipped"]), (True, 2, 1))
        self.assertEqual([self.backend.read(p, "artist") for p in (a, b, c)], ["Młody", "Młody", "Ktoś inny"])
        backup = json.loads((self.bridge / "backup" / "tok12345.json").read_text(encoding="utf-8"))
        self.assertEqual([(e["old"], e["new"], e["done"]) for e in backup["files"]], [("Mlody", "Młody", True)] * 2)

    def test_restore_brings_back_old_values_but_not_over_later_edits(self):
        a = self.file("A/Al/1.mp3", artist="Mlody")
        b = self.file("A/Al/2.mp3", artist="Mlody")
        self.worker.handle({"op": "tags", "token": "tok12345", "field": "artist", "from": "Mlody", "to": "Młody",
                            "files": ["A/Al/1.mp3", "A/Al/2.mp3"]})
        self.backend.tags[b]["artist"] = "Ręcznie poprawione"
        out = self.worker.handle({"op": "restore_tags", "token": "tok12345"})
        self.assertEqual((out["ok"], out["restored"], out["skipped"]), (True, 1, 1))
        self.assertEqual((self.backend.read(a, "artist"), self.backend.read(b, "artist")), ("Mlody", "Ręcznie poprawione"))
        self.assertFalse((self.bridge / "backup" / "tok12345.json").exists())
        again = self.worker.handle({"op": "restore_tags", "token": "tok12345"})
        self.assertFalse(again["ok"])

    def test_a_failed_write_is_reported_and_the_rest_still_changes(self):
        a = self.file("A/Al/1.mp3", album="Stary")
        b = self.file("A/Al/2.mp3", album="Stary")
        self.backend.fail_write.add(a)
        out = self.worker.handle({"op": "tags", "token": "tok12345", "field": "album", "from": "Stary", "to": "Nowy",
                                  "files": ["A/Al/1.mp3", "A/Al/2.mp3"]})
        self.assertEqual((out["changed"], len(out["errors"])), (1, 1))
        self.assertEqual(self.backend.read(b, "album"), "Nowy")
        backup = json.loads((self.bridge / "backup" / "tok12345.json").read_text(encoding="utf-8"))
        self.assertEqual(sorted(e["done"] for e in backup["files"]), [False, True])          # cofnięcie dotknie tylko zmienionych

    def test_rejects_paths_outside_the_library_and_bad_requests(self):
        outside = Path(self.tmp.name).resolve() / "poza.mp3"
        outside.write_bytes(b"x")
        self.backend.tags[outside] = {"artist": "X"}
        for rel in ("../poza.mp3", "/etc/passwd", "A/../../poza.mp3"):
            out = self.worker.handle({"op": "tags", "token": "tok12345", "field": "artist", "from": "X", "to": "Y", "files": [rel]})
            self.assertEqual(out["changed"], 0, rel)
            self.assertEqual(self.backend.read(outside, "artist"), "X")
        bad = [{"op": "tags", "token": "tok12345", "field": "title", "from": "a", "to": "b", "files": ["A/Al/1.mp3"]},
               {"op": "tags", "token": "../zly", "field": "artist", "from": "a", "to": "b", "files": ["A/Al/1.mp3"]},
               {"op": "tags", "token": "tok12345", "field": "artist", "from": "a", "to": "", "files": ["A/Al/1.mp3"]},
               {"op": "tags", "token": "tok12345", "field": "artist", "from": "a", "to": "b", "files": []},
               {"op": "tags", "token": "tok12345", "field": "artist", "from": "a", "to": "b", "files": ["x"] * 51},
               {"op": "restore_tags", "token": "../../etc/passwd"}, {"op": "nic"}]
        for request in bad:
            self.assertFalse(self.worker.handle(request)["ok"], request)

    def test_unreadable_files_are_skipped_not_fatal(self):
        self.file("A/Al/2.mp3", artist="Mlody")
        out = self.worker.handle({"op": "tags", "token": "tok12345", "field": "artist", "from": "Mlody", "to": "Młody",
                                  "files": ["A/Al/nie-ma.mp3", "A/Al/2.mp3"]})
        self.assertEqual((out["changed"], len(out["errors"])), (1, 1))


class Covers(Base):
    def itunes(self, artist="Artysta", album="Album"):
        return json.dumps({"results": [{"collectionName": album, "artistName": artist,
                                        "artworkUrl100": "https://is1.mzstatic.com/x/100x100bb.jpg"}]}).encode()

    def test_cover_from_itunes_is_saved_next_to_the_tracks(self):
        self.file("A/Al/1.mp3")
        self.responses = {"https://itunes.apple.com/search": self.itunes(), "https://is1.mzstatic.com/x/1200x1200bb.jpg": JPEG}
        out = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "Artysta", "album": "Album", "songs": ["A/Al/1.mp3"]})
        self.assertEqual((out["ok"], out["source"], out["file"], out["created"]), (True, "itunes", "A/Al/cover.jpg", True))
        self.assertEqual((self.music / "A/Al/cover.jpg").read_bytes(), JPEG)
        self.assertEqual(out["sha256"], hashlib.sha256(JPEG).hexdigest())
        self.assertTrue(any("1200x1200bb" in u for u in self.fetched))          # prosimy o dużą wersję

    def test_wrong_artist_or_album_is_not_accepted(self):
        self.file("A/Al/1.mp3")
        self.responses = {"https://itunes.apple.com/search": self.itunes(artist="Zupełnie ktoś inny", album="Inny album"),
                          "https://api.deezer.com/search/album": json.dumps({"data": []}).encode()}
        out = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "Artysta", "album": "Album", "songs": []})
        self.assertFalse(out["ok"])
        self.assertFalse((self.music / "A/Al/cover.jpg").exists())

    def test_falls_back_to_deezer_when_itunes_fails(self):
        self.file("A/Al/1.mp3")
        deezer = json.dumps({"data": [{"title": "Album", "artist": {"name": "Artysta"}, "cover_xl": "https://cdn.deezer/cover.jpg"}]})
        self.responses = {"https://itunes.apple.com/search": OSError("tymczasowo"), "https://api.deezer.com/search/album": deezer.encode(),
                          "https://cdn.deezer/cover.jpg": PNG}
        out = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "Artysta", "album": "Album", "songs": []})
        self.assertEqual((out["ok"], out["source"], out["file"]), (True, "deezer", "A/Al/cover.png"))

    def test_embedded_art_is_preferred_over_the_network(self):
        path = self.file("A/Al/1.mp3")
        self.backend.images[path] = (JPEG, ".jpg")
        out = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "A", "album": "B", "songs": ["A/Al/1.mp3"]})
        self.assertEqual((out["source"], out["created"]), ("embedded", True))
        self.assertEqual(self.fetched, [])

    def test_existing_cover_is_never_overwritten(self):
        self.file("A/Al/1.mp3")
        (self.music / "A/Al/folder.jpg").write_bytes(b"cudza okladka")
        out = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "A", "album": "B", "songs": []})
        self.assertEqual((out["ok"], out["source"], out["created"]), (True, "exists", False))
        self.assertEqual((self.music / "A/Al/folder.jpg").read_bytes(), b"cudza okladka")
        self.assertFalse((self.music / "A/Al/cover.jpg").exists())

    def test_non_images_and_tiny_files_are_rejected(self):
        self.file("A/Al/1.mp3")
        self.responses = {"https://itunes.apple.com/search": self.itunes(), "https://is1.mzstatic.com/": b"<html>nie obraz</html>" * 500}
        self.assertFalse(self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "Artysta", "album": "Album", "songs": []})["ok"])
        self.assertEqual(aw.sniff_image(b"GIF89a"), None)
        self.assertEqual(aw.sniff_image(JPEG), ".jpg")
        self.assertEqual(aw.sniff_image(PNG), ".png")
        self.assertEqual(aw.sniff_image(b"RIFF\0\0\0\0WEBPxxxx"), ".webp")

    def test_folder_outside_library_is_refused(self):
        self.assertFalse(self.worker.handle({"op": "cover", "folder": "../", "artist": "A", "album": "B", "songs": []})["ok"])
        self.assertFalse(self.worker.handle({"op": "cover", "folder": "A/nie-ma", "artist": "A", "album": "B", "songs": []})["ok"])

    def test_undo_removes_only_the_unchanged_cover_we_added(self):
        self.file("A/Al/1.mp3")
        self.responses = {"https://itunes.apple.com/search": self.itunes(), "https://is1.mzstatic.com/": JPEG}
        made = self.worker.handle({"op": "cover", "folder": "A/Al", "artist": "Artysta", "album": "Album", "songs": []})
        target = self.music / made["file"]
        target.write_bytes(JPEG + b"zmieniona")
        self.assertFalse(self.worker.handle({"op": "undo_cover", "file": made["file"], "sha256": made["sha256"]})["ok"])
        self.assertTrue(target.exists())
        target.write_bytes(JPEG)
        out = self.worker.handle({"op": "undo_cover", "file": made["file"], "sha256": made["sha256"]})
        self.assertEqual((out["ok"], out["removed"]), (True, True))
        self.assertFalse(target.exists())
        self.assertFalse(self.worker.handle({"op": "undo_cover", "file": "A/Al/1.mp3", "sha256": "x"})["ok"])    # to nie okładka

    def test_cover_candidates_parse_both_services(self):
        self.responses = {"https://itunes.apple.com/search": self.itunes(),
                          "https://api.deezer.com/search/album": json.dumps({"data": [{"title": "Album", "artist": {"name": "Artysta"},
                                                                                       "cover_xl": "https://cdn/c.jpg"}]}).encode()}
        found = aw.cover_candidates("Artysta", "Album", self.fetch)
        self.assertEqual([name for name, _ in found], ["itunes", "deezer"])
        self.assertIn("1200x1200bb", found[0][1])


class Bridge(Base):
    def test_submit_and_step_roundtrip(self):
        self.file("A/Al/1.mp3", artist="Mlody")
        out = aw.submit(self.bridge, {"op": "tags", "token": "tok12345", "field": "artist", "from": "Mlody", "to": "Młody",
                                      "files": ["A/Al/1.mp3"]}, timeout=5, sleep=lambda s: self.worker.step())
        self.assertEqual((out["ok"], out["changed"]), (True, 1))
        self.assertEqual(list((self.bridge / "queue").glob("*")), [])          # prośba i odpowiedź posprzątane

    def test_submit_times_out_with_pending(self):
        clock = {"t": 1000.0}

        def sleep(seconds):
            clock["t"] += seconds
        out = aw.submit(self.bridge, {"op": "nic"}, timeout=2, now=lambda: clock["t"], sleep=sleep)
        self.assertTrue(out["pending"])
        self.assertTrue(out["request"])

    def test_old_and_broken_requests_are_dropped(self):
        folder = self.bridge / "queue"
        folder.mkdir(parents=True)
        (folder / "stara.req").write_text(json.dumps({"op": "tags", "at": 1}), encoding="utf-8")
        (folder / "zepsuta.req").write_text("{nie json", encoding="utf-8")
        (folder / "lista.req").write_text("[1,2]", encoding="utf-8")
        self.assertFalse(self.worker.step())
        self.assertEqual(list(folder.glob("*.req")), [])

    def test_prune_removes_stale_responses_and_old_backups(self):
        queue, backup = self.bridge / "queue", self.bridge / "backup"
        queue.mkdir(parents=True)
        backup.mkdir(parents=True)
        old_response, fresh_response = queue / "a.res", queue / "b.res"
        old_backup, fresh_backup = backup / "a.json", backup / "b.json"
        for path in (old_response, fresh_response, old_backup, fresh_backup):
            path.write_text("{}", encoding="utf-8")
        long_ago = time.time() - 100 * 24 * 3600
        for path in (old_response, old_backup):
            os.utime(path, (long_ago, long_ago))
        self.worker.prune()
        self.assertEqual((old_response.exists(), fresh_response.exists(), old_backup.exists(), fresh_backup.exists()),
                         (False, True, False, True))


class Locking(unittest.TestCase):
    def test_lock_is_exclusive_and_released(self):
        with tempfile.TemporaryDirectory() as folder:
            first = aw.Lock(folder)
            self.assertTrue(first.acquire())
            self.assertFalse(aw.Lock(folder).acquire())
            with self.assertRaises(BlockingIOError):
                with aw.Lock(folder):
                    pass
            first.release()
            with aw.Lock(folder):
                pass
            self.assertFalse((Path(folder) / "lock").exists())

    def test_stale_lock_is_taken_over(self):
        with tempfile.TemporaryDirectory() as folder:
            lock = Path(folder) / "lock"
            lock.write_text("{}", encoding="utf-8")
            old = time.time() - aw.LOCK_STALE_S - 5
            os.utime(lock, (old, old))
            self.assertTrue(aw.Lock(folder).acquire())

    def test_only_one_of_many_threads_gets_the_lock(self):
        with tempfile.TemporaryDirectory() as folder:
            winners, barrier = [], threading.Barrier(8)

            def run():
                barrier.wait()
                lock = aw.Lock(folder)
                if lock.acquire():
                    winners.append(lock)
            threads = [threading.Thread(target=run) for _ in range(8)]
            for t in threads:
                t.start()
            for t in threads:
                t.join()
            self.assertEqual(len(winners), 1)


class Agreement(unittest.TestCase):
    """safe_rel po stronie discovera i po stronie beets muszą odrzucać to samo."""

    BAD = ["../x", "a/../../x", "/etc/passwd", "\\x", "C:\\x", "a\0b", "", ".", "./a", "..", "a/..", None]
    GOOD = ["A/B/c.mp3", "Młody/Płyta/utwór.flac", "a b/c d.mp3"]

    def test_same_verdicts(self):
        with tempfile.TemporaryDirectory() as folder:
            for rel in self.BAD:
                with self.assertRaises(ValueError, msg=repr(rel)):
                    audit.safe_rel(folder, rel)
                with self.assertRaises(ValueError, msg=repr(rel)):
                    aw.safe_rel(folder, rel)
            for rel in self.GOOD:
                self.assertEqual(audit.safe_rel(folder, rel), aw.safe_rel(folder, rel))

    def test_token_and_value_rules(self):
        for ok in ("abcdefgh", "A-b_c-1234567890"):
            self.assertTrue(aw.valid_token(ok))
        for bad in ("short", "../../x", "a b c d e f g h", "x" * 65, None, ""):
            self.assertFalse(aw.valid_token(bad))


if __name__ == "__main__":
    unittest.main()
