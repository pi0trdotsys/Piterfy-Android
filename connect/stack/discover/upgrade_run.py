"""Podłączenie „upgrade'u jakości” (quality_upgrade.py) do discovera: ustawienia z .env, kontekst z funkcji discover.py, przebieg raz na dobę
w pętli głównej i polecenie `--quality-upgrade`.

`run_batch` dostaje gotowy kontekst (same funkcje), więc cały przepływ — szukanie w Soulseek, pobranie, import przez beets, skan Navidrome,
weryfikacja, podmiana — da się przetestować na atrapach. Moduł importuje discover dopiero w `build_ctx` (jak diskrun.py).

Domyślnie funkcja jest WYŁĄCZONA (DISCOVER_UPGRADE=0): pobiera pliki i podmienia pliki w bibliotece, więc włączasz ją świadomie.
"""

import os
import time
from datetime import datetime, timedelta, timezone

import quality_upgrade as qu

RETRY_S = 3600          # po błędzie próbujemy za godzinę
IMPORT_SETTLE_S = 20    # skan Navidrome trwa jeszcze chwilę po zakończeniu


def config(env=None, formats=None):
    return qu.config(os.environ if env is None else env, formats)


# ── przepływ ─────────────────────────────────────────────────────────────────

def run_batch(ctx, state, execute=True, out=print):
    """Jedna partia: plan → (opcjonalnie) wykonanie. Zwraca {"candidates": n, "chosen": [...], "results": [...]}."""
    cfg, log = ctx["cfg"], ctx.get("log", print)
    now = ctx["now"]()
    songs = ctx["songs"]()
    managed = {e["song_id"] for e in (state.get("history") or {}).values() if isinstance(e, dict) and e.get("song_id")}
    candidates = qu.plan(songs, ctx["spectrum"](), state.get(qu.STATE_KEY), now, cfg, ctx["music_dir"], ctx["is_podcast"],
                         ctx["key_of"], ctx["artist_of"], managed=managed)
    chosen = candidates[:cfg["per_run"]]
    by_tier = {}
    for cand in candidates:
        by_tier[cand["tier"]] = by_tier.get(cand["tier"], 0) + 1
    out(f"Kandydaci na lepszą jakość: {len(candidates)}" + (f" ({', '.join(f'{k}: {v}' for k, v in sorted(by_tier.items()))})" if by_tier else "")
        + f"; w tej partii najwyżej {cfg['per_run']}.")
    result = {"candidates": len(candidates), "chosen": chosen, "results": [], "by_tier": by_tier}
    if not chosen:
        return result
    if not execute:
        for cand in chosen:
            out(f"   • {qu.describe(cand)}")
            texts = ctx.get("preview", lambda c: [])(cand)
            if texts:
                out(f"     zapytania w Soulseek: {' | '.join(texts)}")
        out("To tylko podgląd — nic nie pobrano ani nie podmieniono. Dodaj --yes, żeby wykonać jedną partię.")
        return result
    free = ctx["free_gb"]()
    if free is not None and free < ctx["min_free_gb"]:
        out(f"Za mało miejsca na dysku ({free:.0f} GB, limit {ctx['min_free_gb']:.0f} GB) — nic nie pobieram.")
        return result

    old_by_id = {s["id"]: s for s in songs if isinstance(s, dict) and s.get("id")}
    known_ids = frozenset(old_by_id)
    started = now - timedelta(minutes=5)             # różnice zegarów między kontenerami
    jobs, results = [], result["results"]
    for cand in chosen:
        log(f"🔎 upgrade: {cand['artist']} — {cand['title']} ({cand['reason']})")
        try:
            job = ctx["search"](cand)
        except RuntimeError as e:                    # Soulseek niedostępny: nie zapisujemy prób, wracamy jutro
            log(f"Przerywam upgrade: {e}")
            break
        if job.get("status") == "pending":
            log(f"   → {job.get('user')} ({job.get('ext')})")
            jobs.append((cand, job))
        elif job.get("empty"):
            log("   nikt nie odpowiedział na wyszukiwanie — nie zapisuję próby")
        else:
            log("   brak lepszej wersji w Soulseek")
            qu.record(state, cand["key"], "notfound", now)
            results.append(_row(cand, "notfound"))
    if jobs:
        ctx["wait"]([job for _, job in jobs])
    done = []
    for cand, job in jobs:
        if job.get("status") == "done":
            done.append((cand, job))
        else:
            qu.record(state, cand["key"], "failed", now, bad_users=[])
            results.append(_row(cand, "failed"))
    changed = False
    if done:
        ctx["wait_import"]([job for _, job in done])
        ctx["rescan"]()
        ctx["sleep"](IMPORT_SETTLE_S)
        after = ctx["songs"]()
        after_by_id = {s["id"]: s for s in after if isinstance(s, dict) and s.get("id")}
        for cand, job in done:
            old = old_by_id.get(cand["id"])
            outcome = _finish(ctx, state, cand, job, old, after, after_by_id, started, now, known_ids)
            results.append(outcome)
            changed = changed or outcome["outcome"] in ("replaced", "bad-download")
    if changed:
        ctx["rescan"]()                              # Navidrome ma przestać pokazywać stare pliki
    qu.prune(state, now)
    state["quality_upgrade_last"] = {"at": now.isoformat(timespec="seconds"),
                                     "results": [{k: r.get(k) for k in ("artist", "title", "outcome", "before", "after")} for r in results]}
    replaced = [r for r in results if r.get("outcome") == "replaced"]
    log(f"Upgrade jakości: podmieniono {len(replaced)} z {len(chosen)}.")
    if results and cfg.get("notify") and replaced:
        ctx["notify"](f"🎚 Lepsza jakość: {len(replaced)} utworów", "\n".join(qu.summary(results)))
    return result


def _row(cand, outcome, **extra):
    return {"artist": cand["artist"], "title": cand["title"], "key": cand["key"], "outcome": outcome,
            "before": f"{cand['eff']['ext']} {cand['eff']['kbps']} kb/s" if cand["eff"]["ext"] else "", **extra}


def _label(song):
    ext, kbps = qu.suffix_of(song), qu.to_int(song.get("bitRate"))
    return f"{ext} {kbps} kb/s" if kbps and ext not in qu.LOSSLESS else ext


def _finish(ctx, state, cand, job, old, after, after_by_id, started, now, known_ids=frozenset()):
    """Po pobraniu i skanie: znajdź nowy plik, sprawdź go i podmień. Zwraca wiersz wyniku."""
    cfg, log = ctx["cfg"], ctx.get("log", print)
    user = job.get("user")
    if old is None or old["id"] not in after_by_id:     # zniknął z biblioteki (usunięty ręcznie) — nie ruszamy niczego
        qu.record(state, cand["key"], "aborted", now)
        log("   stary plik zniknął z biblioteki w międzyczasie — zostawiam")
        return _row(cand, "aborted")
    # plik mógł trafić w to samo miejsce co stary (to samo id): wtedy sprawdzamy ten sam utwór po zmianie
    same = after_by_id.get(old["id"])
    in_place = (same is not None and (qu.to_int(same.get("size")) != qu.to_int(old.get("size"))
                                        or qu.to_int(same.get("bitRate")) != qu.to_int(old.get("bitRate"))
                                        or qu.suffix_of(same) != qu.suffix_of(old)))
    new = same if in_place else qu.find_new_song(after, old, started, ctx["same_track"], ctx["is_podcast"], known_ids)
    if new is None:
        log("   nowy plik nie pojawił się w bibliotece (beets jeszcze go nie przeniósł?) — spróbuję później")
        qu.record(state, cand["key"], "no-import", now)
        return _row(cand, "no-import")
    ok, why = qu.verify_new(new, cand, cfg)
    if not ok:
        log(f"   ✗ nowy plik odrzucony: {why}")
        if not in_place:
            try:
                ctx["trash"](new["id"])             # nasz własny nowy plik — do kosza, stary zostaje
            except Exception as e:                  # noqa: BLE001
                log(f"   nie przeniosłem odrzuconego pliku do kosza: {e}")
        qu.record(state, cand["key"], "bad-download", now, bad_users=[user], reason=why)
        return _row(cand, "bad-download", reason=why)
    after_label = _label(new)
    before = f"{cand['eff']['ext']} (jak {cand['eff']['kbps']} kb/s)" if cand["eff"]["fake"] else _label(old)
    if in_place:
        done = {"ok": True, "outcome": "replaced", "playlists": []}
    else:
        done = qu.swap(ctx, old, new, cand)
    if not done["ok"]:
        log(f"   ✗ {done.get('error')}")
        qu.record(state, cand["key"], done["outcome"], now, bad_users=[], reason=done.get("error"))
        return _row(cand, done["outcome"], reason=done.get("error"))
    plays = qu.to_int(old.get("playCount"))
    _carry_history(state, old["id"], new["id"], plays)
    qu.record(state, cand["key"], "replaced", now, bad_users=[user], before=before, after=after_label, old_id=old["id"], new_id=new["id"],
              carried_plays=plays)
    log(f"   ✓ {cand['artist']} — {cand['title']}: {before} → {after_label}"
        + (f"; playlisty: {', '.join(done['playlists'])}" if done.get("playlists") else ""))
    return _row(cand, "replaced", before=before, after=after_label)


def _carry_history(state, old_id, new_id, plays):
    """Wpis historii odkrycia wskazywał stary plik: przepinamy go na nowy i pamiętamy stare odsłuchania (review_discoveries je liczy)."""
    for entry in (state.get("history") or {}).values():
        if isinstance(entry, dict) and entry.get("song_id") == old_id:
            entry["song_id"] = new_id
            if plays:
                entry["carried_plays"] = qu.to_int(entry.get("carried_plays")) + plays
            for field in ("quality",):
                entry.pop(field, None)


# ── kontekst z discover.py ───────────────────────────────────────────────────

def build_ctx(state, cfg=None):
    import discover as d  # osobny moduł (potrzebuje ustawień środowiska), więc dopiero tutaj
    cfg = cfg or config(formats=d.FORMATS)
    holder = {}

    def nd():
        holder.setdefault("nd", d.Navidrome())
        return holder["nd"]

    def slskd():
        holder.setdefault("sl", d.Slskd())
        return holder["sl"]

    def search(cand):
        sl = slskd()
        wanted = {"artist": cand["artist"], "title": cand["title"], "duration": cand["duration"] or None,
                  "avoid_users": list(cand.get("avoid_users") or ()), "prefer_lossy": bool(cand.get("prefer_lossy")),
                  "formats": cfg["formats"], "min_bitrate": min(cand["need"], 320), "len_tol": cfg["len_tol"]}
        options, responded = [], False
        for text in d.search_texts(wanted):
            responses = sl.search(text)
            responded = responded or bool(responses)
            options = qu.filter_options(d.file_options(responses, wanted), cand, cfg)
            if options:
                break
        job = {**wanted, "key": cand["key"], "via": "Upgrade jakości", "options": options, "tried": [], "status": "notfound",
               "empty": not responded}
        if options:
            d.queue_next(sl, job)
        return job

    def playlists():
        owner = d.NAVIDROME_USER
        result = []
        for playlist in d.as_list(nd().call("getPlaylists").get("playlists", {}).get("playlist")):
            entries = nd().call("getPlaylist", id=playlist["id"]).get("playlist", {}).get("entry")
            result.append({"id": playlist["id"], "name": playlist.get("name") or "",
                           "ids": [e["id"] for e in d.as_list(entries) if isinstance(e, dict) and e.get("id")],
                           "mine": not playlist.get("owner") or playlist.get("owner") == owner})
        return result

    def trash(song_id):
        return d.move_to_trash(nd(), song_id)

    return {"cfg": cfg, "log": d.log, "now": lambda: datetime.now(timezone.utc), "songs": lambda: d.all_native_songs(nd()),
            "spectrum": d.load_spectrum, "music_dir": d.MUSIC_DIR, "is_podcast": d.podcasts.is_podcast,
            "key_of": d.track_key, "artist_of": d.song_artist,
            "same_track": lambda a, b: d.track_key(d.song_artist(a), a.get("title") or "") == d.track_key(d.song_artist(b), b.get("title") or ""),
            "free_gb": d.free_gb, "min_free_gb": d.MIN_FREE_GB, "search": search,
            "preview": lambda c: d.search_texts({"artist": c["artist"], "title": c["title"]}),
            "wait": lambda jobs: d.wait_for_downloads(slskd(), jobs, cfg["timeout_s"]), "wait_import": d.wait_for_import,
            "rescan": lambda: nd().rescan(), "sleep": time.sleep,
            "star": lambda song_id: nd().call("star", id=song_id),
            "set_rating": lambda song_id, rating: nd().call("setRating", id=song_id, rating=rating),
            "playlists": playlists,
            "set_playlist": lambda playlist_id, ids: nd().call("createPlaylist", playlistId=playlist_id, songId=ids),
            "trash": trash, "notify": d.notify}


# ── pętla główna i CLI ───────────────────────────────────────────────────────

def refresh(state, force=False):
    """Raz na dobę, od DISCOVER_UPGRADE_HOUR (domyślnie 2:00): jedna partia upgrade'u. Tylko gdy DISCOVER_UPGRADE=1.
    Błąd nie zatrzymuje odkrywania."""
    import discover as d
    cfg = config(formats=d.FORMATS)
    if not cfg["enabled"]:
        return
    now = datetime.now()
    if not force and not qu.due(state, time.time(), cfg["hour"], now.hour):
        return
    state["quality_upgrade_checked"] = time.time()
    try:
        run_batch(build_ctx(state, cfg), state, execute=True, out=d.log)
    except Exception as e:      # noqa: BLE001 — upgrade nie może zatrzymać odkrywania
        d.log(f"Upgrade jakości się nie udał: {e} — spróbuję za godzinę.")
        state["quality_upgrade_checked"] = time.time() - 20 * 3600 + RETRY_S


def report(state, execute=False, out=print):
    """`--quality-upgrade`: podgląd kandydatów (bez `execute` nic się nie dzieje); z `execute` jedna partia, nawet gdy DISCOVER_UPGRADE=0."""
    import discover as d
    cfg = config(formats=d.FORMATS)
    out(f"Upgrade jakości: automat {'włączony' if cfg['enabled'] else 'WYŁĄCZONY (DISCOVER_UPGRADE=0)'}; po {cfg['per_run']} utwory na dobę od "
        f"{cfg['hour']}:00; dbam o utwory z ★, oceną ≥ 4 albo ≥ {cfg['min_plays']} odsłuchaniami"
        + ("; bezstratne też zamiast dobrego MP3" if cfg["lossless"] else "") + ".")
    return run_batch(build_ctx(state, cfg), state, execute=execute, out=out)
