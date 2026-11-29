"""Tłumaczenie transkrypcji podcastów obok oryginału (jak teksty piosenek): GET /piterfy-api/transcript/<id>/translate?lang=pl.

Silniki są te same co przy piosenkach (`translate.py`: LibreTranslate → MyMemory → Ollama, w kolejności z konfiguracji), więc nic
nowego do ustawienia, jeśli tłumaczenie piosenek już działa. Różnica: transkrypcja odcinka to dziesiątki tysięcy znaków, więc
tłumaczymy ją w tle, partiami, z cache w DATA_DIR/transcript-translations/<klucz odcinka>-<język>.json, a odpowiedź ma status:
  • "ready"        — wszystkie segmenty przetłumaczone,
  • "pending"      — trwa (w "lines" są już gotowe segmenty), klient może dopytać za kilka–kilkanaście sekund,
  • "unavailable"  — nie da się: odcinek już jest w tym języku, brak skonfigurowanego silnika, tekst za długi albo silnik od kilku prób
                     nic nie zwraca.
Odpowiedź: {"lang","status","lines":[{"i": indeks segmentu w GET transcript/<id>, "text": tłumaczenie}]}.

UWAGA o limitach: darmowy MyMemory daje ok. 5 tys. znaków dziennie (z MYMEMORY_EMAIL ok. 50 tys.), a transkrypcja godzinnego odcinka ma
50–70 tys. znaków. Do podcastów realnie potrzebna jest własna instancja LibreTranslate (LIBRETRANSLATE_URL) albo Ollama (OLLAMA_URL +
OLLAMA_MODEL); z samym MyMemory przetłumaczy się część odcinka dziennie i reszta dojdzie następnego dnia (status "pending").

Ustawienia (.env):
  TRANSLATE_PODCASTS=0                wyłącza tłumaczenie transkrypcji (domyślnie włączone, gdy działa tłumaczenie piosenek)
  TRANSLATE_PODCAST_MAX_CHARS         najwięcej znaków w jednym odcinku (domyślnie 120000)
  TRANSLATE_PODCAST_DAILY_CHARS       dzienny budżet znaków wysyłanych do silników (domyślnie 200000, 0 = bez limitu)
  TRANSLATE_PODCAST_PACE              przerwa między paczkami w sekundach (domyślnie 0.5)
Tłumaczenie idzie wątkiem w tle po jednym odcinku naraz i nie blokuje pętli discovera ani serwera HTTP.
"""

import json
import os
import queue
import re
import threading
import time
from pathlib import Path

import transcripts
import translate

TRANSLATIONS_DIR = "transcript-translations"
DEFAULT_MAX_CHARS = 120_000
DEFAULT_DAILY_CHARS = 200_000
DEFAULT_PACE = 0.5
RETRY_SECONDS = 1800              # po porażce silnika próbujemy ponownie za pół godziny
GIVE_UP_FAILURES = 3              # tyle porażek bez ani jednej przetłumaczonej paczki = „unavailable” na jakiś czas
GIVE_UP_SECONDS = 6 * 3600
SAVE_EVERY = 4                    # zapis częściowego wyniku co tyle paczek
CACHE_LIMIT = 150                 # tyle plików cache zostaje (najstarsze znikają)
LANG = re.compile(r"[a-z]{2}(?:-[a-z]{2})?")


def settings(env=None):
    env = os.environ if env is None else env

    def number(name, default, cast=float):
        try:
            return max(0, cast(env.get(name, default)))
        except (TypeError, ValueError):
            return default
    return {"enabled": str(env.get("TRANSLATE_PODCASTS", "1")).strip().lower() not in ("0", "false", "no", "nie", "off"),
            "max_chars": number("TRANSLATE_PODCAST_MAX_CHARS", DEFAULT_MAX_CHARS, int),
            "daily_chars": number("TRANSLATE_PODCAST_DAILY_CHARS", DEFAULT_DAILY_CHARS, int),
            "pace": number("TRANSLATE_PODCAST_PACE", DEFAULT_PACE)}


# ── czysta logika ──

def clean_lang(value):
    """Kod języka docelowego (domyślnie pl); ValueError przy niepoprawnym."""
    code = str(value or "pl").strip().lower()
    if not LANG.fullmatch(code):
        raise ValueError("nieprawidłowy język")
    return code


def segment_rows(transcript):
    """[(indeks segmentu, tekst)] tylko dla segmentów z tekstem; indeks to pozycja w transcript["segments"] (jak w GET transcript/<id>)."""
    rows = []
    for index, segment in enumerate((transcript or {}).get("segments") or []):
        text = " ".join(str((segment or {}).get("t") or "").split()) if isinstance(segment, dict) else ""
        if text:
            rows.append((index, text))
    return rows


def source_language(transcript, rows):
    """Język oryginału: z transkrypcji (RSS) albo wykryty po tekście; "" gdy nie wiadomo (silnik wykryje sam)."""
    declared = str((transcript or {}).get("language") or "").strip().lower().split("-")[0].split("_")[0]
    if re.fullmatch(r"[a-z]{2}", declared):
        return declared
    sample = [text for _, text in rows[:60]]
    return translate.detect_language(sample)


def plan(rows, source, target, max_chars):
    """("unavailable", powód) albo ("ok", grupy indeksów w `rows`): paczki do ~450 znaków jak przy piosenkach."""
    if not rows:
        return "unavailable", "empty"
    if not translate.needs_translation(source, target):
        return "unavailable", "same-language"
    if sum(len(text) for _, text in rows) > max_chars:
        return "unavailable", "too-long"
    return "ok", translate.make_batches([text for _, text in rows])


def lines_of(done):
    """Słownik {indeks: tekst} → lista [{"i","text"}] posortowana po indeksie."""
    return [{"i": int(i), "text": text} for i, text in sorted(done.items(), key=lambda kv: int(kv[0])) if text]


# ── cache na dysku ──

def directory(data_dir=None):
    return Path(data_dir or os.environ.get("DATA_DIR", "/data")) / TRANSLATIONS_DIR


def cache_path(folder, rel_path, size, lang):
    return Path(folder) / f"{transcripts.key_for(rel_path, size)}-{lang}.json"


def read_state(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def write_state(path, state):
    path = Path(path)
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = Path(str(path) + ".tmp")
        tmp.write_text(json.dumps(state, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(path)
        files = sorted(path.parent.glob("*.json"), key=lambda p: p.stat().st_mtime)
        for old in files[:-CACHE_LIMIT]:
            old.unlink()
    except OSError:
        pass  # brak cache nie psuje tłumaczenia


class Translator:
    """Kolejka tłumaczeń w jednym wątku w tle. `submit(fn)` i `backends` można podmienić w testach (synchronicznie, bez sieci)."""

    def __init__(self, folder=None, backends=None, config=None, submit=None, clock=time.time, sleep=time.sleep):
        self.folder = Path(folder) if folder else directory()
        self.backends = backends          # None → translate.configured_backends() przy każdym użyciu
        self.config = config or settings()
        self.clock, self.sleep = clock, sleep
        self.running, self.lock = set(), threading.Lock()
        self.budget = {"day": "", "used": 0}
        self._queue, self._thread = queue.Queue(), None
        self.submit = submit or self._enqueue

    # kolejka

    def _enqueue(self, job):
        self._queue.put(job)
        with self.lock:
            if self._thread is None or not self._thread.is_alive():
                self._thread = threading.Thread(target=self._loop, name="transcript-translate", daemon=True)
                self._thread.start()

    def _loop(self):
        while True:
            try:
                job = self._queue.get(timeout=60)
            except queue.Empty:
                return
            try:
                job()
            except Exception as e:  # jeden zły odcinek nie zabija wątku
                print(f"Tłumaczenie transkrypcji: {e}")

    # budżet znaków

    def _spend(self, chars):
        """Rezerwuje znaki z dziennego budżetu; False, gdy limit wyczerpany (0 = bez limitu)."""
        limit = self.config["daily_chars"]
        today = time.strftime("%Y-%m-%d", time.localtime(self.clock()))
        if self.budget["day"] != today:
            self.budget.update(day=today, used=0)
        if limit and self.budget["used"] + chars > limit:
            return False
        self.budget["used"] += chars
        return True

    # odpowiedź API

    def answer(self, rel_path, size, transcript, lang="pl"):
        """Treść odpowiedzi GET transcript/<id>/translate; ValueError przy złym `lang`."""
        lang = clean_lang(lang)

        def reply(status, done=None):
            return {"lang": lang, "status": status, "lines": lines_of(done or {})}
        if not self.config["enabled"]:
            return reply("unavailable")
        rows = segment_rows(transcript)
        source = source_language(transcript, rows)
        verdict, detail = plan(rows, source, lang, self.config["max_chars"])
        if verdict != "ok":
            return reply("unavailable")
        backends = translate.configured_backends() if self.backends is None else self.backends
        if not backends:
            return reply("unavailable")
        path = cache_path(self.folder, rel_path, size, lang)
        state = read_state(path) or {}
        done = {str(k): v for k, v in (state.get("lines") or {}).items() if isinstance(v, str)}
        total = len(rows)
        if state.get("total") == total and all(str(i) in done for i, _ in rows):
            return reply("ready", done)
        now = self.clock()
        if state.get("gave_up_until", 0) > now:
            return reply("unavailable", done)
        key = str(path)
        with self.lock:
            busy = key in self.running
            if not busy and state.get("retry_at", 0) <= now:
                self.running.add(key)
                start = True
            else:
                start = False
        if start:
            self.submit(lambda: self._run(key, path, rows, source, lang, backends, state, done))
        return reply("pending", done)

    # praca w tle

    def _run(self, key, path, rows, source, lang, backends, state, done):
        try:
            groups = translate.make_batches([text for _, text in rows])
            failures, backend_name = int(state.get("failures") or 0), state.get("backend", "")
            pending = [g for g in groups if not all(str(rows[j][0]) in done for j in g)]
            for number, group in enumerate(pending, 1):
                texts = [rows[j][1] for j in group]
                if not self._spend(sum(len(t) for t in texts)):
                    state.update(retry_at=self._tomorrow(), error="dzienny budżet znaków")
                    break
                result, error = None, None
                for backend in backends:
                    try:
                        result = backend.translate(texts, source, lang)
                        backend_name = backend.name
                        break
                    except translate.BackendError as e:
                        error = e
                if result is None:
                    failures += 1
                    state.update(error=str(error)[:160], failures=failures)
                    state["retry_at"] = self.clock() + RETRY_SECONDS
                    if failures >= GIVE_UP_FAILURES and not done:
                        state["gave_up_until"] = self.clock() + GIVE_UP_SECONDS
                    break
                failures = 0
                for j, text in zip(group, result):
                    if text:
                        done[str(rows[j][0])] = str(text)
                state.pop("error", None)
                if number % SAVE_EVERY == 0:
                    self._save(path, state, done, rows, source, lang, backend_name, failures)
                self.sleep(self.config["pace"])
            else:
                state.pop("retry_at", None)
            self._save(path, state, done, rows, source, lang, backend_name, failures)
        finally:
            with self.lock:
                self.running.discard(key)

    def _tomorrow(self):
        now = self.clock()
        local = time.localtime(now)
        return now + (86400 - (local.tm_hour * 3600 + local.tm_min * 60 + local.tm_sec)) + 60

    @staticmethod
    def _save(path, state, done, rows, source, lang, backend, failures):
        keep = {k: v for k, v in state.items() if k in ("retry_at", "gave_up_until", "error")}
        write_state(path, {"lang": lang, "source": source, "backend": backend, "total": len(rows), "failures": failures,
                           "at": int(time.time()), "lines": done, **keep})
