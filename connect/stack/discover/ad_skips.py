"""Wykrywanie reklam, sponsorów i zapowiedzi w odcinkach podcastów: GET /piterfy-api/podcast/<id>/skips (trasa w podcast_api.py).

Dwa źródła i nic więcej — bez nich nie ma skąd wziąć wiedzy o reklamach, więc odpowiedź to „none”:
  1. rozdziały odcinka o tytułach typu „Reklama”, „Sponsor”, „Partner odcinka”, „Ad break”, „Patronite” (pewność 0,9; „Intro”/„Outro” 0,7),
  2. transkrypcja z czasami: okna zdań z frazami typu „sponsorem tego odcinka jest”, „kod rabatowy”, „sponsored by”, „promo code”,
     „Patronite”, łączone w ciągłe segmenty. Konserwatywnie — lepiej przepuścić reklamę niż uciąć treść:
       • segment musi zawierać co najmniej jedną frazę „mocną” (zapowiedź sponsora, kod rabatowy, prośba o wsparcie) i razem co najmniej
         1,5 punktu (mocna = 1, słaba = 0,5: „link w opisie”, „dot com”…); sama „reklama” w rozmowie o reklamie niczego nie wycina,
       • długość od 8 do 180 s (krótsze to wzmianka, dłuższe to raczej rozmowa o sponsorach), nie wychodzi poza odcinek,
       • raportujemy tylko pewność ≥ 0,7; granice to granice segmentów transkrypcji (nigdy w środku zdania).
Czysta logika (bez sieci i dysku), oprócz funkcji cache na końcu.
"""

import hashlib
import json
import re
import time
from pathlib import Path

import transcripts

MIN_CONFIDENCE = 0.7
MIN_SECONDS = 8.0
MAX_SECONDS = 180.0
MAX_GAP_SECONDS = 45.0        # trafienia dalej od siebie niż to nie tworzą jednego bloku reklamowego
MIN_SCORE = 1.5
MAX_LIST_SECONDS = 600.0       # blok z listą sponsorów/patronów („Najhojniejsi patroni to: …”) bywa kilkuminutowy
LIST_MIN_DOMAINS = 6           # tyle segmentów z adresami stron robi z bloku „listę sponsorów”
CLOSING_LOOKAHEAD = 4          # ile segmentów za ostatnim trafieniem szukamy „Dziękuję bardzo” kończącego blok
CLOSING_MAX_SECONDS = 40.0
INTRO_OUTRO_MAX = 120.0
SKIPS_DIR = "skips"

# frazy po „sfałdowaniu” tekstu (małe litery bez ogonków, tylko litery i cyfry rozdzielone spacjami; patrz transcripts.fold)
SPONSOR_STRONG = [
    r"sponsor(?:em|ami|y|ow)? (?:tego |dzisiejszego |naszego )?(?:odcinka|podcastu|programu|audycji)",
    r"partner(?:em|ami|y|ow)? (?:tego |dzisiejszego |naszego )?(?:odcinka|podcastu|programu|audycji)",
    r"odcinek (?:jest |zostal )?(?:sponsorowan\w+|przygotowan\w+ we wspolpracy|nagran\w+ we wspolpracy|powstal przy wsparciu)",
    r"material (?:sponsorowan\w+|powstal we wspolpracy)",
    r"(?:this|todays?|our) (?:episode|show|podcast) is (?:brought to you|sponsored|made possible|supported)",
    r"brought to you by",
    r"sponsored by",
    r"(?:todays?|our|this episodes?) sponsors?",
    r"a word from our sponsors?",
]
PROMO_STRONG = [
    r"kod\w* rabatow\w+",
    r"(?:z|za pomoca|uzywajac|uzyj|wpisz) kod(?:em|u)\b",
    r"promo(?:tional)? code",
    r"(?:discount|coupon|referral) code",
    r"use code\b",
    r"\d+ (?:procent\w* )?(?:rabatu|znizki|taniej|off)\b",
    r"(?:free trial|darmow\w+ (?:okres|wersj\w+) probn\w+|bezplatn\w+ (?:okres|wersj\w+) probn\w+)",
    r"patronite|patreon|buycoffee|buymeacoffee|ko fi|postaw nam kawe|wesprzyj (?:nas|podcast)|wspieraj (?:nas|podcast)",
    r"dzieki wsparciu (?:naszych )?(?:patronow|sluchaczy|widzow)",
    r"dobrowoln\w+ wplat\w+",
    r"grona (?:naszych )?patronow",
    r"(?:najlatwiej|mozecie|mozesz|mozna) (?:nas )?wesprzec",
    r"najhojniejsi patroni|nasi patroni|patroni raportu|dzieki patronom|tysiacom patronow",
    r"dzieki (?:waszemu|panstwa) wsparciu|mozliwe dzieki waszemu wsparciu",
    r"rozwija sie dzieki (?:panstwa|waszemu) zaangazowaniu",
    r"podziekowania dla wszystkich|dobro raportu|wasza hojnosc",
    r"(?:istnieje|powstaje|dzialamy) dzieki (?:naszym |waszym |panstwa )?(?:sluchaczom|zaangazowaniu)",
    r"bez was (?:tego |tej )?(?:programu|podcastu|audycji) by nie bylo",
    r"za to,? ze od (?:ponad )?\w+ (?:lat|miesiecy) jestescie z nami",
    r"support (?:the show|us) (?:on|at|by)",
]
WEAK = [
    r"link (?:w|jest w) (?:opisie|notatkach)",
    r"(?:w|in) (?:the )?(?:opisie odcinka|show notes|description)",
    r"\bdot com\b",
    r"wejdz na (?:strone|www)",
    r"(?:go|head|visit) to\b",
    r"\bkropka (?:pl|com)\b",
    r"rabat",
]
_STRONG_SPONSOR = [re.compile(p) for p in SPONSOR_STRONG]
_STRONG_PROMO = [re.compile(p) for p in PROMO_STRONG]
_WEAK = [re.compile(p) for p in WEAK]
DOMAIN = re.compile(r"\bwww\.[\w-]{3,}|\b[^\W_][\w-]{2,}\.(?:pl|com|eu|biz|org|net|io|tv|info|software)\b")   # „beckpolitzer.com”, „www.wayman”
SENTENCE_END = re.compile(r"(?<=[.!?…])\s+")
CLOSING = re.compile(r"dziekuj\w* (?:bardzo|panstwu|wam)|to dzieki panstwu|dziekuj\w* za uwage")   # puenta bloku reklamowego

AD_TITLE = re.compile(
    r"\b(?:reklam\w*|sponsor\w*|ad breaks?|ads?|advert\w*|commercials?|mid ?roll|promo\w*|patronite|patreon|patroni|"
    r"partner(?:zy|ami|em)? (?:odcinka|podcastu)|a word from)\b")
EXACT_AD_TITLE = re.compile(r"^(?:wsparcie|support|partnerzy|partner)$")
INTRO_OUTRO_TITLE = re.compile(r"^(?:intro|outro|czolowka|jingiel|jingle|napisy koncowe|credits|theme music)$")


def _fold(text):
    return transcripts.fold(text or "")


# ── z rozdziałów ──

def from_chapters(chapters, duration=None):
    """Segmenty z rozdziałów [{"start","end","title"}] (po `episode_chapters.normalise`)."""
    out = []
    try:
        duration = float(duration) if duration else None
    except (TypeError, ValueError):
        duration = None
    for chapter in chapters or []:
        if chapter.get("source") == "transcript":      # automatyczne rozdziały noszą słowa kluczowe rozmowy, nie decyzję autora
            continue
        title = _fold(chapter.get("title", ""))
        start, end = chapter.get("start"), chapter.get("end")
        if end is None:
            end = duration
        if start is None or end is None or end <= start:
            continue
        if AD_TITLE.search(title) or EXACT_AD_TITLE.match(title):
            kind = "promo" if re.search(r"patron|promo|wsparci|support", title) and "sponsor" not in title else "sponsor"
            limit, confidence = MAX_SECONDS, 0.9
        elif INTRO_OUTRO_TITLE.match(title):
            kind = "outro" if title in ("outro", "napisy koncowe", "credits") else "intro"
            limit, confidence = INTRO_OUTRO_MAX, 0.7
        else:
            continue
        if MIN_SECONDS <= end - start <= limit:
            out.append({"start": round(start, 2), "end": round(end, 2), "kind": kind, "confidence": confidence, "source": "chapter"})
    return out


# ── z transkrypcji ──

def _score(folded):
    """(punkty, rodzaj) jednego segmentu: mocna fraza sponsora/promocji = 1, słaba = 0,5."""
    sponsor = any(p.search(folded) for p in _STRONG_SPONSOR)
    promo = any(p.search(folded) for p in _STRONG_PROMO)
    if sponsor or promo:
        return 1.0, "sponsor" if sponsor else "promo"
    if any(p.search(folded) for p in _WEAK):
        return 0.5, None
    return 0.0, None


def _row_points(raw):
    """(punkty, rodzaj, czy_adres_strony) segmentu: frazy mocne/słabe jak w `_score`, a sam adres strony (np. „beckpolitzer.com”) to 0,5."""
    folded = _fold(raw)
    points, kind = _score(folded)
    domain = bool(DOMAIN.search(raw.lower()))
    if domain and points < 0.5:
        points = 0.5
    return points, kind, domain


def _sentences(raw):
    return [part for part in SENTENCE_END.split(raw.strip()) if part]


def _fraction(sentences, upto):
    """Jaka część znaków tekstu przypada na pierwsze `upto` zdań (do interpolacji czasu wewnątrz segmentu)."""
    total = sum(len(x) for x in sentences) + len(sentences) - 1
    return (sum(len(x) for x in sentences[:upto]) + max(0, upto - 1) + (1 if upto else 0)) / total if total else 0.0


def _trim_first(row):
    """Początek bloku: początek pierwszego zdania z frazą reklamową (czas interpolowany po znakach), gdy segment ma ich więcej."""
    start, end, raw = row
    sentences = _sentences(raw)
    if len(sentences) < 2 or end - start < 6:
        return start
    for index, sentence in enumerate(sentences):
        if _row_points(sentence)[0] > 0:
            return start if index == 0 else min(end, start + (end - start) * _fraction(sentences, index) - 0.5)
    return start


def _trim_last(row):
    """Koniec bloku: koniec ostatniego zdania z frazą reklamową (czas interpolowany po znakach) + 0,5 s zapasu."""
    start, end, raw = row
    sentences = _sentences(raw)
    if len(sentences) < 2 or end - start < 6:
        return end
    last = max((i for i, sentence in enumerate(sentences) if _row_points(sentence)[0] > 0), default=len(sentences) - 1)
    return end if last == len(sentences) - 1 else min(end, start + (end - start) * _fraction(sentences, last + 1) + 0.5)


def _closing_end(rows, last):
    """Indeks segmentu kończącego blok z listą sponsorów (puenta „Dziękuję bardzo. To dzięki Państwu…”) albo None, gdy jej nie ma
    w najbliższych segmentach. Doliczamy też drugą połowę zdania, które kończy się w następnym segmencie."""
    previous = rows[last]
    for index in range(last + 1, min(len(rows), last + 1 + CLOSING_LOOKAHEAD)):
        start, end, raw = rows[index]
        if start - previous[1] > 3.0 or end - start > 25 or end - rows[last][1] > CLOSING_MAX_SECONDS:
            return None
        if CLOSING.search(_fold(raw)):
            if not raw.rstrip().endswith((".", "!", "?", "…")) and index + 1 < len(rows) and rows[index + 1][0] - end <= 2.0:
                return index + 1
            return index
        previous = rows[index]
    return None


def from_transcript(transcript, duration=None):
    """Segmenty z transkrypcji z czasami (`transcripts.normalise`: {"timed", "segments":[{"s","e","t"}]}); [] dla tekstu bez czasów.

    Wzorowane na prawdziwych odcinkach „Raportu o stanie świata”: (1) kilkunastosekundowa prośba o wsparcie na Patronite na początku,
    (2) w środku albo na końcu kilkuminutowy blok podziękowań z listą firm („Najhojniejsi patroni to: …”, nazwa, opis, adres strony)
    zakończony „Dziękuję bardzo. To dzięki Państwu mamy raport”. Granice liczymy od segmentu z pierwszą i ostatnią frazą, a wewnątrz
    pierwszego i ostatniego segmentu docinamy do zdań z frazą (czas interpolowany po liczbie znaków)."""
    if not isinstance(transcript, dict) or not transcript.get("timed"):
        return []
    rows = []
    for segment in transcript.get("segments") or []:
        if not isinstance(segment, dict) or not isinstance(segment.get("s"), (int, float)):
            continue
        start = float(segment["s"])
        end = segment.get("e")
        end = float(end) if isinstance(end, (int, float)) and end > start else start + 4.0
        rows.append((start, end, str(segment.get("t") or "")))
    hits = []
    for index, (start, end, raw) in enumerate(rows):
        points, kind, domain = _row_points(raw)
        if points:
            hits.append((index, points, kind, domain))
    clusters, current = [], []
    for hit in hits:
        if current and rows[hit[0]][0] - rows[current[-1][0]][1] > MAX_GAP_SECONDS:
            clusters.append(current)
            current = []
        current.append(hit)
    if current:
        clusters.append(current)
    try:
        duration = float(duration) if duration else None
    except (TypeError, ValueError):
        duration = None
    out = []
    for cluster in clusters:
        score = sum(points for _, points, _, _ in cluster)
        if not any(points >= 1.0 for _, points, _, _ in cluster) or score < MIN_SCORE:
            continue
        first, last = cluster[0][0], cluster[-1][0]
        domains = sum(1 for _, _, _, d in cluster if d)
        is_list = domains >= LIST_MIN_DOMAINS
        start = _trim_first(rows[first])
        closing = _closing_end(rows, last) if is_list else None
        if closing is not None:
            end = rows[closing][1]
        else:
            end = _trim_last(rows[last])
            raw_last = rows[last][2].rstrip()
            if (is_list and last + 1 < len(rows) and not raw_last.endswith((".", "!", "?", "…"))
                    and rows[last + 1][0] - rows[last][1] <= 2.0):
                end = rows[last + 1][1]          # zdanie opisujące ostatniego sponsora kończy się w następnym segmencie
        if duration:
            end = min(end, duration)
        if not MIN_SECONDS <= end - start <= (MAX_LIST_SECONDS if is_list else MAX_SECONDS):
            continue
        confidence = round(min(0.95, 0.4 + 0.2 * score), 2)
        if confidence < MIN_CONFIDENCE:
            continue
        kind = "sponsor" if any(k == "sponsor" for _, _, k, _ in cluster) else "promo"
        out.append({"start": round(start, 2), "end": round(end, 2), "kind": kind, "confidence": confidence, "source": "transcript"})
    return out


# ── łączenie ──

def merge(chapter_segments, transcript_segments):
    """Rozdziały wygrywają z transkrypcją: segment z transkrypcji, który w ponad połowie pokrywa się z rozdziałem, odpada."""
    out = list(chapter_segments)
    for seg in transcript_segments:
        length = seg["end"] - seg["start"]
        overlap = max((min(seg["end"], c["end"]) - max(seg["start"], c["start"]) for c in chapter_segments), default=0)
        if overlap <= 0.5 * length:
            out.append(seg)
    out.sort(key=lambda s: (s["start"], s["end"]))
    return [s for s in out if s["confidence"] >= MIN_CONFIDENCE]


def analyse(chapters, transcript, duration=None):
    """({"status": "ready"|"none", "segments": [...]}) — „none”, gdy nie ma ani rozdziałów, ani transkrypcji z czasami."""
    has_input = bool(chapters) or bool(isinstance(transcript, dict) and transcript.get("timed") and transcript.get("segments"))
    if not has_input:
        return {"status": "none", "segments": []}
    return {"status": "ready", "segments": merge(from_chapters(chapters, duration), from_transcript(transcript, duration))}


# ── cache na dysku (wynik zależy od rozdziałów, transkrypcji i czasu trwania) ──

def directory(data_dir=None):
    import os
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / SKIPS_DIR


def signature(chapters, transcript, duration):
    blob = json.dumps({"c": chapters or [], "t": (transcript or {}).get("segments") and len(transcript["segments"]),
                       "tt": bool((transcript or {}).get("timed")), "d": duration,
                       "h": hashlib.sha1(json.dumps((transcript or {}).get("segments") or [], ensure_ascii=False).encode()).hexdigest()[:16]},
                      sort_keys=True, separators=(",", ":"))
    return hashlib.sha1(blob.encode("utf-8")).hexdigest()[:20]


def cached_analysis(folder, rel_path, size, chapters, transcript, duration):
    """Jak `analyse`, ale z wynikiem zapamiętanym w DATA_DIR/skips/<klucz>.json, dopóki wejście się nie zmieni."""
    folder = Path(folder)
    target = folder / f"{transcripts.key_for(rel_path, size)}.json"
    sig = signature(chapters, transcript, duration)
    try:
        stored = json.loads(target.read_text(encoding="utf-8"))
        if stored.get("sig") == sig and isinstance(stored.get("segments"), list):
            return {"status": stored.get("status", "ready"), "segments": stored["segments"]}
    except (OSError, ValueError):
        pass
    result = analyse(chapters, transcript, duration)
    try:
        folder.mkdir(parents=True, exist_ok=True)
        tmp = Path(str(target) + ".tmp")
        tmp.write_text(json.dumps({"sig": sig, "rel": rel_path, "at": int(time.time()), **result}, ensure_ascii=False,
                                  separators=(",", ":")), encoding="utf-8")
        tmp.replace(target)
    except OSError:
        pass  # brak cache nie psuje odpowiedzi
    return result
