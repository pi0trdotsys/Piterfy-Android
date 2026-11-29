"""Cechy audio utworów (tempo, tonacja, energia, wstęp i końcówka) dla trybu DJ i kolejki „po energii”. Liczy je kontener beets
(beets/djfeatures.py, ffmpeg + numpy); ta trasa niczego nie dekoduje i nie liczy — czyta gotowe wyniki z FEATURES_DIR albo dopisuje
prośbę do kolejki (jak peaks_api.py dla fal dźwięku). Działa w kontenerze discover bez numpy: tylko djfeatures_core.py.

  POST /piterfy-api/features   {"ids":["<id utworu>", …]}   (najwyżej 200)
      200 {"v":1,"features":{"<id>":{"bpm":128.0|null,"bpm_conf":0..1,"key":"8A"|null,"key_conf":0..1,"energy":0..1,
                                      "intro_s":x,"outro_s":y,"first_beat_s":z|null}},
           "pending":["<id>", …]}
          utwory jeszcze nieobliczone trafiają do kolejki i do `pending` (zapytaj ponownie za kilkanaście sekund);
          nieznane identyfikatory i pliki, których nie ma na dysku, po prostu nie występują w odpowiedzi
  GET  /piterfy-api/features/<id>
      200 {"v":1,"id":"<id>", …pola jak wyżej…} | 202 {"pending":true} | 404 {"error":"…"} (nieznany utwór albo plik nieczytelny)
`energy` to miejsce utworu w rozkładzie biblioteki (0 = najspokojniejszy, 1 = najbardziej energiczny); bez rozkładu (mała
biblioteka) surowa wartość. `bpm` jest złożone do 70–180 (możliwa pomyłka o oktawę na krańcach), `key` to kod Camelot (8A = A moll,
8B = C dur; pasujące do siebie tonacje różnią się o ±1 albo literą), a `null` znaczy „nie jestem pewien”. Autoryzacja tokenem
Navidrome jak przy pozostałych trasach (profile_api.register).
"""

import json
import os
import sys
import urllib.parse
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "beets"))   # djfeatures_core.py i peaks.py leżą w katalogu kontenera beets
import djfeatures_core as core  # noqa: E402
import peaks  # noqa: E402

RETRY_AFTER_S = 15
MAX_IDS = 200
SINGLE_LOOKUPS = 25               # ile utworów, których zbiorcze zapytanie nie zwróciło, dopytujemy osobno (na jedno żądanie)
CACHE_OK = {"Cache-Control": "private, max-age=3600"}
CACHE_NO = {"Cache-Control": "no-cache"}


def features_dir():
    """Folder wyników: FEATURES_DIR albo `features` obok spectrum.json (ten sam katalog widzi kontener beets)."""
    env = os.environ.get("FEATURES_DIR")
    if env:
        return Path(env)
    return Path(os.environ.get("SPECTRUM_FILE") or "/app/beets/spectrum.json").parent / "features"


def lookup(directory, music_dir, rel_path, quantiles=None):
    """Cechy z pamięci podręcznej dla pliku względem biblioteki: (stan, wartość), gdzie stan to 'ok' (wartość = cechy),
    'pending' (wartość = klucz do kolejki), 'bad' (nie da się przeanalizować) albo 'missing' (nie ma pliku). Niczego nie dopisuje."""
    if not rel_path:
        return "missing", None
    try:
        st = (Path(music_dir) / rel_path).stat()
    except OSError:
        return "missing", None
    key = peaks.cache_key(rel_path, st.st_mtime, st.st_size)
    result = core.load_result(directory, key)
    if result is not None:
        return "ok", core.public(result, quantiles)
    if peaks.is_bad(directory, key):
        return "bad", None
    return "pending", key


def features_for(rel_path, music_dir=None, directory=None, quantiles=None):
    """Pomocnik dla mixes.py i discover.py: cechy z pamięci podręcznej albo None (bez kolejki, bez sieci)."""
    state, value = lookup(directory or features_dir(), music_dir or os.environ.get("MUSIC_DIR", "/music"), rel_path, quantiles)
    return value if state == "ok" else None


def song_lookup(music_dir=None, directory=None):
    """Funkcja utwór z natywnego API Navidrome → cechy z pamięci podręcznej albo None (dla układania miksów po energii).
    Rozkład energii wczytuje raz; niczego nie dopisuje do kolejki."""
    directory = directory or features_dir()
    music_dir = music_dir or os.environ.get("MUSIC_DIR", "/music")
    quantiles = core.load_quantiles(directory)

    def lookup_song(song):
        path, library = song.get("path") or "", (song.get("libraryPath") or "").rstrip("/")
        if library and path.startswith(library + "/"):
            path = path[len(library) + 1:]
        return features_for(path.lstrip("/"), music_dir, directory, quantiles)
    return lookup_song


def answer_batch(directory, music_dir, paths, now=None):
    """Odpowiedź dla wielu utworów: `paths` to {id: ścieżka względem biblioteki}. Brakujące wyniki trafiają do kolejki (raz)."""
    quantiles = core.load_quantiles(directory)
    features, pending = {}, []
    for song_id, rel in paths.items():
        state, value = lookup(directory, music_dir, rel, quantiles)
        if state == "ok":
            features[song_id] = value
        elif state == "pending":
            peaks.enqueue(directory, value, rel, now)
            pending.append(song_id)
    return {"v": 1, "features": features, "pending": pending}


def answer_one(directory, music_dir, rel_path, song_id, now=None):
    """(kod, ciało, nagłówki) dla jednego utworu."""
    state, value = lookup(directory, music_dir, rel_path, core.load_quantiles(directory))
    if state == "missing":
        return 404, {"error": "Nie ma pliku tego utworu w bibliotece."}, CACHE_NO
    if state == "bad":
        return 404, {"error": "Tego pliku nie da się przeanalizować."}, CACHE_NO
    if state == "ok":
        return 200, {"v": 1, "id": str(song_id), **value}, CACHE_OK
    peaks.enqueue(directory, value, rel_path, now)
    return 202, {"pending": True}, {**CACHE_NO, "Retry-After": str(RETRY_AFTER_S)}


def song_paths(profile_api, handler, ids):
    """{id: ścieżka względem biblioteki} dla podanych utworów z Navidrome (token użytkownika z żądania). Jedno zapytanie
    zbiorcze (filtr `id` w natywnym API), a utwory, których ono nie zwróciło (np. wersja Navidrome bez filtra po wielu id),
    dopytujemy pojedynczo, nie więcej niż SINGLE_LOOKUPS na żądanie. Zwraca None, gdy sesja jest nieważna albo Navidrome
    nie odpowiada (ani zbiorczo, ani pojedynczo)."""
    auth = handler.headers.get("X-ND-Authorization", "")
    wanted = list(dict.fromkeys(str(i) for i in ids))
    query = "&".join("id=" + urllib.parse.quote(i, safe="") for i in wanted)
    rows = profile_api.navidrome_get(handler.navidrome_url, f"/api/song?_start=0&_end={len(wanted)}&{query}", auth)
    found = {}
    if isinstance(rows, list):
        for song in rows:
            if isinstance(song, dict) and str(song.get("id")) in wanted and song.get("path"):
                found[str(song["id"])] = profile_api.library_key(song)
    for index, song_id in enumerate([i for i in wanted if i not in found][:SINGLE_LOOKUPS]):
        song = profile_api.navidrome_get(handler.navidrome_url, "/api/song/" + urllib.parse.quote(song_id, safe=""), auth)
        if song is None and index == 0 and rows is None:
            return None
        if isinstance(song, dict) and song.get("path"):
            found[song_id] = profile_api.library_key(song)
    return found


def register_routes(profile_api, music_dir, log=print):
    """Dopisuje POST /piterfy-api/features i GET /piterfy-api/features/<id> do serwera profile_api."""

    def batch(handler, match, user):
        try:
            body = handler.read_json()
            ids = body.get("ids") if isinstance(body, dict) else None
        except (ValueError, TypeError):
            ids = None
        if not isinstance(ids, list) or not ids or len(ids) > MAX_IDS or not all(isinstance(i, (str, int)) for i in ids):
            return handler.send(400, json.dumps({"error": f"Podaj {{\"ids\":[…]}} (od 1 do {MAX_IDS} identyfikatorów)."}),
                                "application/json", CACHE_NO)
        paths = song_paths(profile_api, handler, ids)
        if paths is None:
            return handler.send(404, json.dumps({"error": "Nie znam tych utworów albo sesja wygasła."}), "application/json", CACHE_NO)
        result = answer_batch(features_dir(), music_dir, paths)
        headers = {**CACHE_NO, "Retry-After": str(RETRY_AFTER_S)} if result["pending"] else CACHE_OK
        handler.send(200, json.dumps(result, separators=(",", ":")), "application/json", headers)

    def single(handler, match, user):
        song_id = urllib.parse.unquote(match.group(1))
        song = profile_api.navidrome_get(handler.navidrome_url, "/api/song/" + urllib.parse.quote(song_id, safe=""),
                                         handler.headers.get("X-ND-Authorization", ""))
        if not isinstance(song, dict) or not song.get("path"):
            return handler.send(404, json.dumps({"error": "Nie znam tego utworu albo sesja wygasła."}), "application/json", CACHE_NO)
        code, body, headers = answer_one(features_dir(), music_dir, profile_api.library_key(song), song_id)
        handler.send(code, json.dumps(body, separators=(",", ":")), "application/json", headers)

    profile_api.register("POST", r"/piterfy-api/features", batch)
    profile_api.register("GET", r"/piterfy-api/features/([^/]+)", single)
