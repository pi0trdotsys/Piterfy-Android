import io
import json
import os
import tempfile
import time
import unittest
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from datetime import date, datetime, timezone
from pathlib import Path

import podcasts
import transcripts as tr

# ── próbki wzorowane na prawdziwych kanałach ──────────────────────────────────────────

LONG = ("To jest odcinek o tym, jak sztuczna inteligencja zmienia rolę programisty w zespole. Rozmawiamy o narzędziach, o ryzyku i o tym, "
        "czego warto się uczyć w następnych latach. ")

VTT_BUZZSPROUT = (
    "WEBVTT\n\n"
    "00:00:00.000 --> 00:00:14.960\n<v SPEAKER_00>To jest 329 odcinek podcastu Porozmawiamy IT, w którym w cyklu rozmów dyskutujemy o AI.\n\n"
    "00:00:15.199 --> 00:00:17.359\n<v SPEAKER_00>Zapraszam do słuchania i komentowania.\n\n"
    "00:00:17.679 --> 00:00:40.000\n<v SPEAKER_01>" + LONG + "\n")

VTT_SIDEDOOR = (
    "WEBVTT\n\n1\n00:00:00.300 --> 00:00:08.655\n[music]\n\n"
    "2\n00:00:08.656 --> 00:00:10.031\nLizzie Peabody: This is Sidedoor,\n\n"
    "3\n00:00:10.032 --> 00:00:13.049\na podcast from the Smithsonian\nwith support from PRX.\n\n"
    "4\n00:00:13.050 --> 00:00:14.192\nLizzie Peabody: I'm Lizzie Peabody.\n\n"
    "5\n00:00:14.492 --> 00:00:23.638\n[music]\n\n"
    "6\n00:00:23.938 --> 00:00:29.055\nLizzie Peabody: Okay, not to throw shade, but the UK is known for having a lot of rules about everything.\n\n"
    "7\n00:00:29.100 --> 00:00:35.000\nGuest Person: Right, and that is exactly the kind of thing that we dig into on this episode of the show.\n")

SRT_SPOTIFY = (
    "1\n00:00:00,110 --> 00:00:02,790\nPrzy mikrofonie Dariusz Rosiak. \nDzień dobry państwu, zapraszam \n\n"
    "2\n00:00:02,790 --> 00:00:08,270\nna raport o stanie świata. \nAdministracja Trumpa ogłasza \n\n"
    "3\n00:00:08,270 --> 00:00:12,390\nnowe cła na towary z kilkunastu \nkrajów, w tym Chin i państw Unii\n\n"
    "4\n00:00:12,390 --> 00:00:15,190\nEuropejskiej. \nPo uznaniu przez Sąd Najwyższy \n\n"
    "5\n00:00:15,190 --> 00:00:30,550\nna początku tygodnia, że poprzednie cła były niezgodne z prawem, prezydent ogłosił nowe stawki dla wszystkich.\n")

SRT_AMBULANTE = (
    "1\n00:00:01,250 --> 00:00:04,090\nSpeaker 1: Hola, el episodio que vas a escuchar es una historia sobre una familia que cruzó la frontera.\n\n"
    "2\n00:00:04,500 --> 00:00:09,000\nSpeaker 2: Y también es una historia sobre la memoria de todo un pueblo que quedó atrás en el camino.\n\n"
    "3\n00:00:09,500 --> 00:00:14,000\nSpeaker 1: Empecemos por el principio, por la casa donde creció Rosa y por la carta que nunca llegó a su destino.\n")

JSON_SPEC = json.dumps({"version": "1.0.0", "segments": [
    {"speaker": "SPEAKER_00", "startTime": 0.0, "endTime": 0.16, "body": "To"},
    {"speaker": "SPEAKER_00", "startTime": 0.16, "endTime": 0.5, "body": "jest"},
    {"speaker": "SPEAKER_00", "startTime": 0.5, "endTime": 1.2, "body": "odcinek."},
    {"speaker": "SPEAKER_00", "startTime": 1.3, "endTime": 2.0, "body": "Zapraszam"},
    {"speaker": "SPEAKER_00", "startTime": 2.0, "endTime": 3.0, "body": "do"},
    {"speaker": "SPEAKER_00", "startTime": 3.0, "endTime": 4.0, "body": "słuchania."},
    {"speaker": "SPEAKER_01", "startTime": 4.5, "endTime": 9.0, "body": LONG + LONG}]})

JSON_PODIGEE = json.dumps([{"start": 0.06, "end": 1.08, "text": ""}, {"start": 1.1, "end": 6.0, "text": "Willkommen bei Slow German. " + LONG},
                           {"start": 6.5, "end": 12.0, "text": LONG}])

HTML_BUZZSPROUT = (
    "\n\n<cite>SPEAKER_00</cite>\n<time>0:00</time>\n<p>To jest 329 odcinek podcastu Porozmawiamy IT, w którym dyskutujemy o AI. " + LONG + "</p>\n"
    "<h2 id=\"x\"><a href=\"#x\">Jak AI zmienia rolę programisty</a></h2>\n"
    "<cite>SPEAKER_01</cite>\n<time>1:05</time>\n<p>" + LONG + "</p>\n<script>var x = 1;</script>")

PLAIN_BLOB = ("Hey! Hey! Hey everybody, it's Tuesday, November 24th. Welcome to the show. I am your host. " * 14).strip()

FEED = """<?xml version="1.0" encoding="UTF-8"?>
<rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" xmlns:podcast="https://podcastindex.org/namespace/1.0">
<channel><title>Audycja</title><language>es</language>
<item><title>1: Pierwszy</title><guid>g1</guid><pubDate>Wed, 25 Nov 2026 19:00:00 +0100</pubDate>
<enclosure url="https://x/1.mp3" length="100" type="audio/mpeg"/>
<podcast:transcript url="https://x/1.txt" type="text/plain"/>
<podcast:transcript url="https://x/1.srt" type="application/x-subrip" language="es"/>
<podcast:transcript url="https://x/1.json" type="application/json"/>
<podcast:transcript url="https://x/1.vtt" type="text/vtt" rel="captions"/>
<podcast:transcript url="https://x/1.vtt" type="text/vtt"/>
<podcast:transcript url="ftp://x/bad" type="text/vtt"/>
</item>
<item><title>2: Drugi</title><guid>g2</guid><pubDate>Tue, 24 Nov 2026 19:00:00 +0100</pubDate>
<enclosure url="https://x/2.mp3" length="100" type="audio/mpeg"/></item>
</channel></rss>"""

FEED_OLD_NS = FEED.replace("https://podcastindex.org/namespace/1.0", "https://github.com/Podcastindex-org/podcast-namespace/blob/main/docs/1.0.md")


class Resp:
    def __init__(self, data):
        self.data = data

    def read(self, n=-1):
        return self.data if n is None or n < 0 else self.data[:n]

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


def episode_file(root, name="Podcasty/Audycja/2026-11-25 Odcinek.mp3", size=100):
    path = Path(root) / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"x" * size)
    return name


# ── RSS ───────────────────────────────────────────────────────────────────────────────

class FeedTags(unittest.TestCase):
    def test_transcript_tags_are_read_sorted_and_deduplicated(self):
        episodes = podcasts.parse_feed(FEED.encode())["episodes"]
        first = next(e for e in episodes if e["guid"] == "g1")
        self.assertEqual([t["type"] for t in first["transcripts"]], ["application/json", "text/vtt", "application/x-subrip", "text/plain"])
        self.assertEqual(first["transcripts"][2]["language"], "es")
        self.assertEqual(first["transcripts"][1]["rel"], "captions")
        self.assertTrue(all(t["url"].startswith("https://") for t in first["transcripts"]))   # ftp:// odpada

    def test_episode_without_tags_has_an_empty_list(self):
        second = next(e for e in podcasts.parse_feed(FEED.encode())["episodes"] if e["guid"] == "g2")
        self.assertEqual(second["transcripts"], [])

    def test_older_namespace_uri_is_accepted(self):
        first = next(e for e in podcasts.parse_feed(FEED_OLD_NS.encode())["episodes"] if e["guid"] == "g1")
        self.assertEqual(len(first["transcripts"]), 4)

    def test_feed_without_podcast_namespace_still_parses(self):
        plain = FEED.replace(' xmlns:podcast="https://podcastindex.org/namespace/1.0"', "")
        plain = plain.replace("podcast:transcript", "x:transcript").replace("<channel>", '<channel xmlns:x="urn:x">', 1)
        self.assertEqual(podcasts.parse_feed(plain.encode())["episodes"][0]["transcripts"], [])

    def test_kind_of_type(self):
        for declared, kind in (("text/vtt", "vtt"), ("application/x-subrip", "srt"), ("application/srt", "srt"), ("text/srt", "srt"),
                               ("application/json", "json"), ("text/html; charset=utf-8", "html"), ("text/plain", "plain"),
                               ("application/octet-stream", None), ("", None)):
            self.assertEqual(tr.kind_of_type(declared), kind, declared)


# ── parsery ───────────────────────────────────────────────────────────────────────────

class Cues(unittest.TestCase):
    def test_vtt_voice_tags_become_speakers_and_times_are_seconds(self):
        rows = tr.parse_cues(VTT_BUZZSPROUT)
        self.assertEqual((rows[0]["s"], rows[0]["e"], rows[0]["who"]), (0.0, 14.96, "SPEAKER_00"))
        self.assertEqual(rows[2]["who"], "SPEAKER_01")
        self.assertNotIn("<v", rows[0]["t"])

    def test_vtt_voice_class_and_a_broken_tag_that_must_not_hang(self):
        cue = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\n"
        self.assertEqual(tr.parse_cues(cue + "<v.loud.first Ala Nowak>Cześć")[0]["who"], "Ala Nowak")
        started = time.monotonic()
        tr.parse_cues(cue + "<v" + ".a" * 5000)        # 58 znaków blokowało kiedyś proces na 26 sekund
        self.assertLess(time.monotonic() - started, 2)

    def test_srt_with_comma_times_and_wrapped_lines(self):
        rows = tr.parse_cues(SRT_SPOTIFY)
        self.assertEqual(rows[0]["s"], 0.11)
        self.assertEqual(rows[0]["t"], "Przy mikrofonie Dariusz Rosiak. Dzień dobry państwu, zapraszam")   # linie sklejone, bez końcowych spacji

    def test_hour_minute_second_and_short_forms(self):
        self.assertEqual(tr.to_seconds("01:02:03.500"), 3723.5)
        self.assertEqual(tr.to_seconds("02:03,250"), 123.25)
        self.assertEqual(tr.to_seconds(75), 75.0)
        self.assertIsNone(tr.to_seconds("abc"))
        self.assertIsNone(tr.to_seconds(None))
        self.assertIsNone(tr.to_seconds(-3))

    def test_note_style_and_header_blocks_are_ignored(self):
        text = "WEBVTT - tytuł\n\nNOTE komentarz\n--> to nie jest cue\n\nSTYLE\n::cue {color: red}\n\n00:00:01.000 --> 00:00:02.000\nTekst\n"
        rows = tr.parse_cues(text)
        self.assertEqual([r["t"] for r in rows], ["Tekst"])

    def test_inline_timestamp_tags_are_stripped(self):
        rows = tr.parse_cues("00:00:01.000 --> 00:00:03.000\n<c>Ala</c> <00:00:02.000><c>ma</c> kota\n")
        self.assertEqual(rows[0]["t"], "Ala ma kota")


class Json(unittest.TestCase):
    def test_spec_json_and_podigee_list(self):
        spec = tr.parse_json(JSON_SPEC)
        self.assertEqual((spec[0]["t"], spec[0]["s"], spec[0]["who"]), ("To", 0.0, "SPEAKER_00"))
        lst = tr.parse_json(JSON_PODIGEE)
        self.assertEqual(len(lst), 2)                      # pusty tekst odpada
        self.assertEqual(lst[0]["s"], 1.1)

    def test_wrapped_and_broken_json(self):
        self.assertEqual(len(tr.parse_json(json.dumps({"transcript": [{"start": 1, "text": "Cześć"}]}))), 1)
        for bad in ("{niepoprawny", "[]", '{"segments": 5}', '"tekst"', "[1, 2, 3]"):
            self.assertEqual(tr.parse_json(bad), [], bad)


class Html(unittest.TestCase):
    def test_cite_and_time_give_speaker_and_start(self):
        rows = tr.parse_html(HTML_BUZZSPROUT)
        self.assertEqual(rows[0]["who"], "SPEAKER_00")
        self.assertEqual(rows[0]["s"], 0.0)
        self.assertTrue(any(r["s"] == 65.0 and r["who"] == "SPEAKER_01" for r in rows))
        self.assertFalse(any("var x" in r["t"] for r in rows))                 # skrypty pomijamy
        self.assertTrue(any(r["t"].startswith("Jak AI zmienia") for r in rows))    # nagłówki zostają

    def test_html_without_times_is_untimed(self):
        rows = tr.parse_html("<html><body><p>Pierwszy akapit.</p><p>Drugi akapit.</p></body></html>")
        self.assertEqual([r["t"] for r in rows], ["Pierwszy akapit.", "Drugi akapit."])
        self.assertTrue(all(r["s"] is None for r in rows))

    def test_broken_html_does_not_raise(self):
        self.assertIsInstance(tr.parse_html("<p>Otwarty <b>znacznik <p>i drugi"), list)


class Plain(unittest.TestCase):
    def test_paragraphs_from_blank_lines(self):
        rows = tr.parse_plain("Pierwszy akapit tekstu.\n\nDrugi akapit tekstu.\n\nTrzeci.")
        self.assertEqual(len(rows), 3)

    def test_long_blob_is_split_into_sentences_packed_to_400_chars(self):
        rows = tr.parse_plain(PLAIN_BLOB)
        self.assertGreater(len(rows), 3)
        self.assertTrue(all(len(r["t"]) <= 500 for r in rows))
        self.assertTrue(all(r["s"] is None for r in rows))


class Sniffing(unittest.TestCase):
    def test_content_wins_over_a_wrong_header(self):
        self.assertEqual(tr.sniff(SRT_SPOTIFY, "plain"), "srt")          # octet-stream/plain przy SRT
        self.assertEqual(tr.sniff(VTT_BUZZSPROUT, "srt"), "vtt")
        self.assertEqual(tr.sniff(JSON_SPEC, None), "json")
        self.assertEqual(tr.sniff(HTML_BUZZSPROUT, "plain"), "html")
        self.assertEqual(tr.sniff("zwykły tekst", "json"), "plain")
        self.assertEqual(tr.sniff("{niepoprawny json", None), "plain")

    def test_decode_handles_bom_and_latin1(self):
        self.assertEqual(tr.decode("﻿Zażółć".encode("utf-8")), "Zażółć")
        self.assertEqual(tr.decode("café".encode("latin-1")), "café")


# ── normalizacja ──────────────────────────────────────────────────────────────────────

class Normalise(unittest.TestCase):
    def test_vtt_merges_into_sentences_per_speaker(self):
        out = tr.normalise(VTT_BUZZSPROUT, "text/vtt", "PL")
        self.assertEqual((out["v"], out["source"], out["type"], out["timed"], out["language"]), (1, "rss", "vtt", True, "pl"))
        speakers = [s["who"] for s in out["segments"]]
        self.assertEqual(speakers[0], "SPEAKER_00")
        self.assertEqual(speakers[-1], "SPEAKER_01")
        self.assertTrue(all(set(s) == {"s", "e", "t", "who"} for s in out["segments"]))

    def test_srt_cues_are_merged_into_readable_segments(self):
        out = tr.normalise(SRT_SPOTIFY.encode(), "application/octet-stream")      # nagłówek nie mówi nic
        self.assertEqual(out["type"], "srt")
        self.assertLess(len(out["segments"]), 5)
        self.assertEqual(out["segments"][0]["s"], 0.11)
        self.assertIn("Dzień dobry państwu, zapraszam na raport o stanie świata.", out["segments"][0]["t"])

    def test_speaker_labels_in_text_become_who_when_repeated(self):
        out = tr.normalise(VTT_SIDEDOOR, "text/vtt")
        names = {s["who"] for s in out["segments"]}
        self.assertIn("Lizzie Peabody", names)
        self.assertNotIn("Lizzie Peabody:", " ".join(s["t"] for s in out["segments"]))
        self.assertFalse(any(s["t"].startswith("[music]") or s["t"] == "[music]" for s in out["segments"]))      # adnotacje dźwiękowe odpadają
        self.assertNotIn("Guest Person", names)       # pojawia się raz i nie wygląda na „Speaker N”: zostaje w tekście

    def test_speaker_n_labels_are_recognised_even_once(self):
        out = tr.normalise(SRT_AMBULANTE, "application/srt")
        self.assertEqual({s["who"] for s in out["segments"]}, {"Speaker 1", "Speaker 2"})
        self.assertTrue(out["segments"][0]["t"].startswith("Hola"))

    def test_word_level_json_is_merged_into_sentences(self):
        out = tr.normalise(JSON_SPEC, "application/json")
        self.assertEqual(out["type"], "json")
        # pojedyncze słowa sklejają się w zdania; krótkie zdanie (< 40 znaków) nie kończy segmentu, więc dwa pierwsze zdania idą razem
        self.assertEqual(out["segments"][0]["t"], "To jest odcinek. Zapraszam do słuchania.")
        self.assertEqual((out["segments"][0]["s"], out["segments"][0]["e"]), (0.0, 4.0))
        self.assertEqual(out["segments"][-1]["who"], "SPEAKER_01")

    def test_podigee_list(self):
        out = tr.normalise(JSON_PODIGEE, "application/json", "de")
        self.assertTrue(out["timed"])
        self.assertTrue(out["segments"][0]["t"].startswith("Willkommen"))

    def test_html_transcript_is_timed_through_time_tags(self):
        out = tr.normalise(HTML_BUZZSPROUT, "text/html")
        self.assertTrue(out["timed"])
        self.assertEqual(out["segments"][0]["s"], 0.0)

    def test_plain_is_untimed_and_has_no_times_at_all(self):
        out = tr.normalise(PLAIN_BLOB, "text/plain")
        self.assertFalse(out["timed"])
        self.assertTrue(all(s["s"] is None and s["e"] is None for s in out["segments"]))

    def test_too_short_or_empty_transcripts_are_rejected(self):
        self.assertIsNone(tr.normalise("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\nKrótko\n", "text/vtt"))
        self.assertIsNone(tr.normalise("", "text/plain"))
        self.assertIsNone(tr.normalise("<html></html>", "text/html"))
        self.assertIsNone(tr.normalise(b"\x00\x01\x02", "text/plain"))

    def test_merge_breaks_on_speaker_change_long_pause_and_length(self):
        rows = [{"s": 0, "e": 1, "t": "Zdanie bez kropki", "who": "A"}, {"s": 1, "e": 2, "t": "ciąg dalszy", "who": "A"},
                {"s": 2, "e": 3, "t": "Inny mówca", "who": "B"}, {"s": 9, "e": 10, "t": "Po długiej pauzie", "who": "B"}]
        out = tr.merge(rows)
        self.assertEqual([s["t"] for s in out], ["Zdanie bez kropki ciąg dalszy", "Inny mówca", "Po długiej pauzie"])
        long_rows = [{"s": i, "e": i + 1, "t": "słowo " * 12, "who": None} for i in range(10)]
        self.assertGreaterEqual(len(tr.merge(long_rows)), 3)                  # limit znaków dzieli segmenty
        slow = [{"s": i * 4, "e": i * 4 + 3, "t": "bez kropki", "who": None} for i in range(10)]
        self.assertGreater(len(tr.merge(slow)), 2)                            # limit sekund

    def test_segment_count_and_size_are_capped(self):
        many = "\n\n".join(f"{i}\n00:{i // 60:02d}:{i % 60:02d}.000 --> 00:{i // 60:02d}:{i % 60:02d}.500\nZdanie numer {i}, które kończy się kropką." for i in range(1, 400))
        out = tr.normalise(many, "text/vtt")
        self.assertGreater(len(out["segments"]), 50)
        huge = [{"start": i, "end": i + 0.5, "text": ("Bardzo długie zdanie numer %d. " % i) * 8} for i in range(8000)]
        out = tr.normalise(json.dumps(huge), "application/json")
        self.assertLessEqual(len(json.dumps(out, ensure_ascii=False, separators=(",", ":"))), tr.MAX_STORED_BYTES + 5000)
        self.assertLessEqual(len(out["segments"]), tr.MAX_SEGMENTS)


# ── pobieranie i magazyn ──────────────────────────────────────────────────────────────

class Fetch(unittest.TestCase):
    def test_returns_bytes_and_sets_user_agent(self):
        seen = {}

        def opener(request, timeout):
            seen["ua"] = request.get_header("User-agent")
            seen["timeout"] = timeout
            return Resp(b"dane")
        self.assertEqual(tr.fetch("https://x/t.vtt", opener=opener), b"dane")
        self.assertIn("Mozilla", seen["ua"])
        self.assertEqual(seen["timeout"], 30)

    def test_size_cap(self):
        with self.assertRaises(ValueError):
            tr.fetch("https://x/t.vtt", opener=lambda r, timeout: Resp(b"x" * 101), limit=100)
        self.assertEqual(len(tr.fetch("https://x/t.vtt", opener=lambda r, timeout: Resp(b"x" * 100), limit=100)), 100)

    def test_network_errors_propagate_as_urlerror(self):
        def boom(request, timeout):
            raise urllib.error.URLError("brak sieci")
        with self.assertRaises(urllib.error.URLError):
            tr.fetch("https://x/t.vtt", opener=boom)


class Store(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music = Path(self.tmp.name) / "music"
        self.folder = Path(self.tmp.name) / "data" / "transcripts"
        self.transcript = tr.normalise(VTT_BUZZSPROUT, "text/vtt", "pl")

    def tearDown(self):
        self.tmp.cleanup()

    def test_save_load_roundtrip_and_index(self):
        rel = episode_file(self.music)
        key = tr.save(self.folder, rel, 100, self.transcript, "Odcinek 1", "Audycja", date(2026, 11, 28))
        self.assertEqual(key, tr.key_for(rel, 100))
        self.assertNotEqual(key, tr.key_for(rel, 101))
        data, entry = tr.load_transcript(self.folder, rel)
        self.assertEqual(data["segments"], self.transcript["segments"])
        self.assertEqual((entry["title"], entry["show"], entry["timed"], entry["date"]), ("Odcinek 1", "Audycja", True, "2026-11-28"))
        self.assertEqual(tr.load_transcript(self.folder, "nie/ma.mp3"), (None, None))

    def test_damaged_files_do_not_raise(self):
        rel = episode_file(self.music)
        key = tr.save(self.folder, rel, 100, self.transcript)
        (self.folder / f"{key}.json").write_text("{zepsute", encoding="utf-8")
        self.assertEqual(tr.load_transcript(self.folder, rel), (None, None))
        (self.folder / tr.INDEX_FILE).write_text("[1,2]", encoding="utf-8")
        self.assertEqual(tr.read_index(self.folder), {})

    def test_prune_removes_transcripts_of_missing_episodes_only(self):
        keep, gone = episode_file(self.music, "Podcasty/A/a.mp3"), episode_file(self.music, "Podcasty/A/b.mp3")
        tr.save(self.folder, keep, 100, self.transcript)
        tr.save(self.folder, gone, 100, self.transcript)
        (self.music / gone).unlink()
        self.assertEqual(tr.prune(self.folder, self.music), 1)
        self.assertIsNotNone(tr.load_transcript(self.folder, keep)[0])
        self.assertIsNone(tr.load_transcript(self.folder, gone)[0])
        self.assertFalse((self.folder / f"{tr.key_for(gone, 100)}.json").exists())
        self.assertEqual(tr.prune(self.folder, self.music), 0)

    def test_prune_removes_old_orphans_but_not_fresh_ones(self):
        rel = episode_file(self.music)
        tr.save(self.folder, rel, 100, self.transcript)
        old, fresh = self.folder / "stary.json", self.folder / "swiezy.json"
        old.write_text("{}")
        fresh.write_text("{}")
        past = time.time() - 3 * 86400
        os.utime(old, (past, past))
        self.assertEqual(tr.prune(self.folder, self.music), 1)
        self.assertFalse(old.exists())
        self.assertTrue(fresh.exists())

    def test_prune_without_folder(self):
        self.assertEqual(tr.prune(Path(self.tmp.name) / "brak", self.music), 0)


class Process(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music = Path(self.tmp.name) / "music"
        self.folder = Path(self.tmp.name) / "transcripts"
        self.rel = episode_file(self.music)
        self.log = []
        tr.configure({})

    def tearDown(self):
        self.tmp.cleanup()

    def entries(self):
        return [{"url": "https://x/1.json", "type": "application/json", "language": ""}, {"url": "https://x/1.vtt", "type": "text/vtt", "language": "pl"}]

    def test_falls_back_to_the_next_format_when_one_fails(self):
        def fetcher(url):
            if url.endswith(".json"):
                raise urllib.error.URLError("404")
            return VTT_BUZZSPROUT.encode()
        key = tr.process_episode(self.entries(), self.music, self.rel, self.folder, "pl", "Tytuł", "Audycja", self.log.append, fetcher)
        self.assertEqual(key, tr.key_for(self.rel, 100))
        self.assertEqual(tr.load_transcript(self.folder, self.rel)[0]["type"], "vtt")
        self.assertTrue(any("404" in line for line in self.log))

    def test_unusable_content_gives_none(self):
        self.assertIsNone(tr.process_episode(self.entries(), self.music, self.rel, self.folder, fetcher=lambda url: b"krotko"))
        self.assertIsNone(tr.process_episode([], self.music, self.rel, self.folder))

    def test_missing_episode_file(self):
        self.assertIsNone(tr.process_episode(self.entries(), self.music, "Podcasty/nie/ma.mp3", self.folder, fetcher=lambda url: VTT_BUZZSPROUT.encode()))

    def test_oversize_transcript_is_skipped_not_fatal(self):
        def fetcher(url):
            raise ValueError("transkrypcja większa niż 2048 KB")
        self.assertIsNone(tr.process_episode(self.entries(), self.music, self.rel, self.folder, log=self.log.append, fetcher=fetcher))
        self.assertEqual(len(self.log), 2)

    def test_after_download_respects_the_switch_and_never_raises(self):
        episode = {"title": "T", "transcripts": self.entries()}
        tr.SETTINGS["enabled"] = False
        self.assertIsNone(tr.after_download(episode, self.rel, self.music, "A", folder=self.folder, fetcher=lambda u: VTT_BUZZSPROUT.encode()))
        tr.SETTINGS["enabled"] = True
        self.assertIsNone(tr.after_download({"title": "T", "transcripts": []}, self.rel, self.music, "A", folder=self.folder))
        self.assertIsNotNone(tr.after_download(episode, self.rel, self.music, "A", folder=self.folder, fetcher=lambda u: VTT_BUZZSPROUT.encode()))
        self.assertIsNone(tr.after_download(episode, self.rel, self.music, "A", log=self.log.append, folder=self.folder,
                                            fetcher=lambda u: (_ for _ in ()).throw(RuntimeError("nieoczekiwany"))))


class Backfill(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music = Path(self.tmp.name) / "music"
        self.folder = Path(self.tmp.name) / "transcripts"
        self.calls, self.log = [], []
        tr.configure({"DISCOVER_TRANSCRIPT_BACKFILL": "20", "DISCOVER_TRANSCRIPT_RETRY_DAYS": "14"})

    def tearDown(self):
        self.tmp.cleanup()

    def fetcher(self, url):
        self.calls.append(url)
        return VTT_BUZZSPROUT.encode()

    def make(self, count):
        feed, seen = [], {}
        for i in range(count):
            rel = episode_file(self.music, f"Podcasty/A/2026-11-{i + 1:02d} e{i}.mp3")
            feed.append({"guid": f"g{i}", "title": f"Odcinek {i}", "transcripts": [{"url": f"https://x/{i}.vtt", "type": "text/vtt", "language": ""}]})
            seen[f"g{i}"] = {"file": rel, "status": "done", "title": f"Odcinek {i}"}
        return feed, seen

    def run_it(self, feed, seen, **kw):
        return tr.backfill(feed, seen, "Audycja", self.music, "pl", self.log.append, self.folder, self.fetcher, **kw)

    def test_fills_missing_transcripts_matching_by_guid(self):
        feed, seen = self.make(3)
        self.assertEqual(self.run_it(feed, seen), 3)
        self.assertTrue(all(seen[g].get("transcript") for g in seen))
        self.assertEqual(len(tr.read_index(self.folder)), 3)
        self.assertTrue(any("dociągnięto 3" in line for line in self.log))

    def test_is_idempotent_and_skips_episodes_without_state_or_file(self):
        feed, seen = self.make(2)
        feed.append({"guid": "nowy", "title": "Nie pobrany", "transcripts": [{"url": "https://x/n.vtt", "type": "text/vtt"}]})
        feed.append({"guid": "g0b", "title": "Bez tagów", "transcripts": []})
        self.assertEqual(self.run_it(feed, seen), 2)
        before = len(self.calls)
        self.assertEqual(self.run_it(feed, seen), 0)
        self.assertEqual(len(self.calls), before)
        seen["g1"]["status"] = "deleted"
        self.assertEqual(self.run_it(feed, {"g1": seen["g1"]}), 0)

    def test_budget_limits_each_run_and_resets(self):
        feed, seen = self.make(8)
        tr.configure({"DISCOVER_TRANSCRIPT_BACKFILL": "3"})
        self.assertEqual(self.run_it(feed, seen), 3)
        self.assertEqual(self.run_it(feed, seen), 0)             # budżet na ten przebieg wyczerpany
        tr.reset_budget()
        self.assertEqual(self.run_it(feed, seen), 3)

    def test_failures_are_marked_and_retried_only_after_the_retry_period(self):
        feed, seen = self.make(1)
        self.fetcher = lambda url: b"krotko"                      # nic użytecznego
        self.assertEqual(self.run_it(feed, seen, today=date(2026, 11, 28)), 0)
        self.assertEqual(seen["g0"]["transcript_tried"], "2026-11-28")
        tr.reset_budget()
        calls = []
        self.fetcher = lambda url: (calls.append(url), VTT_BUZZSPROUT.encode())[1]
        self.assertEqual(self.run_it(feed, seen, today=date(2026, 12, 5)), 0)       # za wcześnie
        self.assertEqual(calls, [])
        self.assertEqual(self.run_it(feed, seen, today=date(2026, 12, 12)), 1)      # po 14 dniach
        self.assertNotIn("transcript_tried", seen["g0"])

    def test_disabled_does_nothing(self):
        feed, seen = self.make(2)
        tr.configure({"DISCOVER_TRANSCRIPTS": "0"})
        self.assertEqual(self.run_it(feed, seen), 0)
        self.assertEqual(self.calls, [])

    def test_configure_parses_the_environment(self):
        self.assertEqual(tr.configure({"DISCOVER_TRANSCRIPTS": "nie"})["enabled"], False)
        self.assertEqual(tr.configure({"DISCOVER_TRANSCRIPT_BACKFILL": "abc"})["backfill"], 20)
        self.assertEqual(tr.configure({"DISCOVER_TRANSCRIPT_BACKFILL": "-5"})["backfill"], 0)
        self.assertEqual(tr.configure({})["retry_days"], 14)


# ── sync_show ─────────────────────────────────────────────────────────────────────────

class SyncShow(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music = Path(self.tmp.name) / "music"
        self.data = Path(self.tmp.name) / "data"
        self.saved = (podcasts.fetch_feed, podcasts.download_episode, podcasts.save_cover, urllib.request.urlopen, os.environ.get("DATA_DIR"))
        os.environ["DATA_DIR"] = str(self.data)
        tr.configure({})
        self.feed = podcasts.parse_feed(FEED.encode())
        podcasts.fetch_feed = lambda url: self.feed

        def download(show, episode, music_dir, log):
            return episode_file(music_dir, f"Podcasty/Audycja/{episode['guid']}.mp3")
        podcasts.download_episode = download
        podcasts.save_cover = lambda *a, **k: None
        self.payloads = {"https://x/1.json": VTT_BUZZSPROUT.encode()}
        urllib.request.urlopen = lambda request, timeout=None: Resp(self.payloads[request.full_url])

    def tearDown(self):
        podcasts.fetch_feed, podcasts.download_episode, podcasts.save_cover, urllib.request.urlopen = self.saved[:4]
        if self.saved[4] is None:
            os.environ.pop("DATA_DIR", None)
        else:
            os.environ["DATA_DIR"] = self.saved[4]
        self.tmp.cleanup()

    def show(self):
        return {"name": "Audycja", "url": "https://x/feed", "last": 5, "keep": 30}

    def test_new_episode_gets_its_transcript_and_state_key(self):
        state, logs = {}, []
        self.assertEqual(podcasts.sync_show(self.show(), self.music, state, logs.append), 2)
        episode = state["podcasts"]["Audycja"]["episodes"]["g1"]
        self.assertTrue(episode["transcript"])
        self.assertNotIn("transcript", state["podcasts"]["Audycja"]["episodes"]["g2"])      # ten odcinek nie ma tagu
        data, entry = tr.load_transcript(tr.directory(self.data), episode["file"])
        self.assertEqual((entry["show"], entry["title"], data["language"]), ("Audycja", "1: Pierwszy", "es"))

    def test_a_transcript_failure_never_breaks_the_sync(self):
        def fail(request, timeout=None):
            raise urllib.error.URLError("sieć padła")
        urllib.request.urlopen = fail
        state = {}
        self.assertEqual(podcasts.sync_show(self.show(), self.music, state, lambda m: None), 2)
        self.assertTrue(all(e["status"] == "done" for e in state["podcasts"]["Audycja"]["episodes"].values()))

    def test_backfill_for_episodes_downloaded_before_transcripts_existed(self):
        state = {"podcasts": {"Audycja": {"episodes": {"g1": {"file": episode_file(self.music, "Podcasty/Audycja/stary.mp3"), "status": "done",
                                                              "title": "1: Pierwszy"}}}}}
        podcasts.sync_show(self.show(), self.music, state, lambda m: None, episodes=[])       # nic nowego do pobrania
        self.assertTrue(state["podcasts"]["Audycja"]["episodes"]["g1"]["transcript"])


# ── API ───────────────────────────────────────────────────────────────────────────────

class Answer(unittest.TestCase):
    def test_200_and_404(self):
        with tempfile.TemporaryDirectory() as tmp:
            music, folder = Path(tmp) / "music", Path(tmp) / "t"
            rel = episode_file(music)
            tr.save(folder, rel, 100, tr.normalise(VTT_BUZZSPROUT, "text/vtt", "pl"), "T", "S")
            code, body, headers = tr.answer(folder, rel, 77)
            self.assertEqual((code, body["id"], body["v"], body["timed"]), (200, "77", 1, True))
            self.assertIn("max-age", headers["Cache-Control"])
            self.assertEqual(tr.answer(folder, "inne.mp3", 1)[0], 404)
            self.assertEqual(tr.answer(folder, "", 1)[0], 404)


def transcript_of(*texts, timed=True):
    return {"v": 1, "language": "es", "source": "rss", "type": "vtt", "timed": timed,
            "segments": [{"s": (i * 10.0 if timed else None), "e": None, "t": t, "who": None} for i, t in enumerate(texts)]}


class Search(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.folder = Path(self.tmp.name) / "t"
        tr.save(self.folder, "Podcasty/A/uno.mp3", 1, transcript_of("Hablamos del trabajo y de la ciudad de México.",
                                                                    "La comida mexicana es muy popular en todo el mundo.",
                                                                    "Fin del episodio, gracias por escuchar a todos."), "El trabajo en México", "Easy Spanish", date(2026, 11, 20))
        tr.save(self.folder, "Podcasty/B/dos.mp3", 1, transcript_of("Zażółć gęślą jaźń, mówi lektor.", "Praca w Polsce wygląda zupełnie inaczej.",
                                                                    timed=False), "Rozmowa", "Radio", date(2026, 11, 25))
        self.index = tr.Index(self.folder)

    def tearDown(self):
        self.tmp.cleanup()

    def paths(self, query, **kw):
        return [(h["path"], h["s"]) for h in tr.search_hits(self.index.refresh(), query, **kw)]

    def test_all_words_must_appear_and_time_is_returned(self):
        self.assertEqual(self.paths("comida mexicana"), [("Podcasty/A/uno.mp3", 10.0)])
        self.assertEqual(self.paths("comida polska"), [])

    def test_case_and_diacritics_insensitive(self):
        self.assertEqual(self.paths("MEXICO")[0][0], "Podcasty/A/uno.mp3")
        self.assertEqual(self.paths("zazolc gesla jazn"), [("Podcasty/B/dos.mp3", None)])      # ł→l, ś→s, ź→z, nieoznaczony czas → None
        self.assertEqual(self.paths("PRACA w polsce"), [("Podcasty/B/dos.mp3", None)])

    def test_phrase_and_title_hits_rank_higher(self):
        tr.save(self.folder, "Podcasty/C/tres.mp3", 1, transcript_of("El trabajo es importante, pero la ciudad también."), "Otro", "X", date(2026, 11, 1))
        hits = tr.search_hits(self.index.refresh(), "trabajo ciudad")
        self.assertEqual(len(hits), 2)
        self.assertTrue(hits[0]["score"] >= hits[1]["score"])
        phrase = tr.search_hits(self.index.refresh(), "trabajo y de la ciudad")
        self.assertEqual(phrase[0]["path"], "Podcasty/A/uno.mp3")

    def test_match_across_two_adjacent_segments(self):
        self.assertEqual([p for p, s in self.paths("mundo fin")], ["Podcasty/A/uno.mp3"])

    def test_snippet_is_short_and_contains_the_match(self):
        tr.save(self.folder, "Podcasty/D/largo.mp3", 1, transcript_of(("palabra " * 60) + "tesoro escondido " + ("relleno " * 60)), "L", "Y", date(2026, 11, 2))
        hit = [h for h in tr.search_hits(self.index.refresh(), "tesoro") if h["path"].endswith("largo.mp3")][0]
        self.assertIn("tesoro", hit["snippet"])
        self.assertLessEqual(len(hit["snippet"]), 170)
        self.assertTrue(hit["snippet"].startswith("…") and hit["snippet"].endswith("…"))

    def test_per_episode_cap_and_limit_and_empty_queries(self):
        many = [f"La palabra común número {i}, y nada más aquí." for i in range(20)]
        tr.save(self.folder, "Podcasty/E/muchos.mp3", 1, transcript_of(*many), "M", "Z", date(2026, 11, 3))
        hits = [h for h in tr.search_hits(self.index.refresh(), "palabra comun") if h["path"].endswith("muchos.mp3")]
        self.assertEqual(len(hits), tr.HITS_PER_EPISODE)
        self.assertEqual(len(tr.search_hits(self.index.refresh(), "palabra", limit=2)), 2)
        for query in ("", "   ", "a", "!!!"):
            self.assertEqual(tr.search_hits(self.index.refresh(), query), [], repr(query))

    def test_index_refreshes_when_new_transcripts_arrive_or_vanish(self):
        self.assertEqual(self.paths("nuevo"), [])
        time.sleep(0.01)
        tr.save(self.folder, "Podcasty/F/nuevo.mp3", 1, transcript_of("Un episodio nuevo y diferente para todos."), "Nuevo", "W", date(2026, 11, 28))
        os.utime(self.folder / tr.INDEX_FILE, (time.time() + 5, time.time() + 5))
        self.assertEqual(self.paths("nuevo"), [("Podcasty/F/nuevo.mp3", 0.0)])
        (self.folder / tr.INDEX_FILE).write_text(json.dumps({}), encoding="utf-8")
        os.utime(self.folder / tr.INDEX_FILE, (time.time() + 10, time.time() + 10))
        self.assertEqual(self.paths("nuevo"), [])

    def test_only_the_newest_transcripts_are_kept_in_memory(self):
        saved = tr.MAX_INDEXED
        tr.MAX_INDEXED = 2
        try:
            items = tr.Index(self.folder).refresh()       # w setUp są dwa wpisy (20 i 25 listopada); dokładamy starszy i nowszy
            self.assertEqual(len(items), 2)
            tr.save(self.folder, "Podcasty/G/stary.mp3", 1, transcript_of("Un episodio muy viejo que no debería cargarse."), "S", "S", date(2026, 1, 1))
            tr.save(self.folder, "Podcasty/G/nuevo.mp3", 1, transcript_of("Un episodio recién publicado que sí debe cargarse."), "N", "N", date(2026, 11, 29))
            loaded = tr.Index(self.folder).refresh()
            self.assertEqual(sorted(loaded), ["Podcasty/B/dos.mp3", "Podcasty/G/nuevo.mp3"])
        finally:
            tr.MAX_INDEXED = saved

    def test_missing_folder_gives_no_results(self):
        self.assertEqual(tr.search_hits(tr.Index(Path(self.tmp.name) / "brak").refresh(), "cualquier"), [])


class Routes(unittest.TestCase):
    """Trasy HTTP z atrapą profile_api i uchwytu."""

    class Api:
        def __init__(self, songs):
            self.routes, self.songs = [], songs

        def register(self, method, pattern, function, auth=True):
            self.routes.append((method, pattern, function))

        def navidrome_get(self, url, path, auth):
            if not auth.startswith("Bearer "):
                return None
            if path.startswith("/api/song/"):
                return self.songs.get(path.rsplit("/", 1)[1])
            if path.startswith("/api/song?"):
                import urllib.parse as up
                wanted = up.parse_qs(path.split("?", 1)[1])["path"][0]
                return [s for s in self.songs.values() if s["path"] == wanted]
            return None

        @staticmethod
        def library_key(song):
            return song["path"]

    class Handler:
        def __init__(self, path, auth="Bearer t"):
            self.path, self.navidrome_url, self.headers, self.sent = path, "http://nd", {"X-ND-Authorization": auth}, None

        def send(self, code, body="", ctype="", headers=None):
            self.sent = (code, json.loads(body))

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.data = Path(self.tmp.name)
        folder = tr.directory(self.data)
        rel = "Podcasty/A/uno.mp3"
        tr.save(folder, rel, 1, transcript_of("Hablamos del trabajo y de la ciudad de México, todo el día y toda la noche sin parar."), "Trabajo", "Easy Spanish")
        self.api = self.Api({"S1": {"id": "S1", "path": rel}, "S2": {"id": "S2", "path": "Podcasty/B/otro.mp3"}})
        tr.register_routes(self.api, self.tmp.name, self.data)

    def tearDown(self):
        self.tmp.cleanup()

    def call(self, path):
        for method, pattern, function in self.api.routes:
            import re
            m = re.fullmatch(pattern, path.split("?", 1)[0])
            if m:
                handler = self.Handler(path)
                function(handler, m, "user")
                return handler.sent
        raise AssertionError("brak trasy " + path)

    def test_search_route_is_registered_before_the_id_route(self):
        self.assertEqual([p for _, p, _ in self.api.routes], [r"/piterfy-api/transcript/search", r"/piterfy-api/transcript/([^/]+)"])

    def test_transcript_by_id(self):
        code, body = self.call("/piterfy-api/transcript/S1")
        self.assertEqual((code, body["id"], body["v"]), (200, "S1", 1))
        self.assertEqual(self.call("/piterfy-api/transcript/S2")[0], 404)
        self.assertEqual(self.call("/piterfy-api/transcript/NIE")[0], 404)

    def test_search_returns_song_ids_and_the_contract_shape(self):
        code, body = self.call("/piterfy-api/transcript/search?q=trabajo+ciudad&limit=5")
        self.assertEqual(code, 200)
        self.assertEqual(body["v"], 1)
        result = body["results"][0]
        self.assertEqual(set(result), {"id", "title", "show", "s", "snippet"})
        self.assertEqual((result["id"], result["title"], result["show"], result["s"]), ("S1", "Trabajo", "Easy Spanish", 0.0))
        self.assertEqual(self.call("/piterfy-api/transcript/search?q=zzzz")[1], {"v": 1, "results": []})
        self.assertEqual(self.call("/piterfy-api/transcript/search")[1], {"v": 1, "results": []})
        self.assertEqual(self.call("/piterfy-api/transcript/search?q=trabajo&limit=abc")[0], 200)

    def test_results_without_a_resolvable_song_are_skipped(self):
        self.api.songs.pop("S1")
        self.assertEqual(self.call("/piterfy-api/transcript/search?q=trabajo")[1]["results"], [])


if __name__ == "__main__":
    unittest.main()
