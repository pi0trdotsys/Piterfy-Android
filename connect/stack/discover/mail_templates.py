"""Treść maili Piterfy: każdy rodzaj wiadomości jako funkcja `*_mail(...) → (html, text)` (czyste, bez I/O), złożona z bloków `mail_theme`.

Rodzaje: alert zdrowia (`health_mail`), tydzień (`weekly_mail`), raport z odkryć (`discovery_mail`), slskd (`slskd_mail`), nieudany przebieg
(`run_failed_mail`), podcasty (`podcast_mail`), recenzja bloku DJ (`dj_block_mail`), kopia zapasowa (`backup_mail`), aktualizacje kontenerów
(`containers_mail`), próbny mail (`test_mail`) i ogólny (`generic_mail`: zamienia zwykły tekst na bloki; używany dla powiadomień bez własnego
szablonu). Tematy (subject) zostają po stronie wołającego: tu zmieniamy formę i objaśnienia, nie logikę alertów ani progi.
"""

import os
import re
import time
from urllib.parse import urlsplit

import mail_theme as t

_EMOJI_LEAD = re.compile(r"^[^\w\d]+", re.UNICODE)
_COMMAND = re.compile(r"^(docker|sudo|cd|bash|sh|ssh|ops/|\./|~/|tailscale|systemctl|df|du|ls|journalctl|python3?|curl)\b")


def _env(env):
    return os.environ if env is None else env


def public_url(env=None):
    return str(_env(env).get("PITERFY_PUBLIC_URL") or "").strip().rstrip("/")


def server_name(env=None):
    env = _env(env)
    name = str(env.get("PITERFY_SERVER_NAME") or "").strip()
    if name:
        return name
    host = urlsplit(public_url(env)).hostname
    return host or "serwer Piterfy"


def _app_link(env):
    base = public_url(env)
    return base + "/app/" if base else ""


def _cta(env, label="Otwórz Piterfy"):
    link = _app_link(env)
    return (label, link) if link else None


def level_from_subject(subject, default="info"):
    head = str(subject or "").lstrip()[:3]
    for marks, level in ((("✅", "🟢"), "ok"), (("⚠", "🟠", "🟡"), "warn"), (("❌", "🔴", "⛔"), "crit")):
        if any(head.startswith(m) for m in marks):
            return level
    return default


def strip_emoji(subject):
    return _EMOJI_LEAD.sub("", str(subject or "")).strip() or str(subject or "").strip()


def duration(seconds):
    minutes = max(0, int(seconds // 60))
    if minutes < 60:
        return f"{minutes} min"
    hours, minutes = divmod(minutes, 60)
    if hours < 48:
        return f"{hours} h {minutes:02d} min"
    return f"{hours // 24} dni"


# ── ogólny: zwykły tekst → bloki ──────────────────────────────────────────────────────────────────────────────────────

def blocks_from_plain(body):
    """Zamienia zwykły tekst na bloki: akapity, listy punktowane, polecenia (linie zaczynające się od docker/sudo/ops/…) jako kod."""
    blocks, paragraph, bullets, code = [], [], [], []

    def flush():
        nonlocal paragraph, bullets, code
        if paragraph:
            blocks.append(t.b_para("\n".join(paragraph)))
        if bullets:
            blocks.append(t.b_bullets(bullets))
        if code:
            blocks.append(t.b_code("\n".join(code)))
        paragraph, bullets, code = [], [], []

    for raw in str(body or "").replace("\r\n", "\n").split("\n"):
        line = raw.strip()
        if not line:
            flush()
            continue
        label_command = re.match(r"^(Sprawdź|Polecenie|Komenda|Uruchom)\s*:\s*(.+)$", line)
        if label_command and _COMMAND.match(label_command.group(2)):
            if paragraph or bullets:
                flush()
            blocks.append(t.b_para(label_command.group(1) + ":", muted=True))
            code.append(label_command.group(2))
        elif _COMMAND.match(line):
            if paragraph or bullets:
                flush()
            code.append(line)
        elif line.startswith(("• ", "- ", "* ")):
            if paragraph or code:
                flush()
            bullets.append(line[2:].strip())
        else:
            if bullets or code:
                flush()
            paragraph.append(line)
    flush()
    return blocks


def generic_mail(subject, body, level=None, label=None, env=None, now=None, footer_note=None):
    """Ogólny mail z tematu i zwykłego tekstu (powiadomienia bez własnego szablonu)."""
    env = _env(env)
    level = level or level_from_subject(subject)
    title = strip_emoji(subject)
    blocks = blocks_from_plain(body) or [t.b_para(title)]
    first = next((str(b.get("text") or "") for b in blocks if b["t"] == "para"), title)
    return t.render("notice", title, first[:110], blocks, cta=_cta(env), footer_note=footer_note, level=level, label=label or "Powiadomienie",
                    now=now if now is not None else time.time(), server_name=server_name(env), public_url=public_url(env))


# ── alert zdrowia ─────────────────────────────────────────────────────────────────────────────────────────────────────

def advice_for(alert):
    """(co zrobić, polecenie) dla alarmu z karty zdrowia wg jego kodu; (None, None), gdy nie mamy nic konkretnego."""
    code = str(alert.get("code") or "")
    text = f"{alert.get('title') or ''} {alert.get('detail') or ''}".lower()
    if code.startswith("backup_") or "kopi" in text and "zapas" in text:
        if code == "backup_remote":
            return "Sprawdź kopię zdalną: host z PITERFY_BACKUP_REMOTE, klucz SSH i wolne miejsce po drugiej stronie.", "~/piterfy-stack/ops/backup.sh run"
        return "Zrób kopię teraz i sprawdź, czy harmonogram (cron) jest zainstalowany.", "~/piterfy-stack/ops/backup.sh run\n~/piterfy-stack/ops/install-backup-cron.sh --dry-run"
    if code in ("library_missing", "library_readonly", "library_empty", "library_not_separate") or "usb" in text or "biblioteki muzyki" in text:
        return "Sprawdź, czy dysk z biblioteką jest podłączony, zamontowany i dostępny do zapisu.", "lsblk -f\nmount | grep -i media"
    if code in ("library_space", "disk_forecast") or "miejsce" in text or "dysk" in text:
        return "Zwolnij miejsce (usuń nieodsłuchane pobrania, przejrzyj budżet dysku) albo dołóż dysk.", "df -h"
    if code.startswith("slskd"):
        return "Sprawdź połączenie slskd z Soulseek.", "docker logs --tail 50 piterfy-slskd"
    if code == "run_failed":
        return "Zajrzyj do logów discovera; kolejny przebieg ruszy sam.", "docker logs --tail 100 piterfy-discover"
    if code.startswith("heartbeat"):
        return "Sprawdź adres pulsu (DISCOVER_HEARTBEAT_URL) i działanie usługi, która go odbiera.", None
    if code.startswith("network"):
        return "Sprawdź Tailscale i połączenie serwera z siecią.", "tailscale status\nip -br addr"
    if code in ("dj_silent", "dj_loop_silent", "dj_write_heavy"):
        return "Sprawdź logi DJ i w razie potrzeby zrestartuj kontener.", "docker logs --tail 80 piterfy-dj\ndocker restart piterfy-dj"
    if code == "lastfm_denied" or code.startswith("lastfm") or "last.fm" in text:
        return "Popraw LASTFM_API_KEY w .env i uruchom discovera ponownie.", "docker compose up -d --no-deps piterfy-discover"
    if code == "host_load":
        return "Sprawdź, co obciąża serwer.", "docker stats --no-stream"
    if code.startswith("services_"):
        return "Sprawdź klucz albo hasło tej usługi w .env i uruchom discovera ponownie.", "docker compose up -d --no-deps piterfy-discover"
    return None, None


def health_mail(action, result, now, hostname="piterfy", env=None):
    """Mail o awarii / przypomnienie / powrocie do normy z `health_alerts.decide` (action) i raportu `health.report` (result)."""
    env = _env(env)
    kind, since = action["kind"], action.get("since") or now
    lasted = duration(now - since)
    alerts = list(action.get("alerts") or [])
    rows = [(str(i.get("label")), str(i.get("value"))) for i in (result or {}).get("items", []) if isinstance(i, dict) and i.get("label")]
    if kind == "recovered":
        title, level = "Serwer znów w normie", "ok"
        blocks = [t.b_callout(f"Alarm trwał {lasted}. Teraz wszystko działa.", "ok", "Wszystko wróciło do normy")]
        if rows:
            blocks += [t.b_section("Aktualny stan"), t.b_kv(rows, limit=14)]
        subtitle, preheader = f"Alarm trwał {lasted}", f"Alarm trwał {lasted}, teraz wszystko działa."
    else:
        worst = "crit" if any(a.get("level") == "crit" for a in alerts) else "warn"
        title = ("Awaria serwera" if worst == "crit" else "Ostrzeżenie serwera") + (" trwa" if kind == "repeat" else "")
        level = worst
        items = []
        for alert in alerts:
            advice, command = advice_for(alert)
            items.append({"level": alert.get("level"), "title": alert.get("title") or alert.get("code"), "detail": alert.get("detail"),
                          "advice": advice, "command": command})
        blocks = [t.b_section("Co się dzieje"), t.b_alerts(items)]
        if rows:
            blocks += [t.b_section("Stan serwera w skrócie"), t.b_kv(rows, limit=14)]
        subtitle = f"Trwa od {lasted}" if kind == "repeat" else "Wykryto przy ostatniej kontroli"
        first = alerts[0].get("title") if alerts else title
        extra = f" (+{len(alerts) - 1})" if len(alerts) > 1 else ""
        preheader = f"{first}{extra}"
    note = "Powiadomienia o awariach ustawisz w .env: HEALTH_NOTIFY=crit | warn | off (oraz HEALTH_NOTIFY_REPEAT_H)."
    return t.render("health", title, preheader, blocks, cta=_cta(env, "Otwórz Piterfy"), footer_note=note, level=level, subtitle=subtitle,
                    label="Stan serwera", now=now, server_name=hostname if hostname and hostname != "piterfy" else server_name(env),
                    public_url=public_url(env))


# ── tydzień ───────────────────────────────────────────────────────────────────────────────────────────────────────────

def _updates_blocks(updates):
    if updates is None:
        return []
    if not updates:
        return [t.b_section("Aktualizacje kontenerów"), t.b_callout("Wszystkie kontenery są aktualne.", "ok")]
    items = []
    for u in updates:
        latest = u.get("latest")
        what = f"{u.get('current') or '?'} → {latest}" if latest and latest != "nowy obraz" else "dostępny nowy obraz"
        level = "warn" if u.get("kind") == "major" else "info"
        items.append({"level": level, "title": str(u.get("name")), "detail": what})
    return [t.b_section("Aktualizacje kontenerów"), t.b_alerts(items),
            t.b_para("Aktualizacja jednej usługi, z kopią zapasową i cofnięciem:", muted=True, small=True),
            t.b_code("ops/update.sh apply <usługa>")]


def weekly_mail(data, env=None, now=None):
    """Podsumowanie tygodnia (dane z weekly.build_weekly)."""
    env = _env(env)
    d, learned, pod = data["discoveries"], data["learned"], data["podcasts"]
    blocks = [t.b_stats([{"value": d["added"], "label": "nowe utwory"},
                         {"value": d["liked"], "label": "polubione"},
                         {"value": d["trashed"], "label": "do kosza"},
                         {"value": d["pending"], "label": "czeka na pobranie"}]),
              t.b_para(f"Ostatnie {data['period_days']} dni. Polubione i kosz to rozstrzygnięcia z tego tygodnia.", muted=True, small=True)]

    def factor_bars(rows, level):
        return [{"label": r["name"], "value": min(abs(r["factor"] - 1.0), 1.0), "max": 1.0, "level": level,
                 "caption": f"×{r['factor']:.2f} · {r['n']} {t.plural(r['n'], 'odkrycie', 'odkrycia', 'odkryć')}"} for r in rows]

    blocks.append(t.b_section(f"Czego się nauczyłem · {learned['mature']} rozstrzygniętych odkryć"))
    if learned["top_sources"] or learned["weak_sources"] or learned["top_tags"] or learned["weak_tags"]:
        for title, rows, level in (("Wzory, które trafiają", learned["top_sources"], "ok"), ("Wzory, które chybiają", learned["weak_sources"], "warn"),
                                   ("Gatunki, które pasują", learned["top_tags"], "ok"), ("Gatunki, które nie pasują", learned["weak_tags"], "warn")):
            if rows:
                blocks += [t.b_para(title, muted=True, small=True), t.b_bars(factor_bars(rows, level))]
    else:
        blocks.append(t.b_callout(f"Jeszcze za mało rozstrzygniętych odkryć ({learned['mature']}), żeby coś o Twoim guście wiedzieć. "
                                  "Odsłuchaj albo oceń kilka nowych utworów, a wnioski pojawią się w kolejnym tygodniu.", "info"))
    if learned.get("familiar_share") is not None:
        blocks.append(t.b_bars([{"label": "Udział znanych wykonawców w doborze", "value": learned["familiar_share"], "max": 1.0, "level": "info",
                                 "caption": f"{learned['familiar_share']:.0%}"}]))
    blocks.append(t.b_section("Podcasty"))
    trials = [{"label": s["name"], "value": 21 - s["days_left"] if s["days_left"] <= 21 else 0, "max": 21, "level": "info",
               "caption": f"jeszcze {s['days_left']} {t.plural(s['days_left'], 'dzień', 'dni', 'dni')}"} for s in pod["trials"]]
    if trials:
        blocks += [t.b_para("Na próbie (zostają, jeśli coś odsłuchasz):", muted=True, small=True), t.b_bars(trials, limit=12)]
    blocks.append(t.b_kv([("Zostało na stałe", pod["kept"]), ("Usuniętych", pod["dropped"])]))
    chart = data.get("chart")
    if chart:
        blocks += [t.b_section(chart["name"]),
                   t.b_bars([{"label": "W bibliotece", "value": chart["matched"], "max": max(1, chart["total"]), "level": "ok",
                              "caption": f"{chart['matched']} z {chart['total']} (+{chart['added_week']} w tym tygodniu)"}])]
    disk = data.get("disk") or {}
    drows = []
    if disk.get("free_gb") is not None:
        drows.append(("Wolne miejsce", f"{disk['free_gb']:g} GB"))
    if disk.get("forecast_days") is not None:
        drows.append(("Dysk pełny za", f"ok. {disk['forecast_days']} {t.plural(disk['forecast_days'], 'dzień', 'dni', 'dni')}"))
    if drows:
        blocks += [t.b_section("Dysk"), t.b_kv(drows)]
    blocks += _updates_blocks(data.get("updates"))
    level = "warn" if disk.get("forecast_days") is not None and disk["forecast_days"] < 30 else "ok"
    pre = f"Nowe utwory: {d['added']}, polubione: {d['liked']}."
    note = "Tygodniowe podsumowanie wyłączysz w .env: WEEKLY_MAIL=0 (dzień i godzinę ustawisz przez WEEKLY_DAY i WEEKLY_HOUR)."
    return t.render("weekly", "Twój tydzień z muzyką", pre, blocks, cta=_cta(env), footer_note=note, level=level,
                    subtitle=f"Podsumowanie z ostatnich {data['period_days']} dni", label="Weekly",
                    now=now if now is not None else time.time(), server_name=server_name(env), public_url=public_url(env))


# ── raport z odkryć ───────────────────────────────────────────────────────────────────────────────────────────────────

def parse_report(lines):
    """Raport (linie markdown z discover.report_lines) → słownik: data, sekcje [(nagłówek, [pozycje])], uwagi, playlista, ostrzeżenia."""
    out = {"date": "", "sections": [], "notes": [], "playlist": "", "warnings": [], "based_on": "", "free": ""}
    current = None
    for line in lines:
        if line.startswith("# "):
            out["date"] = line[2:].removeprefix("Odkrywanie ").strip()
        elif line.startswith("## "):
            current = (line[3:].strip(), [])
            out["sections"].append(current)
        elif line.startswith("- ") and current is not None:
            track, _, reason = line[2:].partition("  ·  ")
            artist, separator, title = track.partition(" — ")
            if not separator:
                title, artist = artist, ""
            current[1].append({"title": title.strip(), "artist": artist.strip(), "note": reason[:1].upper() + reason[1:] if reason else ""})
        elif line.strip():
            current = None
            if line.startswith("Playlista"):
                out["playlist"] = line
            elif line.startswith("⚠"):
                out["warnings"].append(line.lstrip("⚠️ ").strip())
            elif line.startswith("Na podstawie:"):
                out["based_on"] = line.removeprefix("Na podstawie:").strip()
            elif line.startswith("Wolne miejsce na dysku"):
                out["free"] = line.split(":", 1)[-1].strip()
            else:
                out["notes"].append(line)
    return out


def discovery_mail(lines, env=None, now=None):
    """Mail z dziennym raportem odkryć."""
    env = _env(env)
    rep = parse_report(lines)
    counts = {"done": 0, "pending": 0, "failed": 0, "notfound": 0}
    for header, items in rep["sections"]:
        for key, prefix in (("done", "Pobrane"), ("pending", "Wciąż w kolejce"), ("failed", "Nie udało się"), ("notfound", "Nie ma w Soulseek")):
            if header.startswith(prefix):
                counts[key] = len(items)
    blocks = []
    for warning in rep["warnings"]:
        blocks.append(t.b_callout(warning, "warn", "Uwaga"))
    blocks.append(t.b_stats([{"value": counts["done"], "label": "pobrane"}, {"value": counts["pending"], "label": "w kolejce slskd"},
                             {"value": counts["failed"] + counts["notfound"], "label": "nieudane"}]))
    if rep["based_on"]:
        blocks.append(t.b_para("Na podstawie: " + rep["based_on"], muted=True, small=True))
    if rep["playlist"]:
        blocks.append(t.b_callout(rep["playlist"], "ok", "Playlista gotowa"))
    for header, items in rep["sections"]:
        if header.startswith("Czego się nauczyłem"):
            blocks += [t.b_section(header), t.b_bullets([i["title"] + (f" — {i['artist']}" if i["artist"] else "") for i in items])]
        else:
            blocks += [t.b_section(header), t.b_tracks(items)]
    for note in rep["notes"]:
        blocks.append(t.b_para(note, muted=True, small=True))
    if rep["free"]:
        blocks.append(t.b_kv([("Wolne miejsce na dysku", rep["free"])]))
    blocks.append(t.b_para("Dalej: odsłuchaj nowe utwory albo je oceń (1★ wysyła do kosza, 4–5★ mówi mi, że trafiłem).", muted=True, small=True))
    level = "warn" if rep["warnings"] else "ok"
    pre = f"Nowe utwory: {counts['done']}. Sprawdź dzisiejsze rekomendacje i ich inspiracje."
    note = "Dzienne raporty z odkryć wyłączysz, usuwając DISCOVER_MAIL_TO z .env."
    return t.render("discovery", "Dzisiejsze odkrycia", pre, blocks, cta=_cta(env), footer_note=note, level=level,
                    subtitle=rep["date"] or None, label="Daily Discovery", now=now if now is not None else time.time(),
                    server_name=server_name(env), public_url=public_url(env))


# ── slskd, nieudany przebieg, podcasty ────────────────────────────────────────────────────────────────────────────────

def slskd_mail(down, minutes=0, problem="", env=None, now=None):
    env = _env(env)
    if down:
        blocks = [t.b_callout(f"slskd od {minutes} min nie jest zalogowany do Soulseek, więc nic się nie pobiera.", "warn", "Pobieranie wstrzymane"),
                  t.b_para(f"Przyczyna: {problem}" if problem else "Brak szczegółów przyczyny.", muted=True),
                  t.b_section("Co zrobić"), t.b_para("Zajrzyj do logów slskd:"), t.b_code("docker logs --tail 50 piterfy-slskd"),
                  t.b_para("„The wait timed out” zaraz po „Connected” zwykle oznacza czasową blokadę po stronie serwera Soulseek: wystarczy poczekać. "
                           "Gdy minie godzina, zrestartuj kontener.", muted=True, small=True),
                  t.b_code("docker restart piterfy-slskd")]
        title, level, pre = "slskd nie jest połączony z Soulseek", "warn", f"Od {minutes} min nic się nie pobiera."
    else:
        blocks = [t.b_callout("Połączenie wróciło, odkrywanie działa normalnie.", "ok", "Wszystko działa")]
        title, level, pre = "slskd znów połączony z Soulseek", "ok", "Połączenie wróciło."
    return t.render("slskd", title, pre, blocks, cta=_cta(env), level=level, label="Soulseek", now=now if now is not None else time.time(),
                    server_name=server_name(env), public_url=public_url(env))


def run_failed_mail(error, env=None, now=None):
    env = _env(env)
    blocks = [t.b_callout(str(error) or "Nieznany błąd.", "crit", "Co poszło nie tak"),
              t.b_section("Co dalej"), t.b_para("Spróbuję ponownie za godzinę, a ten mail przychodzi tylko raz na serię niepowodzeń. Szczegóły w logach:"),
              t.b_code("docker logs --tail 100 piterfy-discover")]
    return t.render("run_failed", "Odkrywanie nowej muzyki się nie udało", str(error)[:110], blocks, cta=_cta(env), level="crit", label="Odkrywanie",
                    now=now if now is not None else time.time(), server_name=server_name(env), public_url=public_url(env))


def podcast_mail(kind, show, why="", env=None, now=None):
    """Nowy podcast na próbę / zostaje / usunięty (podcast_taste.describe)."""
    env = _env(env)
    lead = {"added": "Nowy podcast na próbę", "kept": "Podcast zostaje", "dropped": "Podcast usunięty"}.get(kind, "Podcast")
    level = {"added": "info", "kept": "ok", "dropped": "warn"}.get(kind, "info")
    name = show.get("name") if isinstance(show, dict) else str(show)
    blocks = [t.b_tracks([{"title": name, "note": (show.get("reason") if isinstance(show, dict) else "") or ""}])]
    if kind == "added":
        blocks.append(t.b_para("Pobieram 3 najnowsze odcinki. Podcast zostanie, jeśli coś odsłuchasz w ciągu 21 dni."))
    elif why:
        blocks.append(t.b_para(why[:1].upper() + why[1:] + "."))
        if kind == "dropped":
            blocks.append(t.b_para("Nieodsłuchane odcinki znikają, a kanał nie wróci.", muted=True))
    return t.render("podcast", lead, str(name), blocks, cta=_cta(env), level=level, label="Podcasty", subtitle=name,
                    now=now if now is not None else time.time(), server_name=server_name(env), public_url=public_url(env))


# ── DJ ────────────────────────────────────────────────────────────────────────────────────────────────────────────────

def dj_block_mail(block, link, base="", env=None, now=None):
    """Podsumowanie bloku DJ z przyciskiem do strony oceny (na niej dopiero zapada głos: sam link niczego nie zmienia)."""
    env = _env(env)
    title = str(block.get("title") or "Twój blok")
    tracks = [{"title": tr.get("title", ""), "artist": tr.get("artist", "")} for tr in block.get("tracks", []) if isinstance(tr, dict)]
    base = (base or public_url(env)).rstrip("/")
    count = f"{len(tracks)} {t.plural(len(tracks), 'utwór', 'utwory', 'utworów')}"
    blocks = [t.b_para("Oto, co zagrało w tym bloku:", muted=True), t.b_tracks(tracks, numbered=True),
              t.b_section("Jak Ci się słuchało?"),
              t.b_para("Twój głos pomoże dobrać kolejne bloki: „było OK” to sygnał „więcej takich”, a „nie mój klimat” „mniej takich” "
                       "(nigdy blokada wykonawcy). Ocenę potwierdzasz na stronie jednym kliknięciem."),
              t.b_buttons([("Oceń ten blok", link, "primary")])]
    note = "Podsumowania bloków DJ wyłączysz w ustawieniach sesji DJ (mail i Telegram osobno)."
    return t.render("dj", title, f"{count} w bloku. Oceń go jednym kliknięciem.", blocks, footer_note=note, level="ok", subtitle=count,
                    label="DJ", now=now if now is not None else time.time(), server_name=server_name(env), public_url=base or public_url(env))


# ── kopia zapasowa, kontenery, próbny ─────────────────────────────────────────────────────────────────────────────────

def _size(n):
    try:
        n = float(n)
    except (TypeError, ValueError):
        return "?"
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return f"{n:.0f} {unit}" if unit == "B" else f"{n:.1f} {unit}"
        n /= 1024


def backup_mail(status, env=None, now=None):
    """Wynik nocnej kopii zapasowej (zawartość `backup-status.json`: ok, at, size, files, errors, last_ok, remote)."""
    env = _env(env)
    status = status if isinstance(status, dict) else {}
    ok = bool(status.get("ok"))
    errors = [str(e) for e in status.get("errors") or []]
    rows = [("Wynik", "udana" if ok else "NIEUDANA")]
    if status.get("at"):
        rows.append(("Wykonana", time.strftime("%d.%m.%Y %H:%M", time.localtime(status["at"]))))
    if status.get("size") is not None:
        rows.append(("Rozmiar archiwum", _size(status["size"])))
    if status.get("files") is not None:
        rows.append(("Plików", str(status["files"])))
    if status.get("remote"):
        rows.append(("Kopia zdalna", "wysłana" if status.get("remote_ok", True) else "nieudana"))
    if status.get("last_ok") and not ok:
        rows.append(("Ostatnia udana", time.strftime("%d.%m.%Y %H:%M", time.localtime(status["last_ok"]))))
    blocks = [t.b_callout("Kopia zapasowa zrobiona i sprawdzona." if ok else "Nocna kopia zapasowa się nie udała.", "ok" if ok else "crit",
                          "Wszystko w porządku" if ok else "Wymaga uwagi"), t.b_kv(rows)]
    if errors:
        blocks += [t.b_section("Błędy"), t.b_bullets(errors, limit=10)]
    if not ok:
        blocks += [t.b_section("Co zrobić"), t.b_code("~/piterfy-stack/ops/backup.sh run\n~/piterfy-stack/ops/restore.sh list")]
    return t.render("backup", "Kopia zapasowa zrobiona" if ok else "Kopia zapasowa nie powiodła się",
                    "Kopia sprawdzona." if ok else "Sprawdź logi kopii.", blocks, cta=_cta(env), level="ok" if ok else "crit", label="Kopia zapasowa",
                    now=now if now is not None else time.time(), server_name=server_name(env), public_url=public_url(env))


def containers_mail(updates, env=None, now=None):
    """Samodzielny mail o aktualizacjach kontenerów (lista z containers.py)."""
    env = _env(env)
    blocks = _updates_blocks(list(updates or [])) or [t.b_para("Brak danych o aktualizacjach.")]
    n = len(updates or [])
    return t.render("containers", "Dostępne aktualizacje" if n else "Kontenery są aktualne",
                    f"{n} {t.plural(n, 'aktualizacja', 'aktualizacje', 'aktualizacji')}" if n else "Wszystko aktualne.", blocks, cta=_cta(env),
                    level="info" if n else "ok", label="Kontenery", now=now if now is not None else time.time(),
                    server_name=server_name(env), public_url=public_url(env))


def test_mail(conf=None, env=None, now=None):
    """Próbny mail: potwierdza, że powiadomienia działają, i pokazuje, skąd wychodzą (bez haseł)."""
    env = _env(env)
    conf = conf or {}
    rows = [("Nadawca", f"{(env.get('MAIL_FROM_NAME') or 'Piterfy')} <{env.get('MAIL_FROM_ADDR') or conf.get('from') or conf.get('user') or '—'}>"),
            ("Serwer SMTP", f"{conf.get('host') or '—'}:{conf.get('port') or '—'}"),
            ("Adres odpowiedzi", env.get("MAIL_REPLY_TO") or "—"), ("Adres serwera Piterfy", public_url(env) or "—")]
    blocks = [t.b_callout("Jeśli to czytasz, powiadomienia mailowe działają.", "ok", "Wszystko w porządku"), t.b_section("Skąd wychodzą maile"), t.b_kv(rows),
              t.b_para("Nadawcę (nazwę, adres, odpowiedź) zmienisz w .env: MAIL_FROM_NAME, MAIL_FROM_ADDR, MAIL_REPLY_TO. Pamiętaj, że dostawcy poczty "
                       "(np. Gmail) podmieniają obcy adres nadawcy na konto, z którego się logujemy.", muted=True, small=True)]
    return t.render("test", "Próbny mail", "Powiadomienia działają.", blocks, cta=_cta(env), level="ok", label="Test", now=now if now is not None else time.time(),
                    server_name=server_name(env), public_url=public_url(env))
