import os
import tempfile
import unittest

import podcasts as pc

TAGS = {"title": "Odcinek", "album": "Audycja", "artist": "Autor", "albumartist": "Autor", "track": 3, "date": "2026", "genre": "Podcast",
        "comment": "opis"}


def sync(n):
    return pc.syncsafe(n)


def frame(frame_id, payload, major):
    size = len(payload).to_bytes(4, "big") if major == 3 else sync(len(payload))
    return frame_id.encode() + size + b"\0\0" + payload


def text_frame(frame_id, text, major):
    return frame(frame_id, b"\x03" + text.encode("utf-8"), major)


def chap(element, start, end, title, major):
    body = element.encode() + b"\0" + start.to_bytes(4, "big") + end.to_bytes(4, "big") + b"\xff" * 8
    return frame("CHAP", body + text_frame("TIT2", title, major), major)


def ctoc(children, major, title="Spis"):
    body = b"TOC\0" + b"\x03" + bytes([len(children)]) + b"".join(c.encode() + b"\0" for c in children)
    return frame("CTOC", body + text_frame("TIT2", title, major), major)


def tag(major, frames, flags=0, padding=0):
    body = b"".join(frames) + b"\0" * padding
    return b"ID3" + bytes([major, 0, flags]) + sync(len(body)) + body


def decode(tag_bytes):
    """Ramki nowego tagu v2.4: {id: [payload, ...]}."""
    assert tag_bytes[:4] == b"ID3\x04"
    end = 10 + ((tag_bytes[6] << 21) | (tag_bytes[7] << 14) | (tag_bytes[8] << 7) | tag_bytes[9])
    pos, out = 10, {}
    while pos + 10 <= end:
        frame_id = tag_bytes[pos:pos + 4]
        if frame_id[0] == 0:
            break
        size = (tag_bytes[pos + 4] << 21) | (tag_bytes[pos + 5] << 14) | (tag_bytes[pos + 6] << 7) | tag_bytes[pos + 7]
        out.setdefault(frame_id.decode(), []).append(tag_bytes[pos + 10:pos + 10 + size])
        pos += 10 + size
    return out


class Chapters(unittest.TestCase):
    def chapters_of(self, major, titles=("Wstęp", "Główna część", "Podsumowanie")):
        frames = [text_frame("TIT2", "stary", major), ctoc(["c1", "c2", "c3"], major)]
        for i, t in enumerate(titles):
            frames.append(chap(f"c{i + 1}", i * 60000, (i + 1) * 60000, t, major))
        return tag(major, frames)

    def test_v24_chapters_are_carried_over_verbatim(self):
        frames = pc.chapter_frames(self.chapters_of(4))
        self.assertEqual(len(frames), 4)                       # CTOC + 3 × CHAP
        parsed = decode(pc.build_id3(TAGS, frames))
        self.assertEqual(len(parsed["CHAP"]), 3)
        self.assertEqual(len(parsed["CTOC"]), 1)
        self.assertIn("Główna część".encode("utf-8"), parsed["CHAP"][1])

    def test_v23_chapters_are_converted_to_v24_subframes(self):
        long_title = "D" * 200                                  # rozmiar ≥ 128: v2.3 (zwykły int) i v2.4 (syncsafe) się różnią
        parsed = decode(pc.build_id3(TAGS, pc.chapter_frames(self.chapters_of(3, ("Krótki", long_title, "Koniec")))))
        chap2 = parsed["CHAP"][1]
        element_end = chap2.index(b"\0")
        sub = chap2[element_end + 1 + 16:]
        self.assertEqual(sub[:4], b"TIT2")
        size = (sub[4] << 21) | (sub[5] << 14) | (sub[6] << 7) | sub[7]
        self.assertEqual(size, 1 + 200)                         # rozmiar zapisany już jako syncsafe
        self.assertEqual(sub[10:10 + size], b"\x03" + long_title.encode())

    def test_no_chapters_gives_nothing(self):
        self.assertEqual(pc.chapter_frames(tag(4, [text_frame("TIT2", "x", 4)])), [])
        self.assertEqual(pc.chapter_frames(b""), [])
        self.assertEqual(pc.chapter_frames(b"niei3tag"), [])

    def test_unsupported_or_damaged_tags_are_ignored(self):
        self.assertEqual(pc.chapter_frames(tag(2, [b"x" * 20])), [])                      # v2.2
        self.assertEqual(pc.chapter_frames(tag(4, [chap("c1", 0, 1, "a", 4)], flags=0x80)), [])   # desynchronizacja tagu
        broken = self.chapters_of(4)[:60]
        self.assertIsInstance(pc.chapter_frames(broken), list)                           # ucięty tag: bez wyjątku

    def test_padding_and_other_frames_are_skipped(self):
        data = tag(4, [text_frame("TIT2", "x", 4), chap("c1", 0, 1000, "A", 4), text_frame("TALB", "y", 4)], padding=50)
        self.assertEqual(len(pc.chapter_frames(data)), 1)

    def test_oversized_chapters_are_dropped(self):
        big = frame("CHAP", b"c1\0" + b"\0" * 16 + frame("APIC", b"\0" * (pc.CHAPTER_BYTES_MAX + 10), 4), 4)
        self.assertEqual(pc.chapter_frames(tag(4, [big])), [])

    def test_extended_header_is_skipped(self):
        ext = sync(6) + b"\x01\x00"                              # v2.4: rozmiar 6 (syncsafe), 1 bajt flag + 1 bajt danych
        data = b"ID3\x04\x00\x40" + sync(len(ext) + len(chap("c1", 0, 5, "A", 4))) + ext + chap("c1", 0, 5, "A", 4)
        self.assertEqual(len(pc.chapter_frames(data)), 1)

    def test_default_build_id3_is_unchanged_without_chapters(self):
        parsed = decode(pc.build_id3(TAGS))
        self.assertEqual(set(parsed), {"TIT2", "TALB", "TPE1", "TPE2", "TRCK", "TDRC", "TCON", "COMM"})


class WriteMp3(unittest.TestCase):
    def test_roundtrip_keeps_chapters_and_audio(self):
        audio = os.urandom(5000)
        old = tag(3, [text_frame("TIT2", "stary", 3), ctoc(["c1"], 3), chap("c1", 0, 30000, "Wstęp", 3)])
        with tempfile.TemporaryDirectory() as folder:
            src, dst = os.path.join(folder, "a.mp3"), os.path.join(folder, "b.mp3")
            with open(src, "wb") as f:
                f.write(old + audio)
            pc.write_mp3(src, dst, TAGS)
            with open(dst, "rb") as f:
                data = f.read()
        self.assertTrue(data.endswith(audio))
        parsed = decode(data)
        self.assertEqual(len(parsed["CHAP"]), 1)
        self.assertIn(b"opis", parsed["COMM"][0])
        self.assertIn(b"Odcinek", parsed["TIT2"][0])             # tytuł z tagów, nie stary

    def test_file_without_tag_still_works(self):
        audio = os.urandom(3000)
        with tempfile.TemporaryDirectory() as folder:
            src, dst = os.path.join(folder, "a.mp3"), os.path.join(folder, "b.mp3")
            with open(src, "wb") as f:
                f.write(audio)
            pc.write_mp3(src, dst, TAGS)
            with open(dst, "rb") as f:
                data = f.read()
        self.assertTrue(data.endswith(audio))
        self.assertNotIn("CHAP", decode(data))


if __name__ == "__main__":
    unittest.main()
