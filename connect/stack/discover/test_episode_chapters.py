import json
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import episode_chapters as ec
import podcasts as pc

TAGS = {"title": "Odcinek", "album": "Audycja", "artist": "Autor", "albumartist": "Autor", "track": 3, "date": "2026", "genre": "Podcast",
        "comment": "opis"}


def sync(n):
    return pc.syncsafe(n)


def frame(frame_id, payload, major):
    size = len(payload).to_bytes(4, "big") if major == 3 else sync(len(payload))
    return frame_id.encode() + size + b"\0\0" + payload


def text_frame(frame_id, text, major, encoding=3):
    data = {0: text.encode("latin-1", "replace"), 1: b"\xff\xfe" + text.encode("utf-16-le"), 2: text.encode("utf-16-be"),
            3: text.encode("utf-8")}[encoding]
    return frame(frame_id, bytes([encoding]) + data, major)


def chap(element, start_ms, end_ms, title, major, encoding=3):
    body = element.encode() + b"\0" + start_ms.to_bytes(4, "big") + end_ms.to_bytes(4, "big") + b"\xff" * 8
    sub = text_frame("TIT2", title, major, encoding) if title is not None else b""
    return frame("CHAP", body + sub, major)


def tag(major, frames, flags=0):
    body = b"".join(frames)
    return b"ID3" + bytes([major, 0, flags]) + sync(len(body)) + body


class Id3(unittest.TestCase):
    def test_reads_chapters_from_both_versions(self):
        for major in (3, 4):
            rows = ec.parse_id3_chapters(tag(major, [
                text_frame("TIT2", "Odcinek", major),
                chap("ch1", 0, 60_000, "Wstęp", major), chap("ch2", 60_000, 0xFFFFFFFF, "Rozmowa", major)]))
            self.assertEqual([(r["start"], r["end"], r["title"]) for r in rows], [(0.0, 60.0, "Wstęp"), (60.0, None, "Rozmowa")], major)

    def test_title_encodings(self):
        for encoding in (0, 1, 2, 3):
            rows = ec.parse_id3_chapters(tag(4, [chap("c", 5000, 9000, "Sponsor", 4, encoding)]))
            self.assertEqual(rows[0]["title"], "Sponsor", encoding)

    def test_polish_title_in_utf8_and_utf16(self):
        for encoding in (1, 2, 3):
            self.assertEqual(ec.parse_id3_chapters(tag(4, [chap("c", 0, 5000, "Żółć i gęś", 4, encoding)]))[0]["title"], "Żółć i gęś")

    def test_chapter_without_title_is_kept_with_empty_title(self):
        self.assertEqual(ec.parse_id3_chapters(tag(4, [chap("c", 1000, 2000, None, 4)]))[0]["title"], "")

    def test_unsupported_or_broken_tags_give_nothing(self):
        self.assertEqual(ec.parse_id3_chapters(b""), [])
        self.assertEqual(ec.parse_id3_chapters(b"RIFFxxxxxxxxxxxx"), [])
        self.assertEqual(ec.parse_id3_chapters(tag(2, [chap("c", 0, 1, "x", 4)])), [])
        self.assertEqual(ec.parse_id3_chapters(tag(4, [chap("c", 0, 1, "x", 4)], flags=0x80)), [])   # desynchronizacja
        self.assertEqual(ec.parse_id3_chapters(tag(4, [chap("c", 0, 1, "x", 4)])[:-6]), [])           # urwana ramka

    def test_frames_other_than_chap_are_ignored(self):
        self.assertEqual(ec.parse_id3_chapters(tag(4, [text_frame("TIT2", "Odcinek", 4)])), [])

    def test_survives_write_mp3_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            src, dst = Path(tmp) / "src.mp3", Path(tmp) / "dst.mp3"
            old = tag(3, [text_frame("TIT2", "Stary", 3), chap("c1", 0, 30_000, "Intro", 3), chap("c2", 30_000, 90_000, "Reklama", 3)])
            src.write_bytes(old + b"\xff\xfb\x90\x00" * 400)
            pc.write_mp3(src, dst, TAGS)
            rows = ec.read_id3_chapters(dst)
            self.assertEqual([(r["start"], r["title"]) for r in rows], [(0.0, "Intro"), (30.0, "Reklama")])

    def test_read_id3_chapters_handles_missing_and_plain_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            self.assertEqual(ec.read_id3_chapters(Path(tmp) / "nie-ma.mp3"), [])
            plain = Path(tmp) / "p.mp3"
            plain.write_bytes(b"\xff\xfb\x90\x00" * 50)
            self.assertEqual(ec.read_id3_chapters(plain), [])


class Json(unittest.TestCase):
    def test_podcasting_2_json(self):
        rows = ec.parse_json_chapters(json.dumps({"version": "1.2.0", "chapters": [
            {"startTime": 0, "title": "Start"}, {"startTime": 125.5, "title": "Temat", "endTime": 300},
            {"startTime": 400, "title": "Ukryty", "toc": False}, {"startTime": "zły"}, "śmieć"]}))
        self.assertEqual([(r["start"], r["title"], r["end"]) for r in rows], [(0.0, "Start", None), (125.5, "Temat", 300.0)])

    def test_bytes_bom_list_and_garbage(self):
        self.assertEqual(len(ec.parse_json_chapters(b"\xef\xbb\xbf" + json.dumps([{"startTime": 1, "title": "a"}]).encode())), 1)
        self.assertEqual(ec.parse_json_chapters("nie json"), [])
        self.assertEqual(ec.parse_json_chapters({"chapters": "x"}), [])

    def test_feed_chapters_from_rss_item(self):
        item = ET.fromstring('<item xmlns:podcast="https://podcastindex.org/namespace/1.0">'
                             '<podcast:chapters url="https://x.pl/c.json" type="application/json+chapters"/></item>')
        self.assertEqual(ec.feed_chapters(item), {"url": "https://x.pl/c.json", "type": "application/json+chapters"})
        self.assertIsNone(ec.feed_chapters(ET.fromstring("<item/>")))
        bad = ET.fromstring('<item xmlns:podcast="https://podcastindex.org/namespace/1.0"><podcast:chapters url="ftp://x"/></item>')
        self.assertIsNone(ec.feed_chapters(bad))

    def test_parse_feed_adds_chapters(self):
        xml = ('<rss xmlns:podcast="https://podcastindex.org/namespace/1.0"><channel><title>S</title><item><title>E1</title>'
               '<pubDate>Mon, 02 Mar 2026 10:00:00 GMT</pubDate><guid>g1</guid><enclosure url="https://x.pl/a.mp3" length="1"/>'
               '<podcast:chapters url="https://x.pl/c.json" type="application/json+chapters"/></item></channel></rss>')
        episode = pc.parse_feed(xml.encode())["episodes"][0]
        self.assertEqual(episode["chapters"]["url"], "https://x.pl/c.json")


class Normalise(unittest.TestCase):
    def test_sorts_fills_ends_and_titles(self):
        rows = ec.normalise([{"start": 120, "title": "B"}, {"start": 0, "title": ""}, {"start": 60, "title": "  A   a  "}], duration=300)
        self.assertEqual(rows, [{"start": 0.0, "title": "Rozdział 1", "end": 60.0}, {"start": 60.0, "title": "A a", "end": 120.0},
                                {"start": 120.0, "title": "B", "end": 300.0}])

    def test_last_chapter_end_is_none_without_duration_or_uses_explicit_end(self):
        self.assertIsNone(ec.normalise([{"start": 0, "title": "x"}])[0]["end"])
        self.assertEqual(ec.normalise([{"start": 0, "title": "x", "end": 90}])[0]["end"], 90.0)
        self.assertEqual(ec.normalise([{"start": 0, "title": "x", "end": 900}], duration=100)[0]["end"], 100.0)

    def test_drops_bad_duplicate_and_out_of_range_chapters(self):
        rows = ec.normalise([{"start": -5, "title": "ujemny"}, {"start": "x", "title": "zły"}, {"start": 10, "title": "pierwszy"},
                             {"start": 10.2, "title": "duplikat"}, {"start": 500, "title": "za końcem"}], duration=100)
        self.assertEqual([r["title"] for r in rows], ["pierwszy"])

    def test_empty_and_limits(self):
        self.assertEqual(ec.normalise(None), [])
        many = ec.normalise([{"start": i * 10, "title": "t" * 400} for i in range(500)])
        self.assertEqual(len(many), ec.MAX_CHAPTERS)
        self.assertEqual(len(many[0]["title"]), ec.MAX_TITLE)


class Sidecar(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music, self.folder = Path(self.tmp.name) / "music", Path(self.tmp.name) / "chapters"
        (self.music / "Podcasty" / "A").mkdir(parents=True)
        self.rel = "Podcasty/A/odc.mp3"
        (self.music / self.rel).write_bytes(b"\xff\xfb\x90\x00" * 100)

    def tearDown(self):
        self.tmp.cleanup()

    def test_after_download_saves_rss_chapters_and_chapters_for_reads_them(self):
        payload = json.dumps({"chapters": [{"startTime": 0, "title": "Start"}, {"startTime": 90, "title": "Sponsor"}]}).encode()
        count = ec.after_download({"chapters": {"url": "https://x.pl/c.json"}}, self.rel, self.music, self.folder, lambda *_: None,
                                  fetcher=lambda url: payload)
        self.assertEqual(count, 2)
        rows = ec.chapters_for(self.music, self.rel, self.folder, duration=200)
        self.assertEqual([(r["start"], r["title"], r["end"]) for r in rows], [(0.0, "Start", 90.0), (90.0, "Sponsor", 200.0)])

    def test_file_chapters_win_and_rss_is_not_fetched(self):
        (self.music / self.rel).write_bytes(tag(4, [chap("c", 0, 10_000, "Z pliku", 4)]) + b"\xff\xfb\x90\x00" * 100)
        called = []
        count = ec.after_download({"chapters": {"url": "https://x.pl/c.json"}}, self.rel, self.music, self.folder, lambda *_: None,
                                  fetcher=lambda url: called.append(url) or b"{}")
        self.assertEqual((count, called), (0, []))
        self.assertEqual(ec.chapters_for(self.music, self.rel, self.folder)[0]["title"], "Z pliku")

    def test_after_download_never_raises(self):
        def boom(url):
            raise OSError("sieć")
        logs = []
        self.assertEqual(ec.after_download({"chapters": {"url": "https://x"}}, self.rel, self.music, self.folder, logs.append, fetcher=boom), 0)
        self.assertEqual(ec.after_download({"chapters": {"url": "https://x"}}, self.rel, self.music, self.folder, print,
                                           fetcher=lambda u: b"to nie json"), 0)
        self.assertEqual(ec.after_download({}, self.rel, self.music, self.folder), 0)
        self.assertTrue(logs)

    def test_chapters_for_missing_file_or_no_chapters(self):
        self.assertEqual(ec.chapters_for(self.music, "Podcasty/A/nie-ma.mp3", self.folder), [])
        self.assertEqual(ec.chapters_for(self.music, self.rel, self.folder), [])


class Backfill(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music, self.folder = Path(self.tmp.name) / "music", Path(self.tmp.name) / "chapters"
        (self.music / "Podcasty" / "A").mkdir(parents=True)
        for n in (1, 2, 3):
            (self.music / f"Podcasty/A/{n}.mp3").write_bytes(b"\xff\xfb\x90\x00" * (10 + n))
        self.seen = {f"g{n}": {"status": "done", "file": f"Podcasty/A/{n}.mp3"} for n in (1, 2, 3)}
        self.feed = [{"guid": f"g{n}", "chapters": {"url": f"https://x.pl/{n}.json"}} for n in (1, 2, 3)]
        self.payload = json.dumps({"chapters": [{"startTime": 0, "title": "A"}, {"startTime": 50, "title": "B"}]}).encode()

    def tearDown(self):
        self.tmp.cleanup()

    def test_fetches_missing_chapters_once(self):
        calls = []
        fetcher = lambda url: calls.append(url) or self.payload  # noqa: E731
        self.assertEqual(ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, fetcher), 3)
        self.assertEqual(ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, fetcher), 0)
        self.assertEqual(len(calls), 3)
        self.assertEqual(ec.chapters_for(self.music, "Podcasty/A/2.mp3", self.folder)[1]["title"], "B")

    def test_budget_and_missing_entries(self):
        got = ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, lambda u: self.payload, budget=2)
        self.assertEqual(got, 2)
        self.seen["g3"]["status"] = "failed"
        self.assertEqual(ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, lambda u: self.payload), 0)
        self.assertEqual(ec.backfill([{"guid": "x", "chapters": {"url": "https://x"}}, {"guid": "g1"}], {}, self.music, self.folder), 0)

    def test_failures_are_retried_only_after_a_while(self):
        from datetime import date, timedelta
        def boom(url):
            raise OSError("sieć")
        today = date(2026, 3, 1)
        self.assertEqual(ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, boom, today=today), 0)
        self.assertEqual(self.seen["g1"]["chapters_tried"], "2026-03-01")
        calls = []
        ok = lambda url: calls.append(url) or self.payload  # noqa: E731
        ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, ok, today=today + timedelta(days=3))
        self.assertEqual(calls, [])
        self.assertEqual(ec.backfill(self.feed, self.seen, self.music, self.folder, lambda *_: None, ok, today=today + timedelta(days=15)), 3)


if __name__ == "__main__":
    unittest.main()
