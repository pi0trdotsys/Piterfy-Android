"""Wycofywanie się z kanałów RSS, które stale zawodzą (np. martwy adres, 404).

Bez tego martwy kanał był odpytywany przy każdym przebiegu (co kilka godzin) i za każdym razem zapisywał ten sam błąd w logu,
więc prawdziwe problemy ginęły w szumie. Teraz kolejne próby rzedną (3 h, 6 h, 12 h, 24 h), a identyczny błąd trafia do logu
najwyżej raz na dobę. Gdy kanał wróci, licznik się zeruje. Czyste funkcje, bez dostępu do sieci i dysku.
"""
import re

BASE_S = 3 * 3600
CAP_S = 24 * 3600
LOG_EVERY_S = 24 * 3600
GONE = re.compile(r"HTTP Error (404|410)\b")   # adres nie istnieje: nie ma sensu pytać co kilka godzin


def should_try(entry, now, force=False):
    """Czy w tym przebiegu pytać o kanał. `force` (ręczne odświeżenie) pomija odczekanie."""
    if force or not entry:
        return True
    return now >= entry.get("next", 0)


def on_failure(entry, now, error):
    """Nowy wpis po porażce: licznik, kiedy spróbować znowu i kiedy ostatnio zapisano błąd w logu."""
    text = str(error)
    count = (entry or {}).get("n", 0) + 1
    delay = CAP_S if GONE.search(text) else min(CAP_S, BASE_S * 2 ** (count - 1))
    return {"n": count, "first": (entry or {}).get("first", now), "next": now + delay,
            "error": text[:200], "logged": (entry or {}).get("logged", 0)}


def should_log(entry, now):
    """Pierwszy błąd, zmiana treści albo upływ doby od ostatniego wpisu w logu."""
    return entry.get("n", 1) <= 1 or now - entry.get("logged", 0) >= LOG_EVERY_S


def mark_logged(entry, now):
    entry["logged"] = now
    return entry


def describe(entry, now):
    """Krótki opis do logu i ekranu stanu: ile razy z rzędu i kiedy kolejna próba."""
    hours = max(1, round((entry.get("next", now) - now) / 3600))
    return f"{entry['n']}. porażka z rzędu, kolejna próba za ok. {hours} h"
