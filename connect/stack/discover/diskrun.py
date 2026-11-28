"""Podłączenie budżetu miejsca na dysku (diskbudget.py) do discovera: ustawienia z .env, kontekst z funkcji discover.py,
cogodzinny przebieg w pętli głównej i polecenie `--disk-budget`.

Moduł importuje discover dopiero w funkcjach (jak stats.py), bo sam potrzebuje jego ustawień i klientów (Navidrome, powiadomienia).
"""

import os
import shutil
import time

import diskbudget
import health

INTERVAL_S = 3300      # cogodzinny przebieg (pętla główna budzi się co 10 minut)
RETRY_S = 900          # po błędzie ponawiamy po kwadransie


def _num(env, name, default):
    try:
        return float(env.get(name, default))
    except (TypeError, ValueError):
        return float(default)


def config(env=None):
    """Ustawienia z środowiska: autoclean, soft_pct, soft_gb, target_pct, unplayed_days, notify."""
    env = os.environ if env is None else env
    return {"autoclean": _num(env, "DISCOVER_DISK_AUTOCLEAN", 1) > 0,
            "soft_pct": _num(env, "DISCOVER_DISK_SOFT_PCT", 12), "soft_gb": _num(env, "DISCOVER_DISK_SOFT_GB", 40),
            "target_pct": _num(env, "DISCOVER_DISK_TARGET_PCT", 5),
            "unplayed_days": int(_num(env, "DISCOVER_DISK_UNPLAYED_DAYS", 14)),
            "notify": _num(env, "DISCOVER_DISK_NOTIFY", 1) > 0}


def managed_playlist(playlist, state, d):
    """Czy playlistę założył discover (miksy, listy przebojów, gry, „Rok temu”, Odkrywaj i playlisty dnia), a nie użytkownik."""
    name, comment = playlist.get("name") or "", playlist.get("comment") or ""
    if comment.startswith(d.mixes.COMMENT_PREFIX) or comment.startswith("Podobne do tego, czego słuchasz"):
        return True
    if d.PLAYLIST_NAME and name == d.PLAYLIST_NAME:
        return True
    daily = {p.get("name") for p in state.get("daily_playlists") or [] if isinstance(p, dict)}
    return name in daily or bool(d.DAILY_PLAYLIST and name.startswith(d.DAILY_PLAYLIST + " "))


def user_playlist_song_ids(nd, state, d):
    """Id utworów z playlist założonych przez użytkownika; w razie wątpliwości playlista liczy się jako użytkownika."""
    ids = set()
    for playlist in d.as_list(nd.call("getPlaylists").get("playlists", {}).get("playlist")):
        if managed_playlist(playlist, state, d):
            continue
        entries = nd.call("getPlaylist", id=playlist["id"]).get("playlist", {}).get("entry")
        ids.update(e["id"] for e in d.as_list(entries) if isinstance(e, dict) and e.get("id"))
    return ids


def build_ctx(state, cfg=None):
    import discover as d  # osobny moduł (potrzebuje ustawień środowiska), więc dopiero tutaj
    cfg = cfg or config()
    holder = {}

    def nd():
        holder.setdefault("nd", d.Navidrome())
        return holder["nd"]

    def usage():
        for path in (d.MUSIC_DIR, d.DATA_DIR):
            if path.exists():
                u = shutil.disk_usage(path)
                return u.free, u.total
        return None

    points = {}

    def value_of(entry):
        if not points:
            points.update(d.artist_feedback(state.get("history") or {}))
        return float(points.get(d.norm(d.primary_artist(entry.get("artist") or "")), 0.0))

    return {"data_dir": d.DATA_DIR, "music_dir": d.MUSIC_DIR, "trash_dir": d.TRASH_DIR, "cfg": cfg, "log": d.log,
            "usage": usage, "songs": lambda: d.all_native_songs(nd()),
            "protected_ids": lambda: user_playlist_song_ids(nd(), state, d),
            "shows": lambda: d.load_podcast_shows(quiet=True), "value_of": value_of, "notify": d.notify,
            "rescan": lambda: nd().rescan()}


def refresh(state, force=False):
    """Cogodzinny przebieg w pętli głównej: próbka, prognoza, raz na dobę podział na obszary, sprzątanie przy małej ilości miejsca.
    Błąd nie zatrzymuje odkrywania."""
    if not force and time.time() - state.get("disk_checked", 0) < INTERVAL_S:
        return
    import discover as d
    try:
        diskbudget.tick(build_ctx(state), state, force=force)
        state["disk_checked"] = time.time()
    except Exception as e:
        d.log(f"Budżet dysku się nie policzył: {e} — spróbuję za kwadrans.")
        state["disk_checked"] = time.time() - INTERVAL_S + RETRY_S


def report(state, execute=False, need_gb=None, out=print):
    """`--disk-budget`: prognoza, podział na obszary i plan sprzątania (bez `execute` nic nie zapisuje i nie przenosi).
    `need_gb` udaje potrzebę zwolnienia tylu GB (podgląd albo ręczne sprzątanie z `--yes`)."""
    cfg = config()
    ctx = build_ctx(state, cfg)
    need = int(need_gb * diskbudget.GB) if need_gb else None
    result = diskbudget.tick(ctx, state, force=True, write=execute, need_override=need)
    record = result["record"]
    if not record:
        out("Nie znam wolnego miejsca na dysku muzyki (brak katalogu biblioteki).")
        return result
    free, total = record["free_bytes"], record["total_bytes"]
    out(f"Dysk muzyki: wolne {health.fmt_bytes(free)} z {health.fmt_bytes(total)} ({free / total:.0%}); sprzątanie rusza poniżej "
        f"{health.fmt_bytes(record['autoclean']['trigger_free_bytes'])} wolnego"
        + ("" if cfg["autoclean"] else " (wyłączone: DISCOVER_DISK_AUTOCLEAN=0)") + ".")
    item, alert = health._forecast({**record, "updated": time.time()}, time.time()) or ({"value": "brak"}, None)
    out(f"Prognoza: {item['value']}.")
    if alert:
        out(f"   {alert['title']}. {alert['detail']}")
    areas = record.get("areas") or {}
    if areas:
        out("Zajęte miejsce wg obszarów (w nawiasie: dodane w ostatnich dniach):")
        for name, row in sorted(areas.items(), key=lambda x: -x[1]["bytes"]):
            out(f"   {diskbudget.AREA_LABELS[name]:17} {health.fmt_bytes(row['bytes']):>10}  {row['files']:5} plików"
                f"  (+{health.fmt_bytes(row['recent_bytes'])})")
    plan = result["plan"]
    if plan is None:
        out("Sprzątanie: nic do zrobienia (wolnego miejsca jest dość). Podgląd na sztucznej potrzebie: --need-gb N.")
    else:
        for line in diskbudget.describe_plan(plan):
            out(line)
        if execute:
            moved = (result["result"] or {}).get("moved", 0)
            out(f"Przeniesiono do kosza: {moved} plików.")
        else:
            out("To tylko podgląd — nic nie przeniesiono. Dodaj --yes, żeby wykonać.")
    return result
