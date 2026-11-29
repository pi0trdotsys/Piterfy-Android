"""Zewnętrzny „puls” serwera: co kilka minut discover wysyła krótki ping do usługi, która alarmuje, gdy pingi przestaną przychodzić.

Maile i Telegram o awarii wysyła sam serwer, więc przy awarii zasilania, internetu albo tunelu Cloudflare nic nie przyjdzie.
Puls działa odwrotnie: to usługa na zewnątrz (własny Worker Cloudflare z connect/stack/heartbeat/worker albo Healthchecks.io /
Uptime Kuma) zauważa, że ping nie przyszedł, i sama pisze na Telegramie.

Ustawienia (.env), domyślnie wyłączone, dopóki nie ma adresu:
  DISCOVER_HEARTBEAT_URL        adres pingu (dla Workera: https://…workers.dev/ping/<token>)
  DISCOVER_HEARTBEAT_STYLE      auto (domyślnie) | healthchecks | kuma | worker — jak dopisać status do adresu
  DISCOVER_HEARTBEAT_TOKEN      opcjonalny token wysyłany nagłówkiem X-Heartbeat-Token (gdy adres nie może go zawierać)
  DISCOVER_HEARTBEAT_EVERY_MIN  co ile minut (domyślnie 5)
  DISCOVER_HEARTBEAT_STALL_H    po ilu godzinach bez obiegu głównej pętli zgłaszamy awarię (domyślnie 6)

`settings`, `build_request`, `decide_status` i `describe_error` są czyste (bez sieci i zegara), a `ping` nigdy nie rzuca wyjątku
i nie wypisuje adresu (zawiera sekret): w logach i w pliku stanu jest tylko host.
"""

import json
import os
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

STATUS_FILE = "heartbeat-status.json"
STYLES = ("healthchecks", "kuma", "worker")
DEFAULT_EVERY_MIN = 5
DEFAULT_STALL_H = 6
TIMEOUT_S = 4                 # pojedynczy ping nigdy nie czeka dłużej (pętla i wątek nie mogą utknąć)
MESSAGE_MAX = 100
LOOP = {"at": None}           # kiedy ostatnio zakończył się obieg głównej pętli (ustawia `touch`)


def _number(env, name, default, low):
    try:
        return max(low, float(env.get(name, default)))
    except (TypeError, ValueError):
        return default


def detect_style(url):
    """Styl pingu z samego adresu: …/ping/<token> to nasz Worker, …/push/… to Uptime Kuma, reszta (hc-ping.com, UUID) jak Healthchecks."""
    path = urllib.parse.urlsplit(url).path.lower()
    if "/ping/" in path:
        return "worker"
    if "/api/push/" in path or path.startswith("/push/"):
        return "kuma"
    return "healthchecks"


def settings(env):
    """{"url","style","token","every_min","stall_h"} albo None, gdy puls jest wyłączony (brak adresu) lub adres jest nieprawidłowy."""
    url = str(env.get("DISCOVER_HEARTBEAT_URL", "")).strip()
    if not url:
        return None
    parts = urllib.parse.urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.netloc:
        return None
    style = str(env.get("DISCOVER_HEARTBEAT_STYLE", "auto")).strip().lower()
    if style not in STYLES:
        style = detect_style(url)
    return {"url": url, "style": style, "token": str(env.get("DISCOVER_HEARTBEAT_TOKEN", "")).strip(),
            "every_min": _number(env, "DISCOVER_HEARTBEAT_EVERY_MIN", DEFAULT_EVERY_MIN, 1),
            "stall_h": _number(env, "DISCOVER_HEARTBEAT_STALL_H", DEFAULT_STALL_H, 1)}


def host_of(url):
    return urllib.parse.urlsplit(url).netloc or "?"


def _clean(message):
    return " ".join(str(message or "").split())[:MESSAGE_MAX]


def build_request(cfg, status, message=""):
    """(adres, nagłówki) pingu. status: "ok" albo "fail".

    Healthchecks: sukces = adres, awaria = adres + /fail. Uptime Kuma: ?status=up|down&msg=… Nasz Worker: ?status=ok|fail&msg=…"""
    url, style, message = cfg["url"], cfg["style"], _clean(message)
    fail = status != "ok"
    base, query = (url.split("?", 1) + [""])[:2]
    headers = {"User-Agent": "piterfy-discover-heartbeat"}
    if cfg.get("token"):
        headers["X-Heartbeat-Token"] = cfg["token"]
    if style == "healthchecks":
        target = base.rstrip("/") + ("/fail" if fail else "")
        extra = urllib.parse.urlencode({"msg": message}) if message else ""
        return target + ("?" + "&".join(x for x in (query, extra) if x) if (query or extra) else ""), headers
    params = {"status": ("down" if fail else "up") if style == "kuma" else ("fail" if fail else "ok")}
    if message:
        params["msg"] = message
    joined = "&".join(x for x in (query, urllib.parse.urlencode(params)) if x)
    return base + "?" + joined, headers


def describe_error(error, cfg):
    """Krótki opis błędu bez adresu i tokenu (są sekretami)."""
    text = str(error or "błąd")
    for secret in (cfg.get("url"), cfg.get("token")):
        if secret:
            text = text.replace(secret, "…")
    parts = urllib.parse.urlsplit(cfg.get("url") or "")
    if parts.path.strip("/"):
        for piece in parts.path.strip("/").split("/"):
            if len(piece) >= 8:
                text = text.replace(piece, "…")
    return text[:120]


def ping(cfg, status="ok", message="", opener=None, timeout=TIMEOUT_S):
    """Wysyła jeden ping. Zwraca {"ok": bool, "http": kod|None, "error": tekst|None, "host": host}; nigdy nie rzuca."""
    result = {"ok": False, "http": None, "error": None, "host": host_of(cfg["url"])}
    try:
        url, headers = build_request(cfg, status, message)
        request = urllib.request.Request(url, headers=headers, method="GET")
        with (opener or urllib.request.urlopen)(request, timeout=timeout) as response:
            code = getattr(response, "status", None) or response.getcode()
            response.read(256)
        result["http"] = code
        result["ok"] = 200 <= int(code) < 300
        if not result["ok"]:
            result["error"] = f"HTTP {code}"
    except urllib.error.HTTPError as e:
        result["http"], result["error"] = e.code, f"HTTP {e.code}"
    except Exception as e:  # puls nie może zatrzymać discovera, więc łapiemy wszystko (sieć, TLS, adres)
        result["error"] = describe_error(f"{type(e).__name__}: {e}", cfg)
    return result


def touch(now=None):
    """Główna pętla discovera woła to po każdym obiegu: dowód, że nie utknęła."""
    LOOP["at"] = time.time() if now is None else now


def decide_status(health_status, health_summary, loop_at, now, stall_h=DEFAULT_STALL_H):
    """("ok"|"fail", opis): „fail”, gdy stan serwera jest czerwony albo główna pętla nie obiega od `stall_h` godzin."""
    if loop_at is not None and now - loop_at > stall_h * 3600:
        return "fail", f"główna pętla nie obiega od {int((now - loop_at) // 3600)} godz."
    if health_status == "crit":
        return "fail", health_summary or "stan serwera: krytyczny"
    return "ok", health_summary or "ok"


def summary_of(result):
    """Krótki opis stanu z wyniku `health.report` (pierwszy krytyczny alarm)."""
    alerts = [a for a in (result or {}).get("alerts") or [] if a.get("level") == "crit"]
    return alerts[0].get("title") if alerts else ""


# ── plik stanu (czyta go health.py) ──

def read_status(data_dir):
    try:
        with open(os.path.join(str(data_dir), STATUS_FILE), encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


def next_record(previous, result, status, now):
    """Nowy zapis stanu pulsu: kiedy ostatnio się udało, kiedy próbowano i czym się skończyło (bez adresu)."""
    previous = previous if isinstance(previous, dict) else {}
    record = {"last_attempt": now, "ok": bool(result["ok"]), "http": result.get("http"), "error": result.get("error"),
              "status_sent": status, "host": result.get("host"),
              "last_ok": now if result["ok"] else previous.get("last_ok"),
              "failures": 0 if result["ok"] else int(previous.get("failures") or 0) + 1}
    return record


def write_status(data_dir, record):
    path = os.path.join(str(data_dir), STATUS_FILE)
    tmp = path + ".tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(record, f)
        os.replace(tmp, path)
    except OSError:
        pass


class Beat:
    """Jeden obieg pulsu: ocenia stan, wysyła ping, zapisuje wynik. Wszystko wstrzykiwane (testy bez sieci i zegara)."""

    def __init__(self, cfg, data_dir, status_fn, log, opener=None, clock=time.time):
        self.cfg, self.data_dir, self.status_fn, self.log, self.opener, self.clock = cfg, data_dir, status_fn, log, opener, clock
        self.last_ok = None

    def once(self):
        now = self.clock()
        try:
            health_status, summary = self.status_fn()
        except Exception as e:  # ocena stanu nie może zatrzymać pulsu: bez niej wysyłamy zwykły „ok”
            health_status, summary = "ok", f"ocena stanu nie działa ({type(e).__name__})"
        status, message = decide_status(health_status, summary, LOOP["at"], now, self.cfg["stall_h"])
        result = ping(self.cfg, status, message, self.opener)
        record = next_record(read_status(self.data_dir), result, status, now)
        write_status(self.data_dir, record)
        if result["ok"] != self.last_ok:   # w logu tylko zmiany, żeby nie śmiecić co 5 minut
            self.last_ok = result["ok"]
            if result["ok"]:
                self.log(f"Puls: ping do {result['host']} działa (status: {status}).")
            else:
                self.log(f"Puls: ping do {result['host']} się nie udał: {result['error']}.")
        return result


def start(cfg, data_dir, status_fn, log):
    """Uruchamia wątek tła (daemon): osobny od głównej pętli, która potrafi czekać godzinami na pobrania."""
    beat = Beat(cfg, data_dir, status_fn, log)

    def loop():
        while True:
            try:
                beat.once()
            except Exception as e:  # nic nie może zabić wątku
                log(f"Puls: nieoczekiwany błąd: {type(e).__name__}")
            time.sleep(cfg["every_min"] * 60)

    thread = threading.Thread(target=loop, name="piterfy-heartbeat", daemon=True)
    thread.start()
    return thread
