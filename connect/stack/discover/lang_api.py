"""Trasy HTTP trybu nauki języków (wszystkie z tokenem Navidrome, jak transcript/podcast):

  GET  /piterfy-api/lang/lookup?word=…&sentence=…&from=es&to=pl   znaczenie słowa (lang_lookup.py)
       → {"word","from","to","translation","alternatives":[…],"status":"ready|unavailable"}
  GET  /piterfy-api/vocab                                          słowniczek zalogowanego użytkownika (vocab.py)
       → {"items":[{"id","word","translation","sentence","lang","episode","startMs","added","due","interval","ease","reps"}],"due":N}
  POST /piterfy-api/vocab                                          JSON, pole "action":
       {"action":"add","word","translation","sentence","lang","episode","startMs"} → {"ok":true,"item":{…},"added":true|false,"due":N}
       {"action":"remove","id"}                                                     → {"ok":true,"removed":true|false,"due":N}
       {"action":"review","id","grade":0-5}                                         → {"ok":true,"item":{…},"due":N}  (SM-2)
       {"action":"list","due":true}                                                 → {"items":[…tylko do powtórki…],"due":N}
       (bez "due" albo z false lista zawiera wszystko, jak GET)

`items` są ułożone od najstarszej zaległości; `due` to liczba pozycji do powtórki teraz. Złe dane: 400 (pełny słowniczek 409, nieznane id
przy powtórce 404). Brak silnika tłumaczeń, awaria albo limit szybkości dla lookup to NIE błąd: 200 ze statusem "unavailable".
"""

import json
import os
import time
import urllib.parse
from pathlib import Path

import lang_lookup
import vocab

CACHE_NO = {"Cache-Control": "no-cache"}
CACHE_DAY = {"Cache-Control": "private, max-age=86400"}


def register_routes(profile_api, data_dir=None, log=print, backends=None, now=None, rate_limit=None):
    """Dopisuje trasy do serwera profile_api. `backends`, `now` i `rate_limit` można podmienić w testach."""
    lookup_dir = Path(data_dir or os.environ.get("DATA_DIR", "/data")) / "lang-lookup"
    clock = now or time.time
    store = vocab.Store(vocab.directory(data_dir), clock)
    limiter = rate_limit or lang_lookup.RateLimit(now=clock)

    def send(handler, code, body, headers=CACHE_NO):
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", headers)

    def lookup_route(handler, match, user):
        params = urllib.parse.parse_qs(urllib.parse.urlsplit(handler.path).query)
        first = lambda name, default="": (params.get(name) or [default])[0]
        try:
            source = lang_lookup.clean_lang(first("from"))
            target = lang_lookup.clean_lang(first("to"), "pl")
            word = lang_lookup.normalize_word(first("word"))
        except lang_lookup.BadRequest as e:
            return send(handler, 400, {"error": str(e)})
        if not limiter.allow(user):          # chronimy dzienny limit silnika: klient pokazuje „niedostępne”, nie błąd
            return send(handler, 200, lang_lookup.answer(word, source, target, status="unavailable"))
        body = lang_lookup.lookup(word, first("sentence"), source, target, backends, lookup_dir)
        send(handler, 200, body, CACHE_DAY if body["status"] == "ready" else CACHE_NO)

    def listing(user, only_due, stamp):
        items = store.items(user)
        shown = vocab.due_items(items, stamp) if only_due else vocab.ordered(items)
        return {"items": shown, "due": vocab.due_count(items, stamp)}

    def vocab_get(handler, match, user):
        send(handler, 200, listing(user, False, int(clock())))

    def vocab_post(handler, match, user):
        try:
            data = handler.read_json(20000)
            if not isinstance(data, dict):
                raise vocab.VocabError("nieprawidłowe żądanie")
            action = data.get("action")
            if action == "list":
                return send(handler, 200, listing(user, bool(data.get("due")), int(clock())))
            if action == "add":
                def change(items, stamp):
                    item = vocab.make_item(data.get("word"), data.get("translation"), data.get("sentence"), data.get("lang"),
                                           data.get("episode"), data.get("startMs"), stamp, lang_lookup.LANGS)
                    new, kept, added = vocab.add(items, item)
                    return new, {"ok": True, "item": kept, "added": added, "due": vocab.due_count(new, stamp)}
            elif action == "remove":
                def change(items, stamp):
                    new, removed = vocab.remove(items, str(data.get("id") or ""))
                    return new, {"ok": True, "removed": removed, "due": vocab.due_count(new, stamp)}
            elif action == "review":
                def change(items, stamp):
                    new, updated = vocab.review(items, str(data.get("id") or ""), data.get("grade"), stamp)
                    return new, {"ok": True, "item": updated, "due": vocab.due_count(new, stamp)}
            else:
                raise vocab.VocabError("nieznana akcja")
            send(handler, 200, store.apply(user, change))
        except vocab.VocabError as e:
            send(handler, e.code, {"error": str(e)})
        except ValueError as e:                  # zły JSON albo za duże żądanie
            send(handler, 400, {"error": str(e)[:120]})

    profile_api.register("GET", r"/piterfy-api/lang/lookup", lookup_route)
    profile_api.register("GET", r"/piterfy-api/vocab", vocab_get)
    profile_api.register("POST", r"/piterfy-api/vocab", vocab_post)
