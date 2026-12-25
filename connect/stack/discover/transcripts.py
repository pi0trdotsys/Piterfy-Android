"""Transkrypcje podcastów: odczyt `<podcast:transcript>` z RSS, pobranie, ujednolicenie do jednego JSON-a i wyszukiwanie w tekście.

Podcasting 2.0 pozwala podać przy odcinku adres transkrypcji (VTT, SRT, JSON, HTML albo zwykły tekst). Ten moduł:
  • `feed_transcripts(item)` czyta te znaczniki z odcinka RSS (podcasts.parse_feed dokłada je do odcinka jako `transcripts`),
  • `normalise(...)` zamienia dowolny z formatów na `{"v":1,"language","source":"rss","type","timed","segments":[{"s","e","t","who"}]}`
    (format rozpoznaje po zawartości, bo nagłówek Content-Type bywa fałszywy, np. octet-stream dla SRT),
  • `process_episode` / `after_download` / `backfill` pobierają transkrypcję do DATA_DIR/transcripts/<klucz>.json i zapisują
    wpis w indeksie (`index.json`: ścieżka pliku → klucz, tytuł, kanał, język),
  • `prune` usuwa transkrypcje odcinków, których pliku już nie ma (usunięte przez sprzątanie, budżet dysku albo ręcznie),
  • `answer` i `search` obsługują trasy `GET /piterfy-api/transcript/<id utworu>` oraz `GET /piterfy-api/transcript/search?q=…`.
Wszystko, co dotyka sieci albo dysku, dostaje zależności z argumentów (łatwe testy); błąd pobrania nigdy nie psuje synchronizacji.
"""

import hashlib
import html
import json
import os
import re
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
from datetime import date
from html.parser import HTMLParser
from pathlib import Path

PODCAST_NS = ("https://podcastindex.org/namespace/1.0", "https://github.com/Podcastindex-org/podcast-namespace/blob/main/docs/1.0.md")
USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
MAX_FETCH_BYTES = 2 * 1024 * 1024        # większych transkrypcji nie pobieramy
MAX_SEGMENTS = 6000                      # ile segmentów zostaje po scaleniu (godzinny odcinek ma ich ok. 300–800)
MAX_STORED_BYTES = 1_500_000             # i ile bajtów gotowego JSON-a
MIN_TEXT_CHARS = 200                     # krótsze „transkrypcje” (np. sam nagłówek) odrzucamy
SEGMENT_CHARS = 260                      # scalanie krótkich linijek (napisów) w zdania: do tylu znaków…
SEGMENT_SECONDS = 15.0                   # …i do tylu sekund
PAUSE_SECONDS = 2.0                      # dłuższa przerwa zaczyna nowy segment
SENTENCE_MIN_CHARS = 40
HITS_PER_EPISODE = 3
MAX_QUERY_TOKENS = 8
INDEX_FILE = "index.json"
MAX_INDEXED = 800                        # tyle najnowszych transkrypcji trzymamy w pamięci do wyszukiwania (ok. 50–80 MB tekstu)

TYPE_RANK = {"json": 0, "vtt": 1, "srt": 2, "html": 3, "plain": 4}
SENTENCE_END = re.compile(r"[.!?…]+[\"'»”’)\]]*$")
ANNOTATION = re.compile(r"^\s*(\[[^\]]*\]|\([^)]*\)|♪.*|♫.*)\s*$")
SPEAKER_LABEL = re.compile(r"^(?:speaker|host|guest|hablante|sprecher|interviewer|narrator|moderator)[ _-]?\d*$", re.I)
PREFIX = re.compile(r"^([^\W\d_][^:\n]{0,28}):\s+(?=\S)", re.UNICODE)
LETTERS = {ord("ł"): "l", ord("đ"): "d", ord("ø"): "o", ord("ß"): "ss", ord("æ"): "ae", ord("œ"): "oe"}


# ── RSS ──────────────────────────────────────────────────────────────────────────────

def kind_of_type(declared):
    """Rodzaj formatu z deklarowanego typu MIME (`text/vtt`, `application/x-subrip`, `application/srt`, `text/srt`…); None, gdy nieznany."""
    low = (declared or "").lower()
    if "json" in low:
        return "json"
    if "vtt" in low:
        return "vtt"
    if "subrip" in low or "srt" in low:
        return "srt"
    if "html" in low:
        return "html"
    if "plain" in low or low.startswith("text/"):
        return "plain"
    return None


def feed_transcripts(item):
    """Znaczniki `podcast:transcript` odcinka RSS (xml.etree.ElementTree.Element <item>): [{"url","type","language","rel"}],
    od najbardziej do najmniej pożądanego formatu (JSON, VTT, SRT, HTML, tekst)."""
    found = []
    for namespace in PODCAST_NS:
        for element in item.findall("{%s}transcript" % namespace):
            url = (element.get("url") or "").strip()
            if not url.startswith(("http://", "https://")):
                continue
            found.append({"url": url, "type": (element.get("type") or "").strip().lower()[:60],
                          "language": (element.get("language") or "").strip().lower()[:12], "rel": (element.get("rel") or "").strip()[:30]})
    seen, unique = set(), []
    for entry in found:
        if entry["url"] not in seen:
            seen.add(entry["url"])
            unique.append(entry)
    unique.sort(key=lambda e: TYPE_RANK.get(kind_of_type(e["type"]) or "", 5))
    return unique


# ── ujednolicanie tekstu ─────────────────────────────────────────────────────────────

def fold(text):
    """Tekst do wyszukiwania: małe litery bez ogonków i znaków specjalnych (ł→l, ß→ss), tylko litery i cyfry."""
    text = unicodedata.normalize("NFKD", text or "")
    text = "".join(c for c in text if not unicodedata.combining(c)).lower().translate(LETTERS)
    return re.sub(r"[^a-z0-9]+", " ", text).strip()


def clean(text):
    return " ".join(html.unescape(str(text or "")).split())


def decode(data):
    if isinstance(data, str):
        return data
    if data[:2] in (b"\xff\xfe", b"\xfe\xff"):          # UTF-16 tylko ze znacznikiem BOM (bez niego dekoduje wszystko, co ma parzystą długość)
        try:
            return data.decode("utf-16")
        except UnicodeDecodeError:
            pass
    try:
        return data.decode("utf-8-sig")
    except UnicodeDecodeError:
        return data.decode("latin-1", errors="replace")


def to_seconds(value):
    """„00:01:02.500”, „1:02,5”, „75.2” albo liczba → sekundy (float) albo None."""
    if value is None or value == "":
        return None
    if isinstance(value, (int, float)):
        return float(value) if value >= 0 else None
    text = str(value).strip().replace(",", ".")
    try:
        parts = [float(p) for p in text.split(":")]
    except ValueError:
        return None
    seconds = 0.0
    for part in parts:
        seconds = seconds * 60 + part
    return seconds if len(parts) <= 3 and seconds >= 0 else None


def seg(start, end, text, who=None):
    return {"s": None if start is None else round(float(start), 2), "e": None if end is None else round(float(end), 2),
            "t": clean(text), "who": who or None}


# ── parsery formatów (zwracają surowe segmenty) ──────────────────────────────────────

CUE_TIME = re.compile(r"((?:\d+:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}(?:[.,]\d{1,3})?)")
# kropka nie należy do klasy: inaczej „.a.a.a…” dzieli się na bardzo wiele sposobów i jedna linia blokuje proces
VOICE = re.compile(r"<v(?:\.[^\s>.]+)*\s+([^>]+)>", re.I)
TAGS = re.compile(r"<[^>]+>")


def parse_cues(text):
    """Napisy WebVTT albo SRT (te same bloki: opcjonalny numer, linia czasu `a --> b`, tekst). `<v Mówca>` z VTT daje mówcę."""
    out = []
    for block in re.split(r"\n\s*\n", text.replace("\r\n", "\n").replace("\r", "\n")):
        lines = block.strip("\n").split("\n")
        index = next((i for i, line in enumerate(lines) if "-->" in line), None)
        if index is None or lines[0].strip().upper().startswith(("NOTE", "STYLE", "REGION")):
            continue
        times = CUE_TIME.search(lines[index])
        if not times:
            continue
        raw = "\n".join(lines[index + 1:])
        voice = VOICE.search(raw)
        who = clean(voice.group(1)) if voice else None
        body = clean(TAGS.sub("", raw))
        if body:
            out.append(seg(to_seconds(times.group(1)), to_seconds(times.group(2)), body, who))
    return out


def parse_json(text):
    """JSON Podcasting 2.0 (`{"segments":[{"speaker","startTime","endTime","body"}]}`) oraz prosta lista `[{"start","end","text"}]`
    (np. Podigee). Błędny kształt daje pustą listę."""
    try:
        data = json.loads(text)
    except ValueError:
        return []
    rows = data.get("segments") if isinstance(data, dict) else data
    if rows is None and isinstance(data, dict):
        rows = data.get("transcript") or data.get("results")
    if not isinstance(rows, list):
        return []
    out = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        body = next((row[k] for k in ("body", "text", "line", "content") if isinstance(row.get(k), str)), "")
        start = next((row[k] for k in ("startTime", "start", "begin", "s") if row.get(k) is not None), None)
        end = next((row[k] for k in ("endTime", "end", "e") if row.get(k) is not None), None)
        who = next((row[k] for k in ("speaker", "who", "name") if isinstance(row.get(k), str)), None)
        if clean(body):
            out.append(seg(to_seconds(start), to_seconds(end), body, clean(who) if who else None))
    return out


class _HtmlText(HTMLParser):
    """Transkrypcja HTML: akapity (`p`, `h1`–`h4`, `li`) w kolejności dokumentu; `<cite>` = mówca, `<time>` = czas następnych akapitów."""

    BLOCKS = {"p", "h1", "h2", "h3", "h4", "li", "div", "blockquote"}
    SKIP = {"script", "style", "head", "nav", "footer", "noscript"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.out, self.buffer, self.mode, self.skip = [], [], None, 0
        self.speaker, self.start, self.timed = None, None, False

    def handle_starttag(self, tag, attrs):
        if tag in self.SKIP:
            self.skip += 1
        elif tag in ("cite", "time"):
            self.flush()
            self.mode = tag
            self.buffer = []
        elif tag in self.BLOCKS or tag == "br":
            self.flush()

    def handle_endtag(self, tag):
        if tag in self.SKIP:
            self.skip = max(0, self.skip - 1)
        elif tag == "cite" and self.mode == "cite":
            self.speaker, self.mode, self.buffer = clean("".join(self.buffer)) or None, None, []
        elif tag == "time" and self.mode == "time":
            seconds = to_seconds(clean("".join(self.buffer)))
            if seconds is not None:
                self.start, self.timed = seconds, True
            self.mode, self.buffer = None, []
        elif tag in self.BLOCKS:
            self.flush()

    def handle_data(self, data):
        if not self.skip:
            self.buffer.append(data)

    def flush(self):
        if self.mode in ("cite", "time"):
            return
        text = clean("".join(self.buffer))
        self.buffer = []
        if text:
            self.out.append(seg(self.start if self.timed else None, None, text, self.speaker))


def parse_html(text):
    parser = _HtmlText()
    try:
        parser.feed(text)
        parser.close()
        parser.flush()
    except Exception:  # zepsuty HTML: bierzemy to, co się udało
        pass
    return parser.out


def parse_plain(text):
    """Zwykły tekst bez czasów: akapity z pustych linii; długi blok dzielimy na zdania i pakujemy do ok. 400 znaków."""
    paragraphs = [clean(p) for p in re.split(r"\n\s*\n", text.replace("\r\n", "\n")) if clean(p)]
    if len(paragraphs) < 3 and sum(len(p) for p in paragraphs) > 800:
        paragraphs = [clean(text)]
    out = []
    for paragraph in paragraphs:
        if len(paragraph) <= 500:
            out.append(seg(None, None, paragraph))
            continue
        buffer = ""
        for sentence in re.split(r"(?<=[.!?…])\s+", paragraph):
            if buffer and len(buffer) + len(sentence) > 400:
                out.append(seg(None, None, buffer))
                buffer = ""
            buffer = (buffer + " " + sentence).strip()
        if buffer:
            out.append(seg(None, None, buffer))
    return out


def sniff(text, declared=None):
    """Rodzaj formatu po zawartości (nagłówek bywa fałszywy); `declared` rozstrzyga tylko, gdy zawartość nic nie mówi."""
    head = text.lstrip()[:2000]
    if head.upper().startswith("WEBVTT"):
        return "vtt"
    if head[:1] in "{[":
        try:
            json.loads(text)
            return "json"
        except ValueError:
            pass
    if CUE_TIME.search(head):
        return "srt"
    if re.search(r"<(?:p|div|cite|html|body|h[1-4]|br)\b", head, re.I):
        return "html"
    return "plain"


PARSERS = {"vtt": parse_cues, "srt": parse_cues, "json": parse_json, "html": parse_html, "plain": parse_plain}


# ── normalizacja ─────────────────────────────────────────────────────────────────────

def strip_speaker_prefixes(rows):
    """„Speaker 1: …”, „Lizzie: …” → pole `who` (tylko etykiety, które powtarzają się co najmniej trzy razy albo wyglądają na „Speaker N”)."""
    counts = {}
    for row in rows:
        if not row["who"]:
            m = PREFIX.match(row["t"])
            if m:
                counts[m.group(1)] = counts.get(m.group(1), 0) + 1
    labels = {name for name, n in counts.items() if (n >= 3 and not re.search(r"\d", name)) or SPEAKER_LABEL.match(name)}
    if not labels:
        return rows
    for row in rows:
        if not row["who"]:
            m = PREFIX.match(row["t"])
            if m and m.group(1) in labels:
                row["who"], row["t"] = m.group(1), row["t"][m.end():]
    return rows


def merge(rows):
    """Krótkie linijki napisów i pojedyncze słowa → czytelne segmenty (do końca zdania, zmiany mówcy, długiej pauzy albo limitu)."""
    out, current = [], None
    for row in rows:
        text = row["t"]
        if not text:
            continue
        if current is not None:
            gap = (row["s"] - (current["e"] if current["e"] is not None else row["s"])) if row["s"] is not None and current["s"] is not None else 0
            span = (row["s"] - current["s"]) if row["s"] is not None and current["s"] is not None else 0
            full = len(current["t"]) >= SEGMENT_CHARS or span >= SEGMENT_SECONDS
            sentence_done = len(current["t"]) >= SENTENCE_MIN_CHARS and SENTENCE_END.search(current["t"]) is not None
            if row["who"] != current["who"] or gap >= PAUSE_SECONDS or full or sentence_done:
                out.append(current)
                current = None
        if current is None:
            current = {"s": row["s"], "e": row["e"], "t": text, "who": row["who"]}
        else:
            current["t"] += " " + text
            if row["e"] is not None:
                current["e"] = row["e"]
    if current is not None:
        out.append(current)
    return out


def normalise(data, declared_type=None, language=""):
    """Surowa transkrypcja (bajty albo tekst) → ujednolicony słownik albo None, gdy nic z niej nie wynika (za krótka, zepsuta)."""
    text = decode(data)
    kind = sniff(text, kind_of_type(declared_type))
    rows = PARSERS[kind](text)
    rows = [r for r in rows if r["t"] and not ANNOTATION.match(r["t"])]
    if kind in ("vtt", "srt", "json", "html"):
        rows = strip_speaker_prefixes(rows)
    timed = any(r["s"] is not None for r in rows)
    if kind == "plain" or not timed:
        timed = False
        for r in rows:
            r["s"] = r["e"] = None
        segments = merge_untimed(rows)
    else:
        segments = merge(rows)
    segments = [s for s in segments if s["t"]][:MAX_SEGMENTS]
    if sum(len(s["t"]) for s in segments) < MIN_TEXT_CHARS:
        return None
    result = {"v": 1, "language": (language or "").lower()[:12], "source": "rss", "type": kind, "timed": timed, "segments": segments}
    while len(json.dumps(result, ensure_ascii=False, separators=(",", ":"))) > MAX_STORED_BYTES and len(result["segments"]) > 10:
        result["segments"] = result["segments"][: int(len(result["segments"]) * 0.8)]
    return result


def merge_untimed(rows):
    """Bez czasów nie scalamy po pauzach: akapity zostają, a zbyt krótkie sklejamy z następnym (do SEGMENT_CHARS)."""
    out = []
    for row in rows:
        if out and len(out[-1]["t"]) < SENTENCE_MIN_CHARS and out[-1]["who"] == row["who"]:
            out[-1]["t"] += " " + row["t"]
        else:
            out.append({"s": None, "e": None, "t": row["t"], "who": row["who"]})
    return out


# ── pobieranie i zapis ───────────────────────────────────────────────────────────────

def fetch(url, opener=None, limit=MAX_FETCH_BYTES, timeout=30):
    """Pobiera transkrypcję (do `limit` bajtów); ValueError, gdy jest większa. Błędy sieci to URLError/OSError."""
    opener = opener or urllib.request.urlopen
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with opener(request, timeout=timeout) as response:
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError(f"transkrypcja większa niż {limit // 1024} KB")
    return data


def directory(data_dir=None):
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / "transcripts"


def key_for(rel_path, size):
    return hashlib.sha1(f"{rel_path}|{size}".encode("utf-8")).hexdigest()[:24]


def read_index(folder):
    try:
        data = json.loads((Path(folder) / INDEX_FILE).read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def write_json(path, data):
    tmp = Path(str(path) + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


def save(folder, rel_path, size, transcript, title="", show="", when=None):
    """Zapisuje transkrypcję odcinka i wpis w indeksie. Zwraca klucz."""
    folder = Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    key = key_for(rel_path, size)
    write_json(folder / f"{key}.json", transcript)
    index = read_index(folder)
    index[rel_path] = {"key": key, "title": clean(title)[:160], "show": clean(show)[:120], "language": transcript.get("language", ""),
                       "timed": bool(transcript.get("timed")), "segments": len(transcript.get("segments") or []),
                       "date": (when or date.today()).isoformat()}
    write_json(folder / INDEX_FILE, index)
    return key


def load_transcript(folder, rel_path):
    """(ujednolicony słownik, wpis indeksu) dla pliku z biblioteki albo (None, None)."""
    entry = read_index(folder).get(rel_path)
    if not isinstance(entry, dict) or not entry.get("key"):
        return None, None
    try:
        data = json.loads((Path(folder) / f"{entry['key']}.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None, None
    return (data if isinstance(data, dict) else None), entry


def prune(folder, music_dir, log=print):
    """Usuwa transkrypcje odcinków, których pliku już nie ma w bibliotece (sprzątanie, budżet dysku, ręczne kasowanie), oraz osierocone
    pliki bez wpisu w indeksie. Zwraca liczbę usuniętych transkrypcji."""
    folder = Path(folder)
    if not folder.is_dir():
        return 0
    index = read_index(folder)
    removed = 0
    for rel_path, entry in list(index.items()):
        if (Path(music_dir) / rel_path).is_file():
            continue
        try:
            (folder / f"{entry.get('key', '')}.json").unlink(missing_ok=True)
        except OSError as e:
            log(f"Transkrypcje: nie usunąłem {rel_path}: {e}")
            continue
        del index[rel_path]
        removed += 1
    keep = {e.get("key") for e in index.values() if isinstance(e, dict)}
    for path in folder.glob("*.json"):
        if path.name != INDEX_FILE and path.stem not in keep and time.time() - path.stat().st_mtime > 86400:
            try:
                path.unlink()
                removed += 1
            except OSError:
                pass
    if removed:
        write_json(folder / INDEX_FILE, index)
    return removed


def process_episode(entries, music_dir, rel_path, folder, language="", title="", show="", log=print, fetcher=fetch):
    """Pobiera i zapisuje najlepszą dostępną transkrypcję odcinka (kolejno JSON, VTT, SRT, HTML, tekst). Zwraca klucz albo None.
    Błąd jednego adresu przechodzi do następnego, a żaden nie przerywa synchronizacji."""
    path = Path(music_dir) / rel_path
    try:
        size = path.stat().st_size
    except OSError:
        return None
    for entry in entries or []:
        try:
            transcript = normalise(fetcher(entry["url"]), entry.get("type"), entry.get("language") or language)
        except (OSError, ValueError, urllib.error.URLError) as e:
            log(f"   transkrypcja ({entry.get('type') or '?'}): {e}")
            continue
        if transcript:
            return save(folder, rel_path, size, transcript, title, show)
    return None


# ── synchronizacja (podcasts.sync_show) ──────────────────────────────────────────────

SETTINGS = {"enabled": True, "backfill": 20, "retry_days": 14, "left": 20}


def configure(env=None):
    """Ustawienia z środowiska: DISCOVER_TRANSCRIPTS (0 = wyłączone), DISCOVER_TRANSCRIPT_BACKFILL (ile starszych odcinków na przebieg),
    DISCOVER_TRANSCRIPT_RETRY_DAYS (po ilu dniach ponawiamy nieudane)."""
    env = os.environ if env is None else env

    def number(name, default):
        try:
            return max(0, int(float(env.get(name, default))))
        except (TypeError, ValueError):
            return default
    SETTINGS.update(enabled=str(env.get("DISCOVER_TRANSCRIPTS", "1")).strip().lower() not in ("0", "false", "no", "nie", "off"),
                    backfill=number("DISCOVER_TRANSCRIPT_BACKFILL", 20), retry_days=number("DISCOVER_TRANSCRIPT_RETRY_DAYS", 14))
    SETTINGS["left"] = SETTINGS["backfill"]
    return SETTINGS


def reset_budget():
    """Na początku przebiegu podcastów: znów do `backfill` starszych odcinków."""
    SETTINGS["left"] = SETTINGS["backfill"]


def after_download(episode, rel_path, music_dir, show_name, language="", log=print, folder=None, fetcher=fetch):
    """Tuż po pobraniu odcinka: jego transkrypcja (jeśli kanał ją podaje). Zwraca klucz albo None; nie rzuca wyjątków."""
    if not SETTINGS["enabled"] or not episode.get("transcripts"):
        return None
    try:
        return process_episode(episode["transcripts"], music_dir, rel_path, folder or directory(), language, episode.get("title", ""),
                               show_name, log, fetcher)
    except Exception as e:  # transkrypcje nie mogą zatrzymać podcastów
        log(f"   transkrypcja się nie udała: {e}")
        return None


def backfill(feed_episodes, seen, show_name, music_dir, language="", log=print, folder=None, fetcher=fetch, today=None):
    """Dla już pobranych odcinków kanału, który podaje transkrypcje: dociąga brakujące (bez ponownego pobierania dźwięku). Odcinek z feedu
    i ten ze stanu łączy `guid`. Najwyżej tyle odcinków na przebieg, ile zostało w budżecie (SETTINGS['left']); nieudane ponawiamy po
    `retry_days` dniach. `seen` to state['podcasts'][kanał]['episodes']; zwraca liczbę zapisanych transkrypcji."""
    if not SETTINGS["enabled"] or SETTINGS["left"] <= 0:
        return 0
    today = today or date.today()
    folder = folder or directory()
    index, got = read_index(folder), 0
    for episode in feed_episodes:
        if SETTINGS["left"] <= 0:
            break
        entry = seen.get(episode["guid"])
        if not isinstance(entry, dict) or entry.get("status") != "done" or not entry.get("file") or not episode.get("transcripts"):
            continue
        if entry["file"] in index or entry.get("transcript"):
            continue
        tried = entry.get("transcript_tried")
        if tried:
            try:
                if (today - date.fromisoformat(tried)).days < SETTINGS["retry_days"]:
                    continue
            except ValueError:
                pass
        SETTINGS["left"] -= 1
        key = None
        try:
            key = process_episode(episode["transcripts"], music_dir, entry["file"], folder, language, episode.get("title", ""), show_name,
                                  log, fetcher)
        except Exception as e:
            log(f"   transkrypcja się nie udała: {e}")
        if key:
            entry["transcript"] = key
            entry.pop("transcript_tried", None)
            got += 1
        else:
            entry["transcript_tried"] = today.isoformat()
    if got:
        log(f"Transkrypcje: „{show_name}” — dociągnięto {got} dla pobranych odcinków.")
    return got


# ── API: odpowiedź dla utworu ────────────────────────────────────────────────────────

CACHE_OK = {"Cache-Control": "private, max-age=3600"}
CACHE_NO = {"Cache-Control": "no-cache"}


def answer(folder, rel_path, song_id):
    """(kod, ciało, nagłówki) dla `GET /piterfy-api/transcript/<id>`: 200 z ujednoliconą transkrypcją albo 404."""
    if not rel_path:
        return 404, {"error": "Nie znam tego utworu."}, CACHE_NO
    transcript, _ = load_transcript(folder, rel_path)
    if not transcript:
        return 404, {"error": "Ten odcinek nie ma transkrypcji."}, CACHE_NO
    return 200, {**transcript, "id": str(song_id)}, CACHE_OK


# ── wyszukiwanie ─────────────────────────────────────────────────────────────────────

class Index:
    """Wczytane transkrypcje do wyszukiwania; odświeża się, gdy zmieni się index.json albo plik transkrypcji (mtime)."""

    def __init__(self, folder):
        self.folder, self.mtime, self.items = Path(folder), None, {}

    def refresh(self):
        try:
            mtime = (self.folder / INDEX_FILE).stat().st_mtime
        except OSError:
            self.mtime, self.items = None, {}
            return self.items
        if mtime == self.mtime:
            return self.items
        index, items = read_index(self.folder), {}
        newest = sorted(((e.get("date", ""), p) for p, e in index.items() if isinstance(e, dict)), reverse=True)[:MAX_INDEXED]
        for rel_path in (p for _, p in newest):
            entry = index[rel_path]
            if not isinstance(entry, dict) or not entry.get("key"):
                continue
            path = self.folder / f"{entry['key']}.json"
            old = self.items.get(rel_path)
            try:
                stamp = path.stat().st_mtime
            except OSError:
                continue
            if old and old["key"] == entry["key"] and old["stamp"] == stamp:
                items[rel_path] = old
                continue
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue
            segments = [s for s in data.get("segments") or [] if isinstance(s, dict) and s.get("t")]
            folded = [fold(s["t"]) for s in segments]
            items[rel_path] = {"key": entry["key"], "stamp": stamp, "entry": entry, "segments": segments, "folded": folded,
                               "all": " ".join(folded), "title": fold(entry.get("title", ""))}
        self.mtime, self.items = mtime, items
        return items


def snippet(text, tokens, width=160):
    """Fragment tekstu wokół pierwszego trafienia (z wielokropkami)."""
    low = text.lower()
    positions = [low.find(t) for t in tokens if low.find(t) >= 0]
    centre = min(positions) if positions else 0
    start = max(0, centre - width // 3)
    end = min(len(text), start + width)
    start = max(0, end - width)
    piece = text[start:end].strip()
    return ("…" if start > 0 else "") + piece + ("…" if end < len(text) else "")


def search_hits(items, query, limit=30):
    """Trafienia w transkrypcjach: [{"path","title","show","s","snippet","score"}]. Segment musi zawierać wszystkie słowa zapytania
    (także w parze sąsiednich segmentów); cała fraza i trafienie w tytule odcinka podnoszą wynik; najwyżej HITS_PER_EPISODE na odcinek."""
    tokens = fold(query).split()[:MAX_QUERY_TOKENS]
    if not tokens or all(len(t) < 2 for t in tokens):
        return []
    phrase = " ".join(tokens)
    hits = []
    for rel_path, item in items.items():
        folded, segments = item["folded"], item["segments"]
        if not all(t in item["all"] for t in tokens):     # któregoś słowa nie ma w całym odcinku: nie skanujemy segmentów
            continue
        title_hits = sum(1 for t in tokens if t in item["title"].split())
        episode = []
        single = {i for i, text in enumerate(folded) if all(t in text for t in tokens)}

        def add(i, width):
            joined = " ".join(folded[i:i + width])
            score = 1.0 + 0.8 * (phrase in joined) + 0.25 * title_hits / len(tokens) - 0.15 * (width - 1)
            original = " ".join(segments[j]["t"] for j in range(i, i + width))
            episode.append({"path": rel_path, "title": item["entry"].get("title", ""), "show": item["entry"].get("show", ""),
                            "s": segments[i].get("s"), "snippet": snippet(original, tokens), "score": round(score, 3),
                            "date": item["entry"].get("date", "")})
        for i in sorted(single):
            add(i, 1)
        for i in range(len(folded) - 1):     # słowa zapytania rozdzielone granicą segmentów: para sąsiednich, o ile żaden z nich nie pasuje sam
            if i not in single and i + 1 not in single and all(t in folded[i] + " " + folded[i + 1] for t in tokens):
                add(i, 2)
        episode.sort(key=lambda h: -h["score"])
        hits.extend(episode[:HITS_PER_EPISODE])
    hits.sort(key=lambda h: (h["score"], h["date"]), reverse=True)   # po wyniku malejąco, a przy remisie nowszy odcinek pierwszy
    return hits[:limit]


# ── trasy HTTP ───────────────────────────────────────────────────────────────────────

class IdCache:
    """Ścieżka pliku → id utworu w Navidrome (zapytanie `/api/song?path=`), z ograniczoną pamięcią."""

    def __init__(self, size=3000):
        self.size, self.ids = size, {}

    def get(self, rel_path, lookup):
        if rel_path in self.ids:
            return self.ids[rel_path]
        song_id = lookup(rel_path)
        if song_id:
            if len(self.ids) >= self.size:
                self.ids.pop(next(iter(self.ids)))
            self.ids[rel_path] = song_id
        return song_id


def register_routes(profile_api, music_dir=None, data_dir=None, log=print):
    """Dopisuje GET /piterfy-api/transcript/search?q=… oraz GET /piterfy-api/transcript/<id> do serwera profile_api (token Navidrome)."""
    folder = directory(data_dir)
    index, ids = Index(folder), IdCache()

    def auth(handler):
        return handler.headers.get("X-ND-Authorization", "")

    def lookup_id(handler):
        def lookup(rel_path):
            rows = profile_api.navidrome_get(handler.navidrome_url, "/api/song?_start=0&_end=5&path=" + urllib.parse.quote(rel_path, safe=""),
                                             auth(handler))
            for row in rows if isinstance(rows, list) else []:
                if isinstance(row, dict) and row.get("id") and profile_api.library_key(row) == rel_path:
                    return str(row["id"])
            return None
        return lookup

    def by_id(handler, match, user):
        song_id = urllib.parse.unquote(match.group(1))
        song = profile_api.navidrome_get(handler.navidrome_url, "/api/song/" + urllib.parse.quote(song_id, safe=""), auth(handler))
        rel = profile_api.library_key(song) if isinstance(song, dict) and song.get("path") else ""
        code, body, headers = answer(folder, rel, song_id)
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", headers)

    def search(handler, match, user):
        params = urllib.parse.parse_qs(urllib.parse.urlsplit(handler.path).query)
        query = (params.get("q") or [""])[0][:200]
        try:
            limit = max(1, min(60, int((params.get("limit") or ["30"])[0])))
        except ValueError:
            limit = 30
        results, lookup = [], lookup_id(handler)
        for hit in search_hits(index.refresh(), query, limit * 2):
            song_id = ids.get(hit["path"], lookup)
            if not song_id:
                continue
            results.append({"id": song_id, "title": hit["title"], "show": hit["show"], "s": hit["s"], "snippet": hit["snippet"]})
            if len(results) >= limit:
                break
        handler.send(200, json.dumps({"v": 1, "results": results}, ensure_ascii=False, separators=(",", ":")), "application/json", CACHE_NO)

    profile_api.register("GET", r"/piterfy-api/transcript/search", search)   # przed trasą z id, żeby „search” nie wzięło się za id
    profile_api.register("GET", r"/piterfy-api/transcript/([^/]+)", by_id)
