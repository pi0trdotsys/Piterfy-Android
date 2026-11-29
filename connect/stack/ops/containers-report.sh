#!/usr/bin/env bash
# Piterfy: raport o działających kontenerach dla discovera (containers.py): obrazy, skróty, wersje.
# Uruchamiasz go NA SERWERZE (potrzebny docker i python3), np. raz w tygodniu z crona (przed tygodniowym sprawdzeniem discovera):
#
#   30 5 * * 1  ~/piterfy-stack/ops/containers-report.sh >/dev/null 2>&1
#
# Zapisuje ~/piterfy-stack/discover/state/containers.json (discover czyta go jako /app/state/containers.json).
#   --stdout       dodatkowo wypisz JSON (używa tego `ops/update.sh check`)
#   --out PLIK     inny plik wyniku
# Ustawienia (zmienne środowiska): PITERFY_DIR (~/piterfy-stack)  PITERFY_CONTAINERS (lista kontenerów)
#   PITERFY_BUILD_CTX ("kontener=katalog_z_Dockerfile albo kontener=ścieżka/Dockerfile.xyz …": z nich czytamy obraz bazowy
#                      zbudowanych lokalnie obrazów)
#   PITERFY_DOCKER (docker) — podmieniane w testach na atrapę.
# Tylko odczyt: skrypt nie zmienia niczego w dockerze.

set -euo pipefail

DIR=${PITERFY_DIR:-$HOME/piterfy-stack}
OUT=${PITERFY_CONTAINERS_REPORT:-$DIR/discover/state/containers.json}
CONTAINERS=${PITERFY_CONTAINERS:-"piterfy-navidrome piterfy-slskd piterfy-cloudflared piterfy-discover piterfy-caddy piterfy-beets piterfy-connect piterfy-dj"}
BUILD_CTX=${PITERFY_BUILD_CTX:-"piterfy-caddy=discover/caddy piterfy-beets=discover/beets piterfy-dj=discover/connectserver/Dockerfile.dj"}
TO_STDOUT=0

while [ $# -gt 0 ]; do
  case "$1" in
    --stdout) TO_STDOUT=1 ;;
    --out) shift; OUT=${1:?--out wymaga pliku} ;;
    -h|--help) sed -n '2,13p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "nieznana opcja: $1" >&2; exit 1 ;;
  esac
  shift
done

command -v python3 >/dev/null 2>&1 || { echo "brak python3 na serwerze" >&2; exit 1; }
mkdir -p "$(dirname "$OUT")"
TMP=$(mktemp "$OUT.XXXXXX")
trap 'rm -f "$TMP"' EXIT

PITERFY_DIR_PY=$DIR PITERFY_CONTAINERS_PY=$CONTAINERS PITERFY_BUILD_CTX_PY=$BUILD_CTX python3 - > "$TMP" <<'PY'
import datetime
import json
import os
import re
import subprocess

docker = os.environ.get("PITERFY_DOCKER", "docker")
base_dir = os.environ["PITERFY_DIR_PY"]
names = os.environ["PITERFY_CONTAINERS_PY"].split()
contexts = dict(x.split("=", 1) for x in os.environ["PITERFY_BUILD_CTX_PY"].split() if "=" in x)


def sh(*args):
    result = subprocess.run([docker, *args], capture_output=True, text=True)
    return result.returncode, result.stdout


def last_from(dockerfile):
    """Obraz z ostatniej linii FROM (bez --platform i „AS nazwa”)."""
    base = None
    try:
        for line in open(dockerfile, encoding="utf-8"):
            match = re.match(r"\s*FROM\s+(?:--\S+\s+)*(\S+)", line, re.I)
            if match:
                base = match.group(1)
    except OSError:
        return None
    return base


items = []
for name in names:
    code, text = sh("inspect", name)
    if code != 0:
        continue
    info = json.loads(text)[0]
    config = info.get("Config") or {}
    image_id = info.get("Image")
    code, text = sh("image", "inspect", image_id)
    image = json.loads(text)[0] if code == 0 else {}
    labels = (image.get("Config") or {}).get("Labels") or config.get("Labels") or {}
    digests = image.get("RepoDigests") or []
    item = {"container": name, "service": (config.get("Labels") or {}).get("com.docker.compose.service") or name,
            "config_image": config.get("Image"), "image_id": image_id, "repo_digests": digests,
            "version": labels.get("org.opencontainers.image.version"), "created": image.get("Created"),
            "built": name in contexts or not digests, "base_image": None, "base_repo_digests": []}
    if name in contexts:
        path = os.path.join(base_dir, contexts[name])
        base = last_from(path if os.path.isfile(path) else os.path.join(path, "Dockerfile"))   # katalog albo wprost plik Dockerfile
        item["base_image"] = base
        if base:
            code, text = sh("image", "inspect", base)
            if code == 0:
                item["base_repo_digests"] = json.loads(text)[0].get("RepoDigests") or []
    items.append(item)

print(json.dumps({"v": 1, "generated": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
                  "host": os.uname().nodename, "containers": items}, ensure_ascii=False, indent=1))
PY

mv "$TMP" "$OUT"
trap - EXIT
chmod 644 "$OUT"
[ "$TO_STDOUT" = 1 ] && cat "$OUT"
exit 0
