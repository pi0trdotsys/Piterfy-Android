"""Kanał zdarzeń „nowości” (powiadomienia aplikacji i strony): nowy odcinek ulubionej audycji, nowy album ulubionego wykonawcy,
„odkrycie gotowe”. Aplikacja nie ma push (wariant degoogled bez FCM), więc klient co jakiś czas pyta serwer
(GET /piterfy-api/notify/feed) i sam pokazuje powiadomienia lokalne; serwer tylko buduje kanał.

Zdarzenie: {"id","group":"episode"|"album"|"discovery","title","text","at","target":{"type":"episode"|"album"|"playlist","id", …}}.
  id      — stabilny skrót (grupa + cel), więc to samo zdarzenie nigdy nie trafia do kanału dwa razy i klient może je odfiltrować
  target  — episode: {"type":"episode","id":<id utworu w Navidrome>,"show":<audycja>}; album: {"type":"album","id":<id albumu w Navidrome>,
            "artist":<wykonawca>}; discovery: {"type":"playlist","id":<id playlisty>}. Nowe wydanie z radaru, którego nie ma jeszcze
            w bibliotece, ma id „radar:<id w Deezerze>” (klient otwiera wtedy Radar nowości zamiast albumu).

Magazyn jest wspólny (DATA_DIR/notify-events.json: zdarzenia, odcinki czekające na id w Navidrome, widziane albumy), a filtr per użytkownik
(grupy, wyciszone audycje i wykonawcy) działa dopiero przy odczycie — zdarzenia nie zależą od tego, czy ktoś był wtedy online.
Retencja 14 dni, najwyżej MAX_EVENTS zdarzeń. Zapis atomowy (plik tymczasowy i podmiana), wszystko pod jedną blokadą procesu.

„Ulubione”:
  audycja    — ocena z uczenia gustu (state["podcast_taste"]["shows"]): „liked” albo co najmniej 2 odsłuchane odcinki i nie „disliked”
  wykonawca  — najważniejsi wykonawcy biblioteki z radaru nowości (radar.top_artists: odsłuchy, gwiazdki, oceny 4–5, niedawność)

Odcinek dostaje id w Navidrome dopiero po skanie biblioteki, więc zaraz po pobraniu ląduje w „pending”, a zdarzenie powstaje, gdy
kolejny przebieg odświeżania podcastów zobaczy plik na liście utworów (do ok. PODCAST_EVERY_HOURS godzin później).
"""

import hashlib
import json
import os
import threading
import time
from datetime import datetime, timezone
from pathlib import Path

GROUPS = ("episode", "album", "discovery")
MAX_AGE_S = 14 * 86400          # zdarzenia starsze nie trafiają do kanału
MAX_EVENTS = 2000
TITLE_MAX = 60
TEXT_MAX = 160
PENDING_MAX_AGE_S = 3 * 86400   # odcinek, którego Navidrome nie pokazał przez 3 dni, odpada bez zdarzenia
SEEN_MAX = 4000                 # ile id albumów pamiętamy jako „widziane”
FEED_LIMIT = 50
RECENT_ALBUM_S = 3 * 86400      # „świeżo zaimportowany” album: dodany do biblioteki w ciągu 3 dni
RADAR_EVENTS_PER_RUN = 5        # więcej nowych wydań z jednego przebiegu radaru zbija się w jedno zdarzenie zbiorcze
MIN_PLAYED_FAVORITE = 2
FAVORITE_ARTISTS = 40           # tylu najważniejszych wykonawców biblioteki (radar.top_artists) uznajemy za ulubionych

_LOCK = threading.RLock()


# ── zdarzenia ───────────────────────────────────────────────────────────────

def clip(text, limit):
    text = " ".join(str(text or "").split())
    return text if len(text) <= limit else text[:limit - 1].rstrip() + "…"


def event_id(group, key):
    return hashlib.sha1(f"{group}|{key}".encode("utf-8")).hexdigest()[:20]


def make_event(group, key, title, text, at, target):
    return {"id": event_id(group, key), "group": group, "title": clip(title, TITLE_MAX), "text": clip(text, TEXT_MAX),
            "at": int(at), "target": target}


def episode_event(show, title, song_id, at, key):
    return make_event("episode", key, show, title, at, {"type": "episode", "id": str(song_id), "show": show})


def album_event(artist, album, tracks, album_id, at):
    return make_event("album", f"lib:{album_id}", f"Nowy album: {artist}", f"{album} · {tracks} utw." if tracks else album, at,
                      {"type": "album", "id": str(album_id), "artist": artist})


def radar_event(item, at):
    kinds = {"album": "album", "ep": "EP", "single": "singiel"}
    text = f"{item.get('title', '')} ({kinds.get(item.get('type'), 'wydanie')}, {item.get('released', '')})"
    return make_event("album", f"radar:{item['id']}", f"Nowe wydanie: {item.get('artist', '')}", text, at,
                      {"type": "album", "id": f"radar:{item['id']}", "artist": item.get("artist", "")})


def radar_summary_event(count, key, at):
    return make_event("album", f"radar-more:{key}", "Nowe wydania ulubionych wykonawców", f"Jeszcze {count} nowych wydań w Radarze nowości.",
                      at, {"type": "album", "id": "radar:", "artist": ""})


def discovery_event(run_key, count, playlist_id, playlist_name, at):
    text = f"Dodano {count} nowych utworów do playlisty „{playlist_name}”." if playlist_name else f"Dodano {count} nowych utworów."
    return make_event("discovery", run_key, "Odkrywaj: nowa muzyka", text, at, {"type": "playlist", "id": str(playlist_id)})


# ── „ulubione” ────────────────────────────────────────────────────────────────

def favorite_shows(state):
    """Nazwy audycji, o których warto powiadamiać: lubiane albo często odsłuchiwane (nie nielubiane)."""
    shows = ((state or {}).get("podcast_taste") or {}).get("shows") or {}
    return {name for name, s in shows.items()
            if isinstance(s, dict) and s.get("label") != "disliked"
            and (s.get("label") == "liked" or int(s.get("played_episodes") or 0) >= MIN_PLAYED_FAVORITE)}


def fold_name(text):
    return " ".join(str(text or "").casefold().split())


# ── magazyn ─────────────────────────────────────────────────────────────────

def _empty():
    return {"v": 1, "events": [], "pending": [], "seen_albums": [], "seeded": False}


def _prune(data, now):
    events = [e for e in data["events"] if now - e["at"] <= MAX_AGE_S]
    events.sort(key=lambda e: (e["at"], e["id"]))
    data["events"] = events[-MAX_EVENTS:]
    data["pending"] = [p for p in data["pending"] if now - p.get("at", 0) <= PENDING_MAX_AGE_S]
    data["seen_albums"] = data["seen_albums"][-SEEN_MAX:]
    return data


class Events:
    def __init__(self, path, now=time.time):
        self.path, self.now = Path(path), now

    # ── plik ──
    def _load(self):
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return _empty()
        if not isinstance(data, dict):
            return _empty()
        base = _empty()
        for key in base:
            if key in data and isinstance(data[key], type(base[key])):
                base[key] = data[key]
        base["events"] = [e for e in base["events"] if isinstance(e, dict) and e.get("id") and e.get("group") in GROUPS
                          and isinstance(e.get("at"), (int, float))]
        return base

    def _save(self, data):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_name(self.path.name + ".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(self.path)

    def _mutate(self, change):
        with _LOCK:
            data = self._load()
            before = json.dumps(data, sort_keys=True)
            result = change(data, int(self.now()))
            _prune(data, int(self.now()))
            if json.dumps(data, sort_keys=True) != before or not self.path.exists():
                self._save(data)
            return result

    # ── dopisywanie ──
    def add(self, events):
        """Dopisuje zdarzenia (dedup po id); zwraca liczbę dodanych."""
        def change(data, now):
            known = {e["id"] for e in data["events"]}
            added = 0
            for event in events:
                if event["id"] not in known:
                    data["events"].append(event)
                    known.add(event["id"])
                    added += 1
            return added
        return self._mutate(change) if events else 0

    def add_pending_episode(self, show, title, path, at=None):
        """Odcinek pobrany przed chwilą: zdarzenie powstanie, gdy Navidrome pokaże go na liście utworów (`resolve_pending`)."""
        def change(data, now):
            if any(p.get("path") == path for p in data["pending"]):
                return False
            if event_id("episode", path) in {e["id"] for e in data["events"]}:
                return False
            data["pending"].append({"show": show, "title": title, "path": path, "at": int(at or now)})
            return True
        return self._mutate(change)

    def resolve_pending(self, songs, key_of):
        """Zamienia odcinki z „pending” na zdarzenia, gdy `songs` (utwory Navidrome, z kluczem ścieżki `key_of(song)`) je zawierają."""
        def change(data, now):
            if not data["pending"]:
                return 0
            by_path = {}
            for song in songs:
                try:
                    by_path[key_of(song)] = song
                except Exception:
                    continue
            known = {e["id"] for e in data["events"]}
            keep, made = [], 0
            for p in data["pending"]:
                song = by_path.get(p["path"])
                if not song or not song.get("id"):
                    keep.append(p)
                    continue
                event = episode_event(p["show"], p["title"], song["id"], p["at"], p["path"])
                if event["id"] not in known:
                    data["events"].append(event)
                    known.add(event["id"])
                    made += 1
            data["pending"] = keep
            return made
        return self._mutate(change)

    def scan_albums(self, songs, favorites, now=None):
        """Nowe albumy ulubionych wykonawców w bibliotece (dodane w ciągu RECENT_ALBUM_S). Pierwszy przebieg tylko zapamiętuje
        istniejące albumy (bez zdarzeń), żeby nie zalać kanału całą biblioteką. Zwraca liczbę zdarzeń."""
        wanted = {fold_name(a) for a in favorites}

        def change(data, stamp):
            at = int(now or stamp)
            seen = set(data["seen_albums"])
            first = not data["seeded"]
            albums = {}
            for song in songs:
                album_id = song.get("albumId")
                if not album_id or song.get("type") == "podcast":
                    continue
                entry = albums.setdefault(album_id, {"artist": str(song.get("albumArtist") or song.get("artist") or ""),
                                                     "album": str(song.get("album") or ""), "tracks": 0, "added": 0})
                entry["tracks"] += 1
                entry["added"] = max(entry["added"], _epoch(song.get("createdAt")))
            known = {e["id"] for e in data["events"]}
            made = 0
            for album_id, entry in albums.items():
                if album_id in seen:
                    continue
                data["seen_albums"].append(album_id)
                seen.add(album_id)
                if first or not entry["added"] or at - entry["added"] > RECENT_ALBUM_S or fold_name(entry["artist"]) not in wanted:
                    continue
                event = album_event(entry["artist"], entry["album"], entry["tracks"], album_id, entry["added"])
                if event["id"] not in known:
                    data["events"].append(event)
                    known.add(event["id"])
                    made += 1
            data["seeded"] = True
            return made
        return self._mutate(change)

    def add_radar(self, new_items, run_key, at=None):
        """Nowe wydania z radaru nowości (poza biblioteką): do RADAR_EVENTS_PER_RUN osobnych zdarzeń, reszta jednym zbiorczym."""
        items = list(new_items)
        stamp = int(at or self.now())
        events = [radar_event(item, stamp) for item in items[:RADAR_EVENTS_PER_RUN]]
        if len(items) > RADAR_EVENTS_PER_RUN:
            events.append(radar_summary_event(len(items) - RADAR_EVENTS_PER_RUN, run_key, stamp))
        return self.add(events)

    # ── odczyt ──
    def feed(self, settings, since=0, limit=FEED_LIMIT, now=None):
        """Zdarzenia po `since` (rosnąco po „at”), tylko z grup włączonych i nie wyciszonych, nie starsze niż 14 dni."""
        now = int(now or self.now())
        limit = max(1, min(int(limit), FEED_LIMIT))
        groups, muted = settings["groups"], settings["muted"]
        shows = {fold_name(n) for n in muted["shows"]}
        artists = {fold_name(n) for n in muted["artists"]}
        with _LOCK:
            events = self._load()["events"]
        shown = []
        for event in events:
            if event["at"] <= since or now - event["at"] > MAX_AGE_S or not groups.get(event["group"], True):
                continue
            target = event.get("target") or {}
            if event["group"] == "episode" and fold_name(target.get("show")) in shows:
                continue
            if event["group"] == "album" and fold_name(target.get("artist")) in artists:
                continue
            shown.append(event)
        shown.sort(key=lambda e: (e["at"], e["id"]))
        return shown[:limit]

    def snapshot(self):
        with _LOCK:
            return self._load()


def _epoch(value):
    """Czas z pola Navidrome (ISO 8601 albo liczba) w sekundach; 0, gdy go nie ma."""
    if isinstance(value, (int, float)):
        return int(value / 1000) if value > 1e11 else int(value)
    try:
        return int(datetime.fromisoformat(str(value).replace("Z", "+00:00")).astimezone(timezone.utc).timestamp())
    except ValueError:
        return 0


# ── ustawienia użytkownika ──────────────────────────────────────────────────

MAX_MUTED = 500
MAX_NAME = 120


class SettingsError(ValueError):
    pass


def default_settings():
    return {"groups": {g: True for g in GROUPS}, "muted": {"shows": [], "artists": []}}


def directory(data_dir=None):
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / "notify"


def user_file(folder, login):
    return Path(folder) / (hashlib.sha256(str(login).encode("utf-8")).hexdigest()[:32] + ".json")


def _clean_names(value):
    if not isinstance(value, list):
        raise SettingsError("muted: oczekiwano listy nazw")
    names, seen = [], set()
    for item in value:
        name = " ".join(str(item or "").split())[:MAX_NAME]
        if name and fold_name(name) not in seen:
            seen.add(fold_name(name))
            names.append(name)
    if len(names) > MAX_MUTED:
        raise SettingsError("za dużo wyciszonych pozycji")
    return names


def normalize(raw):
    """Ustawienia z pliku → kompletny kształt (brakujące grupy włączone, listy puste)."""
    result = default_settings()
    if isinstance(raw, dict):
        groups = raw.get("groups")
        if isinstance(groups, dict):
            for g in GROUPS:
                if isinstance(groups.get(g), bool):
                    result["groups"][g] = groups[g]
        muted = raw.get("muted")
        if isinstance(muted, dict):
            for key in ("shows", "artists"):
                try:
                    result["muted"][key] = _clean_names(muted.get(key, []))
                except SettingsError:
                    pass
    return result


def apply_update(settings, data):
    """Częściowa aktualizacja: {"groups":{"album":false}}, {"muted":{"shows":[…]}} (zastępuje listę) albo
    {"mute":{"type":"show"|"artist","name":"X","on":true|false}}. Zwraca nowe ustawienia; złe dane to SettingsError."""
    if not isinstance(data, dict):
        raise SettingsError("nieprawidłowe żądanie")
    new = normalize(settings)
    groups = data.get("groups")
    if groups is not None:
        if not isinstance(groups, dict):
            raise SettingsError("groups: oczekiwano obiektu")
        for g, value in groups.items():
            if g not in GROUPS:
                raise SettingsError(f"nieznana grupa: {str(g)[:30]}")
            if not isinstance(value, bool):
                raise SettingsError(f"groups.{g}: oczekiwano true albo false")
            new["groups"][g] = value
    muted = data.get("muted")
    if muted is not None:
        if not isinstance(muted, dict):
            raise SettingsError("muted: oczekiwano obiektu")
        for key in ("shows", "artists"):
            if key in muted:
                new["muted"][key] = _clean_names(muted[key])
    one = data.get("mute")
    if one is not None:
        if not isinstance(one, dict) or one.get("type") not in ("show", "artist") or not isinstance(one.get("on"), bool):
            raise SettingsError("mute: oczekiwano {type: show|artist, name, on: true|false}")
        name = " ".join(str(one.get("name") or "").split())[:MAX_NAME]
        if not name:
            raise SettingsError("mute: brak nazwy")
        key = "shows" if one["type"] == "show" else "artists"
        rest = [n for n in new["muted"][key] if fold_name(n) != fold_name(name)]
        new["muted"][key] = _clean_names(rest + [name]) if one["on"] else rest
    return new


def load_settings(folder, login):
    try:
        return normalize(json.loads(user_file(folder, login).read_text(encoding="utf-8")))
    except (OSError, ValueError):
        return default_settings()


def save_settings(folder, login, settings):
    path = user_file(folder, login)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(json.dumps(settings, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


def update_settings(folder, login, data):
    with _LOCK:
        new = apply_update(load_settings(folder, login), data)
        save_settings(folder, login, new)
        return new
