"""Trasa HTTP stanu usług zewnętrznych (token Navidrome, jak notify/lang/vocab); logikę opisuje services_status.py:

  GET /piterfy-api/services
      → {"services":[{"id","name","role","state","last_ok","last_error","error_code","streak","fallback","using_fallback","hint"}],"at":<epoka s>}

`state`: "ok" | "warn" | "crit" | "unknown" (skonfigurowana, ale jeszcze bez wywołań); `last_ok`: epoka sekund ostatniego sukcesu albo null;
`last_error`: tekst ostatniego błędu albo null; `error_code`: np. 403; `streak`: błędy z rzędu; `fallback`: nazwa źródła zastępczego albo null,
`using_fallback`: czy właśnie z niego korzystamy; `hint`: co zrobić (np. „Popraw LASTFM_API_KEY w .env, potem docker compose up -d
--no-deps piterfy-discover.”). Usługi niewłączone w środowisku (np. Ollama bez OLLAMA_URL) nie są wymieniane.
"""

import json
import os
import time
from pathlib import Path

import services_status

CACHE_NO = {"Cache-Control": "no-cache"}


def payload(data_dir, env, api, background, now):
    """Odpowiedź trasy z odczytów (czysta poza odczytem pliku w `services_status.read`)."""
    readings = services_status.read(data_dir, env, api, background, now)
    return {"services": services_status.build(readings, now), "at": int(now)}


def register_routes(profile_api, data_dir=None, log=print, now=None, env=None, api=None, background=None):
    """Dopisuje trasę do serwera profile_api. `now`, `env`, `api` i `background` można podmienić w testach."""
    base = Path(data_dir or os.environ.get("DATA_DIR", "/data"))
    clock = now or time.time

    def services(handler, match, user):
        import health      # leniwie: health importuje services_status, a nie odwrotnie
        environment = os.environ if env is None else env
        snapshot = health.api_snapshot() if api is None else api
        work = health.read_background(base, environment) if background is None else background
        body = payload(base, environment, snapshot, work, clock())
        handler.send(200, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", CACHE_NO)

    profile_api.register("GET", r"/piterfy-api/services", services)
