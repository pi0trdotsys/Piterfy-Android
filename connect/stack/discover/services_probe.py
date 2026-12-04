"""Lekki test kondycji usług zewnętrznych raz na ok. 30 minut (discover woła `run` z głównej pętli, `SERVICES_PROBE=0` go wyłącza).

Po co: usługa, której nikt akurat nie woła, nie zostawia śladu w rejestrze (`services_status`), więc zepsuty token Telegrama albo
zablokowany klucz Last.fm wyszłyby na jaw dopiero przy następnej awarii. Test jest tani i nie wysyła żadnych wiadomości:

  • Telegram:        getMe (tylko sprawdza token bota),
  • LibreTranslate:  GET /languages,
  • Ollama:          GET /api/tags,
  • Last.fm:         jedno tanie zapytanie (chart.getTopArtists, limit 1), tylko gdy nie ma pauzy po odmowie klucza i nikt nie pytał
                     Last.fm w ciągu INTERVAL_S (rzeczywiste wywołania liczą się same),
  • Deezer:          chart artystów (bez klucza), pod tym samym warunkiem.

Navidrome i slskd sprawdza discover własnymi klientami (patrz `refresh_services` w discover.py). Sieć jest w jednym miejscu (`_get`), więc
testy podstawiają `opener`.
"""

import json
import urllib.error
import urllib.parse
import urllib.request

import services_status

INTERVAL_S = 1800
TIMEOUT = 8


def _get(url, opener=None, timeout=TIMEOUT):
    """GET z krótkim limitem czasu; zwraca sparsowany JSON (albo {}), błędy sieci to wyjątki URLError/OSError/ValueError."""
    request = urllib.request.Request(url, headers={"User-Agent": "piterfy-discover/1.0", "Accept": "application/json"})
    with (opener or urllib.request.urlopen)(request, timeout=timeout) as response:
        raw = response.read(200_000)
    return json.loads(raw.decode("utf-8")) if raw.strip() else {}


def _clean(error, secrets):
    text = str(error)
    for secret in secrets:
        if secret:
            text = text.replace(secret, "…")
    return text[:160]


def run(env, now, last_seen=None, lastfm_blocked=False, api_record=None, opener=None):
    """Wykonuje testy. `last_seen(id)` → epoka ostatniego wywołania usługi (Last.fm, Deezer); `api_record(nazwa, ok, błąd)` zapisuje wynik
    w licznikach health.api_record. Zwraca listę (id, ok, błąd) tego, co sprawdzono (dla logu i testów)."""
    results = []
    last_seen = last_seen or (lambda _id: None)

    def note(service, ok, error=None, code=None, via_api=False):
        results.append((service, ok, error))
        if via_api:
            if api_record:
                api_record(service, ok, error)
        else:
            services_status.record(service, ok, error, code=code, now=now)

    token, chat = env.get("TELEGRAM_BOT_TOKEN", ""), env.get("TELEGRAM_CHAT_ID", "")
    if token and chat:
        try:
            data = _get(f"https://api.telegram.org/bot{token}/getMe", opener)
            note("telegram", bool(data.get("ok")), None if data.get("ok") else str(data.get("description") or "odpowiedź bez ok")[:160])
        except urllib.error.HTTPError as e:
            note("telegram", False, f"HTTP {e.code} {e.reason}", code=e.code)      # 401 Unauthorized = zły token bota
        except (urllib.error.URLError, OSError, ValueError) as e:
            note("telegram", False, _clean(e, (token,)))

    for service, url, path in (("tr_libretranslate", env.get("LIBRETRANSLATE_URL"), "/languages"),
                               ("tr_ollama", env.get("OLLAMA_URL") if env.get("OLLAMA_MODEL") else None, "/api/tags")):
        if not url:
            continue
        try:
            _get(url.rstrip("/") + path, opener)
            note(service, True)
        except urllib.error.HTTPError as e:
            note(service, False, f"HTTP {e.code} {e.reason}", code=e.code)
        except (urllib.error.URLError, OSError, ValueError) as e:
            note(service, False, _clean(e, ()))

    key = env.get("LASTFM_API_KEY", "")
    quiet_for = lambda sid: (now - float(last_seen(sid) or 0)) >= INTERVAL_S      # noqa: E731 (nikt nie pytał od INTERVAL_S)
    if key and not lastfm_blocked and quiet_for("lastfm"):
        params = urllib.parse.urlencode({"method": "chart.gettopartists", "limit": 1, "api_key": key, "format": "json"})
        try:
            data = _get("https://ws.audioscrobbler.com/2.0/?" + params, opener)
            fatal = isinstance(data, dict) and data.get("error") in (4, 8, 9, 10, 11, 16, 26, 29)
            note("lastfm", not fatal, f"test: błąd {data.get('error')} {data.get('message', '')}".strip() if fatal else None, via_api=True)
        except urllib.error.HTTPError as e:
            note("lastfm", False, f"test: HTTP Error {e.code}: {e.reason}", via_api=True)      # 403 = klucz zablokowany
        except (urllib.error.URLError, OSError, ValueError) as e:
            note("lastfm", False, "test: " + _clean(e, (key,)), via_api=True)
    if quiet_for("deezer"):
        try:
            data = _get("https://api.deezer.com/chart/0/artists?limit=1", opener)
            error = data.get("error") if isinstance(data, dict) else None
            note("deezer", not error, None if not error else f"test: {error.get('message') or error.get('type') or 'błąd'}", via_api=True)
        except urllib.error.HTTPError as e:
            note("deezer", False, f"test: HTTP Error {e.code}: {e.reason}", via_api=True)
        except (urllib.error.URLError, OSError, ValueError) as e:
            note("deezer", False, "test: " + _clean(e, ()), via_api=True)
    return results
