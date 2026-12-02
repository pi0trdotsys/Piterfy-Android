"""Tryb nauki języków: znaczenie słowa z transkrypcji (GET /piterfy-api/lang/lookup, patrz lang_api.py).

Słowo (i opcjonalnie zdanie, w którym padło) tłumaczymy tym samym silnikiem co teksty piosenek i transkrypcje (translate.py:
LibreTranslate → MyMemory → Ollama, pierwszy, który odpowie). Odpowiedź: {"word","from","to","translation","alternatives","status"}.
`status` to "ready" albo "unavailable" (brak silnika, awaria, limit, ten sam język): klient nie dostaje wtedy błędu 5xx, tylko
komunikat „tłumaczenie niedostępne”, a nieudane próby nie trafiają do cache.

Kontekst zdania: gdy jest zdanie, tłumaczymy w jednym żądaniu [słowo, zdanie]. Jeśli przekład słowa nie występuje w przekładzie
zdania, a w przekładzie zdania w mniej więcej tym samym miejscu stoi inne pojedyncze słowo, trafia ono do `alternatives` (heurystyka,
nie wyrównanie słów: może się mylić, dlatego to tylko alternatywa, a `translation` zawsze pochodzi z tłumaczenia samego słowa).

Cache na dysku: DATA_DIR/lang-lookup/<skrót języków, słowa i zdania>.json. Limit szybkości na użytkownika chroni dzienny limit MyMemory.
Moduł jest czysty poza `translate` (sieć) i dyskiem; backendy, katalog i zegar da się wstrzyknąć w testach.
"""

import hashlib
import json
import os
import re
import threading
import time
from collections import deque
from pathlib import Path

import translate

MAX_WORD = 40               # dłuższe „słowo” to już nie słowo
MAX_SENTENCE = 300          # zdanie ucinamy (kontekst, nie tekst do tłumaczenia)
CACHE_LIMIT = 4000          # tyle plików zostaje w cache (najstarsze znikają)
RATE_PER_MINUTE = 60        # zapytań na użytkownika na minutę
LANGS = frozenset(translate.LANGUAGE_NAMES) | {"nl", "tr", "sv", "cs", "ar", "el", "ca", "no", "da", "fi", "hu", "ro"}

_EDGE = re.compile(r"^[^\w]+|[^\w]+$", re.UNICODE)           # interpunkcja i znaki typu ¿ ¡ „ ” na brzegach
_TOKEN = re.compile(r"[^\W\d_]+(?:['’-][^\W\d_]+)*", re.UNICODE)


class BadRequest(ValueError):
    """Złe parametry zapytania (klient dostaje 400)."""


def clean_lang(code, default=None):
    code = str(code or default or "").strip().lower().split("-")[0].split("_")[0]
    if code not in LANGS:
        raise BadRequest("nieznany kod języka")
    return code


def normalize_word(word):
    """Małe litery, bez interpunkcji na brzegach; zostaje apostrof i łącznik wewnątrz słowa (l'homme, bien-être)."""
    text = _EDGE.sub("", " ".join(str(word or "").split())).lower()
    if not text:
        raise BadRequest("brak słowa")
    if len(text) > MAX_WORD:
        raise BadRequest("słowo jest za długie")
    return text


def clean_sentence(sentence):
    return " ".join(str(sentence or "").split())[:MAX_SENTENCE]


def cache_key(source, target, word, sentence=""):
    raw = f"{source}|{target}|{word}|{clean_sentence(sentence).lower()}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()[:40]


def _tokens(text):
    return _TOKEN.findall(text or "")


def context_alternative(word, sentence, translated_sentence, translation):
    """Słowo z przekładu zdania stojące w tym samym względnym miejscu co `word` w oryginale; None, gdy nie ma sensownego kandydata
    albo przekład słowa i tak występuje w przekładzie zdania (wtedy kontekst go potwierdza)."""
    source_tokens = [t.lower() for t in _tokens(sentence)]
    target_tokens = _tokens(translated_sentence)
    if not source_tokens or not target_tokens or word.lower() not in source_tokens:
        return None
    lowered = [t.lower() for t in target_tokens]
    if translation and translation.lower() in lowered:
        return None
    index = source_tokens.index(word.lower())
    position = index / max(1, len(source_tokens) - 1) if len(source_tokens) > 1 else 0.0
    guess = target_tokens[min(len(target_tokens) - 1, round(position * (len(target_tokens) - 1)))]
    if guess.lower() == (translation or "").lower() or len(guess) < 2:
        return None
    return guess.lower()


def read_cache(directory, key):
    try:
        value = json.loads((Path(directory) / f"{key}.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return value if isinstance(value, dict) and isinstance(value.get("translation"), str) else None


_writes = {"n": 0}


def write_cache(directory, key, value):
    folder = Path(directory)
    try:
        folder.mkdir(parents=True, exist_ok=True)
        tmp = folder / f"{key}.tmp"
        tmp.write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(folder / f"{key}.json")
        _writes["n"] += 1
        if _writes["n"] % 200 == 0:
            files = sorted(folder.glob("*.json"), key=lambda p: p.stat().st_mtime)
            for old in files[:-CACHE_LIMIT]:
                old.unlink(missing_ok=True)
    except OSError:
        pass          # brak cache nie psuje odpowiedzi


class RateLimit:
    """Okno przesuwane: najwyżej `limit` zapytań na użytkownika w ciągu minuty (pamięć procesu)."""

    def __init__(self, limit=RATE_PER_MINUTE, now=time.time):
        self.limit, self.now, self.hits, self.lock = limit, now, {}, threading.Lock()

    def allow(self, user):
        stamp = self.now()
        with self.lock:
            queue = self.hits.setdefault(user, deque())
            while queue and stamp - queue[0] > 60:
                queue.popleft()
            if len(queue) >= self.limit:
                return False
            queue.append(stamp)
            return True


def answer(word, source, target, translation="", alternatives=(), status="ready"):
    return {"word": word, "from": source, "to": target, "translation": translation, "alternatives": list(alternatives), "status": status}


def lookup(word, sentence="", source="", target="pl", backends=None, directory=None):
    """Znaczenie słowa. BadRequest — złe parametry; reszta awarii kończy się odpowiedzią ze statusem "unavailable"."""
    source, target = clean_lang(source), clean_lang(target, "pl")
    norm = normalize_word(word)
    sentence = clean_sentence(sentence)
    if source == target:
        return answer(norm, source, target, status="unavailable")
    folder = directory if directory is not None else Path(os.environ.get("DATA_DIR", "/data")) / "lang-lookup"
    key = cache_key(source, target, norm, sentence)
    cached = read_cache(folder, key)
    if cached:
        return answer(norm, source, target, cached["translation"], cached.get("alternatives") or [])
    backends = translate.configured_backends() if backends is None else backends
    if not backends:
        return answer(norm, source, target, status="unavailable")
    texts = [norm, sentence] if sentence else [norm]
    for backend in backends:
        try:
            out = backend.translate(texts, source, target)
        except translate.BackendError:
            continue
        except Exception:                 # nieoczekiwana odpowiedź backendu nie może skończyć się 500
            continue
        if not out or not str(out[0]).strip():
            continue
        translation = str(out[0]).strip()
        alternatives = []
        if sentence and len(out) > 1:
            guess = context_alternative(norm, sentence, str(out[1]), translation)
            if guess:
                alternatives.append(guess)
        write_cache(folder, key, {"translation": translation, "alternatives": alternatives, "backend": backend.name,
                                  "at": int(time.time())})
        return answer(norm, source, target, translation, alternatives)
    return answer(norm, source, target, status="unavailable")
