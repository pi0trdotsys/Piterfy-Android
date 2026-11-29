"""Rozdziały odcinków podcastów: GET /piterfy-api/podcast/<id>/chapters (logika w tym module, trasa w podcast_api.py).

Każdy odcinek ma dostać spis treści, nawet gdy kanał nie publikuje ramek CHAP. Źródła, w tej kolejności (pierwsze, które coś da, wygrywa;
pole `source` rozdziału mówi które):
  1. "id3"        — ramki ID3 CHAP w pliku mp3 (`podcasts.write_mp3` przenosi je ze starego tagu); kolejność wynika z czasów, więc CTOC nie jest potrzebny,
  2. "rss"        — `<podcast:chapters url="…">` z RSS (Podcasting 2.0, JSON); plik zapisujemy przy pobraniu odcinka,
  3. "notes"      — znaczniki czasu w opisie odcinka (RSS description / content:encoded / itunes:summary): linie „00:00 Wstęp”, „12:30 – Temat”,
                    „1:02:15 Podsumowanie”, także w HTML (<li>, <p>, <br>); wynik zapisujemy przy pobraniu odcinka (jak źródło 2),
  4. "transcript"  — tylko gdy odcinek ma transkrypcję z czasami: automatyczny podział tematyczny (`chapters_auto.py`, 4–12 rozdziałów).
Pliki m4a nie mają tu rozdziałów z tagów (zapis m4a ich nie przenosi), zostają źródła 2–4. Wszystko, co dotyka sieci lub dysku, dostaje
zależności z argumentów; błąd pobrania rozdziałów nigdy nie psuje synchronizacji podcastów.

Wynik: [{"start": sekundy, "title": "…", "end": sekundy albo None, "source": "id3|rss|notes|transcript"}] posortowany po starcie; `end` to
start następnego rozdziału, a przy ostatnim — czas trwania odcinka, jeśli jest znany (inaczej None).
"""

import hashlib
import html
import json
import math
import re
import time
import urllib.error
from pathlib import Path

import chapters_auto
import transcripts

MAX_CHAPTERS = 200
MAX_TITLE = 120
MAX_TAG_BYTES = 3 * 1024 * 1024        # większego tagu ID3 (np. z okładkami) nie czytamy w całości
CHAPTERS_DIR = "podcast-chapters"
SOURCES = ("id3", "rss", "notes", "transcript")
NOTES_FIELD_BYTES = 20_000          # tyle znaków każdego z pól opisu odcinka zapamiętujemy z RSS
NOTES_MIN_POINTS = 3                # tyle znaczników czasu musi mieć opis, żeby uznać go za spis treści
NOTES_FIRST_MAX = 90.0              # pierwszy punkt spisu jest blisko początku odcinka
NOTES_MIN_MEDIAN_GAP = 20.0         # krótsze odstępy to nie spis treści, tylko wklejony transkrypt dialogów (Easy Languages)


# ── ID3 ──

def _syncsafe(raw):
    value = 0
    for byte in raw:
        value = (value << 7) | (byte & 0x7F)
    return value


def _decode_text(body):
    """Tekst ramki ID3 (pierwszy bajt: kodowanie) bez zerowych zakończeń."""
    if not body:
        return ""
    encoding, data = body[0], body[1:]
    try:
        if encoding == 1:
            text = data.decode("utf-16")
        elif encoding == 2:
            text = data.decode("utf-16-be")
        elif encoding == 3:
            text = data.decode("utf-8")
        else:
            text = data.decode("latin-1")
    except UnicodeDecodeError:
        text = data.decode("latin-1", "replace")
    return text.replace("\x00", " ").strip()


def _chapter_title(subframes, major):
    pos = 0
    while pos + 10 <= len(subframes):
        frame_id = subframes[pos:pos + 4]
        if frame_id[0] == 0:
            break
        raw = subframes[pos + 4:pos + 8]
        size = _syncsafe(raw) if major == 4 else int.from_bytes(raw, "big")
        body = subframes[pos + 10:pos + 10 + size]
        pos += 10 + size
        if size <= 0 or len(body) < size:
            break
        if frame_id == b"TIT2":
            return _decode_text(body)
    return ""


def parse_id3_chapters(tag):
    """Surowe rozdziały z tagu ID3v2.3/2.4 (bajty od nagłówka „ID3”): [{"start","end","title"}] w sekundach. Pusta lista przy braku
    rozdziałów albo tagu, którego nie rozumiemy (inna wersja, desynchronizacja na poziomie tagu)."""
    try:
        if len(tag) < 10 or tag[:3] != b"ID3" or tag[3] not in (3, 4) or tag[5] & 0x80:
            return []
        major, flags = tag[3], tag[5]
        end = min(len(tag), 10 + _syncsafe(tag[6:10]))
        pos = 10
        if flags & 0x40:   # nagłówek rozszerzony
            pos += _syncsafe(tag[pos:pos + 4]) if major == 4 else 4 + int.from_bytes(tag[pos:pos + 4], "big")
        rows = []
        while pos + 10 <= end:
            frame_id = tag[pos:pos + 4]
            if frame_id[0] == 0:
                break
            raw = tag[pos + 4:pos + 8]
            size = _syncsafe(raw) if major == 4 else int.from_bytes(raw, "big")
            flag_bytes, body = tag[pos + 8:pos + 10], tag[pos + 10:pos + 10 + size]
            pos += 10 + size
            if size <= 0 or len(body) < size:
                break
            if frame_id != b"CHAP" or flag_bytes[1:2] not in (b"\0",):
                continue
            stop = body.find(b"\0")
            rest = body[stop + 1:] if stop >= 0 else b""
            if stop < 0 or len(rest) < 16:
                continue
            start_ms, end_ms = int.from_bytes(rest[0:4], "big"), int.from_bytes(rest[4:8], "big")
            rows.append({"start": start_ms / 1000.0, "end": None if end_ms in (0, 0xFFFFFFFF) or end_ms <= start_ms else end_ms / 1000.0,
                         "title": _chapter_title(rest[16:], major)})
        return rows
    except (IndexError, ValueError):
        return []


def read_id3_chapters(path):
    """Rozdziały z pliku mp3 (czyta tylko tag na początku pliku); pusta lista przy braku pliku, tagu albo rozdziałów."""
    try:
        with open(path, "rb") as handle:
            head = handle.read(10)
            if len(head) < 10 or head[:3] != b"ID3":
                return []
            length = 10 + _syncsafe(head[6:10])
            return parse_id3_chapters(head + handle.read(min(length, MAX_TAG_BYTES) - 10))
    except OSError:
        return []


# ── Podcasting 2.0 (JSON) ──

def parse_json_chapters(data):
    """Rozdziały z JSON-a `podcast:chapters` ({"chapters":[{"startTime","title","endTime","toc"}]}); pomija pozycje z `toc: false`."""
    if isinstance(data, (bytes, bytearray)):
        data = data.decode("utf-8-sig", "replace")
    try:
        parsed = json.loads(data) if isinstance(data, str) else data
    except ValueError:
        return []
    items = parsed.get("chapters") if isinstance(parsed, dict) else parsed
    rows = []
    for item in items if isinstance(items, list) else []:
        if not isinstance(item, dict) or item.get("toc") is False:
            continue
        start = _number(item.get("startTime", item.get("start")))
        if start is None:
            continue
        rows.append({"start": start, "end": _number(item.get("endTime", item.get("end"))), "title": str(item.get("title") or "")})
    return rows


def _number(value):
    try:
        number = float(value)
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def feed_chapters(item):
    """`<podcast:chapters>` odcinka RSS (xml.etree Element <item>): {"url","type"} albo None."""
    for namespace in transcripts.PODCAST_NS:
        for element in item.findall("{%s}chapters" % namespace):
            url = (element.get("url") or "").strip()
            if url.startswith(("http://", "https://")):
                return {"url": url, "type": (element.get("type") or "").strip().lower()[:60]}
    return None


# ── znaczniki czasu w opisie odcinka ──

CONTENT_NS = "http://purl.org/rss/1.0/modules/content/"
ITUNES_NS = "http://www.itunes.com/dtds/podcast-1.0.dtd"
_TIME = r"(?:\d{1,2}:)?\d{1,2}:\d{2}"
_BULLET = r"[\s\-–—•*·▪►>→]*"
LINE_PREFIX = re.compile(rf"^{_BULLET}[(\[]?({_TIME})[)\]]?\s*[\-–—:.)\]|]*\s*(.+?)\s*$")
LINE_SUFFIX = re.compile(rf"^(.+?)\s*[\-–—(\[|]\s*({_TIME})\s*[)\]]?\s*$")


def feed_notes(item):
    """Surowe pola opisu odcinka z RSS (xml.etree Element <item>): description, content:encoded, itunes:summary (każde do NOTES_FIELD_BYTES)."""
    found = []
    for name in ("description", "{%s}encoded" % CONTENT_NS, "{%s}summary" % ITUNES_NS):
        element = item.find(name)
        text = "".join(element.itertext()) if element is not None else ""
        if len(text.strip()) > 0 and text not in found:
            found.append(text[:NOTES_FIELD_BYTES])
    return found


def _to_seconds(stamp):
    parts = [int(p) for p in stamp.split(":")]
    if len(parts) == 3:
        hours, minutes, seconds = parts
        if minutes > 59 or seconds > 59:
            return None
        return hours * 3600 + minutes * 60 + seconds
    minutes, seconds = parts
    return None if seconds > 59 else minutes * 60 + seconds


def _plain_lines(raw):
    text = re.sub(r"(?i)<\s*br\s*/?>|</\s*(?:p|li|div|h\d|tr|ul|ol)\s*>|<\s*(?:li|p|div|h\d|tr)\b[^>]*>", "\n", str(raw or ""))
    text = html.unescape(re.sub(r"<[^>]+>", "", text)).replace("\u00a0", " ")
    return [" ".join(line.split()) for line in text.splitlines()]


def _clean_title(title):
    title = re.sub(r"https?://\S+", "", title or "")
    return " ".join(title.strip(" \t-–—:.|·•*").split())[:MAX_TITLE]


def parse_notes_field(raw):
    """[{"start","title"}] z jednego pola opisu: linie z czasem na początku („12:30 – Temat”) albo na końcu („Temat (12:30)”). Z kilku
    kolejnych bloków bierze najdłuższy rosnący ciąg; zwraca [] dla czegoś, co nie wygląda na spis treści (za mało punktów, pierwszy punkt
    daleko od początku, punkty co kilka sekund, czyli wklejony transkrypt)."""
    entries = []
    for line in _plain_lines(raw):
        if not line or len(line) > 220:
            continue
        match = LINE_PREFIX.match(line)
        stamp, title = (match.group(1), match.group(2)) if match else (None, None)
        if not match:
            match = LINE_SUFFIX.match(line)
            if match:
                stamp, title = match.group(2), match.group(1)
        if not stamp:
            continue
        seconds = _to_seconds(stamp)
        title = _clean_title(title)
        if seconds is not None and title:
            entries.append((seconds, title))
    runs, current = [], []
    for seconds, title in entries:
        if current and seconds <= current[-1][0]:
            runs.append(current)
            current = []
        current.append((seconds, title))
    if current:
        runs.append(current)
    best = max(runs, key=len, default=[])
    if len(best) < NOTES_MIN_POINTS or best[0][0] > NOTES_FIRST_MAX:
        return []
    gaps = sorted(b[0] - a[0] for a, b in zip(best, best[1:]))
    if gaps[len(gaps) // 2] < NOTES_MIN_MEDIAN_GAP or sum(gaps) / len(gaps) < NOTES_MIN_MEDIAN_GAP:
        return []
    return [{"start": float(seconds), "title": title} for seconds, title in best]


def parse_notes(fields):
    """Rozdziały z listy pól opisu (wybiera to pole, które da najwięcej punktów); [] gdy żadne nie wygląda na spis treści."""
    best = []
    for raw in fields if isinstance(fields, (list, tuple)) else [fields] if fields else []:
        rows = parse_notes_field(raw)
        if len(rows) > len(best):
            best = rows
    return best


# ── ujednolicanie ──

def normalise(rows, duration=None, source=None):
    """Posortowana lista [{"start","title","end"(,"source")}]: bez ujemnych i duplikowanych startów, bez rozdziałów za końcem odcinka, z uzupełnionymi
    tytułami („Rozdział N”) i końcami (start następnego; przy ostatnim — jawny koniec albo czas trwania)."""
    duration = _number(duration)
    if duration is not None and duration <= 0:
        duration = None
    good = []
    for row in rows or []:
        start = _number(row.get("start"))
        if start is None or start < 0 or (duration is not None and start >= duration):
            continue
        good.append((start, " ".join(str(row.get("title") or "").split())[:MAX_TITLE], _number(row.get("end"))))
    good.sort(key=lambda r: r[0])
    result, last = [], None
    for start, title, explicit_end in good:
        if last is not None and abs(start - last) < 0.5:     # dwa rozdziały w tym samym miejscu — zostaje pierwszy
            continue
        last = start
        result.append([start, title, explicit_end])
    result = result[:MAX_CHAPTERS]
    out = []
    for number, (start, title, explicit_end) in enumerate(result, 1):
        if number < len(result):
            end = result[number][0]
        else:
            end = explicit_end if explicit_end is not None and explicit_end > start else duration
            if end is not None and duration is not None:
                end = min(end, duration)
            if end is not None and end <= start:
                end = None
        chapter = {"start": round(start, 2), "title": title or f"Rozdział {number}", "end": None if end is None else round(end, 2)}
        if source:
            chapter["source"] = source
        out.append(chapter)
    return out


# ── zapis rozdziałów z RSS i z opisu (plik obok transkrypcji) ──

def directory(data_dir=None):
    import os
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / CHAPTERS_DIR


def sidecar_path(folder, rel_path, size):
    return Path(folder) / f"{transcripts.key_for(rel_path, size)}.json"


def _write(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = Path(str(path) + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


def save_rss_chapters(folder, rel_path, size, rows, source="rss"):
    """Zapisuje rozdziały odcinka z RSS (`source` "rss" = JSON podcast:chapters, "notes" = znaczniki czasu z opisu)."""
    _write(sidecar_path(folder, rel_path, size), {"rel": rel_path, "at": int(time.time()), "source": source, "chapters": rows})


def load_sidecar(folder, rel_path, size):
    """(rozdziały, źródło) zapisane przy pobraniu odcinka albo ([], None)."""
    try:
        data = json.loads(sidecar_path(folder, rel_path, size).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return [], None
    rows = data.get("chapters") if isinstance(data, dict) else None
    source = data.get("source") if isinstance(data, dict) and data.get("source") in SOURCES else "rss"
    return (rows, source) if isinstance(rows, list) else ([], None)


def load_rss_chapters(folder, rel_path, size):
    return load_sidecar(folder, rel_path, size)[0]


def after_download(episode, rel_path, music_dir, folder=None, log=print, fetcher=transcripts.fetch):
    """Tuż po pobraniu odcinka: rozdziały z RSS (JSON `podcast:chapters`, a gdy go brak albo jest pusty — znaczniki czasu z opisu), jeśli
    plik nie niesie własnych. Zwraca liczbę rozdziałów; nie rzuca."""
    info, notes = episode.get("chapters"), episode.get("notes")
    if not info and not notes:
        return 0
    path = Path(music_dir) / rel_path
    try:
        size = path.stat().st_size
        if read_id3_chapters(path):
            return 0                       # własne rozdziały pliku wystarczą
        rows, source = [], "rss"
        if info:
            try:
                rows = normalise(parse_json_chapters(fetcher(info["url"])))
            except (OSError, ValueError, urllib.error.URLError) as e:
                log(f"   rozdziały z RSS: {e}")
        if not rows and notes:
            rows, source = normalise(parse_notes(notes)), "notes"
        if not rows:
            return 0
        save_rss_chapters(folder or directory(), rel_path, size, rows, source)
        return len(rows)
    except OSError as e:
        log(f"   rozdziały z RSS: {e}")
        return 0
    except Exception as e:  # rozdziały nie mogą zatrzymać podcastów
        log(f"   rozdziały z RSS się nie udały: {e}")
        return 0


BACKFILL_PER_RUN = 20
RETRY_DAYS = 14


def backfill(feed_episodes, seen, music_dir, folder=None, log=print, fetcher=transcripts.fetch, today=None, budget=BACKFILL_PER_RUN):
    """Dla już pobranych odcinków kanału, który podaje `podcast:chapters` albo spis treści w opisie: dociąga brakujące rozdziały (bez
    ponownego pobierania dźwięku). Pomija odcinki z rozdziałami w pliku albo zapisanymi wcześniej; nieudane ponawia po RETRY_DAYS dniach.
    `seen` to state['podcasts'][kanał]['episodes']; zwraca liczbę zapisanych odcinków."""
    from datetime import date
    today, got = today or date.today(), 0
    folder = folder or directory()
    for episode in feed_episodes:
        if budget <= 0:
            break
        entry = seen.get(episode.get("guid"))
        if not (episode.get("chapters") or episode.get("notes")) or not isinstance(entry, dict) or entry.get("status") != "done" \
                or not entry.get("file"):
            continue
        path = Path(music_dir) / entry["file"]
        try:
            size = path.stat().st_size
        except OSError:
            continue
        if sidecar_path(folder, entry["file"], size).exists():
            continue
        tried = entry.get("chapters_tried")
        if tried:
            try:
                if (today - date.fromisoformat(tried)).days < RETRY_DAYS:
                    continue
            except ValueError:
                pass
        budget -= 1
        if after_download(episode, entry["file"], music_dir, folder, log, fetcher):
            entry.pop("chapters_tried", None)
            got += 1
        elif not read_id3_chapters(path):
            entry["chapters_tried"] = today.isoformat()
    if got:
        log(f"Rozdziały: dociągnięto z RSS dla {got} pobranych odcinków.")
    return got


# ── odczyt dla API ──

_cache = {}


def _auto_signature(transcript, duration):
    segments = (transcript or {}).get("segments") or []
    blob = json.dumps([len(segments), segments[0].get("s") if segments else None, segments[-1].get("e") if segments else None,
                       (transcript or {}).get("language"), round(duration or 0)], default=str)
    return hashlib.sha1(blob.encode("utf-8")).hexdigest()[:16]


def auto_chapters(folder, rel_path, size, transcript, duration=None):
    """Rozdziały z transkrypcji z czasami (źródło „transcript”), z cache w `<klucz>-auto.json` (przeliczane, gdy zmieni się transkrypcja)."""
    if not isinstance(transcript, dict) or not transcript.get("timed"):
        return []
    target = Path(folder) / f"{transcripts.key_for(rel_path, size)}-auto.json"
    sig = _auto_signature(transcript, duration)
    try:
        stored = json.loads(target.read_text(encoding="utf-8"))
        if stored.get("sig") == sig and isinstance(stored.get("chapters"), list):
            return stored["chapters"]
    except (OSError, ValueError):
        pass
    rows = chapters_auto.segment(transcript, duration)
    try:
        _write(target, {"sig": sig, "rel": rel_path, "at": int(time.time()), "chapters": rows})
    except OSError:
        pass  # brak cache nie psuje odpowiedzi
    return rows


def chapters_for(music_dir, rel_path, folder=None, duration=None, transcript_loader=None):
    """Rozdziały odcinka: ID3, a gdy ich brak — zapisane z RSS/opisu, a gdy ich brak i podano `transcript_loader` (funkcja bez argumentów
    zwracająca transkrypcję albo None) — podział z transkrypcji (jego cache jest na dysku i zależy od transkrypcji, więc nie trafia do
    pamięci). Pamięć podręczna po (ścieżka, mtime, rozmiar, czas trwania, zapis z RSS)."""
    path = Path(music_dir) / rel_path
    try:
        stat = path.stat()
    except OSError:
        return []
    folder = folder or directory()
    try:
        side = sidecar_path(folder, rel_path, stat.st_size).stat().st_mtime_ns
    except OSError:
        side = None
    stamp = (rel_path, stat.st_mtime_ns, stat.st_size, duration, side, transcript_loader is not None)
    if stamp in _cache:
        return _cache[stamp]
    rows = read_id3_chapters(path) if path.suffix.lower() == ".mp3" else []
    source = "id3"
    if not rows:
        rows, source = load_sidecar(folder, rel_path, stat.st_size)
    result = normalise(rows, duration, source)
    if not result and transcript_loader is not None:
        transcript = transcript_loader()
        return normalise(auto_chapters(folder, rel_path, stat.st_size, transcript, duration), duration, "transcript")   # cache jest na dysku
    if len(_cache) > 500:
        _cache.pop(next(iter(_cache)))
    _cache[stamp] = result
    return result
