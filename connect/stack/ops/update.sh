#!/usr/bin/env bash
# Piterfy: bezpieczna aktualizacja kontenerów (Navidrome, slskd, Caddy, beets, cloudflared, discover) z kopią zapasową, testami
# po aktualizacji i automatycznym cofnięciem. Uruchamiasz z Maca, w repozytorium (bash 3.2 z macOS wystarcza; serwer: docker + compose).
#
#   ops/update.sh check                          czy są nowsze obrazy (raport z serwera + porównanie z rejestrami; nic nie zmienia)
#   ops/update.sh apply USŁUGA [opcje]           aktualizacja jednej usługi: navidrome | slskd | caddy | beets | cloudflared | discover
#   ops/update.sh rollback [STAMP] [--restore-data]   cofnięcie aktualizacji (domyślnie ostatniej niecofniętej)
#   ops/update.sh status                         ostatnie aktualizacje, ich kopie i działające obrazy
#
# Opcje apply:  --dry-run  tylko plan (tylko odczyt na serwerze)       --to ZNACZNIK|sha256:…   konkretna wersja zamiast najnowszej
#               --no-backup  bez kopii wolumenu (wymaga --force)        --force   mimo ostrzeżeń (np. brak kopii)
#
# Co robi apply: (1) blokada; (2) sprawdza usługę i zapisuje stary obraz (znacznik piterfy-rollback/USŁUGA:STAMP, żeby nie zniknął);
# (3) usługi ze stanem (Navidrome: baza, slskd: konfiguracja) dostają kopię wolumenu w ~/piterfy-stack/backups/update-STAMP-USŁUGA/
# — bez kopii albo przy wolnym miejscu mniejszym niż 2× rozmiar wolumenu skrypt przerywa, zanim cokolwiek zmieni (kod 2);
# (4) docker pull (albo build --pull dla Caddy i beets) i `docker compose up -d --no-deps USŁUGA`; przy --to wersja jest tylko
# lokalnym znacznikiem obrazu, plik compose zostaje bez zmian; (5) testy usługi (Navidrome: /ping, logowanie i liczba utworów ±1%;
# slskd: sesja i połączenie z Soulseek; Caddy: składnia Caddyfile i odpowiedź; beets i cloudflared: log; discover: --health-check);
# (6) porażka testu = AUTOMATYCZNE COFNIĘCIE: stary obraz wraca; wolumen jest odtwarzany z kopii TYLKO wtedy, gdy nowa wersja zdążyła
# zmigrować dane (w logu „migrat…”), bo wtedy stary program nie przeczyta bazy; inaczej samo odtworzenie starego obrazu.
# Kopie i znaczniki zostają na PITERFY_KEEP_DAYS dni (7), potem są sprzątane.
#
# Adres serwera: lista adresów (--host, PITERFY_HOST, PITERFY_HOSTS, plik ~/.config/piterfy/hosts, alias thinkcentre); skrypt
# bierze pierwszy, który odpowiada i jest serwerem Piterfy (patrz ops/lib-host.sh, ops/where-is-server.sh). --host ADRES: jeden adres.
#
# Ustawienia (zmienne środowiska): PITERFY_HOST / PITERFY_HOSTS (lista adresów)  PITERFY_DIR (~/piterfy-stack)  PITERFY_REPO  PITERFY_SSH (ssh)
#   PITERFY_PROJECT (piterfy-stack: przedrostek wolumenów)  PITERFY_TAR_IMAGE (python:3.12-alpine: obraz z tar/du do kopii wolumenu)
#   PITERFY_SMOKE_TIMEOUT (120 s)  PITERFY_SMOKE_INTERVAL (4 s)  PITERFY_KEEP_DAYS (7)  PITERFY_MIGRATION_RE (migrat)
#   PITERFY_REGISTRY_FAKE (plik JSON z atrapą rejestru, tylko do testów)
# Kody wyjścia: 0 ok; 1 błąd użycia; 2 przerwano przed zmianami (kopia się nie udała, za mało miejsca, usługa nie działa…);
#   3 test po aktualizacji nie przeszedł, usługa cofnięta i działa; 4 cofnięcie się nie udało albo nie przeszło testów (sprawdź ręcznie).

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=${PITERFY_REPO:-$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel)}
HOST=${PITERFY_HOST:-thinkcentre}
RDIR_IN=${PITERFY_DIR:-'~/piterfy-stack'}
SSH=${PITERFY_SSH:-ssh}
PROJECT=${PITERFY_PROJECT:-piterfy-stack}
TAR_IMAGE=${PITERFY_TAR_IMAGE:-python:3.12-alpine}
SMOKE_TIMEOUT=${PITERFY_SMOKE_TIMEOUT:-120}
SMOKE_INTERVAL=${PITERFY_SMOKE_INTERVAL:-4}
KEEP_DAYS=${PITERFY_KEEP_DAYS:-7}
MIG_RE=${PITERFY_MIGRATION_RE:-migrat}
DISCOVER_C=piterfy-discover
BEETS_RE=${PITERFY_BEETS_READY_RE:-pilnuj}
TUNNEL_RE=${PITERFY_TUNNEL_READY_RE:-Registered tunnel connection|Connection [0-9a-f-]+ registered}

say()  { printf '%s\n' "$*"; }
warn() { printf '⚠️  %s\n' "$*" >&2; }
die()  { local code=$1; shift; printf '❌ %s\n' "$*" >&2; exit "$code"; }

# wybór adresu serwera z listy (lib-host.sh); HOST i SSH ustawia pf_select_host po sprawdzeniu argumentów
# shellcheck source=lib-host.sh
. "$SCRIPT_DIR/lib-host.sh"

rsh() { $SSH "$HOST" "$@"; }
# rscript NAZWA=wartość ... < treść: uruchamia skrypt bash na serwerze, wartości dostaje jako zmienne (bezpiecznie cytowane)
rscript() {
  local pre="" kv
  for kv in "$@"; do pre="$pre$(printf '%s=%q' "${kv%%=*}" "${kv#*=}")"$'\n'; done
  { printf '%s' "$pre"; cat; } | rsh bash -s
}

# ── usługi ───────────────────────────────────────────────────────────────────

svc_valid()     { case "$1" in navidrome|slskd|caddy|beets|cloudflared|discover) return 0 ;; *) return 1 ;; esac; }
svc_container() { printf 'piterfy-%s' "$1"; }
svc_kind()      { case "$1" in caddy|beets) printf build ;; *) printf pull ;; esac; }
svc_volume()    { case "$1" in navidrome) printf '%s_navidrome_data' "$PROJECT" ;; slskd) printf '%s_slskd_data' "$PROJECT" ;; *) printf '' ;; esac; }

# ── argumenty ────────────────────────────────────────────────────────────────

CMD=${1:-}
[ -n "$CMD" ] || { sed -n '2,10p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 1; }
shift || true
DRY=0; TO=""; NOBACKUP=0; FORCE=0; SVC=""; ROLL_STAMP=""; RESTORE_FLAG=0
while [ $# -gt 0 ]; do
  case "$1" in
    --dry-run) DRY=1 ;;
    --to) shift; TO=${1:-}; [ -n "$TO" ] || die 1 "--to wymaga znacznika albo skrótu sha256:…" ;;
    --no-backup) NOBACKUP=1 ;;
    --force) FORCE=1 ;;
    --restore-data) RESTORE_FLAG=1 ;;
    --host) shift; PF_HOST_ARG=${1:-}; [ -n "$PF_HOST_ARG" ] || die 1 "--host wymaga adresu (alias, nazwa DNS albo IP, opcjonalnie użytkownik@)" ;;
    -h|--help) sed -n '2,10p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) die 1 "nieznana opcja: $1" ;;
    *) if [ "$CMD" = apply ] && [ -z "$SVC" ]; then SVC=$1
       elif [ "$CMD" = rollback ] && [ -z "$ROLL_STAMP" ]; then ROLL_STAMP=$1
       else die 1 "nieoczekiwany argument: $1"; fi ;;
  esac
  shift
done
case "$CMD" in check|apply|rollback|status) ;; *) die 1 "polecenie: check | apply | rollback | status" ;; esac
if [ "$CMD" = apply ]; then
  [ -n "$SVC" ] || die 1 "apply wymaga nazwy usługi: navidrome | slskd | caddy | beets | cloudflared | discover"
  svc_valid "$SVC" || die 1 "nieznana usługa: $SVC (navidrome | slskd | caddy | beets | cloudflared | discover)"
  if [ "$NOBACKUP" = 1 ] && [ "$FORCE" != 1 ]; then die 1 "--no-backup wymaga też --force (to baza danych!)"; fi
fi
pf_select_host

WORK=$(mktemp -d "${TMPDIR:-/tmp}/piterfy-update.XXXXXX")
LOCKED=0
RDIR=""
cleanup() {
  local rc=$?
  if [ "$LOCKED" = 1 ] && [ -n "$RDIR" ]; then rsh "rm -rf '$RDIR/.update.lock'" >/dev/null 2>&1 || true; fi
  rm -rf "$WORK"
  exit "$rc"
}
trap cleanup EXIT

resolve_rdir() {
  RDIR=$(rscript D="$RDIR_IN" <<'EOF'
[ "${D:0:1}" = "~" ] && D="$HOME${D:1}"
printf '%s' "$D"
EOF
) || die 1 "nie mogę połączyć się z $HOST"
  [ -n "$RDIR" ] || die 1 "pusta ścieżka serwera"
}

take_lock() {
  if ! rscript R="$RDIR" <<'EOF'
mkdir "$R/.update.lock" 2>/dev/null || exit 1
EOF
  then die 1 "trwa inna aktualizacja (blokada $RDIR/.update.lock); jeśli to pozostałość po przerwanej, usuń katalog na serwerze"; fi
  LOCKED=1
}

# ── sondy (uruchamiane w kontenerze discover, który ma dane logowania w środowisku; nic nie wypisują poza wynikiem) ──

NAVIDROME_PROBE='
import json, os, urllib.request
base = os.environ.get("NAVIDROME_URL", "http://piterfy-navidrome:4533")
r = urllib.request.urlopen(base + "/ping", timeout=8)
assert r.status == 200, "ping %s" % r.status
req = urllib.request.Request(base + "/auth/login", data=json.dumps({"username": os.environ["NAVIDROME_USER"], "password": os.environ["NAVIDROME_PASSWORD"]}).encode(), headers={"Content-Type": "application/json"})
token = json.load(urllib.request.urlopen(req, timeout=10))["token"]
req = urllib.request.Request(base + "/api/song?_start=0&_end=1", headers={"X-ND-Authorization": "Bearer " + token})
print("count=" + urllib.request.urlopen(req, timeout=15).headers.get("X-Total-Count", "-1"))
'
SLSKD_PROBE='
import json, os, urllib.request
base = os.environ.get("SLSKD_URL", "http://piterfy-slskd:5030") + "/api/v0/"
data = json.dumps({"username": os.environ["SLSKD_USER"], "password": os.environ["SLSKD_PASSWORD"]}).encode()
token = json.load(urllib.request.urlopen(urllib.request.Request(base + "session", data=data, headers={"Content-Type": "application/json"}), timeout=10))["token"]
server = json.load(urllib.request.urlopen(urllib.request.Request(base + "server", headers={"Authorization": "Bearer " + token}), timeout=10))
print("loggedin=" + str(bool(server.get("isLoggedIn"))).lower())
'
CADDY_PROBE='
import urllib.error, urllib.request
try:
    code = urllib.request.urlopen("http://piterfy-caddy:80/", timeout=8).status
except urllib.error.HTTPError as e:
    code = e.code
print("http=%s" % code)
'

# probe NAZWA_ZMIENNEJ → wynik na stdout (kod ≠ 0 = sonda się nie udała)
probe() { printf '%s' "${!1}" | rsh "docker exec -i $DISCOVER_C python -"; }

# ── testy usług ──────────────────────────────────────────────────────────────

running() { [ "$(rsh "docker inspect --format '{{.State.Running}}' $1 2>/dev/null" || true)" = true ]; }
logs_match() { rsh "docker logs --tail 300 $1 2>&1" | grep -Eq "$2"; }

SONGS_BEFORE=-1
smoke_once() {  # smoke_once USŁUGA → 0 = ok; powód porażki w SMOKE_WHY
  local s=$1 c out
  c=$(svc_container "$s"); SMOKE_WHY=""
  running "$c" || { SMOKE_WHY="kontener $c nie działa"; return 1; }
  case "$s" in
    navidrome)
      out=$(probe NAVIDROME_PROBE 2>/dev/null) || { SMOKE_WHY="Navidrome: /ping albo logowanie nie działa"; return 1; }
      local count=${out#count=}
      if [ "$SONGS_BEFORE" -gt 0 ] 2>/dev/null; then
        local diff=$(( count > SONGS_BEFORE ? count - SONGS_BEFORE : SONGS_BEFORE - count ))
        [ $(( diff * 100 )) -le "$SONGS_BEFORE" ] || { SMOKE_WHY="Navidrome: liczba utworów $count zamiast ~$SONGS_BEFORE (±1%)"; return 1; }
      fi ;;
    slskd)
      out=$(probe SLSKD_PROBE 2>/dev/null) || { SMOKE_WHY="slskd: sesja API nie działa"; return 1; }
      [ "$out" = "loggedin=true" ] || { SMOKE_WHY="slskd: brak połączenia z Soulseek ($out)"; return 1; } ;;
    caddy)
      rsh "docker exec $c caddy validate --config /etc/caddy/Caddyfile" >/dev/null 2>&1 || { SMOKE_WHY="Caddy: Caddyfile nie przechodzi walidacji"; return 1; }
      out=$(probe CADDY_PROBE 2>/dev/null) || { SMOKE_WHY="Caddy: brak odpowiedzi"; return 1; }
      case "$out" in http=200|http=30[0-9]|http=401|http=403) ;; *) SMOKE_WHY="Caddy: nieoczekiwana odpowiedź ($out)"; return 1 ;; esac ;;
    beets) logs_match "$c" "$BEETS_RE" || { SMOKE_WHY="beets: w logu brak „${BEETS_RE}”"; return 1; } ;;
    cloudflared) logs_match "$c" "$TUNNEL_RE" || { SMOKE_WHY="cloudflared: tunel nie zgłosił połączenia"; return 1; } ;;
    discover)
      logs_match "$c" 'Start:' || { SMOKE_WHY="discover: brak linii „Start:” w logu"; return 1; }
      rsh "docker exec $c python /app/discover.py --health-check" >/dev/null 2>&1 || { SMOKE_WHY="discover: --health-check nie przeszedł"; return 1; } ;;
  esac
  return 0
}

smoke_wait() {  # smoke_wait USŁUGA: ponawia do skutku albo do PITERFY_SMOKE_TIMEOUT
  local waited=0
  while :; do
    if smoke_once "$1"; then return 0; fi
    [ "$waited" -ge "$SMOKE_TIMEOUT" ] && return 1
    sleep "$SMOKE_INTERVAL"; waited=$((waited + SMOKE_INTERVAL))
  done
}

# ── polecenia: check, status ─────────────────────────────────────────────────

do_check() {
  local json="$WORK/containers.json" fake=""
  say "Pobieram raport z serwera…"
  rsh "bash -s -- --stdout" < "$SCRIPT_DIR/containers-report.sh" > "$json" || die 1 "raport z serwera się nie udał (containers-report.sh)"
  [ -z "${PITERFY_REGISTRY_FAKE:-}" ] || fake="--fake $PITERFY_REGISTRY_FAKE"
  # shellcheck disable=SC2086
  python3 -B "$REPO/connect/stack/discover/containers.py" check --report "$json" $fake
}

do_status() {
  resolve_rdir
  say "Serwer: $HOST:$RDIR"
  say "Aktualizacje (najnowsze na dole):"
  rscript R="$RDIR" <<'EOF'
n=0
for d in $(ls -1d "$R"/backups/update-* 2>/dev/null | sort); do
  n=$((n + 1))
  s=$(basename "$d"); svc=$(sed -n 's/^SERVICE=//p' "$d/meta" 2>/dev/null); old=$(sed -n 's/^OLD_IMAGE_ID=//p' "$d/meta" 2>/dev/null | cut -c1-19)
  flag=""; [ -e "$d/.rolledback" ] && flag=" (cofnięta)"
  size=$(du -sk "$d" 2>/dev/null | cut -f1)
  printf '  %s  %-12s poprzedni obraz %s  kopia %s KB%s\n' "${s#update-}" "$svc" "$old" "${size:-?}" "$flag"
done
[ "$n" -gt 0 ] || echo "  (brak)"
EOF
  say "Kontenery:"
  local s
  for s in navidrome slskd caddy beets cloudflared discover; do
    rsh "docker inspect --format '  $(svc_container "$s"): {{.State.Status}}, obraz {{.Config.Image}}' $(svc_container "$s") 2>/dev/null || echo '  $(svc_container "$s"): brak'"
  done
}

# ── cofanie ──────────────────────────────────────────────────────────────────

# do_rollback KATALOG_KOPII RESTORE(0|1|auto): przywraca stary obraz i, gdy trzeba, dane; wynik testów decyduje o kodzie
do_rollback() {
  local dir=$1 restore=$2 s ref stamp vol backup c migrated=0 out
  out=$(rscript D="$dir" <<'EOF'
for k in SERVICE STAMP REF VOLUME BACKUP; do printf '%s=%s\n' "$k" "$(sed -n "s/^$k=//p" "$D/meta")"; done
EOF
) || { warn "nie mogę odczytać meta kopii $dir"; return 1; }
  s=$(printf '%s\n' "$out" | sed -n 's/^SERVICE=//p'); stamp=$(printf '%s\n' "$out" | sed -n 's/^STAMP=//p')
  ref=$(printf '%s\n' "$out" | sed -n 's/^REF=//p'); vol=$(printf '%s\n' "$out" | sed -n 's/^VOLUME=//p'); backup=$(printf '%s\n' "$out" | sed -n 's/^BACKUP=//p')
  [ -n "$s" ] && [ -n "$ref" ] && [ -n "$stamp" ] || { warn "meta kopii jest niepełne: $dir"; return 1; }
  c=$(svc_container "$s")
  if [ "$restore" = auto ]; then
    # nowa wersja mogła zmigrować dane: wtedy stary program ich nie przeczyta
    if rsh "docker logs --tail 500 $c 2>&1" | grep -Eiq "$MIG_RE"; then migrated=1; fi
    restore=0
    if [ "$migrated" = 1 ] && [ -n "$vol" ] && [ -n "$backup" ]; then
      restore=1
      say "Nowa wersja zmigrowała dane — wolumen zostanie odtworzony z kopii."
    fi
  fi
  if [ "$restore" = 1 ] && { [ -z "$vol" ] || [ -z "$backup" ]; }; then
    warn "ta aktualizacja nie ma kopii wolumenu — dane zostają bez zmian"
    restore=0
  fi
  say "Cofam $s do poprzedniego obrazu…"
  rscript C="$c" S="$s" REF="$ref" STAMP="$stamp" R="$RDIR" VOL="$vol" BACKUP="$backup" RESTORE="$restore" TAR="$TAR_IMAGE" <<'EOF' || return 1
set -e
cd "$R"
docker tag "piterfy-rollback/$S:$STAMP" "$REF"
if [ "$RESTORE" = 1 ]; then
  docker stop "$C" >/dev/null 2>&1 || true
  docker run --rm -v "$VOL:/data" -v "$(dirname "$BACKUP"):/backup:ro" "$TAR" sh -c "rm -rf /data/..?* /data/.[!.]* /data/* ; tar xzf /backup/$(basename "$BACKUP") -C /data"
fi
docker compose up -d --no-deps --force-recreate "piterfy-$S" >/dev/null
EOF
  if smoke_wait "$s"; then
    rscript D="$dir" <<'EOF'
touch "$D/.rolledback"
EOF
    say "✅ $s cofnięty i działa."
    return 0
  fi
  warn "po cofnięciu test nie przechodzi: $SMOKE_WHY"
  return 1
}

# ── polecenie: apply ─────────────────────────────────────────────────────────

do_apply() {
  local s=$SVC c kind vol stamp dir info cfg_image old_id state repo target_ref size_kb free_kb backup=""
  c=$(svc_container "$s"); kind=$(svc_kind "$s"); vol=$(svc_volume "$s"); stamp=$(date +%Y%m%d-%H%M%S)
  resolve_rdir
  dir="$RDIR/backups/update-$stamp-$s"
  info=$(rscript C="$c" <<'EOF'
docker inspect --format 'CFG={{.Config.Image}}
OLD={{.Image}}
RUN={{.State.Running}}' "$C" 2>/dev/null
EOF
) || die 2 "kontener $c nie istnieje na serwerze"
  cfg_image=$(printf '%s\n' "$info" | sed -n 's/^CFG=//p'); old_id=$(printf '%s\n' "$info" | sed -n 's/^OLD=//p'); state=$(printf '%s\n' "$info" | sed -n 's/^RUN=//p')
  [ "$state" = true ] || die 2 "kontener $c nie działa — najpierw go napraw (aktualizacja nie ma jak sprawdzić, czy po niej działa)"
  # repo obrazu bez znacznika i skrótu (do --to)
  repo=${cfg_image%%@*}; case "${repo##*/}" in *:*) repo=${repo%:*} ;; esac
  target_ref=""
  if [ "$kind" = pull ]; then
    if [ -n "$TO" ]; then
      case "$TO" in sha256:*) target_ref="$repo@$TO" ;; *) target_ref="$repo:$TO" ;; esac
    else
      target_ref=$cfg_image
    fi
  fi

  local plan="blokada"
  if [ -n "$vol" ] && [ "$NOBACKUP" != 1 ]; then plan="$plan → kopia wolumenu"; fi
  plan="$plan → zapis starego obrazu"
  if [ "$kind" = build ]; then
    plan="$plan → build --pull"
  else
    plan="$plan → pull $target_ref"
    if [ -n "$TO" ]; then plan="$plan + lokalny znacznik $cfg_image"; fi
  fi
  plan="$plan → recreate → testy"
  if [ -n "$vol" ]; then plan="$plan (przy porażce cofnięcie, dane z kopii tylko gdy nowa wersja je zmigrowała)"; else plan="$plan (przy porażce cofnięcie)"; fi
  say "Usługa:   $s ($c), $kind, obraz $cfg_image"
  say "Wolumen:  ${vol:-brak stanu do kopii}"
  say "Plan:     $plan"
  if [ "$DRY" = 1 ]; then say "(--dry-run: niczego nie zmieniono)"; return 0; fi

  take_lock
  if [ -n "$vol" ] && [ "$NOBACKUP" != 1 ]; then
    say "Kopia wolumenu ${vol}…"
    backup="$dir/$vol.tgz"
    local rc=0
    rscript R="$RDIR" D="$dir" VOL="$vol" TAR="$TAR_IMAGE" B="$backup" <<'EOF' || rc=$?
set -e
size_kb=$(docker run --rm -v "$VOL:/data:ro" "$TAR" du -sk /data | cut -f1)
free_kb=$(df -Pk "$R" | awk 'NR==2 {print $4}')
if [ -z "$size_kb" ] || [ -z "$free_kb" ]; then echo "nie da się ocenić rozmiaru wolumenu albo miejsca" >&2; exit 20; fi
if [ "$free_kb" -lt $(( size_kb * 2 )) ]; then echo "za mało miejsca: wolumen ${size_kb} KB, wolne ${free_kb} KB (potrzeba 2× rozmiar)" >&2; exit 20; fi
mkdir -p "$D"
docker run --rm -v "$VOL:/data:ro" -v "$D:/backup" "$TAR" tar czf "/backup/$(basename "$B")" -C /data . || { echo "tar się nie udał" >&2; exit 21; }
[ -s "$B" ] || { echo "kopia jest pusta" >&2; exit 21; }
tar tzf "$B" >/dev/null 2>&1 || { echo "kopia nie daje się odczytać" >&2; exit 21; }
printf '%s KB\n' "$(du -sk "$B" | cut -f1)"
EOF
    [ "$rc" = 0 ] || die 2 "kopia zapasowa wolumenu $vol się nie udała (kod $rc) — nic nie zmieniono"
  elif [ -n "$vol" ]; then
    warn "pominięto kopię wolumenu $vol (--no-backup --force)"
    backup=""
  fi

  if [ "$s" = navidrome ]; then
    SONGS_BEFORE=$(probe NAVIDROME_PROBE 2>/dev/null | sed -n 's/^count=//p' || true); SONGS_BEFORE=${SONGS_BEFORE:--1}
    [ "$SONGS_BEFORE" -gt 0 ] 2>/dev/null && say "Utworów przed aktualizacją: $SONGS_BEFORE" || { warn "nie udało się policzyć utworów przed aktualizacją — test po niej nie porówna liczby"; SONGS_BEFORE=-1; }
  fi

  # zapis stanu sprzed: meta, kopia plików compose, znacznik starego obrazu (żeby `docker image prune` go nie usunął)
  rscript R="$RDIR" D="$dir" S="$s" STAMP="$stamp" REF="$cfg_image" OLD="$old_id" VOL="$vol" BACKUP="$backup" KIND="$kind" SONGS="$SONGS_BEFORE" <<'EOF' || die 2 "nie mogę zapisać stanu sprzed aktualizacji — nic nie zmieniono"
set -e
mkdir -p "$D"
{ printf 'SERVICE=%s\nSTAMP=%s\nREF=%s\nOLD_IMAGE_ID=%s\nVOLUME=%s\nBACKUP=%s\nKIND=%s\nSONGS_BEFORE=%s\n' "$S" "$STAMP" "$REF" "$OLD" "$VOL" "$BACKUP" "$KIND" "$SONGS"; } > "$D/meta"
for f in docker-compose.yml docker-compose.override.yml; do [ -f "$R/$f" ] && cp "$R/$f" "$D/$f" || true; done
docker tag "$OLD" "piterfy-rollback/$S:$STAMP"
EOF

  say "Aktualizuję ${s}…"
  local rc=0
  rscript R="$RDIR" S="$s" KIND="$kind" REF="$cfg_image" TARGET="$target_ref" TO="$TO" <<'EOF' || rc=$?
set -e
cd "$R"
if [ "$KIND" = build ]; then
  docker compose build --pull "piterfy-$S"
else
  docker pull "$TARGET"
  [ -z "$TO" ] || docker tag "$TARGET" "$REF"
fi
docker compose up -d --no-deps "piterfy-$S"
EOF
  if [ "$rc" != 0 ]; then
    warn "aktualizacja się nie powiodła (pull/build/up, kod $rc)"
    do_rollback "$dir" auto && die 3 "$s cofnięty do poprzedniej wersji (stamp $stamp)" || die 4 "cofnięcie $s się nie udało — sprawdź ręcznie: $dir"
  fi

  say "Testy po aktualizacji…"
  if smoke_wait "$s"; then
    say "✅ $s zaktualizowany i działa (stamp $stamp). Cofnięcie: ops/update.sh rollback $stamp"
    prune_old "$stamp"
    return 0
  fi
  warn "test po aktualizacji nie przeszedł: $SMOKE_WHY"
  if do_rollback "$dir" auto; then die 3 "$s cofnięty do poprzedniej wersji (stamp $stamp)"; fi
  die 4 "cofnięcie $s się nie udało — sprawdź ręcznie ($dir; obraz: piterfy-rollback/$s:$stamp)"
}

# Sprzątanie: kopie i znaczniki starsze niż KEEP_DAYS dni (tylko zakończone aktualizacje, nie bieżąca)
prune_old() {  # prune_old BIEŻĄCY_STAMP: bieżącej aktualizacji nigdy nie ruszamy
  rscript R="$RDIR" DAYS="$KEEP_DAYS" CUR="${1:-}" <<'EOF' >/dev/null 2>&1 || true
now=$(date +%s)
for d in "$R"/backups/update-*; do
  [ -d "$d" ] || continue
  s=$(sed -n 's/^SERVICE=//p' "$d/meta" 2>/dev/null); st=$(sed -n 's/^STAMP=//p' "$d/meta" 2>/dev/null)
  [ -z "$CUR" ] || [ "$st" != "$CUR" ] || continue
  mtime=$(stat -c %Y "$d" 2>/dev/null || stat -f %m "$d")
  [ $(( (now - mtime) / 86400 )) -ge "$DAYS" ] || continue
  [ -z "$s" ] || [ -z "$st" ] || docker rmi "piterfy-rollback/$s:$st" >/dev/null 2>&1 || true
  rm -rf "$d"
done
EOF
}

do_rollback_cmd() {
  resolve_rdir
  local dir
  dir=$(rscript R="$RDIR" STAMP="$ROLL_STAMP" <<'EOF'
if [ -n "$STAMP" ]; then
  for d in "$R"/backups/update-"$STAMP"-*; do [ -d "$d" ] && { printf '%s' "$d"; exit 0; }; done
  exit 1
fi
for d in $(ls -1d "$R"/backups/update-* 2>/dev/null | sort -r); do [ -e "$d/.rolledback" ] || { printf '%s' "$d"; exit 0; }; done
exit 1
EOF
) || die 1 "nie ma aktualizacji do cofnięcia${ROLL_STAMP:+ o stampie $ROLL_STAMP}"
  take_lock
  say "Cofam: $dir"
  local mode=auto
  [ "$RESTORE_FLAG" = 1 ] && mode=1
  if do_rollback "$dir" "$mode"; then exit 0; fi
  die 4 "cofnięcie się nie udało — sprawdź ręcznie ($dir)"
}

case "$CMD" in
  check) do_check ;;
  status) do_status ;;
  apply) do_apply ;;
  rollback) do_rollback_cmd ;;
esac
