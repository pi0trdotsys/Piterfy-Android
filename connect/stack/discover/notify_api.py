"""Trasy HTTP kanału „nowości” (token Navidrome, jak transcript/podcast/vocab); zdarzenia opisuje notify_events.py:

  GET  /piterfy-api/notify/feed?since=<epoch s, domyślnie 0>&limit=<1–50, domyślnie 50>
       → {"now":<epoch s serwera>,"items":[{"id","group","title","text","at","target":{…}}]}
       rosnąco po "at", tylko "at" > since, tylko grupy włączone i nie wyciszone u tego użytkownika, najwyżej 14 dni wstecz;
       klient zapamiętuje największe "at" (albo "now") jako następne "since" i deduplikuje po "id"
  GET  /piterfy-api/notify/settings
       → {"groups":{"episode":true,"album":true,"discovery":true},"muted":{"shows":[…],"artists":[…]}}
  POST /piterfy-api/notify/settings
       JSON w tym samym kształcie (częściowe aktualizacje: {"groups":{"album":false}}, {"muted":{"shows":["X"]}} zastępuje listę)
       albo {"mute":{"type":"show"|"artist","name":"X","on":true|false}} → pełne ustawienia po zmianie

Cisza nocna jest wyłącznie po stronie klienta (jego czas lokalny). Złe dane: 400.
"""

import json
import os
import time
import urllib.parse
from pathlib import Path

import notify_events

CACHE_NO = {"Cache-Control": "no-cache"}


def register_routes(profile_api, data_dir=None, log=print, now=None, events=None):
    """Dopisuje trasy do serwera profile_api. `now` i `events` można podmienić w testach."""
    base = Path(data_dir or os.environ.get("DATA_DIR", "/data"))
    clock = now or time.time
    store = events or notify_events.Events(base / "notify-events.json", clock)
    folder = notify_events.directory(base)

    def send(handler, code, body):
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", CACHE_NO)

    def number(params, name, default):
        raw = (params.get(name) or [""])[0]
        if raw == "":
            return default
        try:
            return float(raw)
        except ValueError:
            raise ValueError(f"{name}: oczekiwano liczby")

    def feed(handler, match, user):
        params = urllib.parse.parse_qs(urllib.parse.urlsplit(handler.path).query)
        try:
            since = number(params, "since", 0)
            limit = int(number(params, "limit", notify_events.FEED_LIMIT))
        except ValueError as e:
            return send(handler, 400, {"error": str(e)})
        settings = notify_events.load_settings(folder, user)
        items = store.feed(settings, since=since, limit=limit, now=int(clock()))
        send(handler, 200, {"now": int(clock()), "items": items})

    def settings_get(handler, match, user):
        send(handler, 200, notify_events.load_settings(folder, user))

    def settings_post(handler, match, user):
        try:
            data = handler.read_json(20000)
            send(handler, 200, notify_events.update_settings(folder, user, data))
        except (notify_events.SettingsError, ValueError) as e:     # zły JSON, za duże żądanie albo złe pola
            send(handler, 400, {"error": str(e)[:120]})

    profile_api.register("GET", r"/piterfy-api/notify/feed", feed)
    profile_api.register("GET", r"/piterfy-api/notify/settings", settings_get)
    profile_api.register("POST", r"/piterfy-api/notify/settings", settings_post)
