#!/usr/bin/env bash
# Piterfy: wdrożenie z repozytorium na serwer jednym poleceniem, z kopią zapasową, testami po wdrożeniu i cofaniem.
# Uruchamiasz je z Maca, w repozytorium (bash 3.2 z macOS wystarcza; serwer: Linux z bash i docker).
#
#   ops/deploy.sh status                          co jest wdrożone, co czeka, czy serwer się nie rozjechał z repozytorium
#   ops/deploy.sh deploy [--dry-run] [opcje]      wdrożenie zmian od ostatnio wdrożonej wersji
#   ops/deploy.sh rollback [STAMP]                cofnięcie wdrożenia (domyślnie ostatniego niecofniętego)
#
# Adres serwera: skrypt próbuje LISTY adresów (--host, PITERFY_HOST, PITERFY_HOSTS, plik ~/.config/piterfy/hosts, alias thinkcentre)
# i bierze pierwszy, który odpowiada I jest serwerem Piterfy (katalog stosu + kontener discovera), więc po zmianie nazwy lub adresu
# serwera (Tailscale, DHCP) nie trzeba nic poprawiać w ~/.ssh/config. Szczegóły i dopisywanie adresów: ops/lib-host.sh,
# `ops/where-is-server.sh` pokazuje, który adres działa. Opcja --host ADRES wymusza jeden adres na to wywołanie.
#
# Opcje deploy:  --dry-run  tylko plan (tylko odczyt na serwerze)     --only web|server|dj|all   zakres (domyślnie all)
#                --base REV  baza zamiast .deployed-rev na serwerze    --target REV            wdrażana wersja (domyślnie HEAD)
#                --dirty     wdróż pliki z katalogu roboczego (też niezacommitowane)   --force  mimo rozjazdu (kopie i tak powstają)
#
# Co robi deploy: (1) liczy pliki zmienione między bazą a wersją docelową; (2) kontroluje rozjazd: plik na serwerze musi być
# taki jak w bazie albo już taki jak w wersji docelowej (w piterfy.js pomijany jest znacznik library.js?v=…, który wdrożenie
# podbija); (3) lokalnie sprawdza składnię (node --check, ast, bash -n); (4) robi kopię nadpisywanych plików w
# discover/backups/deploy-STAMP/ z manifestem (zostaje 10 ostatnich wdrożeń); (5) kopiuje scp do katalogu tymczasowego i
# podmienia pliki przez mv, potem porównuje sumy md5; (6) restartuje tylko to, co trzeba (discover/*.py → piterfy-discover,
# beets/* → piterfy-beets); (7) testy po restarcie (kontenery, składnia, --health-check, --discovery-stats, trasa fal);
# (8) przy porażce sam cofa wdrożenie i sprawdza stan jeszcze raz; (9) zapisuje wdrożoną wersję w .deployed-rev.
# Kod DJ (connect/server/*.py → discover/connectserver/ na serwerze): kontener piterfy-dj ma kod WBUDOWANY w obraz (Dockerfile.dj:
# COPY *.py), więc samo skopiowanie plików nic w nim nie zmienia. Skrypt po podmianie plików przebudowuje obraz i odtwarza
# kontener (docker compose z plikami -f odczytanymi z etykiety kontenera), restartuje piterfy-connect (ten sam katalog jako /app:ro),
# a testy po wdrożeniu sprawdzają, że KOD W KONTENERZE (md5 /app/*.py) jest taki jak pliki na serwerze. Rollback przywraca pliki
# i też przebudowuje obraz. Przy braku zmian w connect/server nic się nie buduje.
# Caddyfile, compose.yaml, .env i pliki Dockerfile (także Dockerfile.dj) NIE są wdrażane automatycznie: skrypt tylko głośno o nich przypomina.
#
# Ustawienia (zmienne środowiska):
#   PITERFY_HOST / PITERFY_HOSTS / ~/.config/piterfy/hosts (lista adresów serwera, patrz wyżej)  PITERFY_SSH_KEY  PITERFY_CONNECT_TIMEOUT (5 s)
#   PITERFY_DIR (~/piterfy-stack, ścieżka na serwerze)  PITERFY_REPO (korzeń repozytorium)
#   PITERFY_SSH (ssh)  PITERFY_SCP (scp)  — podmieniane w testach na atrapy   PITERFY_KEEP_STAMPS (10)
#   PITERFY_DISCOVER_CONTAINER (piterfy-discover)  PITERFY_BEETS_CONTAINER (piterfy-beets)
#   PITERFY_DJ_CONTAINER (piterfy-dj)  PITERFY_CONNECT_CONTAINER (piterfy-connect)
#   PITERFY_SMOKE_TIMEOUT (90 s)  PITERFY_SMOKE_INTERVAL (3 s)  PITERFY_BEETS_READY_RE (pilnuj)
# Kody wyjścia: 0 ok; 1 błąd użycia lub kontroli lokalnej; 2 rozjazd (nic nie zmieniono); 3 test po wdrożeniu nie przeszedł,
# wdrożenie cofnięte; 4 cofnięcie się nie udało albo nie przeszło testów (sprawdź ręcznie).

set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=${PITERFY_REPO:-$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel)}
HOST=${PITERFY_HOST:-thinkcentre}
RDIR_IN=${PITERFY_DIR:-'~/piterfy-stack'}
SSH=${PITERFY_SSH:-ssh}
SCP=${PITERFY_SCP:-scp}
DISCOVER_C=${PITERFY_DISCOVER_CONTAINER:-piterfy-discover}
BEETS_C=${PITERFY_BEETS_CONTAINER:-piterfy-beets}
DJ_C=${PITERFY_DJ_CONTAINER:-piterfy-dj}
CONNECT_C=${PITERFY_CONNECT_CONTAINER:-piterfy-connect}
KEEP=${PITERFY_KEEP_STAMPS:-10}
SMOKE_TIMEOUT=${PITERFY_SMOKE_TIMEOUT:-90}
SMOKE_INTERVAL=${PITERFY_SMOKE_INTERVAL:-3}
BEETS_RE=${PITERFY_BEETS_READY_RE:-pilnuj}
NORM_REL='discover/navidrome-ui/piterfy.js'   # plik z znacznikiem wersji library.js?v=…

say()  { printf '%s\n' "$*"; }
warn() { printf '⚠️  %s\n' "$*" >&2; }
die()  { local code=$1; shift; printf '❌ %s\n' "$*" >&2; exit "$code"; }

# wybór adresu serwera z listy (lib-host.sh); HOST, SSH i SCP ustawia dopiero pf_select_host, po sprawdzeniu argumentów
# shellcheck source=lib-host.sh
. "$SCRIPT_DIR/lib-host.sh"

# ── polecenia lokalne ────────────────────────────────────────────────────────

md5_stdin() { if command -v md5sum >/dev/null 2>&1; then md5sum | cut -d' ' -f1; else md5 -r | cut -d' ' -f1; fi; }
md5_file() { md5_stdin < "$1"; }
# znacznik wersji library.js w piterfy.js jest podbijany przy każdym wdrożeniu, więc przy porównaniach go pomijamy
norm_stream() { sed 's#library.js?v=[0-9-]*#library.js?v=X#'; }
hash_for_rel_stream() {  # $1 = rel na serwerze; treść na stdin
  if [ "$1" = "$NORM_REL" ]; then norm_stream | md5_stdin; else md5_stdin; fi
}
git_repo() { git -C "$REPO" "$@"; }

# ── polecenia zdalne ─────────────────────────────────────────────────────────

rsh() { $SSH "$HOST" "$@"; }
# rscript NAZWA=wartość ... < treść: uruchamia skrypt bash na serwerze, wartości dostaje jako zmienne (bezpiecznie cytowane)
rscript() {
  local pre="" kv
  for kv in "$@"; do pre="$pre$(printf '%s=%q' "${kv%%=*}" "${kv#*=}")"$'\n'; done
  { printf '%s' "$pre"; cat; } | rsh bash -s
}

REMOTE_LIB='
rmd5() { if command -v md5sum >/dev/null 2>&1; then md5sum "$1" | cut -d" " -f1; else md5 -r "$1" | cut -d" " -f1; fi; }
rmd5_norm() { sed "s#library.js?v=[0-9-]*#library.js?v=X#" "$1" | { if command -v md5sum >/dev/null 2>&1; then md5sum; else md5 -r; fi; } | cut -d" " -f1; }
'

# ── argumenty ────────────────────────────────────────────────────────────────

CMD=${1:-}
[ -n "$CMD" ] || { sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 1; }
shift || true
DRY=0; ONLY=all; BASE_ARG=""; TARGET_ARG=HEAD; DIRTY=0; FORCE=0; ROLL_STAMP=""
while [ $# -gt 0 ]; do
  case "$1" in
    --dry-run) DRY=1 ;;
    --only) shift; ONLY=${1:-}; case "$ONLY" in web|server|dj|all) ;; *) die 1 "--only przyjmuje web, server, dj albo all" ;; esac ;;
    --base) shift; BASE_ARG=${1:-}; [ -n "$BASE_ARG" ] || die 1 "--base wymaga rewizji" ;;
    --target) shift; TARGET_ARG=${1:-}; [ -n "$TARGET_ARG" ] || die 1 "--target wymaga rewizji" ;;
    --dirty) DIRTY=1 ;;
    --force) FORCE=1 ;;
    --host) shift; PF_HOST_ARG=${1:-}; [ -n "$PF_HOST_ARG" ] || die 1 "--host wymaga adresu (alias, nazwa DNS albo IP, opcjonalnie użytkownik@)" ;;
    -h|--help) sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    -*) die 1 "nieznana opcja: $1" ;;
    *) if [ "$CMD" = rollback ] && [ -z "$ROLL_STAMP" ]; then ROLL_STAMP=$1; else die 1 "nieoczekiwany argument: $1"; fi ;;
  esac
  shift
done
case "$CMD" in deploy|rollback|status) ;; *) die 1 "polecenie: deploy | rollback | status" ;; esac
pf_select_host

WORK=$(mktemp -d "${TMPDIR:-/tmp}/piterfy-deploy.XXXXXX")
LOCKED=0
RDIR=""
cleanup() {
  local rc=$?
  if [ "$LOCKED" = 1 ] && [ -n "$RDIR" ]; then rsh "rm -rf '$RDIR/.deploy.lock'" >/dev/null 2>&1 || true; fi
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
mkdir "$R/.deploy.lock" 2>/dev/null || exit 1
date '+%Y-%m-%d %H:%M:%S' > "$R/.deploy.lock/since"
EOF
  then die 1 "inny deploy trwa albo został zamek: $RDIR/.deploy.lock (jeśli to pewnie stary, usuń go ręcznie)"; fi
  LOCKED=1
}

# ── plan: zmienione pliki, mapowanie, kontrola rozjazdu ──────────────────────

# map_path ŚCIEŻKA_W_REPO → "kategoria<TAB>ścieżka_na_serwerze" | "manual" | pusto (ignorowane)
map_path() {
  local p=$1 rest
  case "$p" in
    connect/stack/discover/beets/Dockerfile|connect/stack/discover/beets/config.yaml|connect/stack/discover/beets/.dockerignore|connect/stack/discover/caddy/*|connect/stack/Caddyfile|connect/stack/compose.yaml|connect/stack/.env.example)
      echo manual; return ;;
    connect/stack/discover/beets/*.py)
      rest=${p#connect/stack/discover/beets/}
      case "$rest" in test_*|*/*) return ;; esac
      printf 'beets\tdiscover/beets/%s\n' "$rest"; return ;;
    connect/server/Dockerfile.dj|connect/server/compose.service.yml)
      echo manual; return ;;
    connect/server/*.py)
      rest=${p#connect/server/}
      case "$rest" in test_*|*/*) return ;; esac
      printf 'dj\tdiscover/connectserver/%s\n' "$rest"; return ;;
    connect/stack/discover/podcasts.txt) printf 'data\tdiscover/podcasts.txt\n'; return ;;
    connect/stack/discover/*.py)
      rest=${p#connect/stack/discover/}
      case "$rest" in test_*|*/*) return ;; esac
      printf 'discover\tdiscover/%s\n' "$rest"; return ;;
    connect/stack/ops/*.sh)
      rest=${p#connect/stack/ops/}
      case "$rest" in */*) return ;; esac
      printf 'ops\tops/%s\n' "$rest"; return ;;
    connect/web/*.test.cjs) return ;;
    connect/web/*)
      rest=${p#connect/web/}
      case "$rest" in */*) warn "pomijam plik w podkatalogu strony: $p"; return ;; esac
      printf 'web\tdiscover/navidrome-ui/%s\n' "$rest"; return ;;
  esac
}

scope_ok() {  # kategoria → 0, jeśli mieści się w --only
  case "$ONLY" in
    all) return 0 ;;
    web) [ "$1" = web ] ;;
    dj) [ "$1" = dj ] ;;
    server) [ "$1" != web ] ;;
  esac
}

REV_BASE=""; REV_TARGET=""; BASE_NOTE=""
PLAN="$WORK/plan.tsv"        # kategoria  rel  status  hash_bazy  hash_celu  hash_serwera  ścieżka_repo
STAGE="$WORK/stage"
MANUAL="$WORK/manual.txt"
DELETED="$WORK/deleted.txt"
NEWMD="$WORK/newmd.tsv"      # rel<TAB>md5 wdrażanej treści
RESTART=""
DJ_REBUILD=0                 # 1, gdy w planie są pliki connect/server: trzeba przebudować obraz piterfy-dj
DRIFT=0

resolve_revs() {
  local x
  x=$(git_repo rev-parse --verify "$TARGET_ARG^{commit}" 2>/dev/null) || die 1 "nieznana wersja docelowa: $TARGET_ARG"
  REV_TARGET=$x
  if [ -n "$BASE_ARG" ]; then
    REV_BASE=$(git_repo rev-parse --verify "$BASE_ARG^{commit}" 2>/dev/null) || die 1 "nieznana baza: $BASE_ARG"
    BASE_NOTE="baza z opcji --base"
    return
  fi
  local remote_rev
  remote_rev=$(rscript R="$RDIR" <<'EOF'
head -1 "$R/.deployed-rev" 2>/dev/null || true
EOF
)
  if [ -n "$remote_rev" ]; then
    REV_BASE=$(git_repo rev-parse --verify "$remote_rev^{commit}" 2>/dev/null) \
      || die 1 "wdrożona wersja z serwera ($remote_rev) nie istnieje w tym repozytorium; podaj --base"
    BASE_NOTE="baza z $RDIR/.deployed-rev"
    return
  fi
  local t
  for t in $(git_repo tag --list 'v*' --sort=-creatordate); do
    case "$(git_repo log -1 --format=%s "$t")" in
      Release*) REV_BASE=$(git_repo rev-parse "$t^{commit}"); BASE_NOTE="UWAGA: brak .deployed-rev na serwerze, zakładam bazę z tagu $t (ostatnie „Release”); sprawdź, że to faktycznie ostatnio wdrożona wersja"; return ;;
    esac
  done
  die 1 "brak .deployed-rev na serwerze i brak tagu Release; podaj --base REV"
}

content_for() {  # $1 = ścieżka w repo, $2 = rewizja ("-" = katalog roboczy) → treść na stdout
  if [ "$2" = "-" ]; then cat "$REPO/$1"; else git_repo show "$2:$1"; fi
}

build_plan() {
  : > "$PLAN"; : > "$MANUAL"; : > "$DELETED"; : > "$NEWMD"
  rm -rf "$STAGE"; mkdir -p "$STAGE"
  local raw="$WORK/changed.raw" st path m cat_ rel
  if [ "$DIRTY" = 1 ]; then
    { git_repo diff --name-status --no-renames "$REV_BASE" -- connect/stack connect/web connect/server
      git_repo ls-files --others --exclude-standard -- connect/stack connect/web connect/server | sed 's/^/A\t/'; } > "$raw"
  else
    git_repo diff --name-status --no-renames "$REV_BASE" "$REV_TARGET" -- connect/stack connect/web connect/server > "$raw"
    local dirty_mapped=""
    while IFS= read -r path; do
      [ -n "$path" ] || continue
      m=$(map_path "$path")
      case "$m" in ""|manual) continue ;; esac
      dirty_mapped="$dirty_mapped $path"
    done < <(git_repo status --porcelain -- connect/stack connect/web connect/server | sed -E 's/^.{3}//')
    [ -z "$dirty_mapped" ] || warn "niezacommitowane zmiany nie zostaną wdrożone (użyj --dirty):$dirty_mapped"
  fi

  while IFS=$'\t' read -r st path; do
    [ -n "$path" ] || continue
    m=$(map_path "$path")
    [ -n "$m" ] || continue
    if [ "$m" = manual ]; then echo "$path" >> "$MANUAL"; continue; fi
    cat_=${m%%$'\t'*}; rel=${m#*$'\t'}
    scope_ok "$cat_" || continue
    if [ "$st" = D ]; then echo "$rel" >> "$DELETED"; continue; fi
    mkdir -p "$STAGE/$(dirname "$rel")"
    if [ "$DIRTY" = 1 ]; then content_for "$path" - > "$STAGE/$rel"; else content_for "$path" "$REV_TARGET" > "$STAGE/$rel"; fi
    local bh="-"
    if [ "$st" != A ] && git_repo cat-file -e "$REV_BASE:$path" 2>/dev/null; then bh=$(content_for "$path" "$REV_BASE" | hash_for_rel_stream "$rel"); fi
    printf '%s\t%s\tzmiana\t%s\t%s\t?\t%s\n' "$cat_" "$rel" "$bh" "$(hash_for_rel_stream "$rel" < "$STAGE/$rel")" "$path" >> "$PLAN"
  done < "$raw"

  # zmiana library.js wymaga nowego znacznika wersji w piterfy.js, nawet gdy sam piterfy.js się nie zmienił
  if grep -q $'\tdiscover/navidrome-ui/library.js\t' "$PLAN" && ! grep -q $'\t'"$NORM_REL"$'\t' "$PLAN" && scope_ok web; then
    mkdir -p "$STAGE/discover/navidrome-ui"
    if [ "$DIRTY" = 1 ]; then content_for connect/web/piterfy.js - > "$STAGE/$NORM_REL"; else content_for connect/web/piterfy.js "$REV_TARGET" > "$STAGE/$NORM_REL"; fi
    local th; th=$(hash_for_rel_stream "$NORM_REL" < "$STAGE/$NORM_REL")
    printf 'web\t%s\tznacznik\t%s\t%s\t?\tconnect/web/piterfy.js\n' "$NORM_REL" "$th" "$th" >> "$PLAN"
  fi
  [ -s "$PLAN" ] || return 0

  # sumy plików na serwerze (z pominięciem znacznika w piterfy.js)
  local rels; rels=$(cut -f2 "$PLAN")
  rscript R="$RDIR" NORM="$NORM_REL" LIST="$rels" <<EOF > "$WORK/remote.tsv"
$REMOTE_LIB
printf '%s\n' "\$LIST" | while IFS= read -r rel; do
  [ -n "\$rel" ] || continue
  if [ -f "\$R/\$rel" ]; then
    if [ "\$rel" = "\$NORM" ]; then h=\$(rmd5_norm "\$R/\$rel"); else h=\$(rmd5 "\$R/\$rel"); fi
  else h=-; fi
  printf '%s\t%s\n' "\$rel" "\$h"
done
EOF

  # klasyfikacja: już wdrożony / do wdrożenia / ROZJAZD
  local tmp="$WORK/plan2.tsv" cat_ rel status bh th rh pth
  : > "$tmp"
  while IFS=$'\t' read -r cat_ rel status bh th rh pth; do
    rh=$(awk -F'\t' -v r="$rel" '$1==r {print $2}' "$WORK/remote.tsv")
    if [ "$status" = znacznik ]; then
      if [ "$rh" = "$th" ] || [ "$rh" = "-" ] || [ "$rh" = "$bh" ]; then status=znacznik; else status=ROZJAZD; fi
    elif [ "$rh" = "$th" ]; then status=wdrożony
    elif [ "$rh" = "$bh" ] || [ "$rh" = "-" ]; then
      if [ "$bh" = "-" ] && [ "$rh" != "-" ]; then status=ROZJAZD; else status=do\ wdrożenia; fi
    else status=ROZJAZD; fi
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$cat_" "$rel" "$status" "$bh" "$th" "$rh" "$pth" >> "$tmp"
  done < "$PLAN"
  mv "$tmp" "$PLAN"
  # library.js jedzie, a piterfy.js jest już identyczny (poza znacznikiem): i tak trzeba podbić znacznik
  if awk -F'\t' '$2=="discover/navidrome-ui/library.js" && $3=="do wdrożenia" {f=1} END {exit !f}' "$PLAN"; then
    awk -F'\t' -v OFS='\t' -v n="$NORM_REL" '$2==n && $3=="wdrożony" {$3="znacznik"} {print}' "$PLAN" > "$tmp" && mv "$tmp" "$PLAN"
  fi
  if grep -q $'\tROZJAZD\t' "$PLAN"; then DRIFT=1; fi
}

stamp_piterfy_js() {  # podbija znacznik library.js w wdrażanym piterfy.js i liczy nowe sumy
  local stamp=$1 f="$STAGE/$NORM_REL"
  if [ -f "$f" ] && grep -q $'\t'"$NORM_REL"$'\t' "$PLAN"; then
    sed "s#library.js?v=[0-9-]*#library.js?v=$stamp#" "$f" > "$f.new" && mv "$f.new" "$f"
  fi
}

plan_to_deploy() {  # pliki, które naprawdę pojadą (status "do wdrożenia" albo "znacznik"; przy --force także ROZJAZD)
  awk -F'\t' -v force="$FORCE" '$3=="do wdrożenia" || $3=="znacznik" || ($3=="ROZJAZD" && force==1) {print}' "$PLAN"
}

compute_restart() {  # które kontenery trzeba zrestartować (DJ_REBUILD=1: dodatkowo przebudować obraz piterfy-dj)
  local d=0 b=0 j=0 cat_ rel
  while IFS=$'\t' read -r cat_ rel _; do
    case "$cat_" in discover) d=1 ;; beets) b=1 ;; dj) j=1 ;; esac
  done < <(plan_to_deploy)
  RESTART=""; DJ_REBUILD=$j
  [ "$b" = 1 ] && RESTART="$BEETS_C"
  if [ "$d" = 1 ]; then RESTART="${RESTART:+$RESTART,}$DISCOVER_C"; fi
  if [ "$j" = 1 ]; then RESTART="${RESTART:+$RESTART,}$CONNECT_C"; fi   # piterfy-connect czyta ten sam katalog jako /app (bind mount)
  return 0
}

dj_plan_files() {  # pliki kodu DJ z planu, względem /app w kontenerze (jedna nazwa na linię)
  plan_to_deploy | awk -F'\t' '$1=="dj" {sub(/^discover\/connectserver\//, "", $2); print $2}'
}

print_plan() {
  say "Baza:  ${REV_BASE:0:10} ($BASE_NOTE)"
  say "Cel:   ${REV_TARGET:0:10}$( [ "$DIRTY" = 1 ] && echo ' + katalog roboczy (--dirty)')"
  say "Serwer: $HOST:$RDIR   zakres: $ONLY"
  if [ ! -s "$PLAN" ]; then say "Plan:  brak plików do wdrożenia."; else
    say "Plan:"
    awk -F'\t' '{printf "  %-14s %-46s %s\n", $3, $2, ($3=="ROZJAZD" ? "← serwer ma inną wersję niż baza i cel" : "")}' "$PLAN"
  fi
  if [ -s "$DELETED" ]; then say "Usunięte w repozytorium (zostają na serwerze): $(tr '\n' ' ' < "$DELETED")"; fi
  if [ -s "$MANUAL" ]; then
    printf '\n'
    say "‼️  ZMIANY, KTÓRYCH TEN SKRYPT NIE WDRAŻA (zrób ręcznie, jeśli trzeba):"
    sed 's/^/     /' "$MANUAL"
    say "   (Caddyfile → docker exec piterfy-caddy caddy reload …; compose/.env/Dockerfile → docker compose up -d --build …)"
    printf '\n'
  fi
  compute_restart
  say "Restart: ${RESTART:-nic} ;  testy po wdrożeniu: $( [ -n "$RESTART" ] && echo 'kontenery, składnia, --health-check, --discovery-stats, trasa fal' || echo 'kontener discover działa')"
  if [ "$DJ_REBUILD" = 1 ]; then
    say "Restart/przebudowa: $DJ_C (obraz), $CONNECT_C ;  test: kod w kontenerze zgodny z plikami na serwerze, log bez Traceback"
  fi
}

# ── testy po wdrożeniu ───────────────────────────────────────────────────────

PROBE_PY='import os, json, sys, urllib.request, urllib.error
base = os.environ.get("NAVIDROME_URL", "http://piterfy-navidrome:4533")
body = json.dumps({"username": os.environ["NAVIDROME_USER"], "password": os.environ["NAVIDROME_PASSWORD"]}).encode()
tok = json.load(urllib.request.urlopen(urllib.request.Request(base + "/auth/login", data=body, headers={"Content-Type": "application/json"}), timeout=20))["token"]
def get(url):
    try:
        return urllib.request.urlopen(urllib.request.Request(url, headers={"X-ND-Authorization": "Bearer " + tok}), timeout=20).status
    except urllib.error.HTTPError as e:
        return e.code
songs = json.load(urllib.request.urlopen(urllib.request.Request(base + "/api/song?_start=0&_end=1&_sort=playCount&_order=DESC", headers={"X-ND-Authorization": "Bearer " + tok}), timeout=20))
if not songs:
    print("brak utworów — pomijam"); sys.exit(0)
status = get("http://localhost:8090/piterfy-api/peaks/" + songs[0]["id"])
print("trasa fal: HTTP", status)
sys.exit(0 if status in (200, 202) else 1)
'

# smoke_run SINCE DISCOVER_RESTARTED BEETS_RESTARTED PYFILES(\n) [DJ_REBUILT DJFILES(\n)] → 0, gdy wszystko przeszło (wyniki na stdout)
smoke_run() {
  local since=$1 dr=$2 br=$3 pyfiles=$4 djr=${5:-0} djfiles=${6:-}
  rscript R="$RDIR" SINCE="$since" DC="$DISCOVER_C" BC="$BEETS_C" DR="$dr" BR="$br" PYF="$pyfiles" \
          DJC="$DJ_C" CC="$CONNECT_C" DJR="$djr" DJF="$djfiles" \
          TO="$SMOKE_TIMEOUT" IV="$SMOKE_INTERVAL" BRE="$BEETS_RE" PROBE="$PROBE_PY" <<'EOF'
fail=0
check() {
  local name=$1; shift
  local end=$(( $(date +%s) + TO )) out
  while :; do
    if out=$("$@" 2>&1); then echo "OK    $name"; return 0; fi
    if [ "$(date +%s)" -ge "$end" ]; then echo "FAIL  $name: $(printf '%s' "$out" | tail -1 | cut -c1-160)"; fail=1; return 1; fi
    sleep "$IV"
  done
}
running()  { [ "$(docker inspect -f '{{.State.Running}}' "$1" 2>/dev/null)" = true ]; }
ready_d()  { docker logs --since "$SINCE" "$DC" 2>&1 | grep -q 'Start:'; }
ready_b()  { docker logs --since "$SINCE" "$BC" 2>&1 | grep -Eq "$BRE"; }
ast_all()  { local f; printf '%s\n' "$PYF" | while IFS= read -r f; do [ -n "$f" ] || continue
               docker exec "$DC" python -I -c 'import ast,sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())' "/app/$f" || { echo "składnia: $f"; exit 1; }; done; }
health()   { docker exec "$DC" python /app/discover.py --health-check; }
stats()    { docker exec "$DC" python /app/discover.py --discovery-stats >/dev/null; }
peaks()    { printf '%s\n' "$PROBE" | docker exec -i "$DC" python -; }
# kod DJ jest wbudowany w obraz: po samym skopiowaniu plików kontener nadal ma starą wersję, więc porównujemy sumy md5
# /app/<plik> w kontenerze z plikiem w katalogu serwera, z którego budowany jest obraz (i który jest bind mountem piterfy-connect)
djcode()   { local c=$1 f hm cm bad=0
             while IFS= read -r f; do
               [ -n "$f" ] || continue
               [ -f "$R/discover/connectserver/$f" ] || continue
               hm=$(md5sum "$R/discover/connectserver/$f" | cut -d' ' -f1)
               cm=$(docker exec "$c" md5sum "/app/$f" 2>/dev/null | cut -d' ' -f1)
               if [ "$hm" != "$cm" ]; then echo "niezgodny kod w kontenerze $c: $f (kontener ${cm:-brak}, serwer $hm)"; bad=1; fi
             done < <(printf '%s\n' "$DJF")
             [ "$bad" = 0 ]; }
djlog()    { ! docker logs --since "$SINCE" "$DJC" 2>&1 | grep -q 'Traceback'; }

check "kontener $DC działa" running "$DC"
if [ "$DR" = 1 ]; then
  check "discover wystartował (log „Start:”)" ready_d
  [ -z "$PYF" ] || check "składnia wdrożonych plików py (python -I ast)" ast_all
  check "discover --health-check" health
  if docker exec "$DC" test -f /app/discovery_learn.py 2>/dev/null; then check "discover --discovery-stats" stats; fi
  if [ -f "$R/discover/peaks_api.py" ]; then check "trasa fal /piterfy-api/peaks (200/202)" peaks; fi
fi
if [ "$BR" = 1 ]; then
  check "kontener $BC działa" running "$BC"
  check "beets wystartował (log ~ $BRE)" ready_b
  [ "$DR" = 1 ] || [ -z "$PYF" ] || check "składnia wdrożonych plików py (python -I ast)" ast_all
fi
if [ "$DJR" = 1 ]; then
  check "kontener $DJC działa" running "$DJC"
  check "kontener $CC działa" running "$CC"
  [ -z "$DJF" ] || check "kod w kontenerze $DJC zgodny z plikami na serwerze" djcode "$DJC"
  [ -z "$DJF" ] || check "kod w kontenerze $CC zgodny z plikami na serwerze" djcode "$CC"
  check "log startu $DJC bez Traceback" djlog
fi
exit $fail
EOF
}

# rebuild_dj → przebudowuje obraz piterfy-dj i odtwarza kontener. Pliki compose bierze z etykiet kontenera
# (com.docker.compose.project.config_files: usługa jest zdefiniowana w kilku plikach -f), więc działa bez zgadywania nazw.
rebuild_dj() {
  rscript R="$RDIR" DJC="$DJ_C" <<'EOF'
cd "$R" || exit 1
files=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$DJC" 2>/dev/null || true)
svc=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$DJC" 2>/dev/null || true)
[ -n "$files" ] || { echo "brak etykiety com.docker.compose.project.config_files na $DJC (kontener nie pochodzi z docker compose albo nie istnieje)"; exit 1; }
args=(); IFS=, read -ra fl <<< "$files"
for f in "${fl[@]}"; do args+=(-f "$f"); done
svc=${svc:-$DJC}
out=$(docker compose "${args[@]}" build "$svc" 2>&1) || { printf '%s\n' "$out" | tail -8; echo "docker compose build $svc nie powiódł się"; exit 1; }
out=$(docker compose "${args[@]}" up -d --no-deps "$svc" 2>&1) || { printf '%s\n' "$out" | tail -8; echo "docker compose up $svc nie powiódł się"; exit 1; }
echo "obraz $svc przebudowany, kontener odtworzony"
EOF
}

restart_services() {  # $1 = lista kontenerów po przecinku → na stdout znacznik czasu SINCE
  local list=$1
  rscript LIST="$list" <<'EOF'
since=$(date -u '+%Y-%m-%dT%H:%M:%SZ')
if [ -n "$LIST" ]; then
  IFS=, read -ra names <<< "$LIST"
  docker restart "${names[@]}" >/dev/null
fi
printf '%s\n' "$since"
EOF
}

py_container_paths() {  # pliki .py z planu → ścieżki względem /app (discover/ → /app/); kod DJ ma własne testy (md5 w kontenerze)
  plan_to_deploy | awk -F'\t' '$2 ~ /^discover\/.*\.py$/ && $2 !~ /^discover\/connectserver\// {sub(/^discover\//, "", $2); print $2}'
}

# ── cofanie ──────────────────────────────────────────────────────────────────

csv_has() { case ",$1," in *",$2,"*) return 0 ;; esac; return 1; }   # (case nie może stać w $( ) — bash 3.2 z macOS go nie parsuje)

# restore_deploy STAMP [force] → przywraca pliki z kopii zapasowej, restartuje usługi z meta, sprawdza stan
restore_deploy() {
  local stamp=$1 force=${2:-0} meta restart prev
  meta=$(rscript R="$RDIR" S="$stamp" <<'EOF'
cat "$R/discover/backups/deploy-$S/meta" 2>/dev/null || true
EOF
)
  [ -n "$meta" ] || { warn "brak kopii zapasowej deploy-$stamp na serwerze"; return 1; }
  restart=$(printf '%s\n' "$meta" | sed -n 's/^restart=//p')
  prev=$(printf '%s\n' "$meta" | sed -n 's/^prev_rev=//p')
  local rebuild; rebuild=$(printf '%s\n' "$meta" | sed -n 's/^rebuild_dj=//p')
  if ! rscript R="$RDIR" S="$stamp" FORCE="$force" <<EOF
$REMOTE_LIB
set -o pipefail
DEP="\$R/discover/backups/deploy-\$S"
[ -f "\$DEP/manifest.tsv" ] || { echo "brak manifestu"; exit 1; }
bad=0
while IFS=\$'\t' read -r rel existed oldmd newmd; do
  [ -n "\$rel" ] || continue
  cur="\$R/\$rel"
  if [ "\$existed" = 1 ]; then
    mkdir -p "\$(dirname "\$cur")"
    cp -p "\$DEP/files/\$rel" "\$cur.rollback.\$\$" && mv -f "\$cur.rollback.\$\$" "\$cur" || { echo "nie udało się przywrócić \$rel"; bad=1; }
  elif [ -f "\$cur" ]; then
    if [ "\$FORCE" = 1 ] || [ "\$(rmd5 "\$cur")" = "\$newmd" ]; then rm -f "\$cur"; else echo "pomijam \$rel (zmieniony po wdrożeniu)"; fi
  fi
done < "\$DEP/manifest.tsv"
if [ "\$bad" = 0 ]; then date '+%Y-%m-%d %H:%M:%S' > "\$DEP/rolledback"; fi
exit \$bad
EOF
  then return 1; fi
  local since; since=$(restart_services "$restart") || return 1
  local rc=0 djfiles=""
  if [ "$rebuild" = 1 ]; then
    say "Przebudowa obrazu $DJ_C po cofnięciu…"
    local rb_rc=0
    rebuild_dj > "$WORK/rebuild.out" 2>&1 || rb_rc=$?
    sed 's/^/   /' "$WORK/rebuild.out"
    [ "$rb_rc" = 0 ] || { warn "przebudowa obrazu $DJ_C po cofnięciu nie powiodła się"; rc=1; }
    djfiles=$(rscript R="$RDIR" S="$stamp" <<'EOF'
awk -F'\t' '$1 ~ /^discover\/connectserver\// && $2==1 {sub(/^discover\/connectserver\//, "", $1); print $1}' "$R/discover/backups/deploy-$S/manifest.tsv" 2>/dev/null || true
EOF
)
  fi
  say "Test po cofnięciu:"
  local rd=0 rb=0
  csv_has "$restart" "$DISCOVER_C" && rd=1
  csv_has "$restart" "$BEETS_C" && rb=1
  smoke_run "$since" "$rd" "$rb" "" "${rebuild:-0}" "$djfiles" | sed 's/^/   /' || rc=1
  rscript R="$RDIR" S="$stamp" PREV="$prev" <<'EOF'
[ -z "$PREV" ] || printf '%s\n' "$PREV" > "$R/.deployed-rev"
printf '%s\trollback\t%s\t%s\n' "$S" "$PREV" "$(date '+%Y-%m-%d %H:%M:%S')" >> "$R/.deployed-history"
EOF
  return $rc
}

latest_stamp() {
  rscript R="$RDIR" <<'EOF'
for d in $(ls -1d "$R"/discover/backups/deploy-* 2>/dev/null | LC_ALL=C sort -r); do
  [ -f "$d/rolledback" ] || { basename "$d" | sed 's/^deploy-//'; break; }
done
EOF
}

# ── polecenia ────────────────────────────────────────────────────────────────

cmd_status() {
  resolve_rdir
  resolve_revs
  build_plan
  print_plan
  local behind; behind=$(git_repo rev-list --count "$REV_BASE..$REV_TARGET" 2>/dev/null || echo ?)
  say "Commitów do wdrożenia: $behind"
  if [ "$DRIFT" = 1 ]; then warn "ROZJAZD: serwer ma pliki, których nie ma w bazie ani w wersji docelowej."; fi
  say ""
  say "Ostatnie wdrożenia na serwerze:"
  rscript R="$RDIR" <<'EOF'
n=0
for d in $(ls -1d "$R"/discover/backups/deploy-* 2>/dev/null | LC_ALL=C sort -r | head -5); do
  s=$(basename "$d" | sed 's/^deploy-//')
  rev=$(sed -n 's/^rev=//p' "$d/meta" 2>/dev/null | cut -c1-10)
  rst=$(sed -n 's/^restart=//p' "$d/meta" 2>/dev/null)
  mark=""; [ -f "$d/rolledback" ] && mark="  (cofnięte)"
  printf '  %s  %s  restart: %s%s\n' "$s" "$rev" "${rst:--}" "$mark"; n=1
done
[ "$n" = 1 ] || echo "  (brak)"
[ -d "$R/.deploy.lock" ] && echo "  ‼️  zamek wdrożenia istnieje: $R/.deploy.lock"
true
EOF
  say ""
  say "Kontenery:"
  rscript DC="$DISCOVER_C" BC="$BEETS_C" DJC="$DJ_C" CC="$CONNECT_C" <<'EOF'
for c in "$DC" "$BC" "$DJC" "$CC"; do printf '  %s: %s\n' "$c" "$(docker inspect -f '{{.State.Status}}' "$c" 2>/dev/null || echo brak)"; done
EOF
  [ "$DRIFT" = 0 ] || return 2
}

cmd_deploy() {
  resolve_rdir
  resolve_revs
  build_plan
  print_plan
  if [ "$DRIFT" = 1 ] && [ "$FORCE" != 1 ]; then
    warn "ROZJAZD: na serwerze są pliki zmienione ręcznie albo wdrożone z innej wersji. Nic nie zmieniono."
    warn "Obejrzyj różnicę, a jeśli to świadome, powtórz z --force (kopie zapasowe i tak powstaną)."
    exit 2
  fi
  local n; n=$(plan_to_deploy | wc -l | tr -d ' ')
  if [ "$n" = 0 ]; then say "Nic do wdrożenia."; exit 0; fi
  [ "$DRY" = 1 ] && { say "(--dry-run: niczego nie zmieniono)"; exit 0; }

  # kontrole lokalne zanim cokolwiek ruszy się na serwerze
  local cat_ rel f bad=0
  while IFS=$'\t' read -r cat_ rel _; do
    f="$STAGE/$rel"
    case "$rel" in
      *.js)  if command -v node >/dev/null 2>&1; then node --check "$f" >/dev/null 2>&1 || { warn "składnia JS: $rel"; bad=1; }; else warn "brak node — pomijam sprawdzenie $rel"; fi ;;
      *.py)  python3 -B -c 'import ast,sys; ast.parse(open(sys.argv[1], encoding="utf-8").read())' "$f" >/dev/null 2>&1 || { warn "składnia Pythona: $rel"; bad=1; } ;;
      *.sh)  bash -n "$f" >/dev/null 2>&1 || { warn "składnia bash: $rel"; bad=1; } ;;
    esac
  done < <(plan_to_deploy)
  [ "$bad" = 0 ] || die 1 "kontrola lokalna nie przeszła; serwer nietknięty."

  local stamp base_stamp taken n_try=1
  base_stamp=$(date +%Y%m%d-%H%M%S); stamp=$base_stamp
  while :; do   # dwa wdrożenia w tej samej sekundzie dostają różne nazwy
    taken=$(rscript R="$RDIR" S="$stamp" <<'EOF'
[ -e "$R/discover/backups/deploy-$S" ] && echo yes || echo no
EOF
)
    [ "$taken" = yes ] || break
    n_try=$((n_try + 1)); stamp="$base_stamp-$n_try"
  done
  stamp_piterfy_js "$stamp"
  # lista wdrażanych plików z sumami tego, co faktycznie pojedzie
  : > "$NEWMD"
  while IFS=$'\t' read -r cat_ rel _; do printf '%s\t%s\n' "$rel" "$(md5_file "$STAGE/$rel")" >> "$NEWMD"; done < <(plan_to_deploy)
  # w katalogu tymczasowym zostają tylko wdrażane pliki
  local keep="$WORK/keep.txt"; cut -f1 "$NEWMD" > "$keep"
  ( cd "$STAGE" && find . -type f | sed 's#^\./##' | while IFS= read -r p; do grep -qxF "$p" "$keep" || rm -f "$p"; done )

  take_lock
  local prev_rev; prev_rev=$REV_BASE
  say ""
  say "Wdrożenie $stamp: kopia zapasowa i kopiowanie ($n plików)…"
  rscript R="$RDIR" S="$stamp" <<'EOF'
mkdir -p "$R/.deploy-incoming/$S" "$R/discover/backups"
EOF
  $SCP -q -r "$STAGE/." "$HOST:$RDIR/.deploy-incoming/$stamp/" || { rsh "rm -rf '$RDIR/.deploy-incoming/$stamp'" >/dev/null 2>&1 || true; die 1 "kopiowanie scp nie powiodło się; serwer nietknięty."; }

  compute_restart
  local list; list=$(cat "$NEWMD")
  if ! rscript R="$RDIR" S="$stamp" REV="$REV_TARGET" PREV="$prev_rev" RST="$RESTART" DJR="$DJ_REBUILD" LIST="$list" KEEP="$KEEP" <<EOF
$REMOTE_LIB
set -o pipefail
DEP="\$R/discover/backups/deploy-\$S"; INC="\$R/.deploy-incoming/\$S"
mkdir -p "\$DEP/files"; : > "\$DEP/manifest.tsv"
printf '%s\n' "\$LIST" | while IFS=\$'\t' read -r rel newmd; do
  [ -n "\$rel" ] || continue
  if [ -f "\$R/\$rel" ]; then mkdir -p "\$DEP/files/\$(dirname "\$rel")"; cp -p "\$R/\$rel" "\$DEP/files/\$rel"; old=\$(rmd5 "\$R/\$rel"); ex=1; else old=-; ex=0; fi
  printf '%s\t%s\t%s\t%s\n' "\$rel" "\$ex" "\$old" "\$newmd" >> "\$DEP/manifest.tsv"
done
{ echo "rev=\$REV"; echo "prev_rev=\$PREV"; echo "restart=\$RST"; echo "rebuild_dj=\$DJR"; echo "time=\$(date '+%Y-%m-%d %H:%M:%S')"; } > "\$DEP/meta"
echo "kopia zapasowa: \$DEP"
# podmiana plików (mv w obrębie jednego systemu plików, więc atomowo)
printf '%s\n' "\$LIST" | while IFS=\$'\t' read -r rel newmd; do
  [ -n "\$rel" ] || continue
  mkdir -p "\$(dirname "\$R/\$rel")"
  mv -f "\$INC/\$rel" "\$R/\$rel"
done
rm -rf "\$INC"
# sumy po podmianie
printf '%s\n' "\$LIST" | while IFS=\$'\t' read -r rel newmd; do
  [ -n "\$rel" ] || continue
  got=\$(rmd5 "\$R/\$rel"); [ "\$got" = "\$newmd" ] || { echo "SUMA NIEZGODNA: \$rel"; exit 1; }
done
echo "sumy md5 zgodne"
EOF
  then
    warn "podmiana plików albo kontrola sum nie powiodła się — cofam."
    restore_deploy "$stamp" 1 || { warn "COFNIĘCIE SIĘ NIE UDAŁO — sprawdź serwer ręcznie ($RDIR/discover/backups/deploy-$stamp)"; exit 4; }
    exit 3
  fi

  local since="" pyf
  if [ -n "$RESTART" ]; then say "Restart: $RESTART"; since=$(restart_services "$RESTART") || { warn "restart nie powiódł się — cofam."; restore_deploy "$stamp" 1 || exit 4; exit 3; }
  else since=$(restart_services ""); fi
  if [ "$DJ_REBUILD" = 1 ]; then
    say "Przebudowa obrazu $DJ_C (kod DJ jest wbudowany w obraz)…"
    local rb_rc=0
    rebuild_dj > "$WORK/rebuild.out" 2>&1 || rb_rc=$?      # (przy pipefail status potoku „| sed” zgubiłby wynik przebudowy)
    sed 's/^/   /' "$WORK/rebuild.out"
    if [ "$rb_rc" != 0 ]; then
      warn "przebudowa obrazu $DJ_C nie powiodła się — cofam."
      if restore_deploy "$stamp" 1; then warn "Cofnięto wdrożenie $stamp; serwer wrócił do wersji ${prev_rev:0:10}."; exit 3; fi
      warn "COFNIĘCIE SIĘ NIE UDAŁO — sprawdź serwer ręcznie: ops/deploy.sh status ; docker logs $DJ_C"; exit 4
    fi
  fi
  pyf=$(py_container_paths)
  say "Testy po wdrożeniu:"
  local dr=0 br=0
  case ",$RESTART," in *",$DISCOVER_C,"*) dr=1 ;; esac
  case ",$RESTART," in *",$BEETS_C,"*) br=1 ;; esac
  if smoke_run "$since" "$dr" "$br" "$pyf" "$DJ_REBUILD" "$(dj_plan_files)" | sed 's/^/   /'; then
    # wersja bazowa przesuwa się tylko po pełnym wdrożeniu z commita: --only i --dirty zostawiają starą bazę, a kolejne wdrożenie
    # i tak pominie pliki, które na serwerze są już w wersji docelowej
    local advance=0
    if [ "$ONLY" = all ] && [ "$DIRTY" = 0 ]; then advance=1; fi
    rscript R="$RDIR" S="$stamp" REV="$REV_TARGET" PREV="$prev_rev" KEEP="$KEEP" ADV="$advance" <<'EOF'
[ "$ADV" != 1 ] || printf '%s\n' "$REV" > "$R/.deployed-rev"
printf '%s\tdeploy\t%s\t%s\n' "$S" "$REV" "$(date '+%Y-%m-%d %H:%M:%S')" >> "$R/.deployed-history"
# zostaje KEEP ostatnich wdrożeń
ls -1d "$R"/discover/backups/deploy-* 2>/dev/null | LC_ALL=C sort -r | tail -n +"$((KEEP + 1))" | while IFS= read -r d; do rm -rf "$d"; done
true
EOF
    say ""
    say "✅ Wdrożone: ${REV_TARGET:0:10} (stamp $stamp). Cofnięcie: ops/deploy.sh rollback $stamp"
    return 0
  fi
  warn "test po wdrożeniu nie przeszedł — automatyczne cofnięcie."
  if restore_deploy "$stamp" 0; then
    warn "Cofnięto wdrożenie $stamp; serwer wrócił do wersji ${prev_rev:0:10}."
    exit 3
  fi
  warn "COFNIĘCIE NIE PRZESZŁO TESTÓW — sprawdź serwer ręcznie: ops/deploy.sh status ; docker logs $DISCOVER_C"
  exit 4
}

cmd_rollback() {
  resolve_rdir
  take_lock
  local stamp=${ROLL_STAMP:-}
  if [ -z "$stamp" ]; then stamp=$(latest_stamp); fi
  [ -n "$stamp" ] || die 1 "brak wdrożenia do cofnięcia"
  local latest; latest=$(latest_stamp)
  if [ "$stamp" != "$latest" ] && [ -n "$latest" ]; then warn "cofasz $stamp, ale nowsze wdrożenie ($latest) jest nadal aktywne; pliki zmienione później zostaną pominięte."; fi
  say "Cofam wdrożenie ${stamp}…"
  if restore_deploy "$stamp" "$FORCE"; then
    say "✅ Cofnięte: $stamp"
  else
    warn "Cofnięcie nie przeszło w pełni — sprawdź serwer: ops/deploy.sh status"
    exit 4
  fi
}

case "$CMD" in
  status)   cmd_status ;;
  deploy)   cmd_deploy ;;
  rollback) cmd_rollback ;;
esac
