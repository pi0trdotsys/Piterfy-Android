"""Audyt biblioteki: duplikaty, albumy bez okładki i błędne tagi (wykonawca, album) — czysta logika bez sieci i dysku.

`build_audit(songs)` dostaje utwory z natywnego API Navidrome (`/api/song`) i zwraca JSON dla strony „Audyt biblioteki”
(`GET /piterfy-api/audit`, patrz audit_api.py). Każdy problem ma stabilny `id` (skrót z typu i identyfikatorów utworów), więc strona
i `--audit` mogą się do niego odwołać po odświeżeniu danych.

Naprawa jest dwuetapowa i odwracalna. `plan_*` zamienia problem w listę kroków (słowniki `{"op": …}`), a `describe(krok)` opisuje
każdy po polsku — ten sam opis widać w podglądzie i w wyniku naprawy, więc podgląd zawsze mówi prawdę o tym, co się stanie.
Nic nie jest kasowane na stałe: kopie trafiają do kosza discovera, a zmiany tagów mają kopię starych wartości.
"""

import hashlib
import json
import os
import re
import shutil
import time
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path

VERSION = 1
LIST_CAP = 300                     # tyle pozycji w każdej liście odpowiedzi; `summary` zawsze liczy wszystkie
DUP_GAP_S = 3.0                    # kopie różnią się długością najwyżej o tyle sekund
MAX_TRASH_PER_FIX = 5              # tyle plików na jedno „napraw”
MAX_TAG_FILES_PER_FIX = 20
LOSSLESS = {"flac", "alac", "wav", "aiff", "aif", "ape", "wv"}
TAG_FIELDS = {"artist": "wykonawca", "albumartist": "wykonawca albumu", "album": "album"}
UNKNOWN_NAMES = {"", "unknown", "unknown artist", "unknown album", "nieznany", "nieznany wykonawca", "nieznany album", "brak",
                 "none", "n a", "untitled", "no artist", "no album", "unknown title", "track"}
VARIOUS = {"various artists", "various", "va", "rozni wykonawcy", "wielu wykonawcow", "soundtrack"}

SPECIAL = str.maketrans({"ł": "l", "ø": "o", "đ": "d", "æ": "ae", "œ": "oe", "þ": "th", "ß": "ss"})


def fold(text):
    """Pisownia bez wielkości liter, polskich i innych znaków diakrytycznych, interpunkcji; „&” czyta jako „and”."""
    text = unicodedata.normalize("NFKD", str(text or "").casefold().translate(SPECIAL))
    text = "".join(c for c in text if not unicodedata.combining(c)).replace("&", " and ")
    return " ".join(re.sub(r"[\W_]+", " ", text).split())


# ── tytuł bez dopisków: „Utwór (feat. X) - 2011 Remaster” to ten sam utwór co „Utwór”, „Utwór (Live)” to inna wersja ───────────

SEGMENT = re.compile(r"\(([^()]*)\)|\[([^\[\]]*)\]")
FEAT = re.compile(r"^\s*(?:feat\.?|ft\.?|featuring|with|prod\.?|prod by|produced by)\b", re.I)
DROP = re.compile(r"\b(?:remaster(?:ed)?|digital remaster|mono|stereo|deluxe|bonus track|anniversary|expanded|clean|explicit|dirty|"
                  r"album version|single version|original version|original mix|official|audio|hq|lyrics?)\b", re.I)
MARKERS = (
    ("live", re.compile(r"\b(?:live|unplugged|in concert|concert|session)\b", re.I)),
    ("acoustic", re.compile(r"\b(?:acoustic|akustyczn\w*)\b", re.I)),
    ("instrumental", re.compile(r"\b(?:instrumental|bez słów)\b", re.I)),
    ("karaoke", re.compile(r"\b(?:karaoke|backing track)\b", re.I)),
    ("acappella", re.compile(r"\b(?:a cappella|acapella)\b", re.I)),
    ("demo", re.compile(r"\b(?:demo|sketch|rough mix)\b", re.I)),
    ("cover", re.compile(r"\b(?:cover|tribute)\b", re.I)),
)
MIXISH = re.compile(r"\b(?:remix|rmx|bootleg|mix|flip|vip|rework|edit|extended|radio|club)\b", re.I)
FXISH = re.compile(r"\b(?:sped up|slowed|reverb|nightcore|8d|bass boosted)\b", re.I)
VERSIONISH = re.compile(r"\b(?:version|ver)\b", re.I)


def classify_segment(text):
    """('drop', None) dla dopisków, które nie zmieniają utworu; ('marker', nazwa) dla innej wersji; ('keep', None) dla reszty."""
    if FEAT.search(text):
        return "drop", None
    for name, pattern in MARKERS:
        if pattern.search(text):
            return "marker", name
    if FXISH.search(text):
        return "marker", "fx:" + fold(text)
    if MIXISH.search(text) and not DROP.fullmatch(text.strip()):
        return "marker", "mix:" + fold(text)
    if DROP.search(text):
        return "drop", None
    if VERSIONISH.search(text):
        return "marker", "version:" + fold(text)
    return "keep", None


def split_title(title):
    """(tytuł bez dopisków w pisowni uproszczonej, zbiór oznaczeń innej wersji: live, remix:…, acoustic…)."""
    text, markers = str(title or ""), set()

    def repl(match):
        segment = match.group(1) if match.group(1) is not None else match.group(2)
        kind, name = classify_segment(segment)
        if kind == "drop":
            return " "
        if kind == "marker":
            markers.add(name)
            return " "
        return " " + segment + " "

    base = SEGMENT.sub(repl, text)
    if " - " in base:
        head, _, tail = base.rpartition(" - ")
        kind, name = classify_segment(tail)
        if kind == "drop":
            base = head
        elif kind == "marker":
            markers.add(name)
            base = head
    return fold(base), frozenset(markers)


# ── pola utworu ────────────────────────────────────────────────────────────────────────────────────────────────────────────

def library_rel(song):
    """Ścieżka pliku względem biblioteki (tak jak w spectrum.json i fali dźwięku)."""
    path, library = str(song.get("path") or ""), str(song.get("libraryPath") or "").rstrip("/")
    if library and path.startswith(library + "/"):
        path = path[len(library) + 1:]
    return path.lstrip("/")


def is_podcast(song):
    return library_rel(song).lower().startswith("podcasty/") or fold(song.get("genre")) == "podcast"


def primary_artist(name):
    """Pierwszy wykonawca: „X feat. Y” i „X; Y” to utwór X (bez rozbijania „Simon & Garfunkel”)."""
    return re.split(r"\s+(?:feat\.?|ft\.?|featuring)\s+|\s*[;/]\s*", str(name or ""), maxsplit=1, flags=re.I)[0].strip()


def num(value, default=0):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return default


def track_entry(song):
    return {"id": str(song["id"]), "path": library_rel(song), "format": str(song.get("suffix") or "").lower().lstrip("."),
            "bitrate": num(song.get("bitRate")), "size": num(song.get("size")), "plays": num(song.get("playCount")),
            "starred": bool(song.get("starred")), "rating": num(song.get("rating"))}


def quality_key(song, spectrum=None):
    """(bezstratny, przepływność, rozmiar): im większa krotka, tym lepsza kopia. Fałszywy FLAC (analiza widma) liczy się jako stratny
    o przepływności źródła."""
    suffix = str(song.get("suffix") or "").lower().lstrip(".")
    bitrate, lossless = num(song.get("bitRate")), suffix in LOSSLESS
    row = (spectrum or {}).get(library_rel(song)) or {}
    if lossless and row.get("verdict") in ("fake", "transcoded"):
        lossless, bitrate = False, min(bitrate or 10 ** 6, num(row.get("source_kbps"), 128) or 128)
    return (1 if lossless else 0, bitrate, num(song.get("size")))


def stable_id(prefix, kind, ids):
    digest = hashlib.sha1((kind + "|" + "|".join(sorted(str(i) for i in ids))).encode("utf-8")).hexdigest()[:8]
    return f"{prefix}-{digest}"


def label(kind_or_song):
    """Krótki opis kopii do zdań: „MP3 128 kb/s”."""
    fmt = (kind_or_song.get("format") or "?").upper()
    return f"{fmt} {kind_or_song.get('bitrate')} kb/s" if kind_or_song.get("bitrate") else fmt


# ── duplikaty ────────────────────────────────────────────────────────────────────────────────────────────────────────────

def find_duplicates(songs, spectrum=None):
    """Grupy tego samego utworu w kilku plikach (np. FLAC i MP3, singiel i album). Inne wersje (live, remix, acoustic…) to osobne
    utwory. Zwraca listę grup z polecaną kopią `keep`, od największej straty miejsca."""
    buckets = defaultdict(list)
    for song in songs:
        base, markers = split_title(song.get("title"))
        artist = fold(primary_artist(song.get("artist") or song.get("albumArtist")))
        if not base or not artist or num(song.get("duration")) <= 0 or fold(artist) in UNKNOWN_NAMES:
            continue
        buckets[(artist, base, markers)].append(song)
    groups = []
    for members in buckets.values():
        members.sort(key=lambda s: float(s.get("duration") or 0))
        cluster = [members[0]]
        for song in members[1:] + [None]:
            if song is not None and float(song["duration"]) - float(cluster[-1]["duration"]) <= DUP_GAP_S:
                cluster.append(song)
                continue
            if len({library_rel(s) for s in cluster}) >= 2:
                groups.append(cluster)
            cluster = [song] if song is not None else []
    out = []
    for cluster in groups:
        best = max(cluster, key=lambda s: (quality_key(s, spectrum), num(s.get("playCount")), bool(s.get("starred")), -len(library_rel(s))))
        wasted = sum(num(s.get("size")) for s in cluster if s is not best)
        out.append((wasted, {"id": stable_id("d", "dup", [s["id"] for s in cluster]),
                             "tracks": [track_entry(s) for s in sorted(cluster, key=lambda s: library_rel(s))],
                             "keep": str(best["id"])}))
    out.sort(key=lambda row: (-row[0], row[1]["id"]))
    return [row[1] for row in out]


# ── albumy bez okładki ─────────────────────────────────────────────────────────────────────────────────────────────────────

def find_no_cover(songs):
    """Albumy, w których żaden utwór nie ma okładki (Navidrome: `hasCoverArt`). Podcasty pomijamy (mają własne okładki)."""
    albums = defaultdict(list)
    for song in songs:
        if song.get("albumId"):
            albums[str(song["albumId"])].append(song)
    out = []
    for album_id, members in albums.items():
        if any(s.get("hasCoverArt") for s in members):
            continue
        first = members[0]
        out.append({"id": stable_id("c", "cover", [album_id]), "album": str(first.get("album") or ""),
                    "artist": str(first.get("albumArtist") or first.get("artist") or ""), "albumId": album_id,
                    "tracks": len(members), "suggest": "fetchart"})
    out.sort(key=lambda row: (-row["tracks"], row["album"].lower(), row["id"]))
    return out


# ── tagi ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

def canonical_spelling(counter):
    """Którą pisownię zostawić: najczęstszą; przy remisie tę z polskimi/obcymi znakami, potem z poprawną wielkością liter, potem dłuższą."""
    def score(item):
        text, count = item
        accents = sum(1 for c in unicodedata.normalize("NFD", text) if unicodedata.combining(c)) + sum(1 for c in text if c in "łŁøØđĐ")
        cased = text not in (text.lower(), text.upper()) or not any(c.isalpha() for c in text)
        return (count, 1 if accents else 0, 1 if cased else 0, len(text), text)
    return max(counter.items(), key=score)[0]


ARTIST_SEPARATORS = set("•,;/")


def separator_only(a, b):
    """Czy dwie pisownie różnią się tylko znakami rozdzielającymi wielu wykonawców („A, B” i „A • B”, „AC/DC” i „AC DC”).
    Ujednolicenie takiego zapisu mogłoby cofnąć rozbicie wykonawców przez beets, więc nie proponujemy poprawki."""
    return (set(a) & ARTIST_SEPARATORS) != (set(b) & ARTIST_SEPARATORS)


def spelling_variants(songs, field, kind, type_label):
    """Ten sam wykonawca/album zapisany na kilka sposobów (wielkość liter, znaki diakrytyczne, „&” i „and”, interpunkcja)."""
    by_key = defaultdict(lambda: defaultdict(list))
    for song in songs:
        value = str(song.get(field) or "").strip()
        key = fold(value)
        if key and key not in UNKNOWN_NAMES and key not in VARIOUS:
            if kind == "album":
                key = fold(song.get("albumArtist") or song.get("artist")) + "|" + key
            by_key[key][value].append(song)
    out = []
    tag = {"artist": "artist", "albumArtist": "albumartist", "album": "album"}[field]
    for key, spellings in by_key.items():
        if len(spellings) < 2:
            continue
        counter = Counter({text: len(members) for text, members in spellings.items()})
        target = canonical_spelling(counter)
        for text, members in sorted(spellings.items()):
            if text == target:
                continue
            ids = [str(s["id"]) for s in members]
            sep = separator_only(text, target)
            detail = f"{type_label} zapisany jako „{text}” ({len(ids)} utw.), a w pozostałych „{target}”."
            if sep:
                detail += " Różnica dotyczy tylko separatora wielu wykonawców, więc nie zmieniam jej automatycznie."
            out.append({"id": stable_id("t", f"{kind}:{tag}:{text}", ids), "type": "album_variant" if kind == "album" else "artist_variant",
                        "detail": detail, "items": ids, "suggest": None if sep else {"field": tag, "from": text, "to": target}})
    return out


def find_unknown(songs):
    """Utwory bez wykonawcy albo albumu albo z wpisem „Unknown”. Nie ma bezpiecznej poprawki — trzeba je rozpoznać ręcznie."""
    groups = defaultdict(list)
    for song in songs:
        for field, name in (("artist", "wykonawcy"), ("album", "albumu")):
            if fold(song.get(field)) in UNKNOWN_NAMES:
                groups[(field, name, str(song.get("albumId") or song.get("album") or ""))].append(song)
    out = []
    for (field, name, _), members in groups.items():
        ids = [str(s["id"]) for s in members]
        where = str(members[0].get("album") or "") if field == "artist" else str(members[0].get("artist") or "")
        out.append({"id": stable_id("t", f"unknown:{field}", ids), "type": "unknown_tag",
                    "detail": f"Brak {name} albo wpis „Unknown” ({len(ids)} utw.{', ' + where if where else ''}).",
                    "items": ids, "suggest": None})
    return out


def plural(n, one, few, many):
    n = abs(int(n))
    if n == 1:
        return one
    return few if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14 else many


def find_missing_albumartist(songs):
    """Album rozbity na kilka albumów o tej samej nazwie w jednym folderze. Gdy utwory mają różnych „wykonawców albumu” (typowe dla
    składanek), poprawka to wspólny wykonawca albumu. Gdy wykonawca albumu jest ten sam, przyczyna jest gdzie indziej (data wydania,
    identyfikator MusicBrainz, pisownia) — sam tag niczego nie sklei, więc zgłaszamy to bez automatycznej poprawki."""
    by_folder = defaultdict(lambda: defaultdict(list))
    for song in songs:
        album = fold(song.get("album"))
        if album and album not in UNKNOWN_NAMES and song.get("albumId"):
            folder = library_rel(song).rpartition("/")[0]
            by_folder[(folder, album)][str(song["albumId"])].append(song)
    out = []
    for (folder, _), album_ids in by_folder.items():
        members = [s for songs_ in album_ids.values() for s in songs_]
        if len(album_ids) < 3 or any(fold(s.get("albumArtist")) in VARIOUS for s in members):
            continue
        ids = [str(s["id"]) for s in members]
        name = str(members[0].get("album") or "")
        parts = f"{len(album_ids)} {plural(len(album_ids), 'album', 'albumy', 'albumów')}"
        if len({fold(s.get("albumArtist")) for s in members}) < 2:
            out.append({"id": stable_id("t", "albumsplit", ids), "type": "album_variant",
                        "detail": f"Album „{name}” jest rozbity na {parts} mimo wspólnego wykonawcy albumu (różne daty wydania lub "
                                  "identyfikatory MusicBrainz) — scalą go dopiero poprawione tagi, np. beets/fix_library.py.",
                        "items": ids, "suggest": None})
            continue
        artists = {fold(primary_artist(s.get("artist"))) for s in members}
        target = "Various Artists" if len(artists) >= 3 else str(members[0].get("artist") or "")
        out.append({"id": stable_id("t", "albumartist", ids), "type": "missing_albumartist",
                    "detail": f"Album „{name}” jest rozbity na {parts}, bo utwory nie mają wspólnego wykonawcy albumu.",
                    "items": ids, "suggest": {"field": "albumartist", "from": "", "to": target} if target else None})
    return out


def usable(song):
    return isinstance(song, dict) and song.get("id") and not song.get("missing") and not is_podcast(song)


def build_audit(songs, now=None, spectrum=None):
    """Całość odpowiedzi `GET /piterfy-api/audit` z listy utworów Navidrome (natywne API)."""
    now = time.time() if now is None else now
    songs = [s for s in songs if usable(s)]
    duplicates = find_duplicates(songs, spectrum)
    no_cover = find_no_cover(songs)
    tag_issues = (spelling_variants(songs, "artist", "artist", "Wykonawca") +
                  spelling_variants(songs, "albumArtist", "artist", "Wykonawca albumu") +
                  spelling_variants(songs, "album", "album", "Album") +
                  find_missing_albumartist(songs) + find_unknown(songs))
    tag_issues.sort(key=lambda row: (-len(row["items"]), row["id"]))
    fixable = len(duplicates) + sum(1 for c in no_cover if c.get("suggest")) + sum(1 for t in tag_issues if t.get("suggest"))
    return {"v": VERSION, "generated": time.strftime("%Y-%m-%dT%H:%M:%S%z", time.localtime(now)),
            "summary": {"duplicates": len(duplicates), "no_cover": len(no_cover), "tag_issues": len(tag_issues), "fixable": fixable,
                        "songs": len(songs)},
            "duplicates": duplicates[:LIST_CAP], "no_cover": no_cover[:LIST_CAP], "tag_issues": tag_issues[:LIST_CAP]}


def find_issue(audit, issue_id):
    """(rodzaj: 'duplicate'|'cover'|'tag', problem) albo (None, None)."""
    for kind, key in (("duplicate", "duplicates"), ("cover", "no_cover"), ("tag", "tag_issues")):
        for issue in (audit or {}).get(key) or []:
            if isinstance(issue, dict) and issue.get("id") == issue_id:
                return kind, issue
    return None, None


# ── bezpieczeństwo ───────────────────────────────────────────────────────────────────────────────────────────────────────

def safe_rel(music_dir, rel):
    """Ścieżka pliku w bibliotece albo ValueError: nic spoza `music_dir` (ukośniki na początku, „..”, dowiązania symboliczne)."""
    text = str(rel or "")
    if not text or "\0" in text or text.startswith(("/", "\\")) or re.match(r"^[A-Za-z]:", text):
        raise ValueError("niedozwolona ścieżka")
    parts = Path(text.replace("\\", "/")).parts
    if not parts or ".." in parts or parts[0] in ("", ".") or text.startswith("./"):
        raise ValueError("niedozwolona ścieżka")
    root = Path(music_dir).resolve()
    path = (root / text).resolve()
    if root != path and root not in path.parents:
        raise ValueError("ścieżka poza biblioteką")
    return path


def valid_tag_value(value):
    text = str(value or "")
    return 0 < len(text) <= 200 and not any(ord(c) < 32 for c in text)


# ── plany napraw ─────────────────────────────────────────────────────────────────────────────────────────────────────────

def plan_duplicate(issue, live, playlists, max_trash=MAX_TRASH_PER_FIX):
    """Kroki dla grupy duplikatów. `live` to {id: świeży utwór z Navidrome}, `playlists` to [{"id","name","ids":[…]}] playlist użytkownika.
    Najpierw przenosi gwiazdkę, ocenę i miejsce na playlistach na zostawiony utwór, dopiero potem odsuwa kopie do kosza."""
    keep = str(issue.get("keep"))
    if keep not in live:
        raise ValueError("Utwór, który miałem zostawić, zniknął z biblioteki — odśwież audyt.")
    kept = live[keep]
    tracks = {t["id"]: t for t in issue.get("tracks") or []}
    losers = [tid for tid in tracks if tid != keep and tid in live][:max_trash]
    if not losers:
        raise ValueError("Pozostałych kopii już nie ma — odśwież audyt.")
    actions = []
    if any(live[t].get("starred") for t in losers) and not kept.get("starred"):
        actions.append({"op": "star", "id": keep})
    best_rating = max((num(live[t].get("rating")) for t in losers), default=0)
    if best_rating > num(kept.get("rating")):
        actions.append({"op": "rating", "id": keep, "value": best_rating, "previous": num(kept.get("rating"))})
    for playlist in playlists:
        ids = set(playlist.get("ids") or [])
        if keep not in ids and ids & set(losers):
            actions.append({"op": "playlist_add", "playlist": playlist["id"], "name": playlist.get("name") or "", "id": keep})
    for tid in losers:
        actions.append({"op": "trash", "id": tid, "path": library_rel(live[tid]), "format": tracks[tid].get("format"),
                        "bitrate": tracks[tid].get("bitrate")})
    return actions


def plan_cover(issue, live_songs):
    """Krok pobrania okładki: folder albumu (wspólny dla wszystkich utworów) i dane do wyszukania."""
    rels = [library_rel(s) for s in live_songs if library_rel(s)]
    if not rels:
        raise ValueError("Nie znalazłem plików tego albumu — odśwież audyt.")
    folders = {r.rpartition("/")[0] for r in rels}
    if len(folders) != 1 or "" in folders:
        raise ValueError("Utwory albumu leżą w kilku folderach — nie wiem, gdzie zapisać okładkę.")
    return [{"op": "cover", "folder": folders.pop(), "artist": issue.get("artist") or "", "album": issue.get("album") or "", "songs": rels}]


def plan_tags(issue, live_songs, limit=MAX_TAG_FILES_PER_FIX):
    """Krok zmiany tagu (jedno pole) w plikach, które nadal mają starą wartość."""
    suggest = issue.get("suggest")
    if not isinstance(suggest, dict) or suggest.get("field") not in TAG_FIELDS or not valid_tag_value(suggest.get("to")):
        raise ValueError("Ten problem nie ma bezpiecznej automatycznej poprawki.")
    field, old, new = suggest["field"], str(suggest.get("from") or ""), str(suggest["to"])
    song_field = {"artist": "artist", "albumartist": "albumArtist", "album": "album"}[field]
    files = [library_rel(s) for s in live_songs if library_rel(s) and str(s.get(song_field) or "") == old][:limit]
    if not files:
        raise ValueError("Pliki mają już inną wartość tego tagu — odśwież audyt.")
    return [{"op": "tags", "field": field, "from": old, "to": new, "files": files}]


def describe(action, trash_days=30):
    """Zdanie po polsku o jednym kroku (podgląd i wynik naprawy używają tego samego)."""
    op = action.get("op")
    if op == "trash":
        return (f"Przeniosę do kosza kopię „{action.get('path')}” ({label(action)}); przez {trash_days} dni można ją przywrócić.")
    if op == "star":
        return "Dam gwiazdkę zostawionemu utworowi (usuwana kopia ją miała)."
    if op == "rating":
        return f"Ustawię zostawionemu utworowi ocenę {action.get('value')}★ (usuwana kopia miała wyższą)."
    if op == "playlist_add":
        return f"Dodam zostawiony utwór do playlisty „{action.get('name')}” (usuwana kopia tam była)."
    if op == "cover":
        return (f"Znajdę okładkę albumu „{action.get('album')}” ({action.get('artist')}) — najpierw w plikach, potem w iTunes i Deezerze — "
                f"i zapiszę ją jako cover.jpg w folderze „{action.get('folder')}”.")
    if op == "tags":
        field = TAG_FIELDS.get(action.get("field"), action.get("field"))
        return (f"Zmienię {field} z „{action.get('from')}” na „{action.get('to')}” w {len(action.get('files') or [])} plikach "
                "(stare wartości zapiszę, żeby można było cofnąć).")
    return f"Nieznany krok: {op}"
