import json
import re
import tempfile
import unittest
import urllib.parse

import notify_api
import notify_events as ne

NOW = [1_800_000_000]
DAY = 86400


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


class Routes(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        NOW[0] = 1_800_000_000
        self.api = Api()
        notify_api.register_routes(self.api, self.tmp.name, now=lambda: NOW[0])
        self.store = ne.Events(f"{self.tmp.name}/notify-events.json", lambda: NOW[0])

    def call(self, method, path, user="ala", body=None):
        route = urllib.parse.urlsplit(path).path
        for verb, pattern, function, auth in self.api.routes:
            if verb == method and re.fullmatch(pattern, route):
                self.assertTrue(auth, "trasa musi wymagać tokenu Navidrome")
                handler = Handler(path, body)
                function(handler, re.fullmatch(pattern, route), user)
                return handler.sent
        self.fail("brak trasy " + method + " " + route)

    def feed(self, query="", user="ala"):
        return self.call("GET", "/piterfy-api/notify/feed" + query, user)

    def event(self, key, group="episode", at=None, show="Audycja", artist="Ala"):
        target = {"type": "episode", "id": "s1", "show": show} if group == "episode" else {"type": "album", "id": "a1", "artist": artist}
        return ne.make_event(group, key, "Tytuł", "Tekst", NOW[0] if at is None else at, target)

    def test_all_routes_require_the_navidrome_token(self):
        self.assertEqual(sorted((m, p) for m, p, f, auth in self.api.routes if auth),
                         [("GET", "/piterfy-api/notify/feed"), ("GET", "/piterfy-api/notify/settings"), ("POST", "/piterfy-api/notify/settings")])
        self.assertEqual(len(self.api.routes), 3)

    def test_empty_feed_has_now_and_items(self):
        code, body, headers = self.feed()
        self.assertEqual((code, body), (200, {"now": NOW[0], "items": []}))
        self.assertEqual(headers.get("Cache-Control"), "no-cache")

    def test_feed_returns_contract_fields_in_ascending_order(self):
        self.store.add([self.event("b", at=NOW[0] - 10), self.event("a", at=NOW[0] - 20)])
        code, body, _ = self.feed()
        self.assertEqual(code, 200)
        self.assertEqual([e["at"] for e in body["items"]], [NOW[0] - 20, NOW[0] - 10])
        self.assertEqual(set(body["items"][0]), {"id", "group", "title", "text", "at", "target"})

    def test_since_and_limit_parameters(self):
        self.store.add([self.event(f"k{i}", at=NOW[0] - 100 + i) for i in range(10)])
        self.assertEqual(len(self.feed("?since=0&limit=3")[1]["items"]), 3)
        self.assertEqual(len(self.feed(f"?since={NOW[0] - 100 + 7}")[1]["items"]), 2)
        self.assertEqual(len(self.feed("?limit=9999")[1]["items"]), 10)

    def test_bad_numbers_are_400(self):
        self.assertEqual(self.feed("?since=abc")[0], 400)
        self.assertEqual(self.feed("?limit=x")[0], 400)

    def test_settings_default_shape(self):
        code, body, _ = self.call("GET", "/piterfy-api/notify/settings")
        self.assertEqual((code, body), (200, {"groups": {"episode": True, "album": True, "discovery": True},
                                              "muted": {"shows": [], "artists": []}}))

    def test_disabling_a_group_changes_that_users_feed_only(self):
        self.store.add([self.event("e"), self.event("a", "album")])
        code, body, _ = self.call("POST", "/piterfy-api/notify/settings", "ala", {"groups": {"album": False}})
        self.assertEqual((code, body["groups"]["album"]), (200, False))
        self.assertEqual({e["group"] for e in self.feed(user="ala")[1]["items"]}, {"episode"})
        self.assertEqual({e["group"] for e in self.feed(user="ola")[1]["items"]}, {"episode", "album"})

    def test_muting_a_show_and_an_artist(self):
        self.store.add([self.event("e1", show="Raport"), self.event("e2", show="Inna"),
                        self.event("a1", "album", artist="Ala"), self.event("a2", "album", artist="Ola")])
        self.call("POST", "/piterfy-api/notify/settings", body={"mute": {"type": "show", "name": "Raport", "on": True}})
        code, body, _ = self.call("POST", "/piterfy-api/notify/settings", body={"mute": {"type": "artist", "name": "Ala", "on": True}})
        self.assertEqual(body["muted"], {"shows": ["Raport"], "artists": ["Ala"]})
        names = {e["target"].get("show") or e["target"].get("artist") for e in self.feed()[1]["items"]}
        self.assertEqual(names, {"Inna", "Ola"})
        self.call("POST", "/piterfy-api/notify/settings", body={"mute": {"type": "show", "name": "Raport", "on": False}})
        self.assertEqual(len(self.feed()[1]["items"]), 3)

    def test_settings_persist_between_requests(self):
        self.call("POST", "/piterfy-api/notify/settings", body={"muted": {"shows": ["X", "Y"]}})
        self.assertEqual(self.call("GET", "/piterfy-api/notify/settings")[1]["muted"]["shows"], ["X", "Y"])

    def test_bad_settings_are_400(self):
        for bad in ({"groups": {"zła": True}}, {"groups": {"album": 1}}, {"mute": {"type": "show", "name": "X"}}, [], "tekst"):
            self.assertEqual(self.call("POST", "/piterfy-api/notify/settings", body=bad)[0], 400, repr(bad))

    def test_invalid_json_is_400(self):
        self.assertEqual(self.call("POST", "/piterfy-api/notify/settings", body=b"{{{")[0], 400)

    def test_old_events_are_not_served(self):
        self.store.add([self.event("old", at=NOW[0] - 13 * DAY)])
        NOW[0] += 2 * DAY
        self.assertEqual(self.feed()[1]["items"], [])


if __name__ == "__main__":
    unittest.main()
