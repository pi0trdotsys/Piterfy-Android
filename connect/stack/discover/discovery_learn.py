"""Nauka z wyników odkryć: czysta logika (bez sieci, dysku i zegara) dla `discover.py`.

Historia odkryć mówi, co z dobranych utworów Ci się spodobało (★, ocena 4–5, ≥3 odsłuchy), co odrzuciłeś (1★, 2★) i czego nie
ruszyłeś przez CLEANUP_DAYS dni (kosz). Stąd liczymy:

* czynnik **wzoru** (`via`): czy rekomendacje wyprowadzone z danego utworu albo wykonawcy, którego słuchasz, trafiają w gust;
* czynnik **tagów**: czy utwory wykonawców o danych tagach Last.fm (gatunki, klimaty) Ci się podobają;
* **udział znanych wykonawców** zamiast stałego DISCOVER_FAMILIAR: skuteczność odkryć od wykonawców, których już masz,
  względem nowych.

Wszystko jest wygładzane (Bayes: mała próbka ciągnie wynik do średniej) i działa dopiero od minimalnej liczby próbek, a
czynniki są ograniczone, więc jedno odrzucenie nie przekreśli wzoru. Do statystyk liczą się tylko odkrycia „dojrzałe”
(starsze niż MATURE_DAYS, czyli takie, o których los zdecydowało już odsłuchanie albo kosz) — świeże bez reakcji nie są
sygnałem negatywnym, tylko jeszcze nie rozstrzygniętym.
"""

import math
import re
import unicodedata
from datetime import date, datetime

VERDICT_POINTS = {"liked": 1.0, "disliked": -1.0, "trash-rated": -2.0, "trash-unplayed": -0.5}
WEAK_PLAY_POINTS = 0.3            # odsłuchane choć raz, bez ★, oceny i bez trzech odsłuchów: słaby plus
MATURE_DAYS = 30                  # tyle dni musi mieć odkrycie, żeby liczyło się do statystyk (jak CLEANUP_DAYS)
PRIOR_K = 8.0                     # „wirtualne próbki” średniej: im więcej, tym wolniej czynnik odchyla się od 1
ALPHA = 1.2                       # czułość: różnica 0,3 punktu względem średniej to mniej więcej ±30%
MIN_VIA, MIN_TAG, MIN_TOTAL = 4, 6, 60
VIA_CLAMP, TAG_CLAMP = (0.6, 1.6), (0.7, 1.4)
NOISE_READY, NOISE_DEFAULT = 0.10, 0.25   # losowość wyniku: mała, gdy są dane; dawna ±25%, gdy ich brak
SHARE_CLAMP, MIN_POOL, SHARE_K = (0.15, 0.6), 40, 10.0
TAG_TOP = 5                       # tylu najważniejszych tagów wykonawcy używamy
STOP_TAGS = {"seen live", "favorites", "favourites", "favorite", "favourite", "love", "awesome", "beautiful", "all",
             "male vocalists", "female vocalists", "under 2000 listeners", "good", "best", "cool"}
_ARTIST_SPLIT = re.compile(r"\s+(?:feat\.?|ft\.?|featuring|vs\.?|x)\s+|\s*;\s*|\s+,\s*", re.I)


def fold(text):
    """Małe litery bez ogonków i interpunkcji."""
    text = unicodedata.normalize("NFKD", str(text or "").casefold().replace("ł", "l"))
    text = "".join(c for c in text if not unicodedata.combining(c))
    return " ".join(re.sub(r"[\W_]+", " ", text).split())


def default_artist_key(artist):
    return fold(_ARTIST_SPLIT.split(str(artist or ""), maxsplit=1)[0])


def entry_points(entry, verdict_points=VERDICT_POINTS, weak=WEAK_PLAY_POINTS):
    """Punkty jednego odkrycia: werdykt albo słaby plus za odsłuchanie (`plays` zapisuje review_discoveries)."""
    verdict = entry.get("verdict")
    if verdict:
        return float(verdict_points.get(verdict, 0.0))
    try:
        plays = int(entry.get("plays") or 0)
    except (TypeError, ValueError):
        plays = 0
    return weak if plays >= 1 else 0.0


def age_days(entry, today):
    try:
        return (today - datetime.fromisoformat(str(entry.get("date"))).date()).days
    except (TypeError, ValueError):
        return None


def mature_entries(history, today, min_age=MATURE_DAYS):
    """Odkrycia (bez list przebojów), o których los już zdecydował: pobrane albo wyrzucone, starsze niż min_age dni."""
    rows = []
    for entry in (history or {}).values():
        if not isinstance(entry, dict) or entry.get("chart") or entry.get("status") not in ("done", "trashed"):
            continue
        age = age_days(entry, today)
        if age is not None and age >= min_age:
            rows.append(entry)
    return rows


def top_tags(tag_entry, limit=TAG_TOP):
    """Najważniejsze tagi z wpisu cache {"tags": {tag: liczba}} bez śmieciowych („seen live”, „favorites”...)."""
    tags = (tag_entry or {}).get("tags") if isinstance(tag_entry, dict) else None
    if not isinstance(tags, dict):
        return []
    ranked = sorted(((t, c) for t, c in tags.items() if t and t not in STOP_TAGS and isinstance(c, (int, float))), key=lambda p: -p[1])
    return [t for t, _ in ranked[:limit]]


def _factor(n, total, mean0, clamp):
    rate = (total + PRIOR_K * mean0) / (n + PRIOR_K)
    return min(clamp[1], max(clamp[0], math.exp(ALPHA * (rate - mean0))))


class Learner:
    """Wyuczone czynniki. `via_factor`/`tag_factor` zwracają 1.0, gdy próbek jest za mało."""

    def __init__(self):
        self.total = 0
        self.mean = 0.0
        self.ready = False
        self.noise = NOISE_DEFAULT
        self.via = {}         # klucz wzoru -> {"n", "sum", "factor"}
        self.tags = {}        # tag -> {"n", "sum", "factor"}
        self.pools = {}       # "new"/"familiar" -> {"n", "success", "rate"}
        self.share = None
        self.share_reason = ""
        self.base_share = 0.3
        self.tag_cache = {}
        self.artist_key = default_artist_key

    def via_factor(self, via):
        if not self.ready:
            return 1.0
        row = self.via.get(fold(via))
        return row["factor"] if row else 1.0

    def tags_of(self, artist):
        return (self.tag_cache.get(self.artist_key(artist)) or {}) if isinstance(self.tag_cache, dict) else {}

    def tag_factor(self, artist):
        """Średnia geometryczna czynników tagów wykonawcy (tylko tagi z wystarczającą liczbą próbek), w TAG_CLAMP."""
        if not self.ready:
            return 1.0
        factors = [self.tags[t]["factor"] for t in top_tags(self.tags_of(artist)) if t in self.tags]
        if not factors:
            return 1.0
        mean = math.exp(sum(math.log(f) for f in factors) / len(factors))
        return min(TAG_CLAMP[1], max(TAG_CLAMP[0], mean))

    def score_factor(self, via, artist):
        return self.via_factor(via) * self.tag_factor(artist)

    def summary_lines(self, limit=3):
        """Krótkie linie do dziennika i raportu."""
        lines = []
        if not self.ready:
            lines.append(f"Nauka z wyników: za mało rozstrzygniętych odkryć ({self.total}/{MIN_TOTAL}) — dobieram jak dotąd.")
        else:
            lines.append(f"Nauka z wyników: {self.total} rozstrzygniętych odkryć, średnio {self.mean:+.2f} pkt; losowość ±{self.noise:.0%}.")
            best = sorted(self.via.items(), key=lambda kv: -kv[1]["factor"])
            use = [(k, r) for k, r in best if r["factor"] > 1.05][:limit]
            bad = [(k, r) for k, r in reversed(best) if r["factor"] < 0.95][:limit]
            if use:
                lines.append("   wzory, które trafiają: " + ", ".join(f"{k} ×{r['factor']:.2f}" for k, r in use))
            if bad:
                lines.append("   wzory, które chybiają: " + ", ".join(f"{k} ×{r['factor']:.2f}" for k, r in bad))
        if self.share is not None:
            lines.append(f"Udział znanych wykonawców: {self.share:.0%} — {self.share_reason}")
        return lines


def family_share(pools, base, adapt=True):
    """Udział znanych wykonawców z skuteczności pul. `pools`: {"new": {"n", "success"}, "familiar": {...}} (success = suma
    dodatnich punktów). Zwraca (udział, powód)."""
    new, familiar = pools.get("new") or {}, pools.get("familiar") or {}
    n_new, n_fam = int(new.get("n") or 0), int(familiar.get("n") or 0)
    if not adapt:
        return base, "adaptacja wyłączona (DISCOVER_FAMILIAR_ADAPT=0)"
    if n_new < MIN_POOL or n_fam < MIN_POOL:
        return base, f"za mało dojrzałych odkryć do porównania pul (nowi {n_new}/{MIN_POOL}, znani {n_fam}/{MIN_POOL}) — ustawienie bazowe"
    overall = (float(new.get("success") or 0) + float(familiar.get("success") or 0)) / (n_new + n_fam)
    if overall <= 0:
        return base, "żadne odkrycie nie zyskało plusa — ustawienie bazowe"
    rate_new = (float(new.get("success") or 0) + SHARE_K * overall) / (n_new + SHARE_K)
    rate_fam = (float(familiar.get("success") or 0) + SHARE_K * overall) / (n_fam + SHARE_K)
    ratio = rate_fam / rate_new
    share = min(SHARE_CLAMP[1], max(SHARE_CLAMP[0], base * math.sqrt(ratio)))
    who = "znani wykonawcy trafiają" if ratio >= 1 else "nowi wykonawcy trafiają"
    times = ratio if ratio >= 1 else 1 / ratio
    return share, f"{who} {times:.1f}× częściej (nowi {rate_new:.2f}, znani {rate_fam:.2f} pkt na odkrycie)"


def build(history, tag_cache=None, today=None, artist_key=None, base_share=0.3, adapt=True, verdict_points=VERDICT_POINTS):
    """Uczy się z historii. `today` to `date` (domyślnie dziś), `artist_key` zamienia nazwę wykonawcy na klucz cache tagów."""
    today = today or date.today()
    learner = Learner()
    learner.base_share = base_share
    learner.tag_cache = tag_cache if isinstance(tag_cache, dict) else {}
    learner.artist_key = artist_key or default_artist_key
    rows = mature_entries(history, today)
    points = [entry_points(e, verdict_points) for e in rows]
    learner.total = len(rows)
    learner.mean = sum(points) / len(points) if points else 0.0
    learner.ready = learner.total >= MIN_TOTAL
    learner.noise = NOISE_READY if learner.ready else NOISE_DEFAULT

    via, tags, pools = {}, {}, {"new": {"n": 0, "success": 0.0}, "familiar": {"n": 0, "success": 0.0}}
    for entry, pts in zip(rows, points):
        key = fold(entry.get("via"))
        if key:
            row = via.setdefault(key, {"n": 0, "sum": 0.0})
            row["n"] += 1
            row["sum"] += pts
        for tag in top_tags(learner.tag_cache.get(learner.artist_key(entry.get("artist")))):
            row = tags.setdefault(tag, {"n": 0, "sum": 0.0})
            row["n"] += 1
            row["sum"] += pts
        pool = pools.get(entry.get("pool"))
        if pool is not None:
            pool["n"] += 1
            pool["success"] += max(pts, 0.0)
    for key, row in via.items():
        row["factor"] = _factor(row["n"], row["sum"], learner.mean, VIA_CLAMP)
    for tag, row in tags.items():
        row["factor"] = _factor(row["n"], row["sum"], learner.mean, TAG_CLAMP)
    learner.via = {k: r for k, r in via.items() if r["n"] >= MIN_VIA}
    learner.tags = {t: r for t, r in tags.items() if r["n"] >= MIN_TAG}
    for name, pool in pools.items():
        pool["rate"] = pool["success"] / pool["n"] if pool["n"] else 0.0
    learner.pools = pools
    learner.share, learner.share_reason = family_share(pools, base_share, adapt)
    return learner
