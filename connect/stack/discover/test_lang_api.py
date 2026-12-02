import json
import tempfile
import unittest
import urllib.parse

import lang_api
import lang_lookup
import translate
import vocab

NOW = [1_800_000_000]


class Api:
    """Atrapa profile_api: zapamiętuje trasy; `user` podaje test (w prawdziwym serwerze to nazwa z tokenu Navidrome)."""

    def __init__(self):
        self.routes = []

    def register(self, method, pattern, function, auth=True):
        self.routes.append((method, pattern, function, auth))


class Handler:
    def __init__(self, path, body=None):
        self.path, self.body, self.sent = path, body, None

    def send(self, code, body="", ctype="", headers=None):
        self.sent = (code, json.loads(body), headers or {})

    def read_json(self, limit=65536):
        if isinstance(self.body, bytes):
            return json.loads(self.body)
        if len(json.dumps(self.body)) > limit:
            raise ValueError("za duże żądanie")
        return self.body


class Backend:
    name = "fake"

    def __init__(self, fail=False):
        self.fail, self.calls = fail, 0

    def translate(self, texts, source, target):
        self.calls += 1
        if self.fail:
            raise translate.BackendError("limit")
        return ["PL:" + t for t in texts]


class Routes(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        NOW[0] = 1_800_000_000
        self.backend = Backend()
        self.api = Api()
        lang_api.register_routes(self.api, self.tmp.name, backends=[self.backend], now=lambda: NOW[0],
                                 rate_limit=lang_lookup.RateLimit(limit=5, now=lambda: NOW[0]))

    def call(self, method, path, user="ala", body=None):
        route = urllib.parse.urlsplit(path).path
        import re
        for verb, pattern, function, auth in self.api.routes:
            if verb == method and re.fullmatch(pattern, route):
                self.assertTrue(auth, "trasa musi wymagać tokenu Navidrome")
                handler = Handler(path, body)
                function(handler, re.fullmatch(pattern, route), user)
                return handler.sent
        self.fail("brak trasy " + method + " " + route)

    def post(self, body, user="ala"):
        return self.call("POST", "/piterfy-api/vocab", user, body)

    def add(self, word="hola", user="ala", **kw):
        body = {"action": "add", "word": word, "translation": "cześć", "sentence": "Hola, qué tal", "lang": "es", "episode": "ep1",
                "startMs": 1500}
        body.update(kw)
        return self.post(body, user)

    # ── lookup ──

    def test_routes_are_registered_with_auth(self):
        self.assertEqual({(m, p) for m, p, f, a in self.api.routes},
                         {("GET", "/piterfy-api/lang/lookup"), ("GET", "/piterfy-api/vocab"), ("POST", "/piterfy-api/vocab")})
        self.assertTrue(all(a for *_, a in self.api.routes))

    def test_lookup_contract(self):
        code, body, headers = self.call("GET", "/piterfy-api/lang/lookup?word=%C2%BFHola%3F&from=es&to=pl")
        self.assertEqual(code, 200)
        self.assertEqual(body, {"word": "hola", "from": "es", "to": "pl", "translation": "PL:hola", "alternatives": [], "status": "ready"})
        self.assertIn("max-age", headers["Cache-Control"])

    def test_lookup_defaults_target_to_polish_and_uses_sentence(self):
        code, body, _ = self.call("GET", "/piterfy-api/lang/lookup?word=banco&from=es&sentence=Me+siento+en+el+banco")
        self.assertEqual((code, body["to"], body["status"]), (200, "pl", "ready"))

    def test_lookup_bad_parameters_are_400(self):
        for query in ("word=&from=es", "word=hola", "word=hola&from=xx", "word=" + "a" * 41 + "&from=es", "word=hola&from=es&to=zz"):
            with self.subTest(query=query):
                code, body, _ = self.call("GET", "/piterfy-api/lang/lookup?" + query)
                self.assertEqual(code, 400)
                self.assertIn("error", body)

    def test_lookup_engine_failure_is_200_unavailable(self):
        self.backend.fail = True
        code, body, headers = self.call("GET", "/piterfy-api/lang/lookup?word=hola&from=es")
        self.assertEqual((code, body["status"], body["translation"]), (200, "unavailable", ""))
        self.assertEqual(headers["Cache-Control"], "no-cache")

    def test_lookup_without_engine_is_unavailable(self):
        api = Api()
        lang_api.register_routes(api, self.tmp.name, backends=[], now=lambda: NOW[0])
        handler = Handler("/piterfy-api/lang/lookup?word=hola&from=es")
        api.routes[0][2](handler, None, "ala")
        self.assertEqual((handler.sent[0], handler.sent[1]["status"]), (200, "unavailable"))

    def test_lookup_rate_limit_answers_unavailable_without_calling_the_engine(self):
        for i in range(5):
            self.call("GET", f"/piterfy-api/lang/lookup?word=w{i}&from=es")
        calls = self.backend.calls
        code, body, _ = self.call("GET", "/piterfy-api/lang/lookup?word=nowe&from=es")
        self.assertEqual((code, body["status"]), (200, "unavailable"))
        self.assertEqual(self.backend.calls, calls)
        self.assertEqual(self.call("GET", "/piterfy-api/lang/lookup?word=inne&from=es", user="ola")[1]["status"], "ready")

    # ── słowniczek ──

    def test_empty_vocab(self):
        self.assertEqual(self.call("GET", "/piterfy-api/vocab")[1], {"items": [], "due": 0})

    def test_add_then_get(self):
        code, body, _ = self.add()
        self.assertEqual(code, 200)
        self.assertTrue(body["ok"] and body["added"])
        item = body["item"]
        self.assertEqual((item["word"], item["translation"], item["lang"], item["episode"], item["startMs"], item["reps"]),
                         ("hola", "cześć", "es", "ep1", 1500, 0))
        self.assertEqual(body["due"], 1)                         # nowa pozycja jest do powtórki od razu
        listing = self.call("GET", "/piterfy-api/vocab")[1]
        self.assertEqual((len(listing["items"]), listing["due"]), (1, 1))
        self.assertEqual(set(listing["items"][0]), {"id", "word", "translation", "sentence", "lang", "episode", "startMs", "added", "due",
                                                    "interval", "ease", "reps"})

    def test_duplicate_add_does_not_duplicate(self):
        first = self.add("hola")[1]["item"]["id"]
        code, body, _ = self.add("HOLA")
        self.assertEqual((code, body["added"], body["item"]["id"]), (200, False, first))
        self.assertEqual(len(self.call("GET", "/piterfy-api/vocab")[1]["items"]), 1)

    def test_vocab_is_per_user(self):
        self.add("hola", user="ala")
        self.assertEqual(self.call("GET", "/piterfy-api/vocab", user="ola")[1]["items"], [])

    def test_review_schedules_with_sm2(self):
        item = self.add()[1]["item"]
        code, body, _ = self.post({"action": "review", "id": item["id"], "grade": 5})
        self.assertEqual(code, 200)
        self.assertEqual((body["item"]["reps"], body["item"]["interval"], body["item"]["due"]), (1, 1, NOW[0] + 86400))
        self.assertEqual(body["due"], 0)
        NOW[0] += 86400
        self.assertEqual(self.call("GET", "/piterfy-api/vocab")[1]["due"], 1)       # po dobie znów do powtórki
        body = self.post({"action": "review", "id": item["id"], "grade": 4})[1]
        self.assertEqual((body["item"]["reps"], body["item"]["interval"]), (2, 6))
        body = self.post({"action": "review", "id": item["id"], "grade": 1})[1]
        self.assertEqual((body["item"]["reps"], body["item"]["interval"]), (0, 1))

    def test_review_errors(self):
        item = self.add()[1]["item"]
        self.assertEqual(self.post({"action": "review", "id": item["id"], "grade": 9})[0], 400)
        self.assertEqual(self.post({"action": "review", "id": item["id"]})[0], 400)
        self.assertEqual(self.post({"action": "review", "id": "nie-ma", "grade": 3})[0], 404)

    def test_list_due_only(self):
        a = self.add("a")[1]["item"]
        self.add("b")
        self.post({"action": "review", "id": a["id"], "grade": 5})
        everything = self.post({"action": "list"})[1]
        due = self.post({"action": "list", "due": True})[1]
        self.assertEqual((len(everything["items"]), everything["due"]), (2, 1))
        self.assertEqual([i["word"] for i in due["items"]], ["b"])
        self.assertEqual(due["due"], 1)

    def test_remove(self):
        item = self.add()[1]["item"]
        body = self.post({"action": "remove", "id": item["id"]})[1]
        self.assertEqual((body["ok"], body["removed"], body["due"]), (True, True, 0))
        self.assertFalse(self.post({"action": "remove", "id": item["id"]})[1]["removed"])
        self.assertEqual(self.call("GET", "/piterfy-api/vocab")[1]["items"], [])

    def test_validation_errors_are_400(self):
        self.assertEqual(self.post({"action": "add", "word": "", "lang": "es"})[0], 400)
        self.assertEqual(self.post({"action": "add", "word": "hola", "lang": "xx"})[0], 400)
        self.assertEqual(self.post({"action": "nie-ma"})[0], 400)
        self.assertEqual(self.post([1, 2])[0], 400)
        self.assertEqual(self.post(b"{zly json")[0], 400)

    def test_full_vocab_is_409(self):
        saved = vocab.MAX_ITEMS
        original_add = vocab.add
        vocab.add = lambda items, item, limit=2: original_add(items, item, limit)
        try:
            self.add("a")
            self.add("b")
            code, body, _ = self.add("c")
        finally:
            vocab.add = original_add
            vocab.MAX_ITEMS = saved
        self.assertEqual(code, 409)
        self.assertIn("pełny", body["error"])


if __name__ == "__main__":
    unittest.main()
