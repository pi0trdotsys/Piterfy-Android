"""Stan usług zewnętrznych w jednym miejscu: Last.fm, Deezer, silniki tłumaczenia, Telegram, poczta, głos DJ (edge-tts), Navidrome,
Soulseek (slskd) i kanały RSS podcastów. Dotąd zablokowany klucz Last.fm było widać dopiero na karcie „Stan serwera”; tu każda usługa
ma nazwę, rolę, stan (ok / warn / crit / unknown), czas ostatniego sukcesu i błędu (z kodem, np. HTTP 403), serię błędów z rzędu oraz
informację o źródle zastępczym i o tym, czy właśnie z niego korzystamy.

Dane pochodzą z zapisów użycia: `record(id, ok, error)` wołają miejsca, które i tak rozmawiają z usługą (Navidrome, slskd, Telegram, poczta,
backendy tłumaczeń), a Last.fm i Deezer są wyliczane z liczników `health.api_record`. Głos DJ liczy kontener DJ (plik status.json).
Magazyn trzyma wiersze w pamięci procesu discover i zapisuje je do DATA_DIR/services-status.json (atomowo, co najwyżej raz na FLUSH_S
albo przy zmianie stanu), żeby `--health-check` i restart nie zaczynały od zera. Nic tu nie odpytuje sieci w tle: lekki test kondycji
raz na ok. 30 min robi `services_probe.py` (SERVICES_PROBE=0 go wyłącza).

`build` i `evaluate` są czyste (bez sieci, dysku i zegara), żeby dało się je testować.
"""

import json
import re
import threading
import time
from pathlib import Path

import lastfm_fallback

NAME = "services-status.json"
FLUSH_S = 30
DENIED_CODES = (40, 41, 401, 403, 407, 530, 535)   # odmowa klucza/hasła: Subsonic 40/41, HTTP 401/403, SMTP 530/535
INSTRUCTION = "docker compose up -d --no-deps piterfy-discover"
HTTP_CODE = re.compile(r"HTTP Error (\d{3})\b")
RANK = {"ok": 0, "unknown": 0, "warn": 1, "crit": 2}

# id, nazwa po polsku, rola, czy niezbędna (bez zamiennika = alarm krytyczny), zmienna z kluczem, zamiennik, próg serii błędów,
# czy alarmować z tego modułu (Last.fm, Deezer i slskd mają własne alarmy w health.py), czy pokazywać tylko, gdy są dane
SERVICES = [
    {"id": "navidrome", "name": "Navidrome", "role": "biblioteka muzyki, logowanie i API strony", "essential": True,
     "key_env": "NAVIDROME_PASSWORD", "fallback": None, "threshold": 3, "alert": True, "needs_data": False},
    {"id": "slskd", "name": "Soulseek (slskd)", "role": "pobieranie nowej muzyki", "essential": False,
     "key_env": "SLSKD_API_KEY", "fallback": None, "threshold": 2, "alert": False, "needs_data": False},
    {"id": "lastfm", "name": "Last.fm", "role": "rekomendacje, tagi i scrobble", "essential": False,
     "key_env": "LASTFM_API_KEY", "fallback": "Deezer", "threshold": 5, "alert": False, "needs_data": False},
    {"id": "deezer", "name": "Deezer", "role": "rekomendacje zastępcze i listy przebojów", "essential": False,
     "key_env": None, "fallback": None, "threshold": 5, "alert": False, "needs_data": False},
    {"id": "tr_libretranslate", "name": "Tłumaczenie: LibreTranslate", "role": "tłumaczenie transkryptów i tekstów", "essential": False,
     "key_env": "LIBRETRANSLATE_KEY", "fallback": "kolejny silnik tłumaczenia", "threshold": 3, "alert": False, "needs_data": False},
    {"id": "tr_mymemory", "name": "Tłumaczenie: MyMemory", "role": "tłumaczenie transkryptów i tekstów", "essential": False,
     "key_env": None, "fallback": "kolejny silnik tłumaczenia", "threshold": 3, "alert": False, "needs_data": False},
    {"id": "tr_ollama", "name": "Tłumaczenie: Ollama", "role": "tłumaczenie transkryptów i tekstów", "essential": False,
     "key_env": None, "fallback": "kolejny silnik tłumaczenia", "threshold": 3, "alert": False, "needs_data": False},
    {"id": "telegram", "name": "Telegram (bot)", "role": "alerty o awarii i podsumowania", "essential": False,
     "key_env": "TELEGRAM_BOT_TOKEN", "fallback": "poczta", "threshold": 2, "alert": True, "needs_data": False},
    {"id": "mail", "name": "Poczta (SMTP)", "role": "alerty o awarii i raporty", "essential": False,
     "key_env": "SMTP_PASSWORD", "fallback": "Telegram", "threshold": 2, "alert": True, "needs_data": False},
    {"id": "edge_tts", "name": "Głos DJ (edge-tts)", "role": "zapowiedzi DJ między utworami", "essential": False,
     "key_env": None, "fallback": "muzyka bez zapowiedzi", "threshold": 3, "alert": True, "needs_data": True},
    {"id": "podcast_feeds", "name": "Kanały podcastów (RSS)", "role": "nowe odcinki audycji", "essential": False,
     "key_env": None, "fallback": None, "threshold": 5, "alert": False, "needs_data": True},
]
BY_ID = {s["id"]: s for s in SERVICES}
TRANSLATORS = ("tr_libretranslate", "tr_mymemory", "tr_ollama")
BACKEND_IDS = {"libretranslate": "tr_libretranslate", "mymemory": "tr_mymemory", "ollama": "tr_ollama"}


# ── zapisy użycia (pamięć procesu discover) ──

_rows = {}
_lock = threading.Lock()
_flush = {"at": 0.0, "dirty": False, "states": {}}


def code_of(error):
    """Kod błędu z wyjątku (HTTPError.code, SMTP smtp_code, „HTTP Error 403” w tekście) albo None."""
    for attr in ("code", "smtp_code"):
        value = getattr(error, attr, None)
        if isinstance(value, int) and not isinstance(value, bool):
            return value
    match = HTTP_CODE.search(str(error or ""))
    if match:
        return int(match.group(1))
    text = str(error or "").lower()
    if "quota" in text or "limit" in text:
        return 429
    return None


def record(service_id, ok, error=None, code=None, now=None):
    """Zlicza jedno wywołanie usługi: sukces albo porażka z krótkim opisem błędu i kodem. Nie rzuca wyjątków (hak w cudzym kodzie)."""
    try:
        now = time.time() if now is None else now
        with _lock:
            row = _rows.setdefault(service_id, {"ok": 0, "fail": 0, "streak": 0, "last_ok_at": None, "last_error_at": None,
                                                 "last_error": None, "error_code": None})
            if ok:
                row["ok"] += 1
                row["streak"] = 0
                row["last_ok_at"] = now
                row["error_code"] = None
            else:
                row["fail"] += 1
                row["streak"] += 1
                row["last_error_at"] = now
                row["last_error"] = str(error or "błąd")[:160]
                row["error_code"] = code if code is not None else code_of(error)
            state = "ok" if ok else "fail"
            if _flush["states"].get(service_id) != state:
                _flush["states"][service_id] = state
                _flush["dirty"] = True
    except Exception:
        pass


def snapshot():
    with _lock:
        return {sid: dict(row) for sid, row in _rows.items()}


def restore(saved):
    """Po restarcie wraca do wierszy zapisanych na dysku (tylko tych, których jeszcze nie ma w pamięci)."""
    for sid, row in (saved or {}).items():
        if not isinstance(row, dict):
            continue
        with _lock:
            if sid not in _rows:
                _rows[sid] = {"ok": int(row.get("ok") or 0), "fail": int(row.get("fail") or 0), "streak": int(row.get("streak") or 0),
                              "last_ok_at": row.get("last_ok_at"), "last_error_at": row.get("last_error_at"),
                              "last_error": row.get("last_error"), "error_code": row.get("error_code")}


def reset():
    """Czyści pamięć (testy)."""
    with _lock:
        _rows.clear()
        _flush.update(at=0.0, dirty=False, states={})


# ── plik na dysku ──

def save(data_dir, rows, now=None):
    """Zapis atomowy DATA_DIR/services-status.json; błąd dysku (np. kontener tylko do odczytu) jest ignorowany. True, gdy zapisano."""
    now = time.time() if now is None else now
    try:
        folder = Path(data_dir)
        tmp = folder / (NAME + ".tmp")
        tmp.write_text(json.dumps({"at": round(now, 1), "services": rows}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(folder / NAME)
        return True
    except OSError:
        return False


def load(data_dir):
    """Zapisane wiersze albo {} (brak pliku, uszkodzony JSON)."""
    try:
        data = json.loads((Path(data_dir) / NAME).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    rows = data.get("services") if isinstance(data, dict) else None
    return {k: v for k, v in rows.items() if isinstance(v, dict)} if isinstance(rows, dict) else {}


def flush(data_dir, now=None, force=False):
    """Zapisuje wiersze, gdy zmienił się stan jakiejś usługi albo minęło FLUSH_S (nie przy każdym wywołaniu API)."""
    now = time.time() if now is None else now
    with _lock:
        due = force or _flush["dirty"] or now - _flush["at"] >= FLUSH_S
        rows = {sid: dict(row) for sid, row in _rows.items()}
    if not due or not rows:
        return False
    ok = save(data_dir, rows, now)
    if ok:
        with _lock:
            _flush.update(at=now, dirty=False)
    return ok


# ── ocena ──

def is_denied(row):
    """Czy ostatni błąd to odmowa klucza/hasła (HTTP 401/403, SMTP 535…)."""
    if not row:
        return False
    return row.get("error_code") in DENIED_CODES or lastfm_fallback.is_denied(row.get("last_error"))


def configured(service, env):
    """Czy usługa jest włączona w środowisku (niewłączonych nie pokazujemy)."""
    sid = service["id"]
    if sid == "lastfm":
        return bool(env.get("LASTFM_API_KEY"))
    if sid == "tr_libretranslate":
        return bool(env.get("LIBRETRANSLATE_URL"))
    if sid == "tr_mymemory":
        return env.get("TRANSLATE_MYMEMORY", "1") != "0"
    if sid == "tr_ollama":
        return bool(env.get("OLLAMA_URL") and env.get("OLLAMA_MODEL"))
    if sid == "telegram":
        return bool(env.get("TELEGRAM_BOT_TOKEN") and env.get("TELEGRAM_CHAT_ID"))
    if sid == "mail":
        return bool(env.get("DISCOVER_MAIL_TO"))
    return True


def _normalize(row):
    return {"ok": int((row or {}).get("ok") or 0), "fail": int((row or {}).get("fail") or 0),
            "streak": int((row or {}).get("streak") or 0), "last_ok_at": (row or {}).get("last_ok_at"),
            "last_error_at": (row or {}).get("last_error_at"), "last_error": (row or {}).get("last_error"),
            "error_code": (row or {}).get("error_code")}


def _failing(row, threshold):
    return bool(row) and int(row.get("streak") or 0) >= threshold


def build(r, now):
    """Odczyty → lista usług do karty i trasy.

    `r`: {"rows": {id: wiersz zapisu}, "api": {"lastfm": {...}, "deezer": {...}} (liczniki health.api_record), "env": słownik środowiska,
    "lastfm_blocked_until": epoka (pauza wyłącznika Last.fm; 0 = brak), "voice": wiersz głosu DJ z kontenera DJ albo None,
    "feeds": wiersz RSS albo None}.
    Każda usługa: {"id","name","role","state","last_ok","last_error","error_code","streak","fallback","using_fallback","hint"}.
    """
    env = r.get("env") or {}
    rows = {sid: _normalize(row) for sid, row in (r.get("rows") or {}).items()}
    api = r.get("api") or {}
    for sid in ("lastfm", "deezer"):         # liczniki Last.fm i Deezera mają swoje źródło (health.api_record)
        if api.get(sid):
            rows[sid] = {"ok": int(api[sid].get("ok") or 0), "fail": int(api[sid].get("fail") or 0), "streak": int(api[sid].get("streak") or 0),
                         "last_ok_at": api[sid].get("last_ok_at"), "last_error_at": api[sid].get("last_error_at"),
                         "last_error": api[sid].get("last_error"), "error_code": code_of(api[sid].get("last_error"))}
    if r.get("voice"):
        rows["edge_tts"] = _normalize(r["voice"])
    if r.get("feeds"):
        rows["podcast_feeds"] = _normalize(r["feeds"])

    shown, states = [], {}
    for service in SERVICES:
        sid = service["id"]
        row = rows.get(sid)
        if not configured(service, env) or (service["needs_data"] and not row):
            continue
        shown.append(service)
        if not row or (int(row.get("ok") or 0) + int(row.get("fail") or 0)) == 0:
            states[sid] = "unknown"
        else:
            states[sid] = "warn" if _failing(row, 2 if is_denied(row) else service["threshold"]) else "ok"

    blocked = float(r.get("lastfm_blocked_until") or 0) > now
    result = []
    for service in shown:
        sid = service["id"]
        row = rows.get(sid) or {}
        state = states[sid]
        using_fallback, hint = False, None
        if sid == "lastfm" and blocked:
            state, using_fallback = "warn", True
            hint = "Last.fm jest w pauzie po odmowie klucza; zapytania wznowi automatycznie."
        elif state != "ok" and state != "unknown" and sid == "lastfm":
            level, _code = lastfm_fallback.level_for(row, rows.get("deezer"), service["threshold"])
            state = level or "warn"
            using_fallback = state == "warn" and is_denied(row)
        elif state == "warn":
            if sid in TRANSLATORS:
                using_fallback = any(states.get(o) == "ok" for o in TRANSLATORS if o != sid)
            elif sid == "telegram":
                using_fallback = states.get("mail") == "ok"
            elif sid == "mail":
                using_fallback = states.get("telegram") == "ok"
            elif sid == "edge_tts":
                using_fallback = True
            if service["essential"] and not service["fallback"] and not using_fallback:
                state = "crit"
        if state != "ok" and state != "unknown" and is_denied(row) and service["key_env"]:
            hint = f"Popraw {service['key_env']} w .env, potem {INSTRUCTION}."
        elif sid == "tr_mymemory" and row.get("error_code") == 429 and state != "ok":
            hint = "Dzienny limit MyMemory wyczerpany; do tłumaczenia pełnych odcinków ustaw własny LIBRETRANSLATE_URL albo OLLAMA_URL."
        elif sid == "slskd" and state != "ok":
            hint = "Sprawdź: docker logs --tail 50 piterfy-slskd."
        states[sid] = state
        result.append({"id": sid, "name": service["name"], "role": service["role"], "state": state,
                       "last_ok": row.get("last_ok_at"), "last_error": row.get("last_error"), "error_code": row.get("error_code"),
                       "streak": int(row.get("streak") or 0), "fallback": service["fallback"], "using_fallback": using_fallback,
                       "hint": hint})
    return result


def evaluate(services, now):
    """Lista usług → (pozycje karty, alarmy). Jedna pozycja zbiorcza; alarmy tylko dla usług z własnym alarmem (Last.fm, Deezer i slskd
    mają go w health.py, więc nie dublujemy)."""
    by_id = {s["id"]: s for s in services}
    items, alerts = [], []
    if not services:
        return items, alerts
    counts = {"ok": 0, "unknown": 0, "warn": 0, "crit": 0}
    for s in services:
        counts[s["state"]] += 1
    bad = [s["name"] for s in services if s["state"] in ("warn", "crit")]
    parts = [f"{counts['ok']} działa"]
    if counts["warn"] or counts["crit"]:
        parts.append(f"{counts['warn'] + counts['crit']} wymaga uwagi ({', '.join(bad[:3])}{'…' if len(bad) > 3 else ''})")
    if counts["unknown"]:
        parts.append(f"{counts['unknown']} bez danych")
    level = "crit" if counts["crit"] else "warn" if counts["warn"] else "ok"
    items.append({"label": "Usługi zewnętrzne", "value": " · ".join(parts), "level": level})

    for sid, service in BY_ID.items():
        s = by_id.get(sid)
        if not s or not service["alert"] or s["state"] not in ("warn", "crit"):
            continue
        if is_denied({"error_code": s["error_code"], "last_error": s["last_error"]}) and service["key_env"]:
            level = "crit" if s["state"] == "crit" else "warn"
            code = f" (HTTP {s['error_code']})" if s["error_code"] else ""
            detail = f"Popraw {service['key_env']} w .env, potem {INSTRUCTION}."
            if s["using_fallback"] and service["fallback"]:
                detail += f" Do tego czasu: {service['fallback']}."
            alerts.append({"level": level, "code": f"service_{sid}_denied", "title": f"{s['name']} odrzuca klucz{code}",
                           "detail": detail, "quiet": level == "warn"})
        else:
            tail = f" Ostatni błąd: {s['last_error']}." if s["last_error"] else ""
            if s["using_fallback"] and service["fallback"]:
                tail += f" Do tego czasu: {service['fallback']}."
            alerts.append({"level": s["state"], "code": f"service_{sid}_down" if s["state"] == "crit" else f"service_{sid}_errors",
                           "title": f"{s['name']}: {s['streak']} " + ("błędy" if s['streak'] % 10 in (2, 3, 4) and s['streak'] % 100 not in (12, 13, 14) else "błędów") + " z rzędu",
                           "detail": f"{s['role'].capitalize()} może nie działać.{tail}", "quiet": s["state"] == "warn"})

    active = [by_id[t] for t in TRANSLATORS if t in by_id and by_id[t]["state"] != "unknown"]
    if active and all(s["state"] in ("warn", "crit") for s in active):
        names = ", ".join(s["name"].split(": ", 1)[-1] for s in active)
        alerts.append({"level": "warn", "code": "services_translate_down", "title": "Tłumaczenie nie działa: żaden silnik nie odpowiada",
                       "detail": f"Silniki: {names}. Tłumaczenie transkryptów i trybu nauki czeka. Sprawdź LIBRETRANSLATE_URL albo OLLAMA_URL.",
                       "quiet": True})
    tg, ml = by_id.get("telegram"), by_id.get("mail")
    if tg and ml and tg["state"] in ("warn", "crit") and ml["state"] in ("warn", "crit"):
        alerts.append({"level": "crit", "code": "services_alert_channels", "title": "Żaden kanał alertów nie działa",
                       "detail": "Telegram i poczta zawodzą jednocześnie: awarie serwera nie dotrą do Ciebie.", "quiet": True})
    return items, alerts


def read(data_dir, env, api=None, background=None, now=None):
    """Zbiera odczyty dla `build`: wiersze z pamięci (świeższe) i z pliku, głos DJ i pauza Last.fm z pracy w tle."""
    rows = load(data_dir)
    rows.update(snapshot())
    background = background if isinstance(background, dict) else {}
    dj = background.get("dj") if isinstance(background.get("dj"), dict) else {}
    blocked = 0.0
    for item in background.get("lastfm") or []:
        try:
            blocked = max(blocked, float(item.get("blocked_until") or 0))
        except (TypeError, ValueError, AttributeError):
            pass
    return {"rows": rows, "api": api or {}, "env": dict(env), "lastfm_blocked_until": blocked,
            "voice": dj.get("voice") if isinstance(dj.get("voice"), dict) else None, "feeds": rows.get("podcast_feeds")}
