"""GET /piterfy-api/why/<id utworu> — „Dlaczego to polecone?”: krótki powód, dla którego utwór jest w bibliotece.

Odpowiedzi:
  200  {"v":1,"id":"<id>","source":"discovery|chart|game|podcast|mix","reason":"Podobne do Taco Hemingway · pop rap · nowy wykonawca",
        "via":"<wzór albo null>","tags":["pop rap"],"pool":"new|familiar|chart|null","date":"YYYY-MM-DD"|null,
        "actions":{"less":"rate1","more":"star"}}
  404  {"error":"…"}   utwór nie jest ani odkryciem discovera, ani pozycją listy/gry/podcastu/miksu
`actions` mówi aplikacjom, co robią przyciski: „mniej takich” = ocena 1★ (discover wyrzuca utwór do kosza i rzadziej szuka tego
wykonawcy), „więcej takich” = gwiazdka (liczy się jako polubienie).

Trasa niczego nie pobiera z sieci poza utworem z lokalnego Navidrome (artysta, tytuł i ścieżka potrzebne do odnalezienia wpisu):
powód składa się z `state.json` (historia odkryć, tagi wykonawców, listy, gry, miksy, kanały auto) i z wyuczonych czynników
discovery_learn. Składanie powodu jest czyste (`answer`) — stan, czynniki i funkcje kluczy dostaje z argumentów.
"""

import json
import re
import urllib.parse
from datetime import date
from pathlib import Path

import discovery_learn
import podcasts

ACTIONS = {"less": "rate1", "more": "star"}
RANK_IN_TEXT = re.compile(r"#\s*(\d+)\s*$")
GOT = ("done", "pending")            # odkrycia, których plik jest (albo zaraz będzie) w bibliotece
GOOD_FACTOR = 1.1                    # od tylu czynnik wzoru/tagów jest wart wzmianki
MAX_TAGS = 3
MAX_REASON_TAGS = 2
GAME_PREFIX = "Soundtrack"


def clean(text):
    return " ".join(str(text or "").split())


def as_dict(value):
    return value if isinstance(value, dict) else {}


def has_id(record, song_id):
    ids = record.get("ids") if isinstance(record, dict) else None
    return isinstance(ids, list) and str(song_id) in {str(i) for i in ids}


def tags_of(artist, tag_cache, artist_key, limit=MAX_TAGS):
    """Najważniejsze tagi wykonawcy z cache Last.fm (bez „seen live”, „favorites”…)."""
    try:
        entry = as_dict(tag_cache).get(artist_key(artist))
    except Exception:
        entry = None
    return discovery_learn.top_tags(entry, limit)


def rank_from(text):
    match = RANK_IN_TEXT.search(clean(text))
    return int(match.group(1)) if match else None


def find_entry(history, song_id, keys):
    """Wpis historii odkryć dla utworu: po `song_id` (wpisy sprawdzone w przeglądzie) albo po kluczu artysta|tytuł."""
    if not isinstance(history, dict):
        return None
    for entry in history.values():
        if isinstance(entry, dict) and entry.get("song_id") and str(entry["song_id"]) == str(song_id) and entry.get("status") in GOT:
            return entry
    for key in keys:
        entry = history.get(key)
        if isinstance(entry, dict) and entry.get("status") in GOT:
            return entry
    return None


def chart_text(name, rank):
    return f"Z listy {name} (#{rank})" if rank else f"Z listy {name}"


def composed(source, reason, via=None, tags=(), pool=None, when=None):
    return {"v": 1, "source": source, "reason": reason, "via": via or None, "tags": list(tags), "pool": pool,
            "date": when, "actions": dict(ACTIONS)}


def discovery_reason(entry, tags, learner):
    """„Podobne do Taco Hemingway · pop rap · nowy wykonawca” (+ „wzór, który zwykle Ci się podoba”, gdy się sprawdził)."""
    parts = []
    via = clean(entry.get("via"))
    if via:
        parts.append(f"Podobne do {via}")
    if tags:
        parts.append(" · ".join(tags[:MAX_REASON_TAGS]))
    pool = entry.get("pool")
    if pool == "new":
        parts.append("nowy wykonawca")
    elif pool == "familiar":
        parts.append("wykonawca, którego już masz")
    if learner is not None and getattr(learner, "ready", False):
        if via and learner.via_factor(via) >= GOOD_FACTOR:
            parts.append("wzór, który zwykle Ci się podoba")
        elif learner.tag_factor(entry.get("artist")) >= GOOD_FACTOR:
            parts.append("gatunek, który zwykle Ci pasuje")
    return " · ".join(parts) or "Dobrane przez discover do Twojego gustu"


def from_entry(entry, state, learner, artist_key, song_id):
    chart = clean(entry.get("chart"))
    when = clean(entry.get("date")) or None
    if chart:
        if chart.startswith(GAME_PREFIX):
            return composed("game", chart, entry.get("via"), pool="chart", when=when)
        rank = rank_from(entry.get("via"))
        if rank is None:
            rank = as_dict(as_dict(as_dict(state.get("charts")).get(chart)).get("ranks")).get(str(song_id))
        return composed("chart", chart_text(chart, rank), entry.get("via"), pool="chart", when=when)
    tags = tags_of(entry.get("artist"), as_dict(state.get("artist_tags")), artist_key)
    return composed("discovery", discovery_reason(entry, tags, learner), entry.get("via"), tags, entry.get("pool"), when)


def from_charts(state, song_id):
    for name, record in as_dict(state.get("charts")).items():
        if not isinstance(record, dict) or record.get("removed"):
            continue
        if has_id(record, song_id):
            rank = as_dict(record.get("ranks")).get(str(song_id))
            return composed("chart", chart_text(name, rank), pool="chart")
    return None


def from_games(state, song_id):
    for title, record in as_dict(state.get("games")).items():
        if isinstance(record, dict) and not record.get("removed") and has_id(record, song_id):
            return composed("game", f"{GAME_PREFIX}: {title}", pool="chart")
    return None


def from_podcast(song, auto):
    show = clean(song.get("album") or song.get("artist"))
    if not show:
        return None
    row = next((s for s in (auto or {}).get("shows", []) if isinstance(s, dict) and discovery_learn.fold(s.get("name")) == discovery_learn.fold(show)), None)
    if row and row.get("status") == "trial":
        reason = f"Podcast na próbę: {show}" + (f" — {clean(row.get('reason'))}" if row.get("reason") else "")
    elif row:
        reason = f"Podcast dobrany do Twojego gustu: {show}"
    else:
        reason = f"Odcinek podcastu: {show}"
    return composed("podcast", reason, tags=[row["category"]] if row and row.get("category") else (), when=(clean((row or {}).get("added"))[:10] or None))


def from_mixes(state, song_id):
    names = [name for name, record in as_dict(state.get("mixes")).items()
             if isinstance(record, dict) and not record.get("removed") and has_id(record, song_id)]
    if not names:
        return None
    shown = ", ".join(f"„{n}”" for n in names[:2])
    return composed("mix", f"W miksie {shown}" + (" i innych" if len(names) > 2 else ""))


def answer(song_id, song, state, learner, track_key, artist_key, auto=None):
    """(kod, ciało) dla utworu z Navidrome (`song` = JSON natywnego API). Kolejność: odkrycie, lista/gra, podcast, miks."""
    if not isinstance(song, dict):
        return 404, {"error": "Nie znam tego utworu albo sesja wygasła."}
    state = state if isinstance(state, dict) else {}
    keys = []
    for name in (song.get("artist"), song.get("albumArtist")):
        if name and song.get("title"):
            key = track_key(name, song["title"])
            if key not in keys:
                keys.append(key)
    entry = find_entry(state.get("history"), song_id, keys)
    found = None
    if entry:
        found = from_entry(entry, state, learner, artist_key, song_id)
    if not found and podcasts.is_podcast(song):
        found = from_podcast(song, auto)
    found = found or from_charts(state, song_id) or from_games(state, song_id) or from_mixes(state, song_id)
    if not found:
        return 404, {"error": "To nie jest utwór dobrany przez Piterfy."}
    return 200, {**{"v": found["v"], "id": str(song_id)}, **{k: v for k, v in found.items() if k != "v"}}


# ── trasa HTTP (cienka) ──

class Cache:
    """State.json i wyuczone czynniki odświeżane tylko po zmianie pliku (discover zapisuje stan co kilka minut)."""

    def __init__(self, data_dir, artist_key, today=date.today):
        self.dir, self.artist_key, self.today = Path(data_dir), artist_key, today
        self.mtime = None
        self.state, self.learner, self.auto = {}, None, {}

    def refresh(self):
        try:
            mtime = (self.dir / "state.json").stat().st_mtime
        except OSError:
            return
        if mtime == self.mtime:
            return
        try:
            state = json.loads((self.dir / "state.json").read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return
        if not isinstance(state, dict):
            return
        self.mtime, self.state = mtime, state
        try:
            self.learner = discovery_learn.build(state.get("history") or {}, state.get("artist_tags") or {}, self.today(), self.artist_key)
        except Exception:     # powód bez czynników jest nadal poprawny
            self.learner = None
        try:
            data = json.loads((self.dir / "podcasts-auto.json").read_text(encoding="utf-8"))
            self.auto = data if isinstance(data, dict) else {}
        except (OSError, ValueError):
            self.auto = {}


def register_routes(profile_api, data_dir, track_key, artist_key, log=print):
    """Dopisuje GET /piterfy-api/why/<id> do serwera profile_api (z autoryzacją tokenem Navidrome)."""
    cache = Cache(data_dir, artist_key)

    def route(handler, match, user):
        song_id = urllib.parse.unquote(match.group(1))
        song = profile_api.navidrome_get(handler.navidrome_url, "/api/song/" + urllib.parse.quote(song_id, safe=""),
                                         handler.headers.get("X-ND-Authorization", ""))
        cache.refresh()
        code, body = answer(song_id, song, cache.state, cache.learner, track_key, artist_key, cache.auto)
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json",
                     {"Cache-Control": "private, max-age=300" if code == 200 else "no-cache"})

    profile_api.register("GET", r"/piterfy-api/why/([^/]+)", route)
