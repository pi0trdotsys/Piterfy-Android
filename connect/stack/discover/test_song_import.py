import json
import tempfile
import unittest

import song_import as si

EXPORTIFY = ('Track URI,Track Name,Album Name,Artist Name(s),Release Date,Duration (ms),ISRC\n'
             'spotify:track:1,"One More Time","Discovery","Daft Punk",2001,320000,GBDUW0000053\n'
             'spotify:track:2,"Miłość, tak","Płyta","Zespół;Gość",2020,200400,\n'
             'spotify:track:1,"One More Time","Discovery","Daft Punk",2001,320000,GBDUW0000053\n')


def song(i, title, artist, seconds=200, **extra):
    return {"id": i, "title": title, "artist": artist, "albumArtist": artist, "duration": seconds, **extra}


def entries(*rows):
    return si.dedupe([{"title": t, "artist": a, "album": "", "isrc": "", "duration": d} for t, a, d in rows])


class Reading(unittest.TestCase):
    def test_exportify_csv(self):
        one, = si.parse("\ufeff" + EXPORTIFY, "Moje")
        self.assertEqual((one["name"], len(one["entries"])), ("Moje", 2))          # powtórka wypada
        self.assertEqual(one["entries"][0]["isrc"], "GBDUW0000053")
        self.assertEqual((one["entries"][1]["title"], one["entries"][1]["duration"]), ("Miłość, tak", 200))

    def test_semicolon_csv_and_windows_lines(self):
        one, = si.parse("Title;Artist\r\nA;B\r\nC;D\r\n")
        self.assertEqual([e["title"] for e in one["entries"]], ["A", "C"])

    def test_spotify_account_data(self):
        liked, = si.parse(json.dumps({"tracks": [{"artist": "A", "album": "B", "track": "C"}]}))
        self.assertEqual(liked["entries"][0]["title"], "C")
        two = si.parse(json.dumps({"playlists": [
            {"name": "Rano", "items": [{"track": {"trackName": "X", "artistName": "Y"}}, {"track": None, "episode": {}}]},
            {"name": "Pusta", "items": []},
            {"name": "Noc", "items": [{"track": {"trackName": "Z", "artistName": "Y"}}]}]}))
        self.assertEqual([(l["name"], len(l["entries"])) for l in two], [("Rano", 1), ("Noc", 1)])

    def test_plain_text(self):
        one, = si.parse("1. Daft Punk - One More Time\nnic\nA-ha – Take On Me\n\n")
        self.assertEqual([(e["artist"], e["title"]) for e in one["entries"]], [("Daft Punk", "One More Time"), ("A-ha", "Take On Me")])
        self.assertEqual(one["skipped"], 1)

    def test_clear_refusals(self):
        for text, part in (("", "pusta"), ("https://open.spotify.com/playlist/x", "link"), ("{zepsute", "JSON"), ("bla", "Nie znalazłem"), ("[1]", "JSON")):
            with self.assertRaises(si.ImportProblem) as caught:
                si.parse(text)
            self.assertIn(part, str(caught.exception))

    def test_other_alphabets_are_not_merged(self):
        self.assertEqual(len(entries(("愛", "宇多田ヒカル", None), ("恋", "星野源", None), ("Кукушка", "Кино", None))), 3)


class Matching(unittest.TestCase):
    def found(self, rows, songs):
        return list(si.match(entries(*rows), songs).values())

    def test_extra_words_and_typos(self):
        songs = [song("a", "Shallow (From A Star Is Born)", "Lady Gaga", 216), song("b", "Bohemian Rapsody", "Queen", 355)]
        self.assertEqual(self.found([("Shallow", "Lady Gaga", 215), ("Bohemian Rhapsody", "Queen", 354)], songs), ["a", "b"])

    def test_never_another_version(self):
        for title in ("Song (Live)", "Song - Remix", "Song (Slowed)", "Song (Acoustic)", "Song (Boaz van de Beatz Rework)", "Song (Xotix Flip)",
                      "Song (Inst)", "Song (Alternative Version)"):
            self.assertEqual(self.found([("Song", "A", 200)], [song("x", title, "A", 200)]), [], title)
            self.assertEqual(self.found([(title, "A", 200)], [song("x", "Song", "A", 200)]), [], title)

    def test_loose_needs_artist_length_and_number(self):
        self.assertEqual(self.found([("Shallow", "Lady Gaga", 215)], [song("a", "Shallow (From X)", "Inny", 215)]), [])
        self.assertEqual(self.found([("Shallow", "Lady Gaga", 215)], [song("a", "Shallow (From X)", "Lady Gaga", 240)]), [])
        self.assertEqual(self.found([("Shallow", "Lady Gaga", None)], [song("a", "Shallow (From X)", "Lady Gaga", 215)]), [])
        self.assertEqual(self.found([("Long Story Part 1", "A", 200)], [song("a", "Long Story Part 2", "A", 200)]), [])

    def test_literal_for_other_alphabets(self):
        songs = [song("a", "Кукушка", "Кино", 400), song("b", "恋", "星野源", 200)]
        self.assertEqual(self.found([("恋", "星野源", 201), ("Кукушка", "Кино", None), ("愛", "星野源", 200)], songs), ["b", "a"])

    def test_missing_files_do_not_count(self):
        self.assertEqual(self.found([("A", "B", 200)], [song("a", "A", "B", 200, missing=True)]), [])


class FakeNavidrome:
    def __init__(self, songs):
        self.library, self.playlists, self.user = songs, {}, "ja"

    def songs(self):
        return self.library

    def create(self, name, comment):
        self.playlists[f"p{len(self.playlists)}"] = []
        return f"p{len(self.playlists) - 1}"

    def add(self, playlist, ids):
        self.playlists[playlist] += ids

    def exists(self, playlist):
        return playlist in self.playlists


class Handler:
    def __init__(self, body):
        self.body, self.headers = body, {"X-ND-Authorization": "Bearer x"}

    def read_json(self, limit=65536):
        if len(json.dumps(self.body)) > limit:
            raise ValueError
        return self.body

    def send(self, code, body, ctype, headers):
        self.code, self.reply = code, json.loads(body)


class Routes(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.dir, self.nd, self.routes = folder.name, FakeNavidrome([song("s1", "One More Time", "Daft Punk", 320)]), {}
        api = type("Api", (), {"register": lambda _, verb, path, fn: self.routes.update({(verb, path.rsplit("/", 1)[1]): fn})})()
        si.register_routes(api, self.dir, lambda auth: self.nd, lambda m: None)

    def call(self, verb, name, body=None, user="ja"):
        handler = Handler(body or {})
        self.routes[(verb, name)](handler, None, user)
        return handler.code, handler.reply

    def refresh(self):
        return si.refresh(self.dir, lambda: self.nd, lambda m: None)

    def test_playlist_fills_itself_and_keeps_manual_changes(self):
        code, reply = self.call("POST", "import", {"text": EXPORTIFY, "name": "Moje"})
        one = reply["imports"][0]
        self.assertEqual((code, one["have"], one["total"], one["missing"][0]["title"]), (200, 1, 2, "Miłość, tak"))
        self.assertEqual(self.nd.playlists["p0"], ["s1"])
        self.nd.playlists["p0"] = []                                   # utwór usunięty ręcznie nie wraca
        self.nd.library.append(song("s2", "Milosc, tak", "Zespół", 201))
        self.assertEqual(self.refresh(), 1)
        self.assertEqual(self.nd.playlists["p0"], ["s2"])
        self.assertEqual(self.refresh(), 0)
        self.assertEqual(self.call("GET", "import")[1]["imports"][0]["have"], 2)

    def test_deleted_playlist_stays_deleted(self):
        one = self.call("POST", "import", {"text": EXPORTIFY})[1]["imports"][0]
        self.nd.playlists.clear()
        self.assertTrue(self.call("POST", "check", {"id": one["id"]})[1]["import"]["removed"])
        self.assertEqual((self.refresh(), self.nd.playlists), (0, {}))

    def test_someone_elses_hidden_playlist_is_not_marked_deleted(self):
        self.call("POST", "import", {"text": EXPORTIFY}, user="ktoś")
        self.nd.exists = lambda playlist: False
        self.assertEqual(self.refresh(), 0)
        self.assertFalse(self.call("GET", "import", user="ktoś")[1]["imports"][0]["removed"])

    def test_other_user_sees_and_changes_nothing(self):
        one = self.call("POST", "import", {"text": EXPORTIFY})[1]["imports"][0]
        self.assertEqual(self.call("GET", "import", user="ktoś")[1]["imports"], [])
        self.assertEqual(self.call("POST", "remove", {"id": one["id"]}, user="ktoś")[0], 404)
        self.assertEqual(self.call("POST", "remove", {"id": one["id"]})[0], 200)
        self.assertEqual(self.call("GET", "import")[1]["imports"], [])
        self.assertIn("p0", self.nd.playlists)                         # playlista zostaje

    def test_bad_file_creates_no_playlist(self):
        self.assertEqual(self.call("POST", "import", {"text": "bla"})[0], 400)
        self.assertEqual(self.nd.playlists, {})

    def test_one_broken_playlist_does_not_stop_the_rest(self):
        for name in "AB":
            self.call("POST", "import", {"text": EXPORTIFY, "name": name})
        self.nd.library.append(song("s2", "Miłość, tak", "Zespół", 201))
        add = self.nd.add
        self.nd.add = lambda playlist, ids: add(playlist, ids) if playlist == "p1" else 1 / 0
        self.assertEqual(self.refresh(), 1)
        self.assertEqual(self.nd.playlists["p1"], ["s1", "s2"])


if __name__ == "__main__":
    unittest.main()
