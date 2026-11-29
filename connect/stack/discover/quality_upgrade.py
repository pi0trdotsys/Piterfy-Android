"""Automatyczny „upgrade jakości”: utwory, które lubisz i grasz najczęściej, a leżą w bibliotece w słabej jakości (MP3 do 160 kb/s,
fałszywe FLAC-i i podbite MP3 z analizy widma w beets/spectrum.py), dostają lepszą wersję z Soulseek.

Moduł jest czysty (bez sieci, dysku i zegara — wszystko wstrzykiwane), żeby dało się go testować:
  • `plan` — które utwory i w jakiej kolejności (wartość = jak bardzo je lubisz × jak słaba jest dzisiejsza kopia),
  • `filter_options` — które pliki z wyników Soulseek są ściśle lepsze od dzisiejszego i pasują długością,
  • `verify_new` / `find_new_song` — czy pobrany plik to ten utwór i naprawdę lepszy,
  • `swap` — bezpieczna podmiana: najpierw przenosimy gwiazdkę, ocenę i miejsce w playlistach na nowy plik, a dopiero potem
    STARY plik idzie do kosza (nigdy nie kasujemy); gdy cokolwiek się nie uda, nowy plik idzie do kosza, a stary zostaje.

Co NIE przechodzi na nowy plik: liczba odsłuchań (Navidrome liczy ją per plik, a jedyna droga do jej zwiększenia to `scrobble`,
który powielałby wpisy w Last.fm). Gwiazdka i ocena zostają, a stare odsłuchania zapisujemy w historii odkrycia (`carried_plays`).
"""

import math
import re
from datetime import datetime, timedelta, timezone
from pathlib import Path

LOSSLESS = {"flac", "alac", "wav", "aiff", "aif", "ape", "wv", "tta", "wavpack"}
BAD = {"fake", "transcoded"}      # werdykty spectrum.py, które oznaczają kłamstwo o jakości
LOW_KBPS = 160                    # lossy do tylu kb/s to „słaba” kopia
TARGET_KBPS = 224                 # po upgradzie lossy ma mieć co najmniej tyle (MP3 V0 / 256 / 320)
MIN_GAIN_KBPS = 64                # i co najmniej o tyle więcej niż dziś
LOSSLESS_SCORE = 1000
MAX_TRIES = 3                     # tyle prób na jeden utwór, potem zostaje, jak jest
LEN_TOLERANCE = 3.0               # sekundy różnicy długości pliku z Soulseek względem tego, co masz
DEFAULT_RETRY_DAYS = {"notfound": 30, "failed": 14, "bad-download": 14, "aborted": 7, "no-import": 3, "replaced": 180}
STATE_KEY = "quality_upgrade"
KEEP_DAYS = 400
KEEP_MAX = 600


# ── ustawienia ───────────────────────────────────────────────────────────────

def config(env, formats=None):
    """Ustawienia z środowiska: enabled (domyślnie WYŁĄCZONE), per_run, min_plays, lossless, notify, hour, timeout_s."""
    def number(name, default):
        try:
            return float(env.get(name, default))
        except (TypeError, ValueError):
            return float(default)
    return {"enabled": number("DISCOVER_UPGRADE", 0) > 0, "per_run": max(1, int(number("DISCOVER_UPGRADE_PER_RUN", 3))),
            "min_plays": max(1, int(number("DISCOVER_UPGRADE_MIN_PLAYS", 3))),
            "lossless": number("DISCOVER_UPGRADE_LOSSLESS", 0) > 0, "notify": number("DISCOVER_UPGRADE_NOTIFY", 1) > 0,
            "hour": int(number("DISCOVER_UPGRADE_HOUR", 2)) % 24, "timeout_s": int(number("DISCOVER_UPGRADE_TIMEOUT_MIN", 30) * 60),
            "formats": [f for f in (formats or ["flac", "mp3"])], "retry_days": dict(DEFAULT_RETRY_DAYS), "len_tol": LEN_TOLERANCE}


# ── jakość pliku ─────────────────────────────────────────────────────────────

def suffix_of(song):
    ext = (song.get("suffix") or "").strip().lower().lstrip(".")
    if not ext:
        ext = Path(str(song.get("path") or "")).suffix.lower().lstrip(".")
    return ext


def to_int(value, default=0):
    try:
        return int(float(value))
    except (TypeError, ValueError):
        return default


def score(ext, kbps):
    """Porównywalna „jakość”: bezstratne 1000, stratne = bitrate (nieznany bitrate to 0, czyli nie da się go zweryfikować)."""
    if (ext or "").lower() in LOSSLESS:
        return LOSSLESS_SCORE
    return min(max(to_int(kbps), 0), 320)


def effective(song, spec):
    """Prawdziwa jakość kopii: {"ext", "kbps", "lossless", "fake", "score", "verdict"}. Fałszywy FLAC albo podbite MP3 liczy się jako
    stratne o bitrate źródła z analizy widma (spectrum.py: `source_kbps`)."""
    spec = spec if isinstance(spec, dict) else {}
    ext = suffix_of(song)
    kbps = to_int(song.get("bitRate")) or to_int(spec.get("kbps"))
    verdict = spec.get("verdict")
    if verdict in BAD:
        source = to_int(spec.get("source_kbps")) or (kbps if ext not in LOSSLESS else 160)
        return {"ext": ext, "kbps": source, "lossless": False, "fake": True, "score": min(source, 320), "verdict": verdict}
    lossless = ext in LOSSLESS
    return {"ext": ext, "kbps": kbps, "lossless": lossless, "fake": False, "score": score(ext, kbps), "verdict": verdict}


def care(song, min_plays):
    """(czy dbasz o ten utwór, waga): ★ = 3, ocena 4–5 = 2–3, odsłuchania = log(1 + n). Dbasz, gdy jest ★, ocena ≥ 4 albo ≥ min_plays."""
    plays = to_int(song.get("playCount"))
    rating = to_int(song.get("rating") or song.get("userRating"))
    starred = bool(song.get("starred"))
    weight = (3.0 if starred else 0.0) + (rating - 2.0 if rating >= 4 else 0.0) + math.log1p(plays)
    return (starred or rating >= 4 or plays >= min_plays), weight


def classify(song, spec, cfg):
    """None albo {"tier", "reason", "need", "eff", "gap"} — czy kopia jest za słaba i czego szukamy."""
    eff = effective(song, spec)
    kbps = eff["kbps"]
    lossless_first = bool(cfg.get("formats")) and cfg["formats"][0] in LOSSLESS
    if eff["fake"]:
        cutoff = to_int((spec or {}).get("cutoff"))
        tier = "fake"
        shown = f"{eff['ext'].upper()}, ale pasmo kończy się na ok. {cutoff / 1000:.1f} kHz — jak MP3 ~{kbps} kb/s" if cutoff else \
            f"{eff['ext'].upper()}, ale brzmi jak MP3 ~{kbps} kb/s"
        need = max(TARGET_KBPS, eff["score"] + MIN_GAIN_KBPS)
        gap = min(1.5, max(0.1, (TARGET_KBPS - eff["score"]) / TARGET_KBPS) + 0.5)   # +0.5: to miało być bezstratne
    elif not eff["lossless"] and 0 < kbps <= LOW_KBPS:
        tier, shown = "lowbit", f"{eff['ext'].upper()} {kbps} kb/s"
        need = max(TARGET_KBPS, eff["score"] + MIN_GAIN_KBPS)
        gap = min(1.5, max(0.1, (TARGET_KBPS - eff["score"]) / TARGET_KBPS))
    elif not eff["lossless"] and cfg.get("lossless") and lossless_first and eff["ext"]:
        tier, shown = "lossless", f"{eff['ext'].upper()} {kbps} kb/s, a preferowany jest {cfg['formats'][0].upper()}"
        need, gap = LOSSLESS_SCORE, 0.2
    else:
        return None
    return {"tier": tier, "reason": shown, "need": need, "eff": eff, "gap": round(gap, 3)}


def relative_path(song, music_dir):
    """Ścieżka pliku względem biblioteki (klucz w spectrum.json) albo None, gdy plik leży poza biblioteką."""
    base = song.get("libraryPath") or str(music_dir)
    raw = str(song.get("path") or "")
    if not raw:
        return None
    full = Path(raw) if raw.startswith("/") else Path(base) / raw
    try:
        return full.relative_to(Path(music_dir)).as_posix()
    except ValueError:
        return None


# ── próby i plan ─────────────────────────────────────────────────────────────

def parse_when(value):
    if isinstance(value, datetime):
        return value if value.tzinfo else value.replace(tzinfo=timezone.utc)
    try:
        moment = datetime.fromisoformat(re.sub(r"(\.\d{6})\d+", r"\1", str(value)).replace("Z", "+00:00"))
    except (TypeError, ValueError):
        return None
    return moment if moment.tzinfo else moment.replace(tzinfo=timezone.utc)


def blocked(entry, tier, now, cfg):
    """Czy ten utwór czeka jeszcze po poprzedniej próbie (i ile prób już było)."""
    if not isinstance(entry, dict):
        return False
    if to_int(entry.get("tries")) >= MAX_TRIES:
        return True
    when = parse_when(entry.get("date"))
    if when is None:
        return False
    outcome = entry.get("outcome")
    days = (cfg.get("retry_days") or DEFAULT_RETRY_DAYS).get(outcome, 30)
    if outcome == "replaced" and tier == "fake":
        days = 7        # nowy plik dalej wygląda na fałszywy: szybciej szukamy innego (u innego użytkownika)
    return (now - when) < timedelta(days=days)


LIKED_PLAYS = 3   # tak samo jak w review_discoveries: od tylu odsłuchań odkrycie liczy się jako polubione


def plan(songs, spectrum, attempts, now, cfg, music_dir, is_podcast, key_of, artist_of, limit=None, managed=()):
    """`managed`: id utworów z obszarów zarządzanych przez discover (odkrycia, listy przebojów, gry) — te rozważamy tylko, gdy są naprawdę
    polubione (★, ocena ≥ 4 albo ≥ 3 odsłuchań), bo nieodsłuchane i tak idą do kosza. Kandydaci na upgrade, od najcenniejszego: [{"id", "key", "artist", "title", "album", "path", "duration", "tier", "reason",
    "need", "eff", "care", "value", "starred", "rating", "plays", "avoid_users", "prefer_lossy", "tries"}]."""
    attempts = attempts if isinstance(attempts, dict) else {}
    spectrum = spectrum if isinstance(spectrum, dict) else {}
    out = []
    for song in songs or []:
        if not isinstance(song, dict) or not song.get("id") or is_podcast(song):
            continue
        rel = relative_path(song, music_dir)
        if rel is None:
            continue                                      # tylko pliki w bibliotece
        ok, weight = care(song, cfg["min_plays"])
        if not ok:
            continue
        if song["id"] in managed and not (song.get("starred") or to_int(song.get("rating") or song.get("userRating")) >= 4
                                          or to_int(song.get("playCount")) >= LIKED_PLAYS):
            continue
        verdict = classify(song, spectrum.get(rel), cfg)
        if not verdict:
            continue
        artist, title = artist_of(song), song.get("title") or ""
        if not artist or not title:
            continue
        key = key_of(artist, title)
        entry = attempts.get(key)
        if blocked(entry, verdict["tier"], now, cfg):
            continue
        tries = to_int((entry or {}).get("tries"))
        bad = [u for u in ((entry or {}).get("bad_users") or []) if u]
        out.append({"id": song["id"], "key": key, "artist": artist, "title": title, "album": song.get("album") or "", "path": rel,
                    "duration": float(song.get("duration") or 0), "tier": verdict["tier"], "reason": verdict["reason"],
                    "need": verdict["need"], "eff": verdict["eff"], "care": round(weight, 2),
                    "value": round(weight * verdict["gap"], 3), "starred": bool(song.get("starred")),
                    "rating": to_int(song.get("rating") or song.get("userRating")), "plays": to_int(song.get("playCount")),
                    "avoid_users": bad, "prefer_lossy": bool(entry and entry.get("outcome") in ("replaced", "bad-download") and tries),
                    "tries": tries})
    out.sort(key=lambda c: (-c["value"], c["key"]))
    # jeden utwór tylko raz (ten sam utwór na kilku albumach): bierzemy najcenniejszy egzemplarz
    seen, unique = set(), []
    for cand in out:
        if cand["key"] in seen:
            continue
        seen.add(cand["key"])
        unique.append(cand)
    return unique[:limit] if limit else unique


# ── wyniki z Soulseek ────────────────────────────────────────────────────────

def option_kbps(option):
    """Bitrate pliku z wyników Soulseek: podany albo oszacowany z rozmiaru i długości (stratne bez żadnej z tych danych: 0)."""
    kbps = to_int(option.get("bitrate"))
    if kbps:
        return kbps
    size, length = to_int(option.get("size")), float(option.get("length") or 0)
    return int(size * 8 / length / 1000) if size and length > 30 else 0


def option_score(option):
    return score(option.get("ext"), option_kbps(option))


def filter_options(options, cand, cfg):
    """Pliki ściśle lepsze od dzisiejszej kopii i pasujące długością, od najlepszego. Opcje to wynik `file_options` z discover.py
    (user, file, size, ext, rank, bitrate, length). Pierwszy upgrade woli bezstratne; po złej kopii (`prefer_lossy`) bierzemy
    wysokie stratne, bo ten sam fałszywy FLAC krąży u wielu osób."""
    tol = float(cfg.get("len_tol") or LEN_TOLERANCE)
    avoid = set(cand.get("avoid_users") or ())
    keep = []
    for option in options or []:
        if option.get("user") in avoid:
            continue
        value = option_score(option)
        if value < cand["need"] or (cand["tier"] == "lossless" and value < LOSSLESS_SCORE):
            continue
        length = float(option.get("length") or 0)
        if cand.get("duration") and length and abs(length - cand["duration"]) > tol:
            continue
        keep.append({**option, "new_score": value})
    lossy_first = bool(cand.get("prefer_lossy"))

    def order(option):
        lossless = option["new_score"] >= LOSSLESS_SCORE
        priority = 0 if lossless != lossy_first else 1          # domyślnie bezstratne pierwsze, po złej kopii stratne
        return (priority, 0 if lossless else -option["new_score"], tuple(option.get("rank") or ()))
    keep.sort(key=order)
    return keep


# ── weryfikacja nowego pliku ─────────────────────────────────────────────────

def verify_new(new, cand, cfg):
    """(ok, powód): nowy utwór z Navidrome (po skanie) jest lepszy, ma tę samą długość i wiarygodny rozmiar."""
    ext, kbps = suffix_of(new), to_int(new.get("bitRate"))
    value = score(ext, kbps)
    if cand["tier"] == "lossless" and value < LOSSLESS_SCORE:
        return False, f"nowy plik to {ext} {kbps} kb/s, a miało być bezstratne"
    if value < cand["need"]:
        return False, f"nowy plik ({ext} {kbps} kb/s) nie jest wystarczająco lepszy (potrzeba ≥ {cand['need']})"
    duration = float(new.get("duration") or 0)
    if cand.get("duration") and duration and abs(duration - cand["duration"]) > float(cfg.get("len_tol") or LEN_TOLERANCE):
        return False, f"inna długość: {duration:.0f} s zamiast {cand['duration']:.0f} s"
    size = to_int(new.get("size"))
    if duration and size:
        floor = 25_000 if ext in LOSSLESS else 0.5 * kbps * 125
        if size < floor * duration:
            return False, f"podejrzanie mały plik ({size // 1024} KB na {duration:.0f} s)"
    elif not size:
        return False, "Navidrome nie zna rozmiaru nowego pliku"
    return True, "ok"


def find_new_song(songs, old, since, same_track, is_podcast=lambda s: False, known_ids=()):
    """Nowy egzemplarz tego samego utworu: taki, którego id nie było w bibliotece przed partią (`known_ids`) albo który dodano po `since`
    (datetime). Wybieramy najlepszy jakościowo, a przy remisie najświeższy."""
    best = None
    for song in songs or []:
        if not isinstance(song, dict) or song.get("id") in (None, old.get("id")) or is_podcast(song) or not same_track(song, old):
            continue
        created = parse_when(song.get("createdAt"))
        fresh = song.get("id") not in known_ids if known_ids else False
        if not fresh and (created is None or created < since):
            continue
        rank = (score(suffix_of(song), song.get("bitRate")), created or since)
        if best is None or rank > best[0]:
            best = (rank, song)
    return best[1] if best else None


# ── playlisty ────────────────────────────────────────────────────────────────

def playlist_updates(playlists, old_id, new_id):
    """Playlisty z `old_id` z tym samym układem po podmianie na `new_id`: [{"id", "name", "before", "after"}] (tylko Twoje)."""
    updates = []
    for playlist in playlists or []:
        ids = list(playlist.get("ids") or [])
        if old_id not in ids or not playlist.get("mine", True):
            continue
        after, seen = [], False
        for song_id in ids:
            if song_id == old_id:
                if new_id in after or seen:        # nowy już jest na liście: bez duplikatu
                    continue
                after.append(new_id)
                seen = True
            elif song_id == new_id and not seen:
                after.append(song_id)
                seen = True
            else:
                after.append(song_id)
        updates.append({"id": playlist["id"], "name": playlist.get("name") or "", "before": ids, "after": after})
    return updates


# ── bezpieczna podmiana ──────────────────────────────────────────────────────

def swap(ctx, old, new, cand):
    """Przenosi gwiazdkę, ocenę i miejsce w playlistach ze starego pliku na nowy, a potem STARY plik wrzuca do kosza.
    `ctx`: star(id), set_rating(id, rating), playlists() → [{"id","name","ids","mine"}], set_playlist(id, ids), trash(song_id) → bool,
    log(msg). Zwraca {"ok": bool, "outcome": "replaced"|"annotations-failed"|"trash-failed", ...}. Gdy coś pójdzie źle,
    cofa zmiany w playlistach i wrzuca do kosza NOWY plik; stary zostaje nietknięty."""
    done = []                                   # co już zmieniliśmy (do wycofania)
    log = ctx.get("log", lambda m: None)

    def rollback(reason):
        for update in reversed(done):
            try:
                ctx["set_playlist"](update["id"], update["before"])
            except Exception as e:              # noqa: BLE001 — wycofanie ma się próbować dalej
                log(f"   Nie wycofałem playlisty „{update['name']}”: {e}")
        try:
            ctx["trash"](new["id"])
        except Exception as e:                  # noqa: BLE001
            log(f"   Nie przeniosłem nowego pliku do kosza: {e}")
        return {"ok": False, "outcome": "annotations-failed", "error": reason}

    try:
        if old.get("starred"):
            ctx["star"](new["id"])
        rating = to_int(old.get("rating") or old.get("userRating"))
        if rating:
            ctx["set_rating"](new["id"], rating)
        updates = playlist_updates(ctx["playlists"](), old["id"], new["id"])
        for update in updates:
            ctx["set_playlist"](update["id"], update["after"])
            done.append(update)
    except Exception as e:                      # noqa: BLE001 — każdy błąd = nic nie zmieniamy na stałe
        return rollback(str(e))
    try:
        moved = ctx["trash"](old["id"])
    except Exception as e:                      # noqa: BLE001
        moved, error = False, str(e)
    else:
        error = "stary plik nie przeniósł się do kosza"
    if not moved:
        # stary plik nie poszedł do kosza: wycofujemy playlisty i usuwamy nowy, żeby nie było dwóch kopii
        result = rollback(error)
        result["outcome"] = "trash-failed"
        return result
    return {"ok": True, "outcome": "replaced", "playlists": [u["name"] for u in done]}


# ── stan prób ────────────────────────────────────────────────────────────────

def record(state, key, outcome, now, **info):
    """Zapisuje wynik próby w `state['quality_upgrade']`."""
    table = state.setdefault(STATE_KEY, {})
    entry = table.get(key) if isinstance(table.get(key), dict) else {}
    bad = [u for u in (entry.get("bad_users") or []) if u]
    for user in info.pop("bad_users", None) or []:
        if user and user not in bad:
            bad.append(user)
    table[key] = {"first": entry.get("first") or now.isoformat(timespec="seconds"), "date": now.isoformat(timespec="seconds"),
                  "outcome": outcome, "tries": to_int(entry.get("tries")) + 1, "bad_users": bad[-6:], **info}
    return table[key]


def prune(state, now):
    table = state.get(STATE_KEY)
    if not isinstance(table, dict):
        return
    for key in list(table):
        when = parse_when((table[key] or {}).get("date")) if isinstance(table[key], dict) else None
        if when is None or now - when > timedelta(days=KEEP_DAYS):
            del table[key]
    if len(table) > KEEP_MAX:
        for key in sorted(table, key=lambda k: table[k].get("date") or "")[:len(table) - KEEP_MAX]:
            del table[key]


WINDOW_HOURS = 6


def due(state, now_ts, hour, current_hour, interval_s=20 * 3600):
    """Raz na dobę w nocnym oknie (od `hour` przez 6 godzin), zanim ruszy zwykłe odkrywanie i zanim wstaniesz słuchać."""
    in_window = (current_hour - hour) % 24 < WINDOW_HOURS
    return in_window and now_ts - float(state.get("quality_upgrade_checked") or 0) >= interval_s


# ── opis dla CLI i powiadomień ───────────────────────────────────────────────

def describe(cand):
    care_bits = []
    if cand["starred"]:
        care_bits.append("★")
    if cand["rating"] >= 4:
        care_bits.append(f"{cand['rating']}★ ocena")
    if cand["plays"]:
        care_bits.append(f"{cand['plays']}× grane")
    goal = "bezstratne" if cand["need"] >= LOSSLESS_SCORE else f"≥ {cand['need']} kb/s albo bezstratne"
    return (f"{cand['artist']} — {cand['title']}: {cand['reason']}; szukam: {goal}; "
            f"wartość {cand['value']:.2f} ({', '.join(care_bits) or 'brak sygnału'})" + (f"; próba {cand['tries'] + 1}/{MAX_TRIES}" if cand["tries"] else ""))


def summary(results):
    """Treść powiadomienia: co podmieniono i co się nie udało."""
    done = [r for r in results if r.get("outcome") == "replaced"]
    other = [r for r in results if r.get("outcome") != "replaced"]
    lines = []
    for r in done:
        lines.append(f"✅ {r['artist']} — {r['title']}: {r['before']} → {r['after']}")
    for r in other:
        lines.append(f"• {r['artist']} — {r['title']}: {OUTCOME_TEXT.get(r.get('outcome'), r.get('outcome'))}")
    if done:
        lines += ["", "Stare pliki leżą w koszu (wrócą w ciągu DISCOVER_TRASH_DAYS). Gwiazdka, ocena i playlisty przeszły na nowe; "
                      "licznik odsłuchań zaczyna od zera."]
    return lines


OUTCOME_TEXT = {"replaced": "podmienione", "notfound": "nie znalazłem lepszej wersji w Soulseek", "failed": "pobranie się nie udało",
                "bad-download": "pobrany plik nie przeszedł kontroli", "no-import": "plik nie dotarł do biblioteki (beets)",
                "annotations-failed": "nie udało się przenieść gwiazdki/oceny/playlist — zostaje stary plik",
                "trash-failed": "nie przeniosłem starego pliku do kosza — zostaje stary plik", "aborted": "przerwane"}
