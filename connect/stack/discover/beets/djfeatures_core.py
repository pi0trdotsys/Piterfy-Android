"""Część cech audio DJ bez numpy: kontrakt odpowiedzi, normalizacja energii względem biblioteki i odczyt wyników z pamięci
podręcznej. Importuje ją i kontener discover (Alpine, sam Python — trasa /piterfy-api/features, djfeatures_api.py), i
beets/djfeatures.py (analiza w numpy). Dlatego tu nie ma niczego poza biblioteką standardową.
"""

import json
import math
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import peaks  # noqa: E402  (klucz pamięci podręcznej, ścieżka wyniku, kolejka próśb, znaczniki błędów)

VERSION = 1
NOTES = ("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
BPM_MIN, BPM_MAX = 70.0, 180.0    # zakres po złożeniu oktawowym


def clamp(value, low=0.0, high=1.0):
    return max(low, min(high, value))


def camelot(pitch_class, minor):
    """Kod Camelot dla toniki (0 = C): dur → „B”, moll → „A” (moll przez równoległy dur o małą tercję wyżej)."""
    root = (pitch_class + 3) % 12 if minor else pitch_class
    number = ((root * 7) % 12 + 7) % 12 + 1
    return f"{number}{'A' if minor else 'B'}"


def key_name(code):
    """Czytelna nazwa tonacji dla kodu Camelot („8B” → „C dur”); do logów i testów."""
    if not code or len(code) < 2:
        return None
    try:
        number, minor = int(code[:-1]), code[-1] == "A"
    except ValueError:
        return None
    for pc in range(12):
        if camelot(pc, minor) == code:
            return f"{NOTES[pc]} {'moll' if minor else 'dur'}"
    return None


def fold_bpm(bpm, low=BPM_MIN, high=BPM_MAX):
    """Składa tempo do jednego zakresu przez podwajanie/połowienie (ludzie i algorytmy mylą oktawy)."""
    if not bpm or not math.isfinite(bpm) or bpm <= 0:
        return None
    while bpm < low:
        bpm *= 2
    while bpm > high:
        bpm /= 2
    return bpm


def percentile_energy(raw, quantiles):
    """Energia 0–1 jako miejsce w rozkładzie biblioteki (101 kwantyli rosnąco). Bez rozkładu zwraca surową wartość."""
    if raw is None:
        return None
    if not quantiles or len(quantiles) < 101:
        return round(clamp(raw), 3)
    lo, hi = 0, len(quantiles) - 1
    if raw <= quantiles[0]:
        return 0.0
    if raw >= quantiles[-1]:
        return 1.0
    while hi - lo > 1:
        mid = (lo + hi) // 2
        if quantiles[mid] <= raw:
            lo = mid
        else:
            hi = mid
    span = quantiles[hi] - quantiles[lo]
    frac = (raw - quantiles[lo]) / span if span > 1e-12 else 0.0
    return round((lo + frac) / 100.0, 3)


def quantiles_of(values):
    """101 kwantyli (0..100 %) z listy wartości, albo None, gdy za mało danych na sensowny rozkład."""
    values = sorted(v for v in values if isinstance(v, (int, float)) and math.isfinite(v))
    if len(values) < 100:
        return None
    return [round(_percentile(values, q), 5) for q in range(101)]



def _percentile(sorted_values, q):
    """Percentyl z posortowanej listy (interpolacja liniowa jak w numpy)."""
    position = (len(sorted_values) - 1) * q / 100.0
    lo = int(math.floor(position))
    hi = min(len(sorted_values) - 1, lo + 1)
    return sorted_values[lo] + (sorted_values[hi] - sorted_values[lo]) * (position - lo)


def valid(result):
    if not isinstance(result, dict) or result.get("v") != VERSION:
        return False
    return (isinstance(result.get("energy_raw"), (int, float)) and isinstance(result.get("duration"), (int, float))
            and isinstance(result.get("bpm_conf"), (int, float)) and isinstance(result.get("key_conf"), (int, float)))


def public(result, quantiles=None):
    """Kontrakt trasy /piterfy-api/features dla jednego utworu (bez pól wewnętrznych)."""
    return {"bpm": result.get("bpm"), "bpm_conf": round(float(result.get("bpm_conf") or 0.0), 2),
            "key": result.get("key"), "key_conf": round(float(result.get("key_conf") or 0.0), 2),
            "energy": percentile_energy(result.get("energy_raw"), quantiles),
            "intro_s": result.get("intro_s", 0.0), "outro_s": result.get("outro_s", 0.0),
            "first_beat_s": result.get("first_beat_s")}


# ── pliki: wyniki i rozkład energii ──

def load_result(directory, key):
    try:
        result = json.loads(peaks.result_path(directory, key).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return result if valid(result) else None


def dist_path(directory):
    return Path(directory) / "energy-dist.json"


def load_quantiles(directory):
    try:
        data = json.loads(dist_path(directory).read_text(encoding="utf-8"))
        q = data.get("q")
        return q if isinstance(q, list) and len(q) == 101 else None
    except (OSError, ValueError, AttributeError):
        return None


def rebuild_distribution(directory):
    """Odczytuje surowe energie ze wszystkich wyników i zapisuje 101 kwantyli (gdy jest ≥ 100 utworów). Zwraca kwantyle albo None."""
    values = []
    try:
        for path in Path(directory).glob("*.json"):
            if path.name == dist_path(directory).name:
                continue
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                continue
            if valid(data) and data.get("duration", 0) >= 60:     # krótkie próbki i dżingle nie ustalają rozkładu
                values.append(float(data["energy_raw"]))
    except OSError:
        return None
    q = quantiles_of(values)
    if q is None:
        return None
    tmp = Path(directory) / "energy-dist.tmp"
    tmp.write_text(json.dumps({"v": 1, "n": len(values), "q": q}, separators=(",", ":")), encoding="utf-8")
    tmp.replace(dist_path(directory))
    return q


