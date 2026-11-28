"""Budżet miejsca na dysku muzyki: historia wolnego miejsca, prognoza „dysk pełny za ~N dni”, podział zajętego miejsca
na obszary (odkrycia, listy przebojów, soundtracki gier, podcasty, reszta) i automatyczne, bezpieczne sprzątanie, gdy
wolnego miejsca robi się mało.

Prawie wszystko tu jest czyste (bez sieci i zegara): `growth`/`forecast` liczą z próbek, `breakdown` z listy utworów
Navidrome, `plan_cleanup` układa listę kandydatów do kosza z uzasadnieniami, a `tick` (jedyna część z wejściem/wyjściem)
dostaje wszystko z zewnątrz (`ctx`), więc da się go testować na atrapach. Podłączenie do discovera robi diskrun.py.

Zasady sprzątania (nigdy nie kasujemy na stałe — pliki idą do kosza, jak przy zwykłym sprzątaniu, i wracają do
TRASH_DAYS dni): nigdy nie ruszamy utworów z ★, ocenionych na 3+, odsłuchanych co najmniej 2 razy, będących na playliście
założonej przez użytkownika, pobranych w ostatnich 7 dniach ani niczego spoza obszarów zarządzanych przez discover
(własna biblioteka użytkownika to „pozostałe”).
"""

import json
import os
import re
import shutil
import statistics
import time
import unicodedata
from datetime import datetime, timezone
from pathlib import Path

import podcasts

GB = 1024 ** 3
DAY = 86400
AREAS = ("discoveries", "charts", "games", "podcasts", "other")
AREA_LABELS = {"discoveries": "odkrycia", "charts": "listy przebojów", "games": "soundtracki gier",
               "podcasts": "podcasty", "other": "pozostałe"}
SAMPLE_GAP_S = 55 * 60            # próbka wolnego miejsca najwyżej co ~godzinę
KEEP_HOURLY_DAYS = 14             # próbki godzinowe tyle dni, starsze zostają jako jedna na dobę
KEEP_DAYS = 90
WINDOW_DAYS = 14                  # z tylu dni liczymy tempo przyrostu
MIN_DELTAS = 4                    # tyle dobowych różnic trzeba, żeby ufać prognozie
STABLE_BYTES_PER_DAY = 0.25 * GB  # przyrost mniejszy niż to = „stabilnie”
RECENT_DAYS = 14                  # „co przybyło ostatnio” w podziale na obszary
BUDGET_FILE = "disk-budget.json"
SAMPLES_FILE = "disk-samples.json"
FRESH_MAX_AGE_S = 12 * 3600       # starsza prognoza nie trafia na kartę stanu
PROTECT_NEW_DAYS = 7              # świeże pobrania zostają zawsze
PLAYED_GRACE_DAYS = 2             # odsłuchany odcinek znika najwcześniej po tylu dniach od odsłuchu
PROTECT_PLAYS = 2                 # odsłuchane co najmniej tyle razy = zostaje
PROTECT_RATING = 3                # ocena co najmniej tyle = zostaje (zwykłe sprzątanie rusza tylko poniżej 3★)
KEEP_NEWEST_EPISODES = 2          # u kanału, którego nie lubisz, zostaje tyle najnowszych odcinków
TRASH_RESERVE_BYTES = 20 * GB     # tyle musi zostać wolne na dysku kosza po przeniesieniu


# ── czas i pliki ────────────────────────────────────────────────────────────────

def parse_iso(value):
    """Epoka z tekstu ISO (także z 9 cyframi ułamka, jak w Navidrome); None, gdy się nie da."""
    if isinstance(value, (int, float)):
        return float(value)
    if not value or not isinstance(value, str):
        return None
    text = re.sub(r"(\.\d{6})\d+", r"\1", value.strip().replace("Z", "+00:00"))
    try:
        moment = datetime.fromisoformat(text)
    except ValueError:
        return None
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.timestamp()


def load_json(path, default):
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return default
    return data if isinstance(data, type(default)) else default


def save_json(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    tmp.replace(path)


# ── próbki i prognoza ───────────────────────────────────────────────────────────

def clean_samples(raw):
    """Poprawne próbki [ts, wolne, razem] z dowolnego JSON-u, posortowane."""
    out = []
    for row in raw if isinstance(raw, list) else []:
        if isinstance(row, (list, tuple)) and len(row) >= 3 and all(isinstance(x, (int, float)) for x in row[:3]):
            out.append([int(row[0]), int(row[1]), int(row[2])])
    return sorted(out)


def compact(samples, now):
    """Godzinowo przez KEEP_HOURLY_DAYS dni, starsze jako ostatnia próbka każdej doby, najwyżej KEEP_DAYS dni."""
    cut_hourly, cut_all = now - KEEP_HOURLY_DAYS * DAY, now - KEEP_DAYS * DAY
    last_of_day, recent = {}, []
    for row in clean_samples(samples):
        if row[0] < cut_all:
            continue
        if row[0] >= cut_hourly:
            recent.append(row)
        else:
            last_of_day[row[0] // DAY] = row
    return sorted(last_of_day.values()) + recent


def add_sample(samples, now, free_bytes, total_bytes):
    """Dopisuje próbkę, jeśli od poprzedniej minęło SAMPLE_GAP_S; zwraca nową, skompaktowaną listę."""
    rows = clean_samples(samples)
    if not rows or now - rows[-1][0] >= SAMPLE_GAP_S:
        rows.append([int(now), int(free_bytes), int(total_bytes)])
    return compact(rows, now)


def daily_free(samples, now, window_days=WINDOW_DAYS):
    """[(doba, wolne na koniec doby)] z ostatnich `window_days` dni (doba = epoka // 86400, UTC)."""
    first = int(now // DAY) - window_days
    by_day = {}
    for ts, free, _total in clean_samples(samples):
        if ts // DAY >= first:
            by_day[ts // DAY] = free          # ostatnia próbka doby wygrywa
    return sorted(by_day.items())


def growth(samples, now, window_days=WINDOW_DAYS, min_deltas=MIN_DELTAS):
    """Tempo przyrostu zajętego miejsca (bajty na dobę) z dobowych różnic wolnego miejsca.

    Mediana różnic (ujemne, czyli zwolnienia po sprzątaniu albo kasowaniu, liczą się jako zero, a pojedyncze skoki jednorazowych
    pobrań nie przesuwają mediany). Gdy mediana wychodzi zero, a coś jednak przybywa (np. pobrania co drugi dzień), bierzemy
    sumę bez największego skoku podzieloną przez liczbę dób. Zwraca {"state": "gathering"|"stable"|"growing", "rate", "deltas", "days"}."""
    series = daily_free(samples, now, window_days)
    deltas = []
    for (d0, f0), (d1, f1) in zip(series, series[1:]):
        if d1 > d0:
            deltas.append(max(0.0, (f0 - f1) / (d1 - d0)))
    info = {"deltas": len(deltas), "days": len(series), "window": window_days}
    if len(deltas) < min_deltas:
        return {**info, "state": "gathering", "rate": None, "need": min_deltas + 1}
    rate = statistics.median(deltas)
    if rate <= 0 and any(d > 0 for d in deltas):
        rate = (sum(deltas) - (max(deltas) if len(deltas) >= 5 else 0.0)) / len(deltas)
    state = "stable" if rate < STABLE_BYTES_PER_DAY else "growing"
    return {**info, "state": state, "rate": float(rate)}


def days_until_full(free_bytes, rate):
    if not rate or rate < STABLE_BYTES_PER_DAY or free_bytes is None:
        return None
    return max(0.0, free_bytes / rate)


# ── podział zajętego miejsca ────────────────────────────────────────────────────

def areas_by_song_id(history):
    """{id utworu w Navidrome: obszar} z historii discovera (odkrycia, listy przebojów, soundtracki gier)."""
    out = {}
    for entry in (history or {}).values():
        if not isinstance(entry, dict) or not entry.get("song_id"):
            continue
        chart = str(entry.get("chart") or "")
        out[entry["song_id"]] = "games" if chart.startswith("Soundtrack:") else "charts" if chart else "discoveries"
    return out


def area_of(song, area_by_id):
    if podcasts.is_podcast(song):
        return "podcasts"
    return area_by_id.get(song.get("id"), "other")


def size_of(song):
    try:
        return max(0, int(song.get("size") or 0))
    except (TypeError, ValueError):
        return 0


def breakdown(songs, history, now, recent_days=RECENT_DAYS):
    """{"areas": {obszar: {"bytes","files","recent_bytes","recent_files"}}, "total_bytes", "files"}; „recent” = dodane w ostatnich dniach."""
    area_by_id = areas_by_song_id(history)
    areas = {a: {"bytes": 0, "files": 0, "recent_bytes": 0, "recent_files": 0} for a in AREAS}
    cut = now - recent_days * DAY
    for song in songs or []:
        row = areas[area_of(song, area_by_id)]
        size = size_of(song)
        row["bytes"] += size
        row["files"] += 1
        created = parse_iso(song.get("createdAt"))
        if created is not None and created >= cut:
            row["recent_bytes"] += size
            row["recent_files"] += 1
    return {"areas": areas, "total_bytes": sum(a["bytes"] for a in areas.values()),
            "files": sum(a["files"] for a in areas.values())}


# ── ile trzeba zwolnić ──────────────────────────────────────────────────────────

def trigger_free_bytes(total_bytes, soft_pct, soft_gb):
    """Poniżej tylu wolnych bajtów ruszy sprzątanie (większe z: soft_pct % dysku, soft_gb GB)."""
    return max(total_bytes * soft_pct / 100.0, soft_gb * GB)


def space_need(free_bytes, total_bytes, soft_pct=12.0, soft_gb=40.0, target_pct=5.0):
    """Ile bajtów zwolnić: 0, gdy wolne ≥ progu; inaczej tyle, żeby wolne przekroczyło cel (próg + target_pct punktów procentowych)."""
    if not total_bytes or free_bytes is None:
        return 0
    if free_bytes >= trigger_free_bytes(total_bytes, soft_pct, soft_gb):
        return 0
    target = max(total_bytes * (soft_pct + target_pct) / 100.0, soft_gb * GB + total_bytes * target_pct / 100.0)
    return max(0, int(target - free_bytes))


# ── plan sprzątania ─────────────────────────────────────────────────────────────

def real_path(song, music_dir):
    base = song.get("libraryPath") or str(music_dir)
    return Path(base, song.get("path") or "")


def is_protected(song, protected_ids, now):
    """Czy utworu nie wolno ruszać (poza „zarządzaniem” obszarów): ★, ocena, odsłuchy, playlista użytkownika, świeże pobranie."""
    if song.get("starred") or int(song.get("rating") or 0) >= PROTECT_RATING:
        return True
    if int(song.get("playCount") or 0) >= PROTECT_PLAYS:
        return True
    if song.get("id") in protected_ids:
        return True
    created = parse_iso(song.get("createdAt"))
    return created is not None and now - created < PROTECT_NEW_DAYS * DAY


def _episode_ts(episode, song):
    """Kiedy odcinek trafił na dysk: createdAt z Navidrome, a gdy brak, data pobrania ze stanu podcastów."""
    created = parse_iso(song.get("createdAt")) if song else None
    if created is not None:
        return created
    return parse_iso(episode.get("fetched")) or parse_iso(episode.get("date"))


def plan_cleanup(need_bytes, songs, history, podcast_state, shows, taste_shows, protected_ids, now, music_dir,
                 unplayed_days=14, value_of=None):
    """Lista kandydatów do kosza w bezpiecznej kolejności, aż do `need_bytes`.

    Kolejność: 1) odsłuchane odcinki podcastów (największe pierwsze), 2) nieodsłuchane odcinki starsze niż `keep` dni kanału,
    3) nieodsłuchane odcinki kanałów, których nie lubisz (poza dwoma najnowszymi), 4) nieodsłuchane odkrycia, odcinki list
    przebojów i soundtracki gier starsze niż `unplayed_days` dni — najmniej wartościowe pierwsze (`value_of(wpis historii)`,
    domyślnie 0; przy remisie starsze, potem większe).
    Zwraca {"need","freed","enough","eligible","items":[{"tier","area","bytes","reason","path","song_id","kind","ref","title","artist"}]}."""
    keep = {s["name"]: int(s.get("keep") or 30) for s in shows or []}
    by_path = {unicodedata.normalize("NFC", podcasts.library_key(s)): s for s in songs or []}
    area_by_id = areas_by_song_id(history)
    history_by_id = {e["song_id"]: (key, e) for key, e in (history or {}).items()
                     if isinstance(e, dict) and e.get("song_id") and e.get("status") in ("done", "pending")}
    taken, tiers = set(), {1: [], 2: [], 3: [], 4: []}

    def eligible(song):
        return song is not None and song.get("id") not in taken and not is_protected(song, protected_ids, now)

    def add(tier, song, area, reason, sort_key, kind, ref):
        taken.add(song.get("id"))
        tiers[tier].append({"tier": tier, "area": area, "bytes": size_of(song), "reason": reason, "song_id": song.get("id"),
                            "path": str(real_path(song, music_dir)), "kind": kind, "ref": ref,
                            "title": song.get("title") or "", "artist": song.get("artist") or "", "_sort": sort_key})

    for show_name, show_state in (podcast_state or {}).items():
        episodes = [(guid, ep) for guid, ep in (show_state.get("episodes") or {}).items()
                    if isinstance(ep, dict) and ep.get("status") == "done" and ep.get("file")]
        label = ((taste_shows or {}).get(show_name) or {}).get("label")
        newest = {guid for guid, _ep in sorted(episodes, key=lambda x: str(x[1].get("date")), reverse=True)[:KEEP_NEWEST_EPISODES]}
        for guid, ep in episodes:
            song = by_path.get(unicodedata.normalize("NFC", ep["file"]))
            if song is None or not eligible(song):
                continue
            ref = {"show": show_name, "guid": guid}
            played = int(song.get("playCount") or 0) >= 1
            ts = _episode_ts(ep, song)
            age = (now - ts) / DAY if ts else 0
            if played:
                played_at = parse_iso(song.get("playDate"))
                if played_at is not None and now - played_at < PLAYED_GRACE_DAYS * DAY:
                    continue
                add(1, song, "podcasts", f"odsłuchany odcinek: {show_name}", -size_of(song), "podcast", ref)
            elif age >= keep.get(show_name, 30):
                add(2, song, "podcasts", f"nieodsłuchany od {int(age)} dni: {show_name}", -age, "podcast", ref)
            elif label == "disliked" and guid not in newest:
                add(3, song, "podcasts", f"kanał, którego nie słuchasz: {show_name}",
                    (((taste_shows or {}).get(show_name) or {}).get("score") or 0.0, -age), "podcast", ref)

    value = value_of or (lambda entry: 0.0)
    for song in songs or []:
        area = area_of(song, area_by_id)
        if area in ("podcasts", "other") or song.get("id") in taken or song.get("id") not in history_by_id:
            continue
        if int(song.get("playCount") or 0) or not eligible(song):
            continue
        key, entry = history_by_id[song["id"]]
        created = parse_iso(song.get("createdAt"))
        started = parse_iso(entry.get("date"))
        anchor = min(x for x in (created, started) if x is not None) if (created is not None or started is not None) else None
        age = (now - anchor) / DAY if anchor is not None else 0
        if age < unplayed_days:
            continue
        label = {"discoveries": "odkrycie", "charts": "z listy przebojów", "games": "soundtrack gry"}[area]
        add(4, song, area, f"nieodsłuchane {label} od {int(age)} dni", (value(entry), -age, -size_of(song)), "history", key)

    order = []
    for tier in (1, 2, 3, 4):
        order += sorted(tiers[tier], key=lambda item: item["_sort"])
    items, freed = [], 0
    eligible_bytes = sum(item["bytes"] for item in order)
    for item in order:
        if freed >= need_bytes:
            break
        items.append(item)
        freed += item["bytes"]
    for item in order:
        item.pop("_sort", None)
    return {"need": int(need_bytes), "freed": int(freed), "enough": freed >= need_bytes, "eligible": int(eligible_bytes),
            "items": items}


# ── wykonanie ───────────────────────────────────────────────────────────────────

def trash_file(path, music_dir, trash_dir):
    """Przenosi plik z biblioteki do kosza (ta sama ścieżka względna), liczy od teraz TRASH_DAYS i sprząta puste foldery."""
    path, music_dir, trash_dir = Path(path), Path(music_dir), Path(trash_dir)
    if music_dir not in path.parents or not path.is_file():
        return False
    target = trash_dir / path.relative_to(music_dir)
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists():
        target = target.with_name(f"{target.stem} (kosz {int(time.time())}){target.suffix}")
    shutil.move(str(path), str(target))
    os.utime(target)
    folder = path.parent
    while folder != music_dir and music_dir in folder.parents:
        try:
            if any(folder.iterdir()):
                break
            folder.rmdir()
        except OSError:
            break
        folder = folder.parent
    return True


def trash_room(trash_dir):
    """Ile bajtów wolnego na dysku kosza (None, gdy nie da się sprawdzić)."""
    path = Path(trash_dir)
    while not path.exists() and path != path.parent:
        path = path.parent
    try:
        return shutil.disk_usage(path).free
    except OSError:
        return None


def execute(plan, state, music_dir, trash_dir, now, log=print, reserve=TRASH_RESERVE_BYTES, mover=trash_file):
    """Przenosi kandydatów do kosza i zapisuje to w stanie (odcinek: status „deleted”, żeby się nie pobrał znowu; odkrycie:
    status „trashed”, werdykt „trash-budget” bez punktów w nauce). Zatrzymuje się, gdy na dysku kosza zostałoby mniej niż `reserve`.
    Zwraca {"moved","freed","errors","stopped"}."""
    moved, freed, errors, stopped = 0, 0, 0, None
    room = trash_room(trash_dir)
    history = state.get("history") or {}
    podcast_state = state.get("podcasts") or {}
    today = datetime.fromtimestamp(now).date().isoformat()
    for item in plan["items"]:
        if room is not None and room - freed < item["bytes"] + reserve:
            stopped = "kosz"
            log("Dysk kosza ma za mało wolnego miejsca — przerywam sprzątanie (reszta przy następnym przebiegu).")
            break
        try:
            ok = mover(item["path"], music_dir, trash_dir)
        except OSError as e:
            log(f"   Nie przeniosłem {Path(item['path']).name}: {e}")
            errors += 1
            continue
        if not ok:
            errors += 1
            continue
        moved += 1
        freed += item["bytes"]
        if item["kind"] == "podcast":
            episode = ((podcast_state.get(item["ref"]["show"]) or {}).get("episodes") or {}).get(item["ref"]["guid"])
            if isinstance(episode, dict):
                episode["status"] = "deleted"
                episode["deleted_by"] = "budget"
        else:
            entry = history.get(item["ref"])
            if isinstance(entry, dict):
                entry.update(status="trashed", verdict="trash-budget", budget_trashed=today)
    return {"moved": moved, "freed": freed, "errors": errors, "stopped": stopped}


# ── rekord dla karty stanu ──────────────────────────────────────────────────────

def build_record(now, free_bytes, total_bytes, samples, areas, cfg, autoclean=None):
    g = growth(samples, now)
    days = days_until_full(free_bytes, g.get("rate"))
    record = {"updated": int(now), "free_bytes": int(free_bytes), "total_bytes": int(total_bytes), "state": g["state"],
              "rate_bytes_per_day": g.get("rate"), "days_until_full": days, "data_days": g["days"], "need_days": g.get("need"),
              "window_days": g["window"], "autoclean": {"enabled": bool(cfg.get("autoclean")),
                                                         "trigger_free_bytes": int(trigger_free_bytes(
                                                             total_bytes, cfg.get("soft_pct", 12), cfg.get("soft_gb", 40)))}}
    if areas:
        record["areas"] = areas.get("areas")
        record["areas_at"] = areas.get("computed")
        record["recent_days"] = RECENT_DAYS
    if autoclean:
        record["autoclean"].update(autoclean)
    return record


def load_record(data_dir):
    return load_json(Path(data_dir) / BUDGET_FILE, {})


# ── cykl (jedyna część z wejściem/wyjściem; wszystko przychodzi z `ctx`) ───────

def tick(ctx, state, now=None, force=False, write=True, need_override=None):
    """Jeden przebieg: próbka miejsca, prognoza, (raz na dobę) podział na obszary, a przy małej ilości wolnego miejsca sprzątanie.
    `write=False` to podgląd: nic nie zapisuje (próbki, rekord, stan) i niczego nie przenosi.

    `ctx`: {"data_dir","music_dir","trash_dir","cfg":{autoclean,soft_pct,soft_gb,target_pct,unplayed_days,notify},
    "usage": () -> (wolne, razem) | None, "songs": () -> lista utworów Navidrome, "protected_ids": () -> zbiór id,
    "shows": () -> lista kanałów, "value_of": (wpis) -> liczba | None, "log", "notify": (temat, treść), "rescan": ()}.
    Zwraca {"record", "plan", "result"} (plan/result tylko, gdy było czego sprzątać)."""
    now = time.time() if now is None else now
    cfg, log = ctx["cfg"], ctx.get("log") or print
    usage = ctx["usage"]()
    if not usage:
        return {"record": None, "plan": None, "result": None}
    free, total = usage
    samples = add_sample(load_json(Path(ctx["data_dir"]) / SAMPLES_FILE, []), now, free, total)
    if write:
        save_json(Path(ctx["data_dir"]) / SAMPLES_FILE, samples)

    old = load_record(ctx["data_dir"])
    areas = {"areas": old.get("areas"), "computed": old.get("areas_at")} if old.get("areas") else None
    songs = None
    need = need_override if need_override is not None else space_need(
        free, total, cfg.get("soft_pct", 12), cfg.get("soft_gb", 40), cfg.get("target_pct", 5))
    stale_areas = not areas or force or now - (areas.get("computed") or 0) > DAY
    if stale_areas or (need and (cfg.get("autoclean") or need_override is not None)):
        try:
            songs = ctx["songs"]()
        except Exception as e:  # sieć/Navidrome: bez podziału i sprzątania, prognoza z próbek i tak działa
            log(f"Budżet dysku: nie pobrałem listy utworów ({e}).")
            songs = None
    if songs is not None and stale_areas:
        areas = {**breakdown(songs, state.get("history"), now), "computed": int(now)}

    plan = result = None
    autoclean_info = dict(old.get("autoclean") or {})
    autoclean_info.pop("enabled", None)
    autoclean_info.pop("trigger_free_bytes", None)
    if need and songs is not None and (cfg.get("autoclean") or need_override is not None):
        taste = (state.get("podcast_taste") or {}).get("shows") or {}
        plan = plan_cleanup(need, songs, state.get("history") or {}, state.get("podcasts") or {}, ctx["shows"](), taste,
                            ctx["protected_ids"](), now, ctx["music_dir"], cfg.get("unplayed_days", 14), ctx.get("value_of"))
        if write and plan["items"]:
            result = execute(plan, state, ctx["music_dir"], ctx["trash_dir"], now, log)
            if result["moved"]:
                try:
                    ctx["rescan"]()
                except Exception as e:
                    log(f"Budżet dysku: nie uruchomiłem skanowania Navidrome ({e}).")
                autoclean_info.update(last_run=int(now), moved=result["moved"], freed_bytes=result["freed"],
                                      note="zwolniono")
                if cfg.get("notify") and need_override is None:      # ręczne sprzątanie (--need-gb) nie dubluje się mailem
                    ctx["notify"](*cleanup_message(free, total, plan, result))
        if write and not plan["enough"] and need_override is None and cfg.get("notify"):
            # nie ma już czego bezpiecznie usunąć: jedno ostrzeżenie na dobę
            if now - autoclean_info.get("warned_at", 0) > DAY:
                autoclean_info["warned_at"] = int(now)
                ctx["notify"](*short_message(free, total, plan))
    record = build_record(now, free, total, samples, areas, cfg, autoclean_info)
    if write:
        save_json(Path(ctx["data_dir"]) / BUDGET_FILE, record)
    return {"record": record, "plan": plan, "result": result}


# ── komunikaty ──────────────────────────────────────────────────────────────────

def _gb(n):
    return f"{n / GB:.1f}".replace(".", ",") + " GB"


def cleanup_message(free, total, plan, result):
    by_tier = {}
    for item in plan["items"][:result["moved"]]:
        by_tier.setdefault(item["tier"], [0, 0])
        by_tier[item["tier"]][0] += 1
        by_tier[item["tier"]][1] += item["bytes"]
    names = {1: "odsłuchane odcinki podcastów", 2: "stare nieodsłuchane odcinki", 3: "odcinki kanałów, których nie słuchasz",
             4: "nieodsłuchane odkrycia, listy przebojów i soundtracki"}
    lines = [f"Wolne miejsce na dysku muzyki spadło do {_gb(free)} z {_gb(total)} ({free / total:.0%}), więc przeniosłem do kosza "
             f"{result['moved']} plików ({_gb(result['freed'])})."]
    lines += [f"• {names[t]}: {n} ({_gb(b)})" for t, (n, b) in sorted(by_tier.items())]
    lines += ["", "To nie jest kasowanie na stałe: pliki leżą w koszu i wrócą, jeśli ich potrzebujesz (patrz DISCOVER_TRASH_DAYS).",
              "Nie ruszam utworów z ★, ocenionych na 3+, odsłuchanych co najmniej 2 razy, z Twoich playlist ani pobranych w ostatnich 7 dniach."]
    if result.get("stopped"):
        lines.append("Dysk kosza jest prawie pełny, więc przerwałem wcześniej.")
    elif not plan["enough"]:
        lines.append("Nie ma już czego bezpiecznie usunąć, a miejsca nadal jest mało.")
    return "🧹 Zwolniłem miejsce na dysku muzyki", "\n".join(lines)


def short_message(free, total, plan):
    return ("⚠️ Dysk muzyki prawie pełny",
            f"Wolne jest tylko {_gb(free)} z {_gb(total)} ({free / total:.0%}), a nie ma już niczego, co automatycznie można bezpiecznie "
            f"usunąć (do usunięcia kwalifikuje się {_gb(plan['eligible'] if plan else 0)}). Zrób miejsce ręcznie albo zmniejsz liczbę "
            "pobieranych podcastów i list przebojów.")


def describe_plan(plan, limit=15):
    """Tekst dla `--disk-budget`: co by zostało przeniesione do kosza."""
    if not plan:
        return ["Nic do zrobienia."]
    lines = [f"Do zwolnienia: {_gb(plan['need'])}; kwalifikuje się {_gb(plan['eligible'])}; plan zwalnia {_gb(plan['freed'])}"
             + ("" if plan["enough"] else " (za mało — nie ma więcej bezpiecznych kandydatów)") + "."]
    tiers = {}
    for item in plan["items"]:
        tiers.setdefault(item["tier"], [0, 0])
        tiers[item["tier"]][0] += 1
        tiers[item["tier"]][1] += item["bytes"]
    names = {1: "odsłuchane odcinki podcastów", 2: "stare nieodsłuchane odcinki", 3: "kanały, których nie słuchasz",
             4: "nieodsłuchane odkrycia / listy / gry"}
    lines += [f"  [{t}] {names[t]}: {n} plików, {_gb(b)}" for t, (n, b) in sorted(tiers.items())]
    for item in plan["items"][:limit]:
        who = f"{item['artist']} — {item['title']}".strip(" —")
        lines.append(f"    {item['bytes'] / 1024 ** 2:7.0f} MB  {item['reason']}  ({who[:60]})")
    if len(plan["items"]) > limit:
        lines.append(f"    … i {len(plan['items']) - limit} kolejnych")
    return lines
