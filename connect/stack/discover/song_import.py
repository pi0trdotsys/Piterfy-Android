"""Import listy utworów (Spotify i inne): dopasowanie do biblioteki, playlista i lista braków.

Strona (#/import) wysyła treść pliku albo wklejoną listę. Rozumiemy:
  • CSV z Exportify (polubione i playlisty) oraz inne CSV z kolumnami tytułu i wykonawcy,
  • JSON z „Pobierz swoje dane” w Spotify (YourLibrary.json, Playlist1.json — ten drugi może mieć wiele playlist),
  • zwykły tekst: „Wykonawca - Tytuł” w wierszu.
Utwory, które już są w bibliotece, trafiają na playlistę. Brakujące zostają na liście importu i pętla główna (`refresh`) dopisuje je do
playlisty, gdy pojawią się w bibliotece — bez względu na to, skąd pochodzą pliki. Moduł sam niczego nie pobiera z sieci.

Dopasowanie ma dwa przejścia: `charts.match` (ISRC, potem ten sam tytuł) i luźniejsze `loose_match` (dopiski w tytule, literówki),
które nigdy nie łączy różnych wersji (live, remix, slowed…) i wymaga zgodnej długości.

Playlista należy do użytkownika: tylko dopisujemy brakujące utwory na koniec, więc ręczne zmiany kolejności zostają, a utwór usunięty ręcznie
nie wraca (pamiętamy, co już dodaliśmy). Usunięta playlista też nie jest odtwarzana.
"""

import csv
import io
import json
import re
import threading
import uuid
from datetime import datetime, timezone
from difflib import SequenceMatcher
from pathlib import Path

import charts

FILE = "song-imports.json"
MAX_BYTES = 8 * 1024 * 1024
MAX_TRACKS = 20000
MAX_IMPORTS = 50
LOOSE_SECONDS = 6          # przy luźnym tytule długość musi się zgadzać ściślej niż w charts.match
LOOSE_RATIO = 0.88
PLAYLIST_CHUNK = 200
COMMENT = "Import listy utworów do Piterfy"
VARIANTS = {"live", "remix", "rmx", "slowed", "sped", "nightcore", "acoustic", "akustycznie", "instrumental", "karaoke", "cover", "demo", "edit",
            "mix", "reverb", "acapella", "koncert", "unplugged", "orchestral", "symphonic", "8d", "extended", "vip", "bootleg", "mashup",
            "rework", "flip", "inst", "alternative", "alternate", "refix", "redux", "dub", "club", "session", "sessions", "stripped", "piano", "8bit"}
TITLE_COLUMNS = ("track name", "track", "title", "song", "song name", "tytul", "utwor", "nazwa utworu")
ARTIST_COLUMNS = ("artist name(s)", "artist names", "artist name", "artist", "artists", "wykonawca", "artysta")
ALBUM_COLUMNS = ("album name", "album", "album title")
ISRC_COLUMNS = ("isrc",)
MS_COLUMNS = ("duration (ms)", "track duration (ms)", "duration_ms")
_LOCK = threading.RLock()
_BUSY = threading.Lock()   # jedno dopasowanie naraz (pętla główna i strona): inaczej obie mogłyby dopisać ten sam utwór


class ImportProblem(ValueError):
    """Treść, której nie umiemy wczytać; komunikat jest dla użytkownika."""


# ── czytanie listy ──

def _entry(title, artist, album="", isrc="", seconds=None):
    title, artist = str(title or "").strip()[:300], str(artist or "").strip()[:300]
    if not title or not artist:
        return None
    return {"title": title, "artist": artist, "album": str(album or "").strip()[:300], "isrc": str(isrc or "").strip()[:20], "duration": seconds}


def _column(names, wanted):
    folded = {charts.fold(n) if "(" not in str(n) else str(n).strip().lower(): n for n in names if n}
    return next((folded[w] for w in wanted if w in folded), None)


def _seconds(value):
    try:
        number = float(value) / 1000
        return round(number) if 0 < number < 86400 else None
    except (TypeError, ValueError):
        return None


def parse_csv(text):
    head = text.split("\n", 1)[0]
    delimiter = max(",;\t", key=head.count)
    reader = csv.DictReader(io.StringIO(text), delimiter=delimiter)
    names = reader.fieldnames or []
    title, artist = _column(names, TITLE_COLUMNS), _column(names, ARTIST_COLUMNS)
    if not title or not artist:
        return None
    album, isrc, millis = _column(names, ALBUM_COLUMNS), _column(names, ISRC_COLUMNS), _column(names, MS_COLUMNS)
    rows = []
    for row in reader:
        rows.append(_entry(row.get(title), row.get(artist), row.get(album) if album else "", row.get(isrc) if isrc else "",
                           _seconds(row.get(millis)) if millis else None))
    return [r for r in rows if r]


def parse_json(text, name):
    """[(nazwa listy, wpisy)] z plików danych Spotify albo None, gdy to nie JSON w znanym kształcie."""
    try:
        data = json.loads(text)
    except ValueError:
        return None
    if not isinstance(data, dict):
        return None

    def track(t):
        t = t if isinstance(t, dict) else {}
        return _entry(t.get("track") or t.get("trackName"), t.get("artist") or t.get("artistName"), t.get("album") or t.get("albumName"))

    lists = []
    if isinstance(data.get("tracks"), list):
        lists.append((name or "Polubione ze Spotify", [e for e in map(track, data["tracks"]) if e]))
    for playlist in data.get("playlists") or []:
        if isinstance(playlist, dict):
            items = [track(i.get("track")) for i in playlist.get("items") or [] if isinstance(i, dict)]
            lists.append((str(playlist.get("name") or "Playlista ze Spotify"), [e for e in items if e]))
    return lists


_NUMBERED = re.compile(r"^\s*\d{1,4}[.)]\s+")
_SEPARATOR = re.compile(r"\s+[-–—]\s+|\t")


def parse_text(text):
    """Wiersze „Wykonawca - Tytuł”. Zwraca (wpisy, liczba nieczytelnych wierszy)."""
    rows, bad = [], 0
    for line in text.splitlines():
        line = _NUMBERED.sub("", line).strip()
        if not line:
            continue
        parts = _SEPARATOR.split(line, maxsplit=1)
        entry = _entry(parts[1], parts[0]) if len(parts) == 2 else None
        rows.append(entry) if entry else None
        bad += not entry
    return rows, bad


def _plain(text):
    return " ".join(str(text or "").casefold().split())


def _foreign(text):
    """Czy `charts.fold` zgubiłby litery (cyrylica, japoński…): takie tytuły porównujemy dosłownie, bo ich klucz byłby pusty albo mylący."""
    return any(c.isalpha() and not charts.fold(c) for c in str(text or ""))


def _name_key(e):
    if _foreign(e["title"]) or _foreign(e["artist"]):
        return f"{_plain(e['title'])}|{_plain(e['artist'])}"
    return charts.dedupe_key(e["artist"], e["title"])


def dedupe(entries):
    """Bez powtórek (ten sam ISRC albo ten sam wykonawca i tytuł), z kolejnymi numerami miejsc i identyfikatorami dla `charts.match`."""
    seen, result = set(), []
    for e in entries:
        keys = {("name", _name_key(e))}
        if e["isrc"]:
            keys.add(("isrc", e["isrc"].upper()))
        if keys & seen:
            continue
        seen |= keys
        result.append({**e, "rank": len(result) + 1, "id": f"n{len(result) + 1}"})
    return result


def parse(text, name=""):
    """Treść → [{"name", "entries", "skipped"}]. Rzuca ImportProblem, gdy nic nie da się odczytać."""
    text = str(text or "").lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n").strip()
    name = str(name or "").strip()[:120]
    if not text:
        raise ImportProblem("Lista jest pusta.")
    if "open.spotify.com/" in text and len(text.split()) < 5:
        raise ImportProblem("Sam link nie wystarczy: Spotify nie udostępnia listy bez logowania. Wyeksportuj ją do pliku CSV (Exportify) i wgraj tutaj.")
    skipped = 0
    lists = parse_json(text, name) if text[0] in "{[" else None
    if text[0] in "{[" and lists is None:
        raise ImportProblem("Nie rozpoznaję tego pliku JSON. Wgraj YourLibrary.json albo Playlist1.json z danych Spotify, albo CSV z Exportify.")
    if lists is None:
        rows = parse_csv(text)
        if rows is None:
            rows, skipped = parse_text(text)
        lists = [(name or "Import ze Spotify", rows)]
    result = [{"name": n[:120], "entries": dedupe(e), "skipped": skipped} for n, e in lists if e]
    if not result:
        raise ImportProblem("Nie znalazłem utworów. Potrzebny jest CSV z kolumnami tytułu i wykonawcy albo wiersze „Wykonawca - Tytuł”.")
    if sum(len(r["entries"]) for r in result) > MAX_TRACKS:
        raise ImportProblem(f"To za dużo naraz (najwyżej {MAX_TRACKS} utworów).")
    return result


# ── dopasowanie ──

def _variants(title):
    return set(charts.fold(title).replace("-", " ").split()) & VARIANTS


def _core_title(title):
    """Tytuł bez nawiasów i dopisków po myślniku: „Song (From the Motion Picture)” → „song”."""
    text = re.sub(r"\s*[\(\[][^\)\]]*[\)\]]", "", str(title or ""))
    return charts.clean_title(re.sub(r"\s+-\s+.*$", "", text)) or charts.clean_title(title)


def loose_match(entries, songs, used):
    """Drugie przejście dla wpisów bez dokładnego trafienia: ten sam wykonawca, znana i zgodna długość, ta sama wersja, podobny tytuł."""
    by_artist = {}
    for song in songs:
        for key in charts.artist_keys(song.get("artist")) | charts.artist_keys(song.get("albumArtist")):
            by_artist.setdefault(key, []).append(song)
    result, used = [], set(used)
    for entry in entries:
        if not entry.get("duration") or _foreign(entry["title"]):
            continue
        want, variants, best = _core_title(entry["title"]), _variants(entry["title"]), None
        for song in {s["id"]: s for key in charts.artist_keys(entry["artist"]) for s in by_artist.get(key, [])}.values():
            if song["id"] in used or not song.get("duration") or abs(float(song["duration"]) - entry["duration"]) > LOOSE_SECONDS:
                continue
            if _variants(song.get("title")) != variants:
                continue
            have = _core_title(song.get("title"))
            if re.findall(r"\d+", have) != re.findall(r"\d+", want):   # „Part 1” i „Part 2” to różne utwory
                continue
            ratio = 1.0 if have == want else SequenceMatcher(None, want, have).ratio()
            if ratio >= LOOSE_RATIO and (best is None or ratio > best[0]):
                best = (ratio, song)
        if best:
            used.add(best[1]["id"])
            result.append((entry, best[1], "loose"))
    return result


def literal_match(entries, songs, used):
    """Tytuły lub wykonawcy pisani innym alfabetem: dosłownie ten sam tytuł i wykonawca."""
    index, result, used = {}, [], set(used)
    for song in songs:
        for artist in {song.get("artist"), song.get("albumArtist")}:
            index.setdefault((_plain(song.get("title")), _plain(artist)), []).append(song)
    for entry in entries:
        names = [entry["artist"], *re.split(r"\s*[;,]\s*", entry["artist"])]
        song = next((s for n in names for s in index.get((_plain(entry["title"]), _plain(n)), []) if s["id"] not in used), None)
        if song and (_foreign(entry["title"]) or _foreign(entry["artist"])):
            used.add(song["id"])
            result.append((entry, song, "literal"))
    return result


def match(entries, songs):
    """{id wpisu: id utworu w bibliotece}."""
    songs = [s for s in songs if not s.get("missing")]
    exact = charts.match([{**e, "title": ""} if _foreign(e["title"]) else e for e in entries], songs)   # bez tytułu zostaje samo ISRC
    found = {e["id"]: s["id"] for e, s, _ in exact}
    found.update({e["id"]: s["id"] for e, s, _ in literal_match([e for e in entries if e["id"] not in found], songs, found.values())})
    rest = [e for e in entries if e["id"] not in found]
    found.update({e["id"]: s["id"] for e, s, _ in loose_match(rest, songs, found.values())})
    return found


# ── zapis ──

def load(data_dir):
    with _LOCK:
        try:
            items = json.loads((Path(data_dir) / FILE).read_text(encoding="utf-8"))
        except FileNotFoundError:
            return []
        return items if isinstance(items, list) else []


def save(data_dir, items):
    with _LOCK:
        path = Path(data_dir) / FILE
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(items, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(path)


def update(data_dir, import_id, **fields):
    """Zmienia jeden import; None, gdy w międzyczasie został usunięty."""
    with _LOCK:
        items = load(data_dir)
        item = next((i for i in items if i["id"] == import_id), None)
        if item:
            item.update(fields)
            save(data_dir, items)
        return item


def _now():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def apply_matches(item, songs, add, exists):
    """Dopasowuje import na nowo i dopisuje do playlisty utwory, których jeszcze nie dodaliśmy. Zwraca zmienione pola.

    `add(id playlisty, [id utworów])` i `exists(id playlisty)` rozmawiają z Navidrome."""
    found = match(item["entries"], songs)
    matched = [found[e["id"]] for e in item["entries"] if e["id"] in found]
    fields = {"found": found, "checked": _now()}
    if item.get("removed"):
        return fields
    if not exists(item["playlist"]):
        return {**fields, "removed": True}
    added = list(item.get("added") or [])
    fresh = [i for i in matched if i not in set(added)]
    for start in range(0, len(fresh), PLAYLIST_CHUNK):
        add(item["playlist"], fresh[start:start + PLAYLIST_CHUNK])
    return {**fields, "added": added + fresh}


def summary(item):
    found = item.get("found") or {}
    missing = [{k: e[k] for k in ("title", "artist", "album") if e.get(k)} for e in item["entries"] if e["id"] not in found]
    return {"id": item["id"], "name": item["name"], "created": item["created"], "checked": item.get("checked", ""), "playlist": item.get("playlist", ""),
            "removed": bool(item.get("removed")), "skipped": item.get("skipped", 0), "total": len(item["entries"]),
            "have": len(item["entries"]) - len(missing), "missing": missing}


def refresh(data_dir, client, log=print):
    """Pętla główna: dopełnia playlisty importów z brakami. Biblioteka jest czytana tylko, gdy jest co sprawdzać."""
    def waiting():
        return [i for i in load(data_dir) if not i.get("removed") and len(i.get("found") or {}) < len(i["entries"])]

    if not waiting():
        return 0
    with _BUSY:
        nd, count = client(), 0
        songs = nd.songs()
        for item in waiting():
            try:
                if item.get("user") != nd.user and not nd.exists(item["playlist"]):
                    continue   # cudza prywatna playlista też daje 404; czy naprawdę zniknęła, rozstrzygnie „Sprawdź teraz” jej właściciela
                fields = apply_matches(item, songs, nd.add, nd.exists)
            except Exception as e:  # jedna zła playlista nie może zatrzymać pozostałych
                log(f"Import „{item['name']}”: {e}")
                continue
            new = len(fields.get("added", [])) - len(item.get("added") or [])
            update(data_dir, item["id"], **fields)
            if "added" in fields and new > 0:
                log(f"Import „{item['name']}”: doszło {new} utworów, w bibliotece {len(fields['found'])}/{len(item['entries'])}.")
                count += new
    return count


# ── trasy HTTP ──

def register_routes(profile_api, data_dir, client, log=print):
    """GET /piterfy-api/import, POST /piterfy-api/import (nowa lista), …/check i …/remove. `client(token)` daje dostęp do Navidrome
    z uprawnieniami zalogowanego użytkownika (metody songs, create, add, exists), więc playlisty należą do niego."""
    def reply(handler, code, body):
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", {"Cache-Control": "no-cache"})

    def mine(user):
        return [i for i in load(data_dir) if i.get("user") == user]

    def listing(handler, match_, user):
        reply(handler, 200, {"imports": [summary(i) for i in reversed(mine(user))]})

    def create(handler, match_, user):
        try:
            body = handler.read_json(MAX_BYTES)
        except ValueError:
            handler.close_connection = True
            return reply(handler, 413, {"error": "Plik jest za duży albo uszkodzony (najwyżej 8 MB)."})
        try:
            lists = parse(body.get("text"), body.get("name"))
        except ImportProblem as e:
            return reply(handler, 400, {"error": str(e)})
        except (AttributeError, TypeError, csv.Error):
            return reply(handler, 400, {"error": "Nie umiem odczytać tego pliku."})
        if len(mine(user)) + len(lists) > MAX_IMPORTS:
            return reply(handler, 409, {"error": f"Masz już dużo importów (najwyżej {MAX_IMPORTS}). Usuń z listy te zakończone."})
        if not _BUSY.acquire(blocking=False):
            return reply(handler, 409, {"error": "Trwa inny import. Spróbuj za chwilę."})
        try:
            nd, done = client(handler.headers.get("X-ND-Authorization", "")), []
            songs = nd.songs()
            for one in lists:
                item = {"id": uuid.uuid4().hex, "user": user, "name": one["name"], "created": _now(), "entries": one["entries"],
                        "skipped": one["skipped"], "playlist": nd.create(one["name"], COMMENT)}
                item.update(apply_matches(item, songs, nd.add, lambda _: True))
                with _LOCK:
                    save(data_dir, load(data_dir) + [item])
                done.append(summary(item))
                log(f"Import „{item['name']}” ({user}): w bibliotece {done[-1]['have']}/{done[-1]['total']}.")
            reply(handler, 200, {"imports": done})
        finally:
            _BUSY.release()

    def selected(handler, user):
        try:
            import_id = str(handler.read_json().get("id") or "")
        except (ValueError, AttributeError):
            import_id = ""
        return next((i for i in mine(user) if i["id"] == import_id), None)

    def check(handler, match_, user):
        item = selected(handler, user)
        if not item:
            return reply(handler, 404, {"error": "Nie ma takiego importu."})
        if not _BUSY.acquire(blocking=False):
            return reply(handler, 409, {"error": "Trwa inny import. Spróbuj za chwilę."})
        try:
            nd = client(handler.headers.get("X-ND-Authorization", ""))
            item = update(data_dir, item["id"], **apply_matches(item, nd.songs(), nd.add, nd.exists)) or item
            reply(handler, 200, {"import": summary(item)})
        finally:
            _BUSY.release()

    def remove(handler, match_, user):
        """Usuwa import z listy; playlista w Navidrome zostaje."""
        item = selected(handler, user)
        if not item:
            return reply(handler, 404, {"error": "Nie ma takiego importu."})
        with _LOCK:
            save(data_dir, [i for i in load(data_dir) if i["id"] != item["id"]])
        reply(handler, 200, {"removed": item["id"]})

    profile_api.register("GET", r"/piterfy-api/import", listing)
    profile_api.register("POST", r"/piterfy-api/import", create)
    profile_api.register("POST", r"/piterfy-api/import/check", check)
    profile_api.register("POST", r"/piterfy-api/import/remove", remove)
