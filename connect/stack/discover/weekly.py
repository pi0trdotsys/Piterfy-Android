"""Tygodniowe podsumowanie Piterfy: czego discover się nauczył i co przyniósł ostatni tydzień.

`build_weekly` składa JSON do `stats.json` (`server.weekly`, karta „Tydzień” w Statystykach strony i aplikacji), a `render_*`
zamieniają go na mail (temat, tekst, HTML) i wiadomość na Telegram. Moduł jest czysty: stan, czas, dysk i listy kanałów dostaje
z argumentów, więc da się go testować bez sieci i zegara.

Kształt `server.weekly` (klienci na nim polegają):
  {"generated": "2026-11-28T08:00+01:00", "period_days": 7,
   "discoveries": {"added": 12, "liked": 3, "trashed": 1, "pending": 2},
   "learned": {"top_sources": [{"name": "taco hemingway", "factor": 1.23, "n": 19}], "weak_sources": [...],
               "top_tags": [{"name": "pop rap", "factor": 1.16, "n": 7}], "weak_tags": [...],
               "familiar_share": 0.3, "mature": 289},
   "podcasts": {"trials": [{"name": "Easy Dutch", "status": "trial", "days_left": 9}], "kept": 1, "dropped": 0},
   "chart": {"name": "Top 100 Polska", "matched": 178, "total": 1000, "added_week": 14},      (null, gdy nie ma list)
   "disk": {"free_gb": 165.7, "forecast_days": 240},                                          (forecast_days: null bez prognozy)
   "updates": [{"name": "navidrome", "current": "0.64.0", "latest": "0.65.1", "kind": "minor"}]}   (opcjonalny: tylko gdy
                                   sprawdzono kontenery; [] = wszystko aktualne; kind: major|minor|patch|digest)

„Polubione” i „wyrzucone” to rozstrzygnięcia z ostatniego tygodnia: gdy jest migawka z poprzedniego podsumowania
(`state['weekly_snapshot']`, zapisuje ją wysyłka maila), liczymy różnicę sum; bez niej liczą się odkrycia dodane w tym tygodniu,
które już mają werdykt. `dropped` (podcasty) liczy się tak samo względem migawki, a bez niej to wszystkie zablokowane kanały.
"""

from datetime import datetime
from html import escape

import discovery_learn

PERIOD_DAYS = 7
SNAPSHOT_MAX_DAYS = 14          # starsza migawka nie jest już „poprzednim tygodniem”
ADDED_STATUSES = ("done", "pending", "trashed")
GOT = ("done", "pending")
TOP_N = 3
NAME_LIMIT = 60


def num(value, default=None):
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else default


def as_dict(value):
    return value if isinstance(value, dict) else {}


def parse_day(value):
    try:
        return datetime.fromisoformat(str(value)).date()
    except (TypeError, ValueError):
        return None


def days_between(today, value):
    day = parse_day(value)
    return (today - day).days if day else None


def discoveries_of(history):
    return [e for e in as_dict(history).values() if isinstance(e, dict) and not e.get("chart")]


def counts(history):
    """Sumy do migawki: polubione i wyrzucone odkrycia (bez list przebojów) w całej historii."""
    rows = discoveries_of(history)
    return {"liked": sum(e.get("verdict") == "liked" for e in rows), "trashed": sum(e.get("status") == "trashed" for e in rows)}


def snapshot(state, now, blocklist=None):
    """Migawka sum na koniec podsumowania (zapisuje ją wysyłka maila, żeby kolejne liczyło różnicę)."""
    return {"at": now.isoformat(timespec="seconds"), **counts(as_dict(state).get("history")),
            "dropped": len(as_dict(blocklist).get("names") or [])}


def usable_snapshot(state, today):
    snap = as_dict(as_dict(state).get("weekly_snapshot"))
    age = days_between(today, snap.get("at"))
    if age is None or age < 0 or age > SNAPSHOT_MAX_DAYS:
        return None
    return snap


def week_discoveries(state, today):
    history = as_dict(state).get("history")
    rows = discoveries_of(history)
    window = [e for e in rows if (d := days_between(today, e.get("date"))) is not None and 0 <= d < PERIOD_DAYS]
    now_counts, snap = counts(history), usable_snapshot(state, today)
    if snap and num(snap.get("liked")) is not None and num(snap.get("trashed")) is not None \
            and now_counts["liked"] >= snap["liked"] and now_counts["trashed"] >= snap["trashed"]:
        liked, trashed = now_counts["liked"] - snap["liked"], now_counts["trashed"] - snap["trashed"]
    else:
        liked = sum(e.get("verdict") == "liked" for e in window)
        trashed = sum(e.get("status") == "trashed" for e in window)
    return {"added": sum(e.get("status") in ADDED_STATUSES for e in window), "liked": liked, "trashed": trashed,
            "pending": sum(e.get("status") == "pending" for e in rows)}


def display_names(history):
    """Złożony klucz wzoru (małe litery, bez ogonków) → jego zapis z historii (najnowszy)."""
    names = {}
    ordered = sorted((e for e in discoveries_of(history) if e.get("via")), key=lambda e: str(e.get("date")))
    for entry in ordered:
        names[discovery_learn.fold(entry["via"])] = " ".join(str(entry["via"]).split())[:NAME_LIMIT]
    return names


def ranked(rows, names, positive, limit=TOP_N):
    """Pozycje {name, factor, n} z wyuczonych czynników: dodatnie (factor > 1) malejąco albo ujemne (< 1) rosnąco."""
    picked = [(key, row) for key, row in rows.items() if (row["factor"] > 1.0 if positive else row["factor"] < 1.0)]
    picked.sort(key=lambda kv: (-kv[1]["factor"] if positive else kv[1]["factor"], -kv[1]["n"], kv[0]))
    return [{"name": names.get(key, key), "factor": round(row["factor"], 2), "n": row["n"]} for key, row in picked[:limit]]


def learned_of(state, learner, today, artist_key=None):
    state = as_dict(state)
    if learner is None:
        learner = discovery_learn.build(as_dict(state.get("history")), as_dict(state.get("artist_tags")), today, artist_key)
    empty = {"top_sources": [], "weak_sources": [], "top_tags": [], "weak_tags": []}
    out = dict(empty, familiar_share=None, mature=int(getattr(learner, "total", 0) or 0))
    share = num(getattr(learner, "share", None))
    out["familiar_share"] = round(share, 2) if share is not None else None
    if getattr(learner, "ready", False):
        names = display_names(state.get("history"))
        out["top_sources"] = ranked(learner.via, names, True)
        out["weak_sources"] = ranked(learner.via, names, False)
        out["top_tags"] = ranked(learner.tags, {}, True)
        out["weak_tags"] = ranked(learner.tags, {}, False)
    return out


def podcasts_of(auto, blocklist, snap, today, trial_days):
    trials, kept = [], 0
    for show in as_dict(auto).get("shows") or []:
        if not isinstance(show, dict) or not show.get("name"):
            continue
        if show.get("status") == "kept":
            kept += 1
            continue
        age = days_between(today, show.get("added"))
        trials.append({"name": str(show["name"]), "status": "trial",
                       "days_left": max(0, trial_days - age) if age is not None else trial_days})
    blocked = len(as_dict(blocklist).get("names") or [])
    dropped = blocked
    if snap and num(snap.get("dropped")) is not None and blocked >= snap["dropped"]:
        dropped = blocked - int(snap["dropped"])
    return {"trials": trials, "kept": kept, "dropped": dropped}


def chart_of(state, today):
    state = as_dict(state)
    best = None
    for name, record in as_dict(state.get("charts")).items():
        record = as_dict(record)
        if record.get("removed") or num(record.get("total")) is None:
            continue
        if best is None or record["total"] > best[1]["total"]:
            best = (name, record)
    if best is None:
        return None
    name, record = best
    added = sum(1 for e in as_dict(state.get("history")).values()
                if isinstance(e, dict) and e.get("chart") == name and e.get("status") in GOT
                and (d := days_between(today, e.get("date"))) is not None and 0 <= d < PERIOD_DAYS)
    return {"name": name, "matched": int(num(record.get("matched"), 0)), "total": int(record["total"]), "added_week": added}


def forecast_days(value):
    """Prognoza „dysk pełny za N dni” z `state['disk_forecast']` (liczba albo słownik) — czytana ostrożnie; None, gdy jej nie ma."""
    if isinstance(value, dict):
        for key in ("days_until_full", "forecast_days", "days", "days_left", "days_to_full"):
            if num(value.get(key)) is not None:
                return int(value[key])
        return None
    number = num(value)
    return int(number) if number is not None and number >= 0 else None


def disk_of(state, disk):
    disk = as_dict(disk)
    free = num(disk.get("free_gb"))
    if free is None and num(disk.get("free")) is not None:
        free = disk["free"] / 1024 ** 3
    return {"free_gb": round(free, 1) if free is not None else None, "forecast_days": forecast_days(as_dict(state).get("disk_forecast"))}


def updates_of(state):
    """Aktualizacje kontenerów z ostatniego sprawdzenia (`state['containers_check']`, containers.py): lista
    [{"name","current","latest","kind"}] (może być pusta = wszystko aktualne) albo None, gdy nie sprawdzano."""
    check = as_dict(as_dict(state).get("containers_check"))
    rows = check.get("updates")
    if not isinstance(rows, list) or not check.get("checked"):
        return None
    out = []
    for row in rows:
        row = as_dict(row)
        if row.get("name"):
            out.append({"name": str(row["name"]), "current": row.get("current"), "latest": row.get("latest"), "kind": row.get("kind")})
    return out


def build_weekly(state, now, disk=None, learner=None, auto=None, blocklist=None, artist_key=None, trial_days=21):
    state = as_dict(state)
    today = now.date() if isinstance(now, datetime) else now
    data = {"generated": now.isoformat(timespec="minutes") if isinstance(now, datetime) else str(now),
            "period_days": PERIOD_DAYS,
            "discoveries": week_discoveries(state, today),
            "learned": learned_of(state, learner, today, artist_key),
            "podcasts": podcasts_of(auto, blocklist, usable_snapshot(state, today), today, trial_days),
            "chart": chart_of(state, today),
            "disk": disk_of(state, disk)}
    updates = updates_of(state)
    if updates is not None:       # klucz „updates” jest dodatkowy: bez sprawdzenia kontenerów kontrakt zostaje bez zmian
        data["updates"] = updates
    return data


def load_podcast_files(auto_path, block_path):
    """(auto, blocklist) z plików DATA_DIR; brakujący albo uszkodzony plik daje puste dane."""
    import podcast_taste
    return podcast_taste.load_auto(auto_path), podcast_taste.load_block(block_path)


# ── treść maila i Telegrama ──

def plural(n, one, few, many):
    n = abs(int(n))
    if n == 1:
        return one
    return few if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14 else many


def factors(rows):
    return ", ".join(f"{r['name']} ×{r['factor']:.2f}" for r in rows)


def subject(data):
    d = data["discoveries"]
    return f"📊 Piterfy: Twój tydzień z muzyką — {d['added']} {plural(d['added'], 'nowy utwór', 'nowe utwory', 'nowych utworów')}, " \
           f"{d['liked']} {plural(d['liked'], 'polubiony', 'polubione', 'polubionych')}"


def sections(data):
    """[(tytuł, [linie])] — wspólne dla tekstu i HTML-a."""
    d, learned, pod = data["discoveries"], data["learned"], data["podcasts"]
    out = [("Odkrycia", [f"{d['added']} nowych utworów w ostatnich {data['period_days']} dniach, "
                          f"{d['liked']} polubionych, {d['trashed']} wyrzuconych do kosza; {d['pending']} czeka na pobranie."])]
    lines = []
    if learned["top_sources"] or learned["weak_sources"] or learned["top_tags"] or learned["weak_tags"]:
        if learned["top_sources"]:
            lines.append("Wzory, które trafiają: " + factors(learned["top_sources"]))
        if learned["weak_sources"]:
            lines.append("Wzory, które chybiają: " + factors(learned["weak_sources"]))
        if learned["top_tags"]:
            lines.append("Gatunki, które pasują: " + factors(learned["top_tags"]))
        if learned["weak_tags"]:
            lines.append("Gatunki, które nie pasują: " + factors(learned["weak_tags"]))
    else:
        lines.append(f"Jeszcze za mało rozstrzygniętych odkryć ({learned['mature']}), żeby coś o Twoim guście wiedzieć.")
    if learned["familiar_share"] is not None:
        lines.append(f"Udział znanych wykonawców w doborze: {learned['familiar_share']:.0%}.")
    out.append((f"Czego się nauczyłem ({learned['mature']} rozstrzygniętych odkryć)", lines))
    plines = [f"Na próbie: {t['name']} (jeszcze {t['days_left']} {plural(t['days_left'], 'dzień', 'dni', 'dni')})" for t in pod["trials"]]
    plines.append(f"Zostało na stałe: {pod['kept']}, usuniętych: {pod['dropped']}.")
    out.append(("Podcasty", plines))
    chart = data.get("chart")
    if chart:
        out.append((chart["name"], [f"W bibliotece {chart['matched']} z {chart['total']} utworów (+{chart['added_week']} w tym tygodniu)."]))
    disk = data["disk"]
    dlines = []
    if disk.get("free_gb") is not None:
        dlines.append(f"Wolne miejsce: {disk['free_gb']:g} GB.")
    if disk.get("forecast_days") is not None:
        dlines.append(f"Przy obecnym tempie dysk będzie pełny za ok. {disk['forecast_days']} {plural(disk['forecast_days'], 'dzień', 'dni', 'dni')}.")
    if dlines:
        out.append(("Dysk", dlines))
    updates = data.get("updates")
    if updates is not None:
        if updates:
            ulines = [f"{u['name']}: {u['current'] or '?'} → {u['latest']}" if u.get("latest") and u["latest"] != "nowy obraz"
                      else f"{u['name']}: dostępny nowy obraz" for u in updates]
            ulines.append("Aktualizacja: connect/stack/ops/update.sh apply <usługa> (z kopią zapasową i cofnięciem).")
        else:
            ulines = ["Wszystkie kontenery są aktualne."]
        out.append(("Aktualizacje kontenerów", ulines))
    return out


def render_text(data):
    lines = []
    for title, rows in sections(data):
        lines += [title, *[f"  • {r}" for r in rows], ""]
    return "\n".join(lines).rstrip() + "\n"


def render_html(data):
    blocks = []
    for title, rows in sections(data):
        blocks.append(f'<h2 style="margin:26px 0 10px;font-size:12px;line-height:1.4;letter-spacing:1.6px;text-transform:uppercase;color:#1ed760;">{escape(title)}</h2>')
        blocks += [f'<p style="margin:6px 0;font-size:14px;line-height:1.65;color:#d6d6d6;">{escape(row)}</p>' for row in rows]
    d = data["discoveries"]
    return f'''<!doctype html>
<html lang="pl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Piterfy · Twój tydzień</title></head>
<body style="margin:0;padding:0;background-color:#000000;font-family:Arial,Helvetica,sans-serif;">
<div style="display:none;max-height:0;overflow:hidden;">Nowe utwory: {d['added']}, polubione: {d['liked']}.</div>
<table role="presentation" width="100%" cellspacing="0" cellpadding="0" bgcolor="#000000"><tr><td align="center" style="padding:28px 10px;">
<table role="presentation" width="100%" cellspacing="0" cellpadding="0" style="max-width:620px;background-color:#121212;border:1px solid #292929;border-radius:16px;overflow:hidden;">
<tr><td bgcolor="#191414" style="padding:34px 30px;background-color:#191414;background-image:radial-gradient(circle at 88% 0%,#1b5d35 0%,#191414 46%);">
<p style="margin:0 0 20px;font-size:11px;font-weight:700;letter-spacing:3px;color:#1ed760;">PITERFY / WEEKLY</p>
<h1 style="margin:0;font-size:32px;line-height:1.1;letter-spacing:-1.2px;color:#ffffff;">Twój tydzień<br>z muzyką.</h1></td></tr>
<tr><td style="padding:10px 30px 28px;background-color:#121212;">{"".join(blocks)}</td></tr>
<tr><td style="padding:20px 24px;background-color:#0b0b0b;border-top:1px solid #292929;text-align:center;font-size:12px;color:#8d8d8d;">Your taste, in motion.<br><strong style="color:#1ed760;">PITERFY</strong></td></tr>
</table></td></tr></table></body></html>'''


# ── kiedy wysyłać ──

def due(now, last_key, day=1, hour=8):
    """Czy czas na tygodniowy mail: od dnia tygodnia `day` (1 = poniedziałek … 7 = niedziela) i godziny `hour`, raz na tydzień —
    gdy serwer spał albo wysyłka się nie udała, mail dochodzi w kolejnych dniach tego samego tygodnia ISO.
    Zwraca (czy, klucz tygodnia „2026-W48”)."""
    year, week, weekday = now.isocalendar()[:3]
    key = f"{year}-W{week:02d}"
    reached = weekday > day or (weekday == day and now.hour >= hour)
    return (reached and last_key != key), key
