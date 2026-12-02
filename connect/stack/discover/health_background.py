"""Praca w tle na karcie „Stan serwera”: kolejki analiz (fale dźwięku, cechy DJ, audyt), tętno workerów beets, zapis dysku procesu DJ,
status Last.fm i obciążenie hosta. Powód: w listopadzie 2026 analiza DJ kręciła się na 100% rdzenia przez 3 doby i nikt tego nie widział.

`evaluate(odczyty, teraz)` jest czysta (bez dysku i zegara) i zwraca (pozycje, alarmy) w tym samym kształcie co `health.evaluate`;
`health.evaluate` dokleja je do karty, a `health_alerts` rozsyła alarmy na Telegram i mail jak każde inne. `read(...)` zbiera odczyty
z plików, które zostawiają inne kontenery (nic nie kasuje i niczego nie zmienia):

  <beets>/features|peaks|audit/queue/*.req   prośby czekające na workera, pole "at" = kiedy zgłoszono
  <beets>/features|peaks|audit/worker-status.json   tętno wątku (beets/workerstatus.py)
  <katalog discovera>/dj-state/status.json   zapis dysku i obieg pętli procesu DJ (connect/server/dj_status.py)
  DATA_DIR/lastfm-status.json                odmowy klucza Last.fm po stronie discovera (lastfm_status.py)

Odczyty: {"workers": {"features": {"label", "queue": {"count", "oldest_at"}, "status": {...} | None}, ...},
          "dj": {...} | None, "lastfm": [{"source", "blocked_until", "denied", "last_code"}], "load": {"load1","load5","load15","cpus"}}.
"""

import json
import os
import time
from pathlib import Path

RANK = {"ok": 0, "warn": 1, "crit": 2}
PREFIX = "Praca w tle · "

QUEUE_WARN_S = 30 * 60                  # najstarsza prośba czeka dłużej niż pół godziny
QUEUE_CRIT_S = 3 * 3600                 # … dłużej niż 3 godziny
STALL_WARN_S = 30 * 60                  # są zaległości, a od pół godziny nic nie policzono
STALL_CRIT_S = 3 * 3600
BEAT_WARN_S = 10 * 60                   # raport workera lub jego pętla milczy
BEAT_CRIT_S = 60 * 60
SPIN_RATIO = 0.5                        # CPU zużyte „bez postępu” ≥ tyle czasu rzeczywistego = kręci się w miejscu
WRITE_WARN_KBPS = 100.0                 # stały zapis dysku procesu DJ
WRITE_SAMPLES = 10                      # …przez tyle minut z rzędu
LOAD_WARN, LOAD_CRIT = 0.9, 1.5         # load15 względem liczby rdzeni
WORKERS = (("features", "Analiza DJ"), ("peaks", "Fale dźwięku"), ("audit", "Audyt biblioteki"))


def _level(value, warn, crit):
    return "crit" if value >= crit else "warn" if value >= warn else "ok"


def _span(seconds):
    s = max(0, int(seconds))
    if s < 90:
        return f"{s} s"
    if s < 3600:
        return f"{s // 60} min"
    if s < 86400:
        return f"{s // 3600} godz. {s % 3600 // 60:02d} min"
    return f"{s // 86400} d {s % 86400 // 3600} godz."


def _clock(ts):
    return time.strftime("%H:%M", time.localtime(ts))


def _worker(key, label, entry, now):
    """Pozycja i alarmy jednego workera: wiek kolejki, tętno, przestój z zaległościami (z podziałem na „kręci się” i „stoi”)."""
    items, alerts = [], []
    queue = entry.get("queue") or {}
    status = entry.get("status") or None
    count, oldest = int(queue.get("count") or 0), queue.get("oldest_at")
    if status is None and not count:
        return items, alerts
    parts, level = [], "ok"

    def raise_level(new):
        nonlocal level
        if RANK[new] > RANK[level]:
            level = new

    # a) wiek najstarszej prośby
    if count and oldest is not None:
        age = now - float(oldest)
        parts.append(f"kolejka {count}, najstarsza {_span(age)}")
        queue_level = _level(age, QUEUE_WARN_S, QUEUE_CRIT_S)
        if queue_level != "ok":
            raise_level(queue_level)
            alerts.append({"level": queue_level, "code": f"{key}_queue_old", "title": f"{label}: prośby czekają zbyt długo",
                           "detail": f"Najstarsza prośba czeka {_span(age)} ({count} w kolejce). Worker w kontenerze beets nie nadąża albo stoi: "
                                     "docker logs --tail 50 piterfy-beets."})
    elif count:
        parts.append(f"kolejka {count}")
    elif status is not None:
        parts.append("bezczynna" if not status.get("backlog") else f"zaległości {int(status.get('backlog') or 0)}")

    if status is not None:
        backlog = int(status.get("backlog") or 0)
        if count == 0 and backlog:
            parts.append(f"zaległości {backlog}")
        # b) raport i pętla workera
        report_age = now - float(status.get("at") or 0)
        loop_at = status.get("heartbeat_at")
        loop_age = None if loop_at is None else now - float(loop_at)
        silent = max(report_age, loop_age or 0)
        silent_level = _level(silent, BEAT_WARN_S, BEAT_CRIT_S)
        if silent_level != "ok":
            raise_level(silent_level)
            who = "raport workera" if report_age >= (loop_age or 0) else "pętla workera"
            parts.append(f"{who} milczy od {_span(silent)}")
            alerts.append({"level": silent_level, "code": f"{key}_silent", "title": f"{label}: worker nie daje znaku życia",
                           "detail": f"Ostatni ślad {_span(silent)} temu. Kontener beets mógł się zatrzymać albo wątek się zawiesił: "
                                     "docker logs --tail 50 piterfy-beets; docker restart piterfy-beets."})
        # c) zaległości bez postępu, a procesor się zużywa
        progress_at = status.get("progress_at")
        if backlog and progress_at is not None:
            stalled = now - float(progress_at)
            stall_level = _level(stalled, STALL_WARN_S, STALL_CRIT_S)
            if stall_level != "ok":
                spent = max(0.0, float(status.get("cpu_s") or 0) - float(status.get("cpu_at_progress") or 0))
                spinning = spent >= SPIN_RATIO * stalled
                raise_level(stall_level)
                parts.append(("kręci się bez postępu" if spinning else "stoi") + f" od {_span(stalled)}")
                alerts.append({"level": stall_level, "code": f"{key}_stalled",
                               "title": f"{label}: " + ("kręci się bez postępu" if spinning else "nic nie liczy"),
                               "detail": f"Zaległości: {backlog}, ostatni postęp {_span(stalled)} temu"
                                         + (f", a proces zużył w tym czasie {_span(spent)} CPU. To zapętlenie: zrestartuj piterfy-beets."
                                            if spinning else ". Sprawdź logi: docker logs --tail 50 piterfy-beets.")})
    value = " · ".join(parts) if parts else "działa"
    items.append({"label": PREFIX + label, "value": value, "level": level})
    return items, alerts


def _dj(dj, now):
    if not isinstance(dj, dict):
        return [], []
    items, alerts = [], []
    at = float(dj.get("at") or 0)
    age = now - at
    samples = [float(x) for x in (dj.get("samples") or []) if isinstance(x, (int, float))]
    rate = dj.get("write_kbps")
    level, parts = "ok", []
    if age > BEAT_WARN_S:
        level = "crit" if age > BEAT_CRIT_S else "warn"
        parts.append(f"raport milczy od {_span(age)}")
        alerts.append({"level": level, "code": "dj_silent", "title": "Proces DJ nie daje znaku życia",
                       "detail": f"Ostatni raport {_span(age)} temu. Sprawdź: docker logs --tail 50 piterfy-dj."})
    elif dj.get("loop_at"):
        loop_age = now - float(dj["loop_at"])
        if loop_age > BEAT_WARN_S:
            level = "crit" if loop_age > BEAT_CRIT_S else "warn"
            parts.append(f"pętla robocza milczy od {_span(loop_age)}")
            alerts.append({"level": level, "code": "dj_loop_silent", "title": "Pętla robocza DJ stoi",
                           "detail": f"Ostatni obieg {_span(loop_age)} temu. Sprawdź: docker logs --tail 50 piterfy-dj."})
    if rate is not None:
        parts.insert(0, f"zapis {float(rate):.0f} KB/s".replace(".", ","))
    if len(samples) >= WRITE_SAMPLES and all(x > WRITE_WARN_KBPS for x in samples[-WRITE_SAMPLES:]):
        if RANK["warn"] > RANK[level]:
            level = "warn"
        avg = sum(samples[-WRITE_SAMPLES:]) / WRITE_SAMPLES
        alerts.append({"level": "warn", "code": "dj_write_heavy", "title": "Proces DJ stale zapisuje na dysk",
                       "detail": f"Średnio {avg:.0f} KB/s przez ostatnie {WRITE_SAMPLES} min (norma to kilka KB/s). Zużywa to dysk SSD; "
                                 "sprawdź piterfy-dj (połączenia z bazą, pliki tymczasowe)."})
    if parts or alerts:
        items.append({"label": PREFIX + "Proces DJ", "value": " · ".join(parts) or "działa", "level": level})
    return items, alerts


def _lastfm(entries, now):
    blocked = [e for e in entries if isinstance(e, dict) and float(e.get("blocked_until") or 0) > now]
    if not blocked:
        return [], []
    until = max(float(e["blocked_until"]) for e in blocked)
    code = next((e.get("last_code") for e in blocked if e.get("last_code")), None) or 403
    value = f"odrzuca klucz ({code}), pauza do {_clock(until)}"
    return ([{"label": PREFIX + "Last.fm", "value": value, "level": "warn"}],
            [{"level": "warn", "code": "lastfm_denied", "quiet": True, "title": "Last.fm odrzuca klucz API",
              "detail": f"Serwer dostał HTTP {code} kilka razy z rzędu i wstrzymał zapytania do {_clock(until)}. "
                        "Sprawdź LASTFM_API_KEY w .env (klucz może być zablokowany albo błędny); do tego czasu odkrywanie "
                        "podobnych utworów korzysta z innych źródeł lub nic nie znajduje."}])


def _load(load, now):
    if not isinstance(load, dict) or not load.get("cpus"):
        return [], []
    cpus, l15 = float(load["cpus"]), float(load.get("load15") or 0)
    ratio = l15 / cpus
    level = _level(ratio, LOAD_WARN, LOAD_CRIT)
    value = f"{l15:.1f} (15 min) na {int(cpus)} rdzeni".replace(".", ",")
    alerts = []
    if level != "ok":
        alerts.append({"level": level, "code": "host_load", "title": "Serwer jest mocno obciążony",
                       "detail": f"Średnie obciążenie z 15 minut to {l15:.1f} przy {int(cpus)} rdzeniach. Sprawdź, co zużywa procesor "
                                 "(docker stats)."})
    return [{"label": PREFIX + "Obciążenie", "value": value, "level": level}], alerts


def evaluate(readings, now=None):
    """Odczyty → (pozycje, alarmy) pracy w tle."""
    now = time.time() if now is None else now
    items, alerts = [], []
    for key, label in WORKERS:
        entry = (readings.get("workers") or {}).get(key)
        if isinstance(entry, dict):
            i, a = _worker(key, label, entry, now)
            items += i
            alerts += a
    for part in (_dj(readings.get("dj"), now), _lastfm(readings.get("lastfm") or [], now), _load(readings.get("load"), now)):
        items += part[0]
        alerts += part[1]
    return items, alerts


# ── odczyty z plików ──

def _json(path):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


def read_queue(folder, limit=500):
    """{"count", "oldest_at"} dla katalogu `queue` (tylko odczyt; w odróżnieniu od workerów niczego nie kasuje)."""
    count, oldest = 0, None
    try:
        names = [e for e in os.scandir(folder) if e.name.endswith(".req")]
    except OSError:
        return {"count": 0, "oldest_at": None}
    count = len(names)
    for entry in names[:limit]:
        data = _json(entry.path)
        at = (data or {}).get("at")
        if not isinstance(at, (int, float)):
            try:
                at = entry.stat().st_mtime
            except OSError:
                continue
        oldest = at if oldest is None else min(oldest, at)
    return {"count": count, "oldest_at": oldest}


def beets_dir(env=None):
    env = os.environ if env is None else env
    return Path(env.get("SPECTRUM_FILE") or "/app/beets/spectrum.json").parent


def read_load(path="/proc/loadavg", cpus=None):
    try:
        l1, l5, l15 = (float(x) for x in Path(path).read_text().split()[:3])
    except (OSError, ValueError):
        return None
    return {"load1": l1, "load5": l5, "load15": l15, "cpus": cpus or os.cpu_count() or 0}


def read(data_dir, env=None):
    """Zbiera odczyty z plików; brak któregokolwiek pliku to po prostu brak pozycji."""
    env = os.environ if env is None else env
    base = beets_dir(env)
    folders = {"features": Path(env.get("FEATURES_DIR") or base / "features"),
               "peaks": Path(env.get("PEAKS_DIR") or base / "peaks"),
               "audit": Path(env.get("AUDIT_DIR") or base / "audit")}
    workers = {key: {"queue": read_queue(folder / "queue"), "status": _json(folder / "worker-status.json")}
               for key, folder in folders.items()}
    dj_file = Path(env.get("DJ_STATUS_FILE") or base.parent / "dj-state" / "status.json")
    dj = _json(dj_file)
    lastfm = []
    discover_side = _json(Path(data_dir) / "lastfm-status.json")
    if discover_side:
        lastfm.append(dict(discover_side, source="discover"))
    if dj and dj.get("lastfm_blocked_until"):
        lastfm.append({"source": "dj", "blocked_until": dj.get("lastfm_blocked_until"), "denied": dj.get("lastfm_denied")})
    return {"workers": workers, "dj": dj, "lastfm": lastfm, "load": read_load()}
