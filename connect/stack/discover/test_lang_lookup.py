import tempfile
import unittest
from pathlib import Path

import lang_lookup as ll
import translate


class Backend:
    """Atrapa silnika tłumaczeń: słownik słowo → przekład, zlicza wywołania."""
    name = "fake"

    def __init__(self, table=None, fail=False):
        self.table, self.fail, self.calls = table or {}, fail, []

    def translate(self, texts, source, target):
        self.calls.append((list(texts), source, target))
        if self.fail:
            raise translate.BackendError("limit dzienny")
        return [self.table.get(t, "tłum:" + t) for t in texts]


class Normalize(unittest.TestCase):
    def test_lowercase_and_edge_punctuation(self):
        self.assertEqual(ll.normalize_word(" ¿Cómo? "), "cómo")
        self.assertEqual(ll.normalize_word("«Hola,»"), "hola")
        self.assertEqual(ll.normalize_word("L'homme"), "l'homme")
        self.assertEqual(ll.normalize_word("bien-être."), "bien-être")

    def test_rejects_empty_and_too_long(self):
        for bad in ("", "   ", "¿?!", None):
            with self.subTest(bad=bad), self.assertRaises(ll.BadRequest):
                ll.normalize_word(bad)
        with self.assertRaises(ll.BadRequest):
            ll.normalize_word("a" * 41)
        self.assertEqual(ll.normalize_word("a" * 40), "a" * 40)

    def test_language_codes(self):
        self.assertEqual(ll.clean_lang("ES"), "es")
        self.assertEqual(ll.clean_lang("pt-BR"), "pt")
        self.assertEqual(ll.clean_lang("", "pl"), "pl")
        for bad in ("", "xx", "klingon", "es!"):
            with self.subTest(bad=bad), self.assertRaises(ll.BadRequest):
                ll.clean_lang(bad)


class Lookup(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.dir = Path(self.tmp.name) / "lang-lookup"

    def look(self, word, backends, sentence="", source="es", target="pl"):
        return ll.lookup(word, sentence, source, target, backends, self.dir)

    def test_ready_answer_has_the_contract_fields(self):
        r = self.look("¿Hola?", [Backend({"hola": "cześć"})])
        self.assertEqual(r, {"word": "hola", "from": "es", "to": "pl", "translation": "cześć", "alternatives": [], "status": "ready"})

    def test_second_lookup_comes_from_cache(self):
        backend = Backend({"hola": "cześć"})
        self.look("hola", [backend])
        again = self.look("HOLA", [backend])
        self.assertEqual(again["translation"], "cześć")
        self.assertEqual(len(backend.calls), 1)

    def test_cache_depends_on_language_pair_and_sentence(self):
        backend = Backend()
        self.look("hola", [backend], source="es")
        self.look("hola", [backend], source="pt")
        self.look("hola", [backend], sentence="Hola amigo")
        self.assertEqual(len(backend.calls), 3)

    def test_no_backend_is_unavailable_not_an_error(self):
        r = self.look("hola", [])
        self.assertEqual((r["status"], r["translation"], r["alternatives"]), ("unavailable", "", []))

    def test_backend_failure_is_unavailable_and_is_not_cached(self):
        broken = Backend(fail=True)
        self.assertEqual(self.look("hola", [broken])["status"], "unavailable")
        self.assertFalse(list(self.dir.glob("*.json")) if self.dir.exists() else [])
        self.assertEqual(self.look("hola", [Backend({"hola": "cześć"})])["translation"], "cześć")

    def test_falls_through_to_the_next_backend(self):
        r = self.look("hola", [Backend(fail=True), Backend({"hola": "cześć"})])
        self.assertEqual((r["status"], r["translation"]), ("ready", "cześć"))

    def test_unexpected_backend_exception_does_not_escape(self):
        class Boom(Backend):
            def translate(self, *a):
                raise KeyError("x")
        self.assertEqual(self.look("hola", [Boom()])["status"], "unavailable")

    def test_empty_translation_is_unavailable(self):
        self.assertEqual(self.look("hola", [Backend({"hola": "  "})])["status"], "unavailable")

    def test_same_language_is_unavailable(self):
        backend = Backend()
        self.assertEqual(self.look("hola", [backend], source="pl", target="pl")["status"], "unavailable")
        self.assertEqual(backend.calls, [])

    def test_bad_parameters_raise(self):
        with self.assertRaises(ll.BadRequest):
            self.look("", [Backend()])
        with self.assertRaises(ll.BadRequest):
            self.look("hola", [Backend()], source="xx")

    def test_sentence_is_sent_together_with_the_word(self):
        backend = Backend({"banco": "ławka", "Me siento en el banco.": "Siadam na ławce."})
        r = self.look("banco", [backend], sentence="Me siento en el banco.")
        self.assertEqual(backend.calls[0][0], ["banco", "Me siento en el banco."])
        self.assertEqual(r["translation"], "ławka")

    def test_context_alternative_when_the_sentence_uses_another_word(self):
        backend = Backend({"banco": "bank", "Me siento en el banco.": "Siadam na ławce"})
        r = self.look("banco", [backend], sentence="Me siento en el banco.")
        self.assertEqual(r["translation"], "bank")
        self.assertEqual(r["alternatives"], ["ławce"])        # to samo miejsce w zdaniu (ostatnie słowo)

    def test_no_alternative_when_context_confirms_the_translation(self):
        backend = Backend({"banco": "ławka", "Me siento en el banco.": "Siadam na ławka"})
        self.assertEqual(self.look("banco", [backend], sentence="Me siento en el banco.")["alternatives"], [])

    def test_alternatives_survive_the_cache(self):
        backend = Backend({"banco": "bank", "Me siento en el banco.": "Siadam na ławce"})
        self.look("banco", [backend], sentence="Me siento en el banco.")
        again = self.look("banco", [backend], sentence="Me siento en el banco.")
        self.assertEqual(again["alternatives"], ["ławce"])
        self.assertEqual(len(backend.calls), 1)

    def test_long_sentence_is_trimmed(self):
        backend = Backend()
        self.look("hola", [backend], sentence="x " * 400)
        self.assertLessEqual(len(backend.calls[0][0][1]), ll.MAX_SENTENCE)

    def test_without_configured_backends_uses_the_environment(self):
        saved = translate.configured_backends
        translate.configured_backends = lambda env=None: []
        try:
            self.assertEqual(ll.lookup("hola", "", "es", "pl", None, self.dir)["status"], "unavailable")
        finally:
            translate.configured_backends = saved


class Limit(unittest.TestCase):
    def test_rate_limit_is_per_user_and_expires(self):
        clock = {"t": 1000.0}
        limiter = ll.RateLimit(limit=3, now=lambda: clock["t"])
        self.assertEqual([limiter.allow("a") for _ in range(4)], [True, True, True, False])
        self.assertTrue(limiter.allow("b"))
        clock["t"] += 61
        self.assertTrue(limiter.allow("a"))


if __name__ == "__main__":
    unittest.main()
