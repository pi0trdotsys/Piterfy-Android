"""Automatyczny podział odcinka na rozdziały z transkrypcji z czasami (ostatnie źródło rozdziałów, gdy kanał nie podaje własnych).

Metoda w duchu TextTiling: transkrypcja to ciąg segmentów (zdań/napisów); dla każdej granicy porównujemy słownictwo okna przed i po niej
(kosinus wektorów częstości rdzeni słów, bez słów pospolitych) i dokładamy małą premię za przerwę w mowie. Granice wybieramy zachłannie od
najsłabszej spójności, z zachowaniem minimalnej długości rozdziału, tak żeby wyszło 4–12 rozdziałów (mniej przy krótkich odcinkach).
Tytuł to 2–3 najważniejsze słowa kluczowe rozdziału (częste w rozdziale, rzadkie w pozostałych; nazwy własne mają pierwszeństwo).
Fragmenty reklam i próśb o wsparcie (`ad_skips`) nie biorą udziału w podziale ani w tytułach, żeby rozdział nie nazywał się „Patronite, Hotel”.

Tytuły są w języku odcinka (z jego własnych słów; bez tłumaczenia): przy polskich odcinkach — po polsku, przy obcojęzycznych — w tym języku.
Czysta logika, bez sieci i dysku.
"""

import math
import re
from collections import Counter, defaultdict

import ad_skips
import transcripts

MIN_TOTAL_SECONDS = 300.0       # krótszych odcinków nie dzielimy
SECONDS_PER_CHAPTER = 420.0     # ile mniej więcej minut przypada na rozdział (potem obcięte do 4–12)
MIN_CHAPTERS, MAX_CHAPTERS = 4, 12
TITLE_WORDS = 3
TITLE_MAX = 60
MIN_WORD = 4
STEM = 4
MIN_CONTENT_SECONDS = 75.0      # rozdział z mniejszą ilością treści (bez reklam) łączymy z sąsiednim
PAUSE_BONUS = 0.15
PAUSE_CAP_SECONDS = 5.0

STOP = set((
    # polski
    "jest sie nie ktory ktora ktore ktorzy ktorych ktorym ktorej tego tych tym oraz albo ale wiec przez przed pod nad jako jakie jaka jaki "
    "jesli czyli takze rowniez bardzo moze mozna musi mamy maja miec byc byl byla bylo byli beda bedzie jestem jestesmy tutaj teraz wtedy "
    "gdzie kiedy dlaczego czemu troche wszystko wszystkie wszyscy naprawde wlasnie zeby ktorego jeszcze juz tylko wiecej mniej dobrze "
    "wiem wiemy powiedziec mowi mowic mowie mowimy mowil dzien dobry dziekuje prosze panstwo panstwa witam zapraszam przy mnie sobie nich "
    "nami wami nimi nasze nasz nasza swoje swoj swoja swoim takie taki taka takiego tamten tamta kazdy kazda kazde dwa trzy cztery moje "
    "mojego twoje tutaj tego czyli wlasciwie praktycznie generalnie oczywiscie pewnie pewnego pewnym znowu dalej potem wczesniej "
    # angielski
    "that this with have from they will would there their what about which when your were been into more some than then them these those "
    "just like really very also because could should other where while being does doing here said says think know going want "
    # hiszpański / niemiecki / francuski (najczęstsze)
    "pero como para esto esta porque cuando donde entonces tambien muy bien todo pues ahora aqui eine einen nicht auch aber oder wenn "
    "dass sind wird dans pour avec mais plus tout comme cette").split())

WORD = re.compile(r"[^\W\d_]{%d,}" % MIN_WORD)


def _stem(word):
    return transcripts.fold(word)[:STEM]


def _tokens(text):
    """[(rdzeń, słowo w oryginalnej pisowni, czy zaczyna się wielką literą wewnątrz zdania)] bez słów pospolitych."""
    out, previous_end = [], True
    for match in WORD.finditer(text):
        word = match.group(0)
        folded = transcripts.fold(word)
        before = text[:match.start()].rstrip()
        sentence_start = not before or before[-1] in ".!?…:"
        proper = word[0].isupper() and not sentence_start
        if folded not in STOP and len(folded) >= MIN_WORD:
            out.append((_stem(word), word, proper))
    return out


def _cosine(a, b):
    if not a or not b:
        return 0.0
    dot = sum(count * b.get(stem, 0) for stem, count in a.items())
    norm = math.sqrt(sum(c * c for c in a.values())) * math.sqrt(sum(c * c for c in b.values()))
    return dot / norm if norm else 0.0


def _usable_rows(transcript):
    """[(start, end, tekst)] segmentów z czasem i tekstem; fragmenty reklam usuwamy z ciągu."""
    rows = []
    for segment in (transcript or {}).get("segments") or []:
        if not isinstance(segment, dict) or not isinstance(segment.get("s"), (int, float)) or not str(segment.get("t") or "").strip():
            continue
        start = float(segment["s"])
        end = segment.get("e")
        rows.append((start, float(end) if isinstance(end, (int, float)) and end > start else start + 4.0, str(segment["t"])))
    ads = ad_skips.from_transcript({"timed": True, "segments": [{"s": s, "e": e, "t": t} for s, e, t in rows]})
    return [row for row in rows if not any(a["start"] - 0.01 <= row[0] and row[1] <= a["end"] + 0.5 for a in ads)]


def target_count(total):
    if total < MIN_TOTAL_SECONDS:
        return 0
    if total < MIN_CHAPTERS * 120:
        return max(2, int(total // 150))
    return max(MIN_CHAPTERS, min(MAX_CHAPTERS, round(total / SECONDS_PER_CHAPTER)))


def boundaries(rows, total, count):
    """Indeksy segmentów (w `rows`), od których zaczynają się kolejne rozdziały (bez pierwszego), w kolejności czasu."""
    n = len(rows)
    if count < 2 or n < 8:
        return []
    mean = sum(e - s for s, e, _ in rows) / n
    window = max(2, min(40, round(45.0 / mean))) if mean > 0 else 4
    vectors = [Counter(stem for stem, _, _ in _tokens(text)) for _, _, text in rows]

    def merged(lo, hi):
        total_counts = Counter()
        for vector in vectors[max(0, lo):min(n, hi)]:
            total_counts.update(vector)
        return total_counts
    raw = {}
    for i in range(window, n - window + 1):
        cohesion = _cosine(merged(i - window, i), merged(i, i + window))
        gap = max(0.0, rows[i][0] - rows[i - 1][1])
        raw[i] = (1.0 - cohesion) + PAUSE_BONUS * min(gap, PAUSE_CAP_SECONDS) / PAUSE_CAP_SECONDS
    smooth = {i: sum(raw.get(j, raw[i]) for j in (i - 1, i, i + 1)) / 3 for i in raw}
    min_len = max(75.0, total / (count * 2.2))
    chosen = []
    for i in sorted(smooth, key=lambda k: -smooth[k]):
        t = rows[i][0]
        if t < min_len or total - t < min_len or any(abs(t - rows[j][0]) < min_len for j in chosen):
            continue
        chosen.append(i)
        if len(chosen) >= count - 1:
            break
    return sorted(chosen)


def title_for(chapter_rows, document_frequency, chapters):
    """Krótki tytuł z najważniejszych słów rozdziału: częstość w rozdziale × rzadkość w pozostałych, nazwy własne ×1,5."""
    counts, forms = Counter(), defaultdict(Counter)
    proper = Counter()
    for _, _, text in chapter_rows:
        for stem, word, is_proper in _tokens(text):
            counts[stem] += 1
            forms[stem][word.lower() if not is_proper else word] += 1
            proper[stem] += 1 if is_proper else 0
    scored = []
    for stem, count in counts.items():
        if count < 2:
            continue
        rarity = math.log(1 + chapters / max(1, document_frequency.get(stem, 1)))
        scored.append((count * rarity * (2.0 if proper[stem] * 2 >= count else 1.0), stem))
    scored.sort(reverse=True)
    words = []
    for _, stem in scored[:TITLE_WORDS]:
        form = forms[stem].most_common(1)[0][0]
        words.append(form[0].upper() + form[1:] if not words or form[0].isupper() else form)
    title = ", ".join(words)
    return title[:TITLE_MAX].rstrip(", ")


def content_seconds(piece):
    return sum(e - s for s, e, _ in piece)


def merge_thin(pieces):
    """Rozdziały z mniejszą ilością treści niż MIN_CONTENT_SECONDS (np. samo zakończenie rozmowy tuż przed blokiem reklamowym)
    dołączamy do poprzedniego (pierwszy — do następnego)."""
    pieces = [list(p) for p in pieces]
    changed = True
    while changed and len(pieces) > 1:
        changed = False
        for k, piece in enumerate(pieces):
            if content_seconds(piece) < MIN_CONTENT_SECONDS:
                if k > 0:
                    pieces[k - 1].extend(piece)
                else:
                    pieces[1] = piece + pieces[1]
                del pieces[k]
                changed = True
                break
    return pieces


def segment(transcript, duration=None):
    """Rozdziały [{"start","title"}] z transkrypcji z czasami albo [] (tekst bez czasów, za krótki odcinek, za mało słów)."""
    if not isinstance(transcript, dict) or not transcript.get("timed"):
        return []
    rows = _usable_rows(transcript)
    if len(rows) < 8:
        return []
    total = float(duration) if duration else rows[-1][1]
    count = target_count(total)
    cuts = boundaries(rows, total, count)
    if not cuts:
        return []
    edges = [0] + cuts + [len(rows)]
    pieces = [rows[edges[k]:edges[k + 1]] for k in range(len(edges) - 1)]
    pieces = merge_thin(pieces)
    if len(pieces) < 2:
        return []
    document_frequency = Counter()
    for piece in pieces:
        document_frequency.update({stem for _, _, text in piece for stem, _, _ in _tokens(text)})
    out = []
    for number, piece in enumerate(pieces, 1):
        title = title_for(piece, document_frequency, len(pieces)) or f"Część {number}"
        out.append({"start": 0.0 if number == 1 else round(piece[0][0], 2), "title": title})
    return out
