"""Źródła rozdziałów poza ID3: opis odcinka (znaczniki czasu) i automatyczny podział z transkrypcji, kolejność źródeł oraz pole `source`."""
import json
import random
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import episode_chapters as ec
import podcasts as pc
from test_episode_chapters import chap, tag

FUTURA = ("<p><a href='https://www.youtube.com/watch?v=1tEY57ZmkS8'>00:00</a> Wstęp (+ o nowej Zeldzie)<br/>"
          "<a href='https://www.youtube.com/watch?v=1tEY57ZmkS8&amp;t=440s'>07:20</a> Miszmasz informacji (tego się nie da posortować - przepraszamy :))<br/>"
          "<a href='https://www.youtube.com/watch?v=1tEY57ZmkS8&amp;t=2340s'>39:00</a> Polecajki</p>")
BOMBCAST = ("Support us directly at <a href=\"https://www.giantbomb.com/join\">https://www.giantbomb.com/join</a><br /><br />Timestamps (<i>note, "
            "timestamps may vary</i>):<br />0:00:00 Intro<br />0:22:16 Game of the Week: Grand Theft Auto VI<br />1:12:03 Queen's Domain<br />"
            "1:21:44 The Legend of Zelda: Ocarina of Time remake<br /><br />Thanks for listening!")
PLAIN = "Rozdziały:\n00:00 Wstęp\n03:45 – Pierwszy temat\n12:30 - Drugi temat\n1:02:15 Podsumowanie\nZapraszamy na stronę."
DIALOGUE = "\n".join(f"00:{sec:02d} Zdanie dialogu numer {sec}" for sec in (10, 12, 15, 19, 24, 30, 36, 41))


class Notes(unittest.TestCase):
    def starts(self, raw):
        return [(r["start"], r["title"]) for r in ec.parse_notes_field(raw)]

    def test_html_links_and_br_lines(self):
        self.assertEqual(self.starts(FUTURA), [(0.0, "Wstęp (+ o nowej Zeldzie)"),
                                               (440.0, "Miszmasz informacji (tego się nie da posortować - przepraszamy :))"), (2340.0, "Polecajki")])

    def test_hour_format_inside_longer_notes(self):
        self.assertEqual(self.starts(BOMBCAST), [(0.0, "Intro"), (1336.0, "Game of the Week: Grand Theft Auto VI"), (4323.0, "Queen's Domain"),
                                                 (4904.0, "The Legend of Zelda: Ocarina of Time remake")])

    def test_plain_text_with_dashes_and_hours(self):
        self.assertEqual(self.starts(PLAIN), [(0.0, "Wstęp"), (225.0, "Pierwszy temat"), (750.0, "Drugi temat"), (3735.0, "Podsumowanie")])

    def test_li_p_and_entities(self):
        raw = "<ul><li>00:00 Wstęp &amp; powitanie</li><li>05:10&nbsp;– Cła i Chiny</li><li><b>[12:00]</b> Haiti</li></ul>"
        self.assertEqual(self.starts(raw), [(0.0, "Wstęp & powitanie"), (310.0, "Cła i Chiny"), (720.0, "Haiti")])
        self.assertEqual(self.starts("<p>0:00 A</p><p>2:00 B</p><p>4:00 C</p>"), [(0.0, "A"), (120.0, "B"), (240.0, "C")])

    def test_time_at_the_end_of_the_line_and_brackets(self):
        raw = "Wstęp (00:00)\nPierwszy temat - 4:30\nDrugi temat [10:15]\n"
        self.assertEqual(self.starts(raw), [(0.0, "Wstęp"), (270.0, "Pierwszy temat"), (615.0, "Drugi temat")])

    def test_bullets_and_links_in_titles(self):
        raw = "• 00:00 Wstęp\n• 06:00 Temat https://example.com/x\n* 12:00 Koniec"
        self.assertEqual(self.starts(raw), [(0.0, "Wstęp"), (360.0, "Temat"), (720.0, "Koniec")])

    def test_validation_rejects_things_that_are_not_a_table_of_contents(self):
        self.assertEqual(self.starts("Głosowanie tylko do 12:00, 26.11!\n00:00 Wstęp\n05:00 Temat"), [])      # tylko 2 punkty
        self.assertEqual(self.starts("05:00 Wstęp\n10:00 Temat\n15:00 Koniec"), [])                           # pierwszy punkt za daleko od 0
        self.assertEqual(self.starts(DIALOGUE), [])                                                           # wklejony transkrypt dialogów
        self.assertEqual(self.starts("00:00 A\n10:00 B\n05:00 C\n03:00 D"), [])                               # czasy nie rosną
        self.assertEqual(self.starts("Odcinek trwa 45:30. Nagrany w studiu."), [])
        self.assertEqual(self.starts("00:75 A\n01:00 B\n02:00 C"), [])                                        # 75 s to nie czas
        self.assertEqual(self.starts(""), [])
        self.assertEqual(self.starts(None), [])

    def test_longest_increasing_run_is_used(self):
        raw = "Rozmowa o 3:00 i 2:00\n00:00 A\n05:00 B\n10:00 C\n15:00 D\n\nDruga lista:\n00:00 X\n02:00 Y"
        self.assertEqual([t for _, t in self.starts(raw)], ["A", "B", "C", "D"])

    def test_parse_notes_picks_the_field_with_most_points(self):
        self.assertEqual(len(ec.parse_notes(["Bez spisu treści.", PLAIN, "00:00 A\n10:00 B\n20:00 C"])), 4)
        self.assertEqual(ec.parse_notes([]), [])
        self.assertEqual(ec.parse_notes("00:00 A\n10:00 B\n20:00 C")[1]["title"], "B")

    def test_normalise_cuts_chapters_after_the_end_of_the_episode(self):
        rows = ec.normalise(ec.parse_notes(PLAIN), duration=800, source="notes")
        self.assertEqual([r["title"] for r in rows], ["Wstęp", "Pierwszy temat", "Drugi temat"])
        self.assertTrue(all(r["source"] == "notes" for r in rows))
        self.assertEqual(rows[-1]["end"], 800.0)

    def test_feed_notes_collects_the_three_fields(self):
        item = ET.fromstring('<item xmlns:content="http://purl.org/rss/1.0/modules/content/" '
                             'xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><description>Krótki opis</description>'
                             '<content:encoded><![CDATA[<p>00:00 A<br/>05:00 B<br/>10:00 C</p>]]></content:encoded>'
                             '<itunes:summary>Streszczenie</itunes:summary></item>')
        fields = ec.feed_notes(item)
        self.assertEqual(len(fields), 3)
        self.assertEqual([r["title"] for r in ec.parse_notes(fields)], ["A", "B", "C"])
        self.assertEqual(ec.feed_notes(ET.fromstring("<item/>")), [])

    def test_parse_feed_adds_notes(self):
        xml = ('<rss xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel><title>S</title><item><title>E1</title>'
               '<pubDate>Mon, 02 Mar 2026 10:00:00 GMT</pubDate><guid>g1</guid><enclosure url="https://x.pl/a.mp3" length="1"/>'
               '<description>Opis</description><content:encoded><![CDATA[00:00 A\n05:00 B\n10:00 C]]></content:encoded></item></channel></rss>')
        episode = pc.parse_feed(xml.encode())["episodes"][0]
        self.assertEqual(len(episode["notes"]), 2)
        self.assertEqual(len(ec.parse_notes(episode["notes"])), 3)


class Sources(unittest.TestCase):
    """Kolejność źródeł: id3 → rss → notes → transcript; każdy rozdział niesie `source`."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.music, self.folder = Path(self.tmp.name) / "music", Path(self.tmp.name) / "chapters"
        (self.music / "Podcasty" / "A").mkdir(parents=True)
        self.rel = "Podcasty/A/odc.mp3"
        self.path = self.music / self.rel
        self.path.write_bytes(b"\xff\xfb\x90\x00" * 100)

    def tearDown(self):
        self.tmp.cleanup()

    def transcript(self, minutes=30):
        rng, segments, t = random.Random(3), [], 0.0
        pools = ["bramkarz piłkarz mecz trener liga stadion bramka drużyna", "mąka cukier piekarnik ciasto przepis masło drożdże kuchnia",
                 "rząd premier ustawa sejm wybory partia koalicja opozycja", "procesor pamięć grafika laptop wydajność bateria ekran system"]
        for pool in pools:
            for _ in range(int(minutes * 60 / 10 / 4)):
                words = [rng.choice(pool.split()) for _ in range(8)]
                segments.append({"s": t, "e": t + 9.5, "t": " ".join(words).capitalize() + "."})
                t += 10
        return {"v": 1, "language": "pl", "timed": True, "segments": segments}

    def sources(self, loader=None, duration=None):
        return {c["source"] for c in ec.chapters_for(self.music, self.rel, self.folder, duration, loader)}

    def test_id3_wins_over_everything(self):
        self.path.write_bytes(tag(4, [chap("c", 0, 10_000, "Z pliku", 4)]) + b"\xff\xfb\x90\x00" * 100)
        ec.save_rss_chapters(self.folder, self.rel, self.path.stat().st_size, [{"start": 0, "title": "Z RSS"}], "rss")
        self.assertEqual(self.sources(lambda: self.transcript()), {"id3"})

    def test_rss_json_then_notes_then_transcript(self):
        size = self.path.stat().st_size
        self.assertEqual(self.sources(), set())                                          # bez źródeł i bez transkrypcji: pusto
        self.assertEqual(self.sources(lambda: None), set())
        auto = ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: self.transcript())
        self.assertTrue(len(auto) >= 4 and {c["source"] for c in auto} == {"transcript"})
        ec.save_rss_chapters(self.folder, self.rel, size, [{"start": 0, "title": "Z opisu"}, {"start": 60, "title": "B"}], "notes")
        self.assertEqual(self.sources(lambda: self.transcript()), {"notes"})
        ec.save_rss_chapters(self.folder, self.rel, size, [{"start": 0, "title": "Z RSS"}, {"start": 60, "title": "B"}], "rss")
        self.assertEqual(self.sources(lambda: self.transcript()), {"rss"})

    def test_auto_chapters_are_cached_on_disk_and_follow_the_transcript(self):
        calls, real = [], ec.chapters_auto.segment

        def counting(transcript, duration=None):
            calls.append(1)
            return real(transcript, duration)
        ec.chapters_auto.segment = counting
        try:
            first = ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: self.transcript())
            second = ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: self.transcript())
            self.assertEqual((first, len(calls)), (second, 1))
            self.assertTrue(list(self.folder.glob("*-auto.json")))
            ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: self.transcript(minutes=40))   # inna transkrypcja: przeliczenie
            self.assertEqual(len(calls), 2)
        finally:
            ec.chapters_auto.segment = real

    def test_transcript_arriving_later_is_picked_up(self):
        self.assertEqual(ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: None), [])
        self.assertTrue(ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: self.transcript()))

    def test_untimed_transcript_gives_no_auto_chapters(self):
        self.assertEqual(ec.chapters_for(self.music, self.rel, self.folder, 1800, lambda: {**self.transcript(), "timed": False}), [])

    def test_after_download_falls_back_to_notes_and_marks_the_source(self):
        episode = {"chapters": None, "notes": [PLAIN]}
        self.assertEqual(ec.after_download(episode, self.rel, self.music, self.folder, lambda *_: None), 4)
        rows, source = ec.load_sidecar(self.folder, self.rel, self.path.stat().st_size)
        self.assertEqual((len(rows), source), (4, "notes"))
        chapters = ec.chapters_for(self.music, self.rel, self.folder, 4000)
        self.assertEqual({c["source"] for c in chapters}, {"notes"})

    def test_rss_json_beats_notes_but_notes_fill_in_when_json_fails(self):
        payload = json.dumps({"chapters": [{"startTime": 0, "title": "JSON"}, {"startTime": 100, "title": "JSON 2"}]}).encode()
        episode = {"chapters": {"url": "https://x.pl/c.json"}, "notes": [PLAIN]}
        ec.after_download(episode, self.rel, self.music, self.folder, lambda *_: None, fetcher=lambda u: payload)
        self.assertEqual(ec.load_sidecar(self.folder, self.rel, self.path.stat().st_size)[1], "rss")
        self.path.write_bytes(b"\xff\xfb\x90\x00" * 120)      # inny plik, więc inny klucz zapisu

        def boom(url):
            raise OSError("sieć")
        ec.after_download(episode, self.rel, self.music, self.folder, lambda *_: None, fetcher=boom)
        self.assertEqual(ec.load_sidecar(self.folder, self.rel, self.path.stat().st_size)[1], "notes")

    def test_backfill_uses_notes_without_a_chapters_url(self):
        seen = {"g1": {"status": "done", "file": self.rel}}
        feed = [{"guid": "g1", "chapters": None, "notes": [PLAIN]}]
        self.assertEqual(ec.backfill(feed, seen, self.music, self.folder, lambda *_: None), 1)
        self.assertEqual(ec.backfill(feed, seen, self.music, self.folder, lambda *_: None), 0)

    def test_old_sidecars_without_source_are_read_as_rss(self):
        size = self.path.stat().st_size
        ec._write(ec.sidecar_path(self.folder, self.rel, size), {"rel": self.rel, "chapters": [{"start": 0, "title": "Stary"}]})
        self.assertEqual({c["source"] for c in ec.chapters_for(self.music, self.rel, self.folder)}, {"rss"})


if __name__ == "__main__":
    unittest.main()
