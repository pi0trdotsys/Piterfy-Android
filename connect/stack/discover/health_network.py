"""Sieć serwera na karcie „Stan serwera”: czy Tailscale jest podłączony, czy brama LAN odpowiada, kiedy maszyna wstała.

Dane pisze `ops/netwatch.sh` (timer na serwerze, co minutę) do `DATA_DIR/netwatch.json`; discover tylko je czyta. Po restarcie
serwer potrafi wypaść z Tailscale pod starą nazwą (4.12.2026: „server” → „pc”), a wtedy nic nie wiadomo o jego adresie, dopóki
ktoś nie zacznie szukać. Ta kontrola ma to wychwycić: ostrzeżenie, gdy Tailscale nie jest w stanie Running albo gdy dane przestały
się odświeżać (timer nie działa, a razem z nim zwykle i sieć), oraz informacja o niedawnym restarcie maszyny.

`evaluate(odczyt, now)` jest czysta (bez dysku i zegara) i zwraca (pozycje, alarmy) w tym samym kształcie co `health_background`.
Poziomy: pozycje „ok” z opisem to sama informacja (np. niedawny restart), alarmy to tylko „warn” (sieć nie wyłącza muzyki).
"""

import json
from pathlib import Path

STALE_S = 600           # netwatch.json starszy niż 10 minut = timer przestał pisać
RECENT_BOOT_S = 900     # uptime krótszy niż 15 minut = „niedawny restart”
GATEWAY_DOWN_S = 600    # brama LAN bez udanego pingu dłużej niż 10 minut = ostrzeżenie
FILE_NAME = "netwatch.json"


def ago(seconds):
    seconds = max(0, int(seconds))
    if seconds < 90:
        return f"{seconds} s"
    minutes = seconds // 60
    if minutes < 90:
        return f"{minutes} min"
    hours = minutes // 60
    if hours < 48:
        return f"{hours} godz. {minutes % 60:02d} min"
    return f"{hours // 24} dni"


def read(data_dir):
    """Odczyt pliku netwatch.json: słownik, {"missing": True} gdy pliku nie ma, {"error": …} gdy jest nieczytelny."""
    path = Path(data_dir) / FILE_NAME
    if not path.is_file():
        return {"missing": True}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        return {"error": f"{FILE_NAME}: {e}"}
    return data if isinstance(data, dict) else {"error": f"{FILE_NAME}: to nie jest obiekt JSON"}


def _num(value):
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else None


def evaluate(data, now):
    """(pozycje, alarmy) dla karty; data to wynik `read` (albo None = bez kontroli)."""
    items, alerts = [], []
    if not isinstance(data, dict):
        return items, alerts
    if data.get("missing"):
        items.append({"label": "Sieć", "value": "netwatch nie jest zainstalowany (brak danych o Tailscale)", "level": "ok"})
        return items, alerts
    if data.get("error"):
        alerts.append({"level": "warn", "code": "network_unreadable", "title": "Nie da się odczytać stanu sieci serwera",
                       "detail": str(data["error"])[:200]})
        items.append({"label": "Sieć", "value": "nieczytelne dane", "level": "warn"})
        return items, alerts

    at = _num(data.get("at"))
    age = None if at is None else max(0.0, now - at)
    if age is None or age > STALE_S:
        shown = "brak daty" if age is None else f"ostatni zapis {ago(age)} temu"
        alerts.append({"level": "warn", "code": "network_stale",
                       "title": f"Dane o sieci serwera są nieaktualne ({shown})",
                       "detail": "Timer netwatch na serwerze nie pisze (systemctl status piterfy-netwatch.timer) albo serwer od dawna "
                                 "nie działa. Jeśli maszyna się restartowała, sprawdź Tailscale (tailscale status) i adres w sieci."})
        items.append({"label": "Sieć", "value": shown, "level": "warn"})
        return items, alerts

    ts = data.get("tailscale") if isinstance(data.get("tailscale"), dict) else {}
    lan = data.get("lan") if isinstance(data.get("lan"), dict) else {}
    state = ts.get("backend_state")
    name = ts.get("dns_name") or ts.get("self_name") or "?"
    ips = ", ".join(str(i) for i in (ts.get("ips") or []) if "." in str(i)) or "bez adresu"
    if state == "Running" and ts.get("online") is not False:
        value = f"Tailscale: {name} ({ips})"
        health = [h for h in (ts.get("health") or []) if h]
        if health:
            alerts.append({"level": "warn", "code": "network_tailscale_health", "title": "Tailscale zgłasza ostrzeżenie",
                           "detail": "; ".join(str(h) for h in health[:3])})
            items.append({"label": "Sieć", "value": value + " · ostrzeżenie", "level": "warn"})
        else:
            items.append({"label": "Sieć", "value": value, "level": "ok"})
    else:
        shown = state or ts.get("error") or "nieznany stan"
        hint = {"NeedsLogin": "Zaloguj serwer ponownie: sudo tailscale up (albo zatwierdź urządzenie w panelu Tailscale).",
                "Stopped": "Włącz Tailscale: sudo tailscale up.", "NoState": "tailscaled dopiero startuje albo nie działa."}.get(state or "", "")
        alerts.append({"level": "warn", "code": "network_tailscale",
                       "title": f"Tailscale nie jest podłączony (stan: {shown})",
                       "detail": (hint + " " if hint else "") + "Bez Tailscale nie dojdziesz do serwera spoza domu i skrypty wdrożeń "
                                 "nie znajdą go pod starym adresem."})
        items.append({"label": "Sieć", "value": f"Tailscale: {shown}", "level": "warn"})

    # brama LAN: tylko ostrzeżenie, gdy dłuższy czas bez odpowiedzi
    if lan.get("gateway") and lan.get("gateway_ok") is False:
        ok_at = _num(lan.get("gateway_ok_at"))
        down = None if ok_at is None else max(0.0, now - ok_at)
        if down is None or down > GATEWAY_DOWN_S:
            alerts.append({"level": "warn", "code": "network_gateway", "title": "Brama sieci lokalnej nie odpowiada",
                           "detail": f"Router {lan['gateway']} bez odpowiedzi " + ("od początku pomiarów." if down is None else f"od {ago(down)}.")})
            items.append({"label": "Router w LAN", "value": "brak odpowiedzi", "level": "warn"})
    elif lan.get("ips"):
        items.append({"label": "Adres w LAN", "value": ", ".join(str(i) for i in lan["ips"]), "level": "ok"})

    # restart maszyny: informacja
    boot = _num(data.get("boot_at"))
    uptime = None if boot is None else max(0.0, now - boot)
    if uptime is not None:
        if uptime < RECENT_BOOT_S:
            items.append({"label": "Ostatni restart", "value": f"serwer wstał {ago(uptime)} temu", "level": "ok"})
        else:
            items.append({"label": "Działa od", "value": ago(uptime), "level": "ok"})
    return items, alerts
