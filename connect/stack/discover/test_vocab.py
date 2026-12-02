import json
import tempfile
import unittest
from pathlib import Path

import vocab as v

NOW = 1_800_000_000
DAY = 86400


def card(word="hola", lang="es", **kw):
    return v.make_item(word, kw.get("translation", "cześć"), kw.get("sentence", "Hola, qué tal"), lang, kw.get("episode", "ep1"),
                       kw.get("start", 1500), NOW)


class Sm2(unittest.TestCase):
    def test_table(self):
        # (reps, interval, ease, ocena) → (reps, interval, ease)
        table = [
            (0, 0, 2.5, 5, 1, 1, 2.6),       # pierwsza udana powtórka: 1 dzień
            (1, 1, 2.6, 5, 2, 6, 2.7),       # druga: 6 dni
            (2, 6, 2.5, 4, 3, 15, 2.5),      # trzecia: 6 × 2,5 = 15; ocena 4 nie zmienia ease
            (3, 15, 2.5, 3, 4, 38, 2.36),    # 15 × 2,5 = 37,5 → 38; ocena 3 obniża ease
            (4, 38, 2.5, 2, 0, 1, 2.5),      # poniżej 3: seria od zera, odstęp 1, ease bez zmian
            (5, 90, 1.4, 0, 0, 1, 1.4),
            (2, 6, 1.3, 3, 3, 8, 1.3),       # ease nie spada poniżej 1,3 (6 × 1,3 = 7,8 → 8)
        ]
        for reps, interval, ease, grade, e_reps, e_interval, e_ease in table:
            with self.subTest(reps=reps, interval=interval, grade=grade):
                item = dict(card(), reps=reps, interval=interval, ease=ease)
                out = v.sm2(item, grade, NOW)
                self.assertEqual((out["reps"], out["interval"], out["ease"]), (e_reps, e_interval, e_ease))
                self.assertEqual(out["due"], NOW + e_interval * DAY)

    def test_input_is_not_modified_and_grade_is_validated(self):
        item = card()
        before = dict(item)
        v.sm2(item, 4, NOW)
        self.assertEqual(item, before)
        for bad in (-1, 6, 3.5, "4", None, True):
            with self.subTest(bad=bad), self.assertRaises(v.VocabError):
                v.sm2(item, bad, NOW)

    def test_ease_floor_over_many_hard_passes(self):
        item = card()
        for _ in range(30):
            item = v.sm2(item, 3, NOW)
        self.assertGreaterEqual(item["ease"], 1.3)


class Items(unittest.TestCase):
    def test_new_card_is_due_now_and_has_defaults(self):
        c = card("  Hola ")
        self.assertEqual((c["word"], c["due"], c["interval"], c["ease"], c["reps"]), ("Hola", NOW, 0, 2.5, 0))
        self.assertEqual(c["startMs"], 1500)

    def test_id_is_stable_across_case_and_spaces(self):
        self.assertEqual(card("Hola")["id"], card(" hola ")["id"])
        self.assertNotEqual(card("hola", "es")["id"], card("hola", "pt")["id"])

    def test_validation(self):
        with self.assertRaises(v.VocabError):
            v.make_item("", "x", "", "es", "", 0, NOW)
        with self.assertRaises(v.VocabError):
            v.make_item("hola", "x", "", "xx!", "", 0, NOW)
        c = v.make_item("a" * 500, "t" * 500, "s" * 900, "es", "e" * 500, "oops", NOW)
        self.assertEqual((len(c["word"]), len(c["translation"]), len(c["sentence"]), len(c["episode"]), c["startMs"]), (80, 200, 500, 200, 0))

    def test_dedup_keeps_the_original_and_fills_gaps(self):
        first = card("hola", translation="")
        items, kept, added = v.add([], first)
        self.assertTrue(added)
        again = card("HOLA", translation="cześć", sentence="inne zdanie")
        items, kept, added = v.add(items, again)
        self.assertFalse(added)
        self.assertEqual(len(items), 1)
        self.assertEqual(kept["translation"], "cześć")                 # brakujące pole uzupełnione
        self.assertEqual(kept["sentence"], "Hola, qué tal")            # istniejące zostaje

    def test_limit(self):
        items = []
        for i in range(3):
            items, _, _ = v.add(items, card(f"w{i}"), limit=3)
        with self.assertRaises(v.VocabError) as ctx:
            v.add(items, card("w9"), limit=3)
        self.assertEqual(ctx.exception.code, 409)
        items, _, added = v.add(items, card("w1"), limit=3)             # duplikat przy pełnym słowniczku nie jest błędem
        self.assertFalse(added)

    def test_remove_and_review_unknown(self):
        items, c, _ = v.add([], card())
        items, removed = v.remove(items, c["id"])
        self.assertTrue(removed)
        self.assertEqual(v.remove(items, "nie-ma")[1], False)
        with self.assertRaises(v.VocabError) as ctx:
            v.review([], "nie-ma", 4, NOW)
        self.assertEqual(ctx.exception.code, 404)

    def test_due_filtering_and_order(self):
        a = dict(card("a"), due=NOW - 100)
        b = dict(card("b"), due=NOW + 5)
        c = dict(card("c"), due=NOW - 500)
        items = [a, b, c]
        self.assertEqual([i["word"] for i in v.due_items(items, NOW)], ["c", "a"])
        self.assertEqual(v.due_count(items, NOW), 2)
        self.assertEqual([i["word"] for i in v.ordered(items)], ["c", "a", "b"])


class Disk(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.folder = Path(self.tmp.name) / "vocab"

    def test_round_trip_and_isolation_between_users(self):
        store = v.Store(self.folder, lambda: NOW)
        store.apply("ala", lambda items, now: v.add(items, card("hola"))[:2])
        self.assertEqual(len(store.items("ala")), 1)
        self.assertEqual(store.items("ola"), [])
        self.assertEqual(len(list(self.folder.glob("*.json"))), 1)
        self.assertEqual(list(self.folder.glob("*.tmp")), [])           # zapis atomowy nie zostawia plików tymczasowych
        self.assertNotIn("ala", next(self.folder.glob("*.json")).name)  # nazwa pliku to skrót, nie login

    def test_corrupt_file_is_set_aside(self):
        self.folder.mkdir(parents=True)
        path = v.user_file(self.folder, "ala")
        path.write_text("{nie json", encoding="utf-8")
        self.assertEqual(v.Store(self.folder).items("ala"), [])
        self.assertTrue(list(self.folder.glob("*.corrupt-*")))

    def test_unchanged_list_is_not_rewritten(self):
        store = v.Store(self.folder, lambda: NOW)
        store.apply("ala", lambda items, now: (items, None))
        self.assertFalse(list(self.folder.glob("*.json")))

    def test_file_format(self):
        store = v.Store(self.folder, lambda: NOW)
        store.apply("ala", lambda items, now: v.add(items, card("hola"))[:2])
        data = json.loads(next(self.folder.glob("*.json")).read_text(encoding="utf-8"))
        self.assertEqual(data["v"], 1)
        self.assertEqual(set(data["items"][0]), {"id", "word", "translation", "sentence", "lang", "episode", "startMs", "added", "due",
                                                  "interval", "ease", "reps"})


if __name__ == "__main__":
    unittest.main()
