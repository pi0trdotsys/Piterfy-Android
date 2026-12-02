"""Słowniczek i powtórki trybu nauki języków (per użytkownik; trasy GET/POST /piterfy-api/vocab w lang_api.py).

Pozycja: {"id","word","translation","sentence","lang","episode","startMs","added","due","interval","ease","reps"}.
  id        — skrót (język, słowo): ta sama para daje to samo id, więc dodanie drugi raz niczego nie dubluje
  due       — czas (epoch, sekundy), od którego pozycja czeka na powtórkę; nowa pozycja jest do powtórki od razu
  interval  — odstęp w dniach po ostatniej powtórce (0 = jeszcze nie powtarzana), ease — współczynnik łatwości (min. 1,3)

Powtórki: SM-2 (`review`): ocena 0–5; poniżej 3 zeruje serię (reps = 0) i ustawia odstęp na 1 dzień; od 3 odstęp rośnie 1 → 6 →
odstęp × ease, a ease zmienia się o 0,1 − (5 − q)·(0,08 + (5 − q)·0,02) (najmniej 1,3). Czas wstrzykiwany (`now`) — czysta funkcja.

Zapis: DATA_DIR/vocab/<skrót loginu>.json, atomowo (plik tymczasowy i podmiana); uszkodzony plik jest odkładany obok jako
`.corrupt-<czas>`, a słowniczek zaczyna się od zera. Limit MAX_ITEMS pozycji na użytkownika.
"""

import hashlib
import json
import os
import re
import threading
import time
from pathlib import Path

MAX_ITEMS = 5000
MAX_WORD = 80
MAX_TRANSLATION = 200
MAX_SENTENCE = 500
MAX_EPISODE = 200
DAY = 86400
EASE_START = 2.5
EASE_MIN = 1.3

_LOCK = threading.Lock()


class VocabError(ValueError):
    """Złe dane (klient dostaje 400); `code` 409 oznacza przepełniony słowniczek."""

    def __init__(self, message, code=400):
        super().__init__(message)
        self.code = code


def directory(data_dir=None):
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / "vocab"


def user_file(folder, login):
    return Path(folder) / (hashlib.sha256(str(login).encode("utf-8")).hexdigest()[:32] + ".json")


def normalize(word):
    return " ".join(str(word or "").split()).lower()


def item_id(lang, word):
    return hashlib.sha256(f"{lang}|{normalize(word)}".encode("utf-8")).hexdigest()[:16]


def _text(value, limit, name, required=False):
    text = " ".join(str(value or "").split())
    if required and not text:
        raise VocabError(f"brak pola {name}")
    return text[:limit]


def make_item(word, translation, sentence, lang, episode, start_ms, now, known_langs=None):
    lang = str(lang or "").strip().lower().split("-")[0]
    if not re.fullmatch(r"[a-z]{2,3}", lang) or (known_langs is not None and lang not in known_langs):
        raise VocabError("nieznany kod języka")
    shown = _text(word, MAX_WORD, "word", required=True)
    try:
        start = max(0, int(start_ms or 0))
    except (TypeError, ValueError):
        start = 0
    return {"id": item_id(lang, shown), "word": shown, "translation": _text(translation, MAX_TRANSLATION, "translation"),
            "sentence": _text(sentence, MAX_SENTENCE, "sentence"), "lang": lang, "episode": _text(episode, MAX_EPISODE, "episode"),
            "startMs": start, "added": int(now), "due": int(now), "interval": 0, "ease": EASE_START, "reps": 0}


def sm2(item, grade, now):
    """Nowa pozycja po powtórce z oceną 0–5 (kopia; wejście bez zmian)."""
    if isinstance(grade, bool) or not isinstance(grade, int) or not 0 <= grade <= 5:
        raise VocabError("ocena musi być liczbą 0–5")
    out = dict(item)
    ease, reps, interval = float(item.get("ease") or EASE_START), int(item.get("reps") or 0), int(item.get("interval") or 0)
    if grade < 3:
        reps, interval = 0, 1
    else:
        interval = 1 if reps == 0 else 6 if reps == 1 else max(1, round(interval * ease))
        reps += 1
        ease = max(EASE_MIN, ease + 0.1 - (5 - grade) * (0.08 + (5 - grade) * 0.02))
    out.update(reps=reps, interval=interval, ease=round(ease, 2), due=int(now) + interval * DAY)
    return out


def due_count(items, now):
    return sum(1 for it in items if it.get("due", 0) <= now)


def due_items(items, now):
    return sorted((it for it in items if it.get("due", 0) <= now), key=lambda it: (it.get("due", 0), it.get("added", 0)))


def ordered(items):
    """Do powtórki najpierw (najstarsza zaległość), potem reszta według terminu."""
    return sorted(items, key=lambda it: (it.get("due", 0), it.get("added", 0)))


def add(items, item, limit=MAX_ITEMS):
    """(nowe items, pozycja, czy_nowa). Ta sama para (język, słowo) nie dubluje się: brakujące pola uzupełniamy, reszta zostaje."""
    for index, existing in enumerate(items):
        if existing.get("id") == item["id"]:
            merged = dict(existing)
            for field in ("translation", "sentence", "episode"):
                if not merged.get(field) and item.get(field):
                    merged[field] = item[field]
            if not merged.get("startMs") and item.get("startMs"):
                merged["startMs"] = item["startMs"]
            return items[:index] + [merged] + items[index + 1:], merged, False
    if len(items) >= limit:
        raise VocabError("słowniczek jest pełny", 409)
    return items + [item], item, True


def remove(items, item_id_):
    kept = [it for it in items if it.get("id") != item_id_]
    return kept, len(kept) != len(items)


def review(items, item_id_, grade, now):
    for index, existing in enumerate(items):
        if existing.get("id") == item_id_:
            updated = sm2(existing, grade, now)
            return items[:index] + [updated] + items[index + 1:], updated
    raise VocabError("nie ma takiej pozycji", 404)


# ── dysk ──

def load(folder, login):
    path = user_file(folder, login)
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        items = data.get("items") if isinstance(data, dict) else None
        if not isinstance(items, list):
            raise ValueError("zły układ")
        return [it for it in items if isinstance(it, dict) and it.get("id") and it.get("word")]
    except FileNotFoundError:
        return []
    except (OSError, ValueError):
        try:
            path.replace(path.with_name(path.name + f".corrupt-{int(time.time())}"))
        except OSError:
            pass
        return []


def save(folder, login, items):
    path = user_file(folder, login)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(json.dumps({"v": 1, "items": items}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


class Store:
    """Pozycje jednego procesu: cała operacja czytaj-zmień-zapisz pod jedną blokadą, więc równoległe żądania się nie gubią."""

    def __init__(self, folder, now=time.time):
        self.folder, self.now = Path(folder), now

    def items(self, login):
        with _LOCK:
            return load(self.folder, login)

    def apply(self, login, change):
        """`change(items, now)` → (nowe items, wynik); zapis tylko, gdy lista się zmieniła."""
        with _LOCK:
            items = load(self.folder, login)
            new, result = change(items, int(self.now()))
            if new != items:
                save(self.folder, login, new)
            return result
