#!/usr/bin/env bash
# Piterfy (NA SERWERZE): co minutę zapisuje stan sieci do discover/state/netwatch.json, który discover pokazuje na karcie
# „Stan serwera → Sieć” (health_network.py). Dzięki temu widać, że serwer wypadł z Tailscale po restarcie, że router przestał
# odpowiadać albo że maszyna właśnie wstała (uptime), zanim ktokolwiek zacznie szukać adresu.
#
# Zapisuje: czas pomiaru, nazwę hosta, uptime i czas startu systemu, stan Tailscale (BackendState, nazwa węzła, DNSName, adresy,
# czy online, ostrzeżenia Health, DERP), adresy LAN i bramę z czasem OSTATNIEGO udanego pingu do bramy oraz do internetu
# (przy porażce poprzednia wartość „ok_at” zostaje, więc widać od kiedy nie ma łączności).
#
# Uruchamianie (NIE instaluje się samo): systemd timer co minutę (ops/systemd/*.example) albo cron:
#   * * * * * /home/user/piterfy-stack/ops/netwatch.sh >/dev/null 2>&1
# Ustawienia: NETWATCH_OUT (PITERFY_DIR/discover/state/netwatch.json, PITERFY_DIR = ~/piterfy-stack)  NETWATCH_PING_TARGET (1.1.1.1)
#   NETWATCH_TAILSCALE (tailscale)  NETWATCH_IP (ip)  NETWATCH_PING (ping)  NETWATCH_UPTIME_FILE (/proc/uptime)  NETWATCH_NOW (testy)
#   NETWATCH_TAILSCALE_JSON (testy: plik z wynikiem `tailscale status --json`)
# Potrzebne: python3 (biblioteka standardowa), ip, ping, opcjonalnie tailscale. Plik zapisywany atomowo.

set -u
OUT=${NETWATCH_OUT:-${PITERFY_DIR:-$HOME/piterfy-stack}/discover/state/netwatch.json}
export NETWATCH_OUT_RESOLVED=$OUT
mkdir -p "$(dirname "$OUT")" 2>/dev/null || true
exec python3 - <<'PY'
import json
import os
import re
import subprocess
import sys
import time

OUT = os.environ["NETWATCH_OUT_RESOLVED"]
NOW = float(os.environ.get("NETWATCH_NOW") or time.time())
TS = os.environ.get("NETWATCH_TAILSCALE", "tailscale")
IP = os.environ.get("NETWATCH_IP", "ip")
PING = os.environ.get("NETWATCH_PING", "ping")
UPTIME = os.environ.get("NETWATCH_UPTIME_FILE", "/proc/uptime")
PING_TARGET = os.environ.get("NETWATCH_PING_TARGET", "1.1.1.1")


def run(cmd, timeout=8):
    try:
        done = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    except (OSError, subprocess.SubprocessError):
        return None
    return done


def previous():
    try:
        with open(OUT, encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def tailscale():
    fake = os.environ.get("NETWATCH_TAILSCALE_JSON")
    if fake:
        try:
            with open(fake, encoding="utf-8") as f:
                raw = f.read()
        except OSError as e:
            return {"backend_state": None, "error": f"brak pliku: {e}"}
    else:
        done = run([TS, "status", "--json"])
        if done is None:
            return {"backend_state": None, "error": "polecenie tailscale niedostępne"}
        raw = done.stdout.decode("utf-8", "replace")
        if not raw.strip():
            return {"backend_state": None, "error": (done.stderr.decode("utf-8", "replace").strip() or "pusta odpowiedź")[:200]}
    try:
        d = json.loads(raw)
    except ValueError:
        return {"backend_state": None, "error": "nieczytelna odpowiedź tailscale"}
    me = d.get("Self") or {}
    return {
        "backend_state": d.get("BackendState"),
        "self_name": me.get("HostName"),
        "dns_name": (me.get("DNSName") or "").rstrip("."),
        "ips": me.get("TailscaleIPs") or d.get("TailscaleIPs") or [],
        "online": me.get("Online"),
        "relay": me.get("Relay") or None,
        "health": [str(h)[:200] for h in (d.get("Health") or [])][:5],
        "error": None,
    }


def lan():
    ips, gateway = [], None
    done = run([IP, "-4", "-o", "addr", "show", "scope", "global"])
    if done is not None:
        for line in done.stdout.decode("utf-8", "replace").splitlines():
            m = re.search(r"^\d+:\s+(\S+)\s+inet\s+(\d+\.\d+\.\d+\.\d+)", line)
            if m and not m.group(1).startswith(("docker", "br-", "veth", "tailscale")):
                ips.append(m.group(2))
    done = run([IP, "-4", "route", "show", "default"])
    if done is not None:
        m = re.search(r"default via (\d+\.\d+\.\d+\.\d+)", done.stdout.decode("utf-8", "replace"))
        gateway = m.group(1) if m else None
    return ips, gateway


def ping(target):
    """(ok, rtt_ms) z jednego pakietu; brak polecenia = nie wiemy (None)."""
    done = run([PING, "-c", "1", "-W", "2", target], timeout=6)
    if done is None:
        return None, None
    text = done.stdout.decode("utf-8", "replace")
    m = re.search(r"time[=<]\s*([\d.]+)", text)
    return done.returncode == 0, (float(m.group(1)) if m else None)


def uptime():
    try:
        with open(UPTIME, encoding="utf-8") as f:
            return float(f.read().split()[0])
    except (OSError, ValueError, IndexError):
        return None


prev = previous()
ips, gateway = lan()
gw_ok, gw_rtt = ping(gateway) if gateway else (None, None)
net_ok, net_rtt = ping(PING_TARGET)
prev_lan, prev_net = prev.get("lan") or {}, prev.get("internet") or {}
up = uptime()

data = {
    "v": 1,
    "at": NOW,
    "host": os.uname().nodename,
    "uptime_s": up,
    "boot_at": (NOW - up) if up is not None else None,
    "tailscale": tailscale(),
    "lan": {
        "ips": ips,
        "gateway": gateway,
        "gateway_ok": gw_ok,
        "gateway_rtt_ms": gw_rtt,
        "gateway_ok_at": NOW if gw_ok else prev_lan.get("gateway_ok_at"),
    },
    "internet": {"ok": net_ok, "rtt_ms": net_rtt, "target": PING_TARGET, "ok_at": NOW if net_ok else prev_net.get("ok_at")},
}

tmp = OUT + ".tmp"
try:
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(tmp, OUT)
except OSError as e:
    print(f"netwatch: nie mogę zapisać {OUT}: {e}", file=sys.stderr)
    sys.exit(1)
PY
