#!/usr/bin/env bash
# Testy update.sh i containers-report.sh bez prawdziwego serwera: ssh, docker i df to atrapy działające na lokalnym katalogu.
# Uruchom: bash connect/stack/ops/update.test.sh   (bash 3.2 z macOS wystarcza; potrzebne python3, tar)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
UPDATE="$HERE/update.sh"
REPORT="$HERE/containers-report.sh"
REPO_ROOT=$(cd "$HERE/../../.." && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/update-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
export TMPDIR="$T/tmp"; mkdir -p "$TMPDIR"
export PITERFY_NO_VERIFY=1      # atrapy ssh/docker: wybór adresu (lib-host.sh) bez sprawdzania tożsamości, testuje go hosts.test.sh
BIN="$T/bin"; mkdir -p "$BIN"

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -30; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }
exists() { if [ -e "$1" ]; then ok "$2"; else bad "$2 (brak $1)"; fi; }
absent() { if [ -e "$1" ]; then bad "$2 (istnieje $1)"; else ok "$2"; fi; }
dlog_has() { if grep -q -- "$1" "$ST/docker.log" 2>/dev/null; then ok "$2"; else bad "$2 (brak «$1» w docker.log)" "$(cat "$ST/docker.log" 2>/dev/null)"; fi; }
dlog_hasnt() { if grep -q -- "$1" "$ST/docker.log" 2>/dev/null; then bad "$2 (nie powinno być «$1»)" "$(cat "$ST/docker.log")"; else ok "$2"; fi; }

# ── atrapy ───────────────────────────────────────────────────────────────────
cat > "$BIN/fakessh" <<'EOF'
#!/usr/bin/env bash
shift                      # nazwa hosta
exec bash -c "$*"          # prawdziwy ssh też skleja argumenty i uruchamia je w powłoce serwera
EOF
# atrapa df: gdy jest $ST/df-free-kb, zgłasza taką ilość wolnego miejsca
cat > "$BIN/df" <<'EOF'
#!/usr/bin/env bash
if [ -f "$ST/df-free-kb" ]; then
  printf 'Filesystem 1024-blocks Used Available Capacity Mounted on\nfake 999999999 1 %s 1%% /\n' "$(cat "$ST/df-free-kb")"
else
  exec /bin/df "$@"
fi
EOF
# atrapa dockera. Stan w $ST: images/<znacznik> (zawartość = id obrazu), ctr/<nazwa>/{image,cfg,running}, compose/<usługa> (znacznik
# obrazu), registry/<znacznik> (id, jaki da pull), build/<usługa> (id po build), logs/<id> (log kontenera z tym obrazem),
# probe/<rodzaj>-<id> (wynik sondy), vol/<wolumen>/ (zawartość wolumenu), docker.log (kolejność poleceń).
cat > "$BIN/docker" <<'EOF'
#!/usr/bin/env bash
san() { printf '%s' "$1" | tr '/:@' '___'; }
img_id() { local f="$ST/images/$(san "$1")"; if [ -f "$f" ]; then cat "$f"; else printf '%s' "$1"; fi; }
ctr_id() { cat "$ST/ctr/$1/image" 2>/dev/null; }
L() { echo "$*" >> "$ST/docker.log"; }
case "${1:-}" in
  inspect)
    shift
    fmt=""; if [ "${1:-}" = "--format" ]; then fmt=$2; shift 2; fi
    name=$1
    [ -d "$ST/ctr/$name" ] || exit 1
    if [ -z "$fmt" ]; then cat "$ST/ctr/$name/json" 2>/dev/null || exit 1; exit 0; fi
    running=$(cat "$ST/ctr/$name/running"); status=exited; [ "$running" = true ] && status=running
    out=$fmt
    out=${out//'{{.Config.Image}}'/$(cat "$ST/ctr/$name/cfg")}
    out=${out//'{{.Image}}'/$(ctr_id "$name")}
    out=${out//'{{.State.Running}}'/$running}
    out=${out//'{{.State.Status}}'/$status}
    printf '%s\n' "$out" ;;
  image)
    [ "${2:-}" = inspect ] || exit 99
    f="$ST/imgjson/$(san "$3")"; [ -f "$f" ] && cat "$f" || exit 1 ;;
  pull)
    L "pull $2"
    [ -e "$ST/pullfail" ] && { echo "pull: błąd sieci" >&2; exit 1; }
    f="$ST/registry/$(san "$2")"; [ -f "$f" ] || { echo "pull: nie ma $2" >&2; exit 1; }
    mkdir -p "$ST/images"; cp "$f" "$ST/images/$(san "$2")" ;;
  tag)
    L "tag $2 $3"
    id=$(img_id "$2"); mkdir -p "$ST/images"; printf '%s' "$id" > "$ST/images/$(san "$3")" ;;
  rmi) L "rmi $2"; rm -f "$ST/images/$(san "$2")" ;;
  stop) L "stop $2"; echo false > "$ST/ctr/$2/running" ;;
  compose)
    shift
    case "$1" in
      build)
        svc=${@: -1}; L "build $*"
        [ -f "$ST/build/$svc" ] || { echo "build: brak wyniku dla $svc" >&2; exit 1; }
        mkdir -p "$ST/images"; cp "$ST/build/$svc" "$ST/images/$(san "$(cat "$ST/compose/$svc")")" ;;
      up)
        svc=${@: -1}; ref=$(cat "$ST/compose/$svc"); id=$(img_id "$ref")
        L "up $svc $id"
        [ -e "$ST/up-fails-$svc" ] && { echo "up: błąd" >&2; exit 1; }
        printf '%s' "$id" > "$ST/ctr/$svc/image"; echo true > "$ST/ctr/$svc/running"
        # „nowa wersja” zmienia dane w wolumenie (migracja), jeśli test tak chce
        if [ -f "$ST/migrate-$id" ]; then vol=$(cat "$ST/migrate-$id"); echo "ZMIGROWANE" > "$ST/vol/$vol/data.db"; fi ;;
      *) exit 99 ;;
    esac ;;
  logs)
    name=${@: -1}; id=$(ctr_id "$name"); cat "$ST/logs/$id" 2>/dev/null; true ;;
  exec)
    shift; while [ "${1:-}" = "-i" ]; do shift; done
    name=$1; shift
    [ "$(cat "$ST/ctr/$name/running" 2>/dev/null)" = true ] || exit 1
    case "$name $*" in
      "piterfy-discover python -")
        script=$(cat)
        pick() {  # pick RODZAJ KONTENER DOMYŚLNIE
          local id; id=$(ctr_id "$2"); local f="$ST/probe/$1-$id"
          if [ -f "$f" ]; then cat "$f"; else printf '%s\n' "$3"; fi
        }
        case "$script" in
          *'/ping'*) out=$(pick navidrome piterfy-navidrome "count=1000"); [ "$out" = fail ] && exit 1; echo "$out" ;;
          *isLoggedIn*) out=$(pick slskd piterfy-slskd "loggedin=true"); [ "$out" = fail ] && exit 1; echo "$out" ;;
          *'piterfy-caddy:80'*) out=$(pick caddy piterfy-caddy "http=200"); [ "$out" = fail ] && exit 1; echo "$out" ;;
          *) exit 98 ;;
        esac ;;
      "piterfy-caddy caddy validate"*) [ ! -e "$ST/caddy-invalid-$(ctr_id piterfy-caddy)" ] ;;
      "piterfy-discover python /app/discover.py --health-check") [ ! -e "$ST/health-fail-$(ctr_id piterfy-discover)" ] ;;
      *) echo "atrapa dockera: nieobsługiwane exec: $name $*" >&2; exit 99 ;;
    esac ;;
  run)
    shift
    vol=""; bdir=""; args=()
    while [ $# -gt 0 ]; do
      case "$1" in
        --rm) ;;
        -v) shift; m=$1; src=${m%%:*}; rest=${m#*:}; dst=${rest%%:*}
            case "$dst" in /data) vol=$src ;; /backup) bdir=$src ;; esac ;;
        *) args+=("$1") ;;
      esac
      shift
    done
    # args: IMAGE polecenie…
    set -- "${args[@]}"; shift   # bez obrazu
    case "$1" in
      du) if [ -f "$ST/volsize-$vol" ]; then printf '%s\t/data\n' "$(cat "$ST/volsize-$vol")"; else printf '%s\t/data\n' "$(du -sk "$ST/vol/$vol" | cut -f1)"; fi ;;
      tar) L "backup $vol"
           [ -e "$ST/tar-fail" ] && exit 1
           tar czf "$bdir/${3#/backup/}" -C "$ST/vol/$vol" . ;;
      sh)  L "restore $vol"
           rm -rf "$ST/vol/$vol"; mkdir -p "$ST/vol/$vol"
           file=$(printf '%s' "$3" | sed 's#.*tar xzf /backup/\([^ ]*\) .*#\1#')
           tar xzf "$bdir/$file" -C "$ST/vol/$vol" ;;
      *) echo "atrapa dockera: nieobsługiwane run: $*" >&2; exit 99 ;;
    esac ;;
  *) echo "atrapa dockera: nieobsługiwane: $*" >&2; exit 99 ;;
esac
EOF
chmod +x "$BIN/fakessh" "$BIN/df" "$BIN/docker"

# ── środowisko ───────────────────────────────────────────────────────────────
san() { printf '%s' "$1" | tr '/:@' '___'; }
mk_ctr() {  # mk_ctr USŁUGA OBRAZ ID_STAREGO ID_NOWEGO
  local svc=piterfy-$1 ref=$2 old=$3 new=$4
  mkdir -p "$ST/ctr/$svc" "$ST/images" "$ST/registry" "$ST/compose" "$ST/logs" "$ST/probe" "$ST/build"
  printf '%s' "$old" > "$ST/ctr/$svc/image"; printf '%s' "$ref" > "$ST/ctr/$svc/cfg"; echo true > "$ST/ctr/$svc/running"
  printf '%s' "$ref" > "$ST/compose/$svc"
  printf '%s' "$old" > "$ST/images/$(san "$ref")"
  printf '%s' "$new" > "$ST/registry/$(san "$ref")"
  printf '%s' "$new" > "$ST/build/$svc"
  echo "$1 start (stary)" > "$ST/logs/$old"; echo "$1 start (nowy)" > "$ST/logs/$new"
}

new_env() {
  ROOT="$T/$1"; SRV="$ROOT/server/stack"; ST="$ROOT/state"
  mkdir -p "$SRV/backups" "$SRV/discover/state" "$ST/vol/piterfy-stack_navidrome_data" "$ST/vol/piterfy-stack_slskd_data"
  export ST SRV
  : > "$ST/docker.log"
  printf 'services: {}\n# compose v1\n' > "$SRV/docker-compose.yml"
  echo "ORYGINALNA BAZA" > "$ST/vol/piterfy-stack_navidrome_data/data.db"
  echo "konfiguracja slskd" > "$ST/vol/piterfy-stack_slskd_data/slskd.yml"
  mk_ctr navidrome deluan/navidrome:latest id-nd-old id-nd-new
  mk_ctr slskd slskd/slskd:latest id-sk-old id-sk-new
  mk_ctr caddy piterfy-caddy id-cd-old id-cd-new
  mk_ctr beets piterfy-beets id-bt-old id-bt-new
  mk_ctr cloudflared cloudflare/cloudflared:latest id-cf-old id-cf-new
  mk_ctr discover python:3.12-alpine id-dc-old id-dc-new
  echo "Registered tunnel connection connIndex=0" > "$ST/logs/id-cf-new"
  echo "Registered tunnel connection connIndex=0" > "$ST/logs/id-cf-old"
  echo "beets: pilnuję /incoming" > "$ST/logs/id-bt-new"
  echo "[2026-11-29 10:00:00] Start: codziennie" > "$ST/logs/id-dc-new"
  echo "[2026-11-29 10:00:00] Start: codziennie" > "$ST/logs/id-dc-old"
  echo "beets: pilnuję /incoming" > "$ST/logs/id-bt-old"
}

run() {  # run ARGI… → OUT, RC
  OUT=$(env PITERFY_REPO="$REPO_ROOT" PITERFY_HOST=fakehost PITERFY_DIR="$SRV" PITERFY_SSH="$BIN/fakessh" \
        PITERFY_SMOKE_TIMEOUT=2 PITERFY_SMOKE_INTERVAL=1 PITERFY_TAR_IMAGE=tarimg PATH="$BIN:$PATH" ${ENVX:-} "$UPDATE" "$@" 2>&1)
  RC=$?
}
snap() { (cd "$T/$1" && find . -type f -not -name docker.log | sort | while IFS= read -r f; do printf '%s %s\n' "$(cksum < "$f")" "$f"; done); }
cur_image() { cat "$ST/ctr/piterfy-$1/image"; }
last_backup() { ls -1d "$SRV"/backups/update-* 2>/dev/null | sort | tail -1; }
vol_data() { cat "$ST/vol/piterfy-stack_navidrome_data/data.db"; }

# ═════════════════════════════════════════════════════════════════════════════
echo "U1: użycie i błędy argumentów"
new_env u1
run;                                         rc_is 1 "bez polecenia"
run apply;                                   rc_is 1 "apply bez usługi"
run apply nieznana;                          rc_is 1 "nieznana usługa"
run apply navidrome --no-backup;             rc_is 1 "--no-backup bez --force"
has "wymaga też --force" "mówi, że --no-backup wymaga --force"
run frobnicate;                              rc_is 1 "nieznane polecenie"
run apply navidrome --wat;                   rc_is 1 "nieznana opcja"

echo "U2: --dry-run niczego nie zmienia"
new_env u2
before=$(snap u2)
run apply navidrome --dry-run
rc_is 0 "dry-run"
has "Plan:" "wypisuje plan"
has "kopia wolumenu" "plan zawiera kopię wolumenu"
has "piterfy-stack_navidrome_data" "podaje wolumen"
has "niczego nie zmieniono" "mówi, że nic nie zmieniono"
eq "$(snap u2)" "$before" "nic się nie zmieniło na serwerze"
absent "$SRV/.update.lock" "blokada zdjęta"
run apply caddy --dry-run
has "build --pull" "plan Caddy używa build --pull"
hasnt "kopia wolumenu" "Caddy nie ma kopii wolumenu"

echo "U3: Navidrome — udana aktualizacja"
new_env u3
run apply navidrome
rc_is 0 "apply navidrome"
has "Kopia wolumenu" "robi kopię wolumenu"
has "Utworów przed aktualizacją: 1000" "liczy utwory przed"
has "zaktualizowany i działa" "komunikat o sukcesie"
eq "$(cur_image navidrome)" "id-nd-new" "kontener działa na nowym obrazie"
B=$(last_backup)
exists "$B/piterfy-stack_navidrome_data.tgz" "jest kopia wolumenu"
if tar tzf "$B/piterfy-stack_navidrome_data.tgz" | grep -q data.db; then ok "kopia zawiera bazę"; else bad "kopia nie zawiera bazy"; fi
exists "$B/meta" "jest meta"
exists "$B/docker-compose.yml" "jest kopia pliku compose"
STAMP=$(sed -n 's/^STAMP=//p' "$B/meta")
exists "$ST/images/piterfy-rollback_navidrome_$STAMP" "stary obraz ma znacznik cofania"
eq "$(cat "$ST/images/piterfy-rollback_navidrome_$STAMP")" "id-nd-old" "znacznik cofania wskazuje stary obraz"
dlog_has "pull deluan/navidrome:latest" "zrobił pull"
dlog_has "up piterfy-navidrome id-nd-new" "odtworzył kontener"
absent "$SRV/.update.lock" "blokada zdjęta po sukcesie"

echo "U4: test po aktualizacji nie przechodzi (bez migracji) → cofnięcie bez ruszania danych"
new_env u4
echo "fail" > "$ST/probe/navidrome-id-nd-new"
run apply navidrome
rc_is 3 "porażka testu"
has "cofnięty do poprzedniej wersji" "komunikat o cofnięciu"
eq "$(cur_image navidrome)" "id-nd-old" "wrócił stary obraz"
dlog_hasnt "restore" "dane NIE były odtwarzane"
eq "$(vol_data)" "ORYGINALNA BAZA" "baza bez zmian"
exists "$(last_backup)/.rolledback" "kopia oznaczona jako cofnięta"
absent "$SRV/.update.lock" "blokada zdjęta po cofnięciu"

echo "U5: porażka po migracji danych → wolumen odtworzony z kopii"
new_env u5
echo "goose: successfully migrated database to version 42" >> "$ST/logs/id-nd-new"
echo "piterfy-stack_navidrome_data" > "$ST/migrate-id-nd-new"      # „nowa wersja” psuje bazę przy starcie
echo "fail" > "$ST/probe/navidrome-id-nd-new"
run apply navidrome
rc_is 3 "porażka po migracji"
has "zmigrowała dane" "wykrywa migrację"
dlog_has "restore piterfy-stack_navidrome_data" "odtworzył wolumen"
eq "$(vol_data)" "ORYGINALNA BAZA" "baza wróciła z kopii"
eq "$(cur_image navidrome)" "id-nd-old" "stary obraz działa"

echo "U6: liczba utworów różni się o więcej niż 1% → porażka i cofnięcie"
new_env u6
echo "count=950" > "$ST/probe/navidrome-id-nd-new"
run apply navidrome
rc_is 3 "liczba utworów"
has "liczba utworów 950" "podaje powód"
eq "$(cur_image navidrome)" "id-nd-old" "cofnięty"
new_env u6b
echo "count=995" > "$ST/probe/navidrome-id-nd-new"
run apply navidrome
rc_is 0 "różnica 0,5% jest w normie"

echo "U7: kopia się nie udała → przerwanie przed jakąkolwiek zmianą"
new_env u7
touch "$ST/tar-fail"
before=$(snap u7)
run apply navidrome
rc_is 2 "awaria tar"
has "kopia zapasowa wolumenu" "mówi o kopii"
eq "$(cur_image navidrome)" "id-nd-old" "obraz bez zmian"
dlog_hasnt "pull" "nie było pull"
dlog_hasnt "up piterfy-navidrome" "nie odtworzono kontenera"
absent "$SRV/.update.lock" "blokada zdjęta"

echo "U8: za mało miejsca (potrzeba 2× rozmiar wolumenu)"
new_env u8
echo 5000 > "$ST/volsize-piterfy-stack_navidrome_data"
echo 8000 > "$ST/df-free-kb"
run apply navidrome
rc_is 2 "za mało miejsca"
has "za mało miejsca" "komunikat o miejscu"
dlog_hasnt "pull" "nic nie pobrano"
echo 10000 > "$ST/df-free-kb"
run apply navidrome
rc_is 0 "dokładnie 2× rozmiar wystarcza"

echo "U9: --no-backup --force pomija kopię"
new_env u9
run apply navidrome --no-backup --force
rc_is 0 "bez kopii"
has "pominięto kopię" "ostrzega o braku kopii"
dlog_hasnt "backup piterfy" "nie robił tar"
eq "$(cur_image navidrome)" "id-nd-new" "zaktualizowany"

echo "U10: pull się nie udał → cofnięcie (obraz bez zmian)"
new_env u10
touch "$ST/pullfail"
run apply navidrome
rc_is 3 "pull nie działa"
has "aktualizacja się nie powiodła" "mówi, co zawiodło"
eq "$(cur_image navidrome)" "id-nd-old" "obraz bez zmian"

echo "U11: --to ZNACZNIK ustawia lokalny znacznik i nie rusza compose"
new_env u11
printf 'id-nd-0651' > "$ST/registry/$(san deluan/navidrome:0.65.1)"
echo "navidrome start (0.65.1)" > "$ST/logs/id-nd-0651"
sum_before=$(cksum < "$SRV/docker-compose.yml")
run apply navidrome --to 0.65.1
rc_is 0 "apply --to"
dlog_has "pull deluan/navidrome:0.65.1" "pobrał wskazaną wersję"
eq "$(cur_image navidrome)" "id-nd-0651" "działa wskazana wersja"
eq "$(cat "$ST/images/$(san deluan/navidrome:latest)")" "id-nd-0651" "lokalny znacznik :latest wskazuje ją"
eq "$(cksum < "$SRV/docker-compose.yml")" "$sum_before" "plik compose bez zmian"
new_env u11b
printf 'id-nd-dig' > "$ST/registry/$(san 'deluan/navidrome@sha256:abc')"
run apply navidrome --to sha256:abc
rc_is 0 "apply --to sha256:…"
dlog_has "pull deluan/navidrome@sha256:abc" "pobrał po skrócie"

echo "U12: slskd — test połączenia z Soulseek"
new_env u12
run apply slskd
rc_is 0 "slskd ok"
eq "$(cur_image slskd)" "id-sk-new" "zaktualizowany"
exists "$(last_backup)/piterfy-stack_slskd_data.tgz" "jest kopia wolumenu slskd"
new_env u12b
echo "loggedin=false" > "$ST/probe/slskd-id-sk-new"
run apply slskd
rc_is 3 "brak logowania do Soulseek"
has "brak połączenia z Soulseek" "podaje powód"
eq "$(cur_image slskd)" "id-sk-old" "cofnięty"

echo "U13: Caddy — build --pull, walidacja Caddyfile"
new_env u13
run apply caddy
rc_is 0 "caddy ok"
dlog_has "build --pull piterfy-caddy" "zrobił build --pull"
dlog_hasnt "backup" "bez kopii wolumenu"
eq "$(cur_image caddy)" "id-cd-new" "zaktualizowany"
new_env u13b
touch "$ST/caddy-invalid-id-cd-new"
run apply caddy
rc_is 3 "Caddyfile nie przechodzi walidacji"
eq "$(cur_image caddy)" "id-cd-old" "cofnięty"
eq "$(cat "$ST/images/piterfy-caddy")" "id-cd-old" "znacznik piterfy-caddy wskazuje stary obraz"
new_env u13c
echo "http=502" > "$ST/probe/caddy-id-cd-new"
run apply caddy
rc_is 3 "Caddy odpowiada 502"

echo "U14: beets, cloudflared, discover"
new_env u14
run apply beets;        rc_is 0 "beets ok"
run apply cloudflared;  rc_is 0 "cloudflared ok"
run apply discover;     rc_is 0 "discover ok"
new_env u14b
: > "$ST/logs/id-bt-new"
run apply beets
rc_is 3 "beets bez linii gotowości"
eq "$(cur_image beets)" "id-bt-old" "beets cofnięty"
new_env u14c
echo "bez tunelu" > "$ST/logs/id-cf-new"
run apply cloudflared
rc_is 3 "tunel nie zgłosił połączenia"
new_env u14d
touch "$ST/health-fail-id-dc-new"
run apply discover
rc_is 3 "discover: --health-check nie przechodzi"

echo "U15: usługa nie działa albo nie istnieje → przerwanie"
new_env u15
echo false > "$ST/ctr/piterfy-navidrome/running"
run apply navidrome
rc_is 2 "kontener zatrzymany"
has "nie działa" "komunikat"
rm -rf "$ST/ctr/piterfy-slskd"
run apply slskd
rc_is 2 "kontener nie istnieje"

echo "U16: blokada przed równoległą aktualizacją"
new_env u16
mkdir "$SRV/.update.lock"
run apply navidrome
rc_is 1 "blokada"
has "trwa inna aktualizacja" "komunikat"
exists "$SRV/.update.lock" "cudza blokada nietknięta"
dlog_hasnt "pull" "nic nie pobrano"

echo "U17: ręczne cofnięcie po udanej aktualizacji, także z danymi"
new_env u17
run apply navidrome
rc_is 0 "aktualizacja"
STAMP=$(sed -n 's/^STAMP=//p' "$(last_backup)/meta")
echo "NOWE DANE PO AKTUALIZACJI" > "$ST/vol/piterfy-stack_navidrome_data/data.db"
run rollback
rc_is 0 "rollback"
has "cofnięty i działa" "komunikat"
eq "$(cur_image navidrome)" "id-nd-old" "stary obraz"
eq "$(vol_data)" "NOWE DANE PO AKTUALIZACJI" "bez --restore-data dane nietknięte"
exists "$(last_backup)/.rolledback" "oznaczone jako cofnięte"
run rollback
rc_is 1 "nie ma już czego cofać"
new_env u17b
run apply navidrome
echo "NOWE DANE" > "$ST/vol/piterfy-stack_navidrome_data/data.db"
run rollback --restore-data
rc_is 0 "rollback --restore-data"
eq "$(vol_data)" "ORYGINALNA BAZA" "dane odtworzone z kopii"
new_env u17c
run apply navidrome
S2=$(sed -n 's/^STAMP=//p' "$(last_backup)/meta")
run rollback "$S2"
rc_is 0 "rollback z podanym stampem"
run rollback 19990101-000000
rc_is 1 "nieznany stamp"

echo "U18: porażka cofnięcia → kod 4"
new_env u18
echo "fail" > "$ST/probe/navidrome-id-nd-new"
echo "fail" > "$ST/probe/navidrome-id-nd-old"      # stary obraz też nie przechodzi testu
run apply navidrome
rc_is 4 "cofnięcie nie przeszło testu"
has "po cofnięciu test nie przechodzi" "ostrzega"
has "sprawdź ręcznie" "prosi o ręczne sprawdzenie"

echo "U19: status"
new_env u19
run apply navidrome
run status
rc_is 0 "status"
has "navidrome" "pokazuje usługę"
has "piterfy-navidrome: running" "pokazuje kontenery"
has "kopia" "pokazuje kopie"

echo "U20: sprzątanie starych kopii (KEEP_DAYS), bieżąca zostaje"
new_env u20
mkdir -p "$SRV/backups/update-19990101-000000-slskd"
printf 'SERVICE=slskd\nSTAMP=19990101-000000\n' > "$SRV/backups/update-19990101-000000-slskd/meta"
touch -t 199901010000 "$SRV/backups/update-19990101-000000-slskd"
printf 'id-sk-old' > "$ST/images/piterfy-rollback_slskd_19990101-000000"
ENVX="PITERFY_KEEP_DAYS=1" run apply navidrome
rc_is 0 "apply z KEEP_DAYS=1"
absent "$SRV/backups/update-19990101-000000-slskd" "stara kopia usunięta"
absent "$ST/images/piterfy-rollback_slskd_19990101-000000" "stary znacznik obrazu usunięty"
exists "$(last_backup)/meta" "bieżąca kopia została"
new_env u20b
ENVX="PITERFY_KEEP_DAYS=0" run apply navidrome
rc_is 0 "apply z KEEP_DAYS=0"
exists "$(last_backup)/meta" "KEEP_DAYS=0 nie kasuje bieżącej kopii"

# ── containers-report.sh i check ─────────────────────────────────────────────
echo "R1: containers-report.sh i update.sh check (atrapa rejestru)"
new_env r1
D1="sha256:1111111111111111111111111111111111111111111111111111111111111111"
D2="sha256:2222222222222222222222222222222222222222222222222222222222222222"
mkdir -p "$ST/imgjson" "$SRV/discover/caddy"
cat > "$ST/ctr/piterfy-navidrome/json" <<EOF
[{"Image": "id-nd-old", "Config": {"Image": "deluan/navidrome:latest", "Labels": {"com.docker.compose.service": "piterfy-navidrome"}}}]
EOF
cat > "$ST/imgjson/id-nd-old" <<EOF
[{"Created": "2026-11-01T00:00:00Z", "RepoDigests": ["deluan/navidrome@$D1"], "Config": {"Labels": {"org.opencontainers.image.version": "0.64.0"}}}]
EOF
cat > "$ST/ctr/piterfy-caddy/json" <<EOF
[{"Image": "id-cd-old", "Config": {"Image": "piterfy-caddy", "Labels": {"com.docker.compose.service": "piterfy-caddy"}}}]
EOF
cat > "$ST/imgjson/id-cd-old" <<EOF
[{"Created": "2026-10-01T00:00:00Z", "RepoDigests": [], "Config": {"Labels": {"org.opencontainers.image.version": "v2.11.4"}}}]
EOF
cat > "$ST/imgjson/caddy_2-alpine" <<EOF
[{"RepoDigests": ["caddy@$D1"]}]
EOF
printf 'FROM caddy:2-builder AS builder\nRUN xcaddy build\n\nFROM --platform=linux/amd64 caddy:2-alpine\nCOPY --from=builder /usr/bin/caddy /usr/bin/caddy\n' > "$SRV/discover/caddy/Dockerfile"
cat > "$T/fake-registry.json" <<EOF
{"digests": {"deluan/navidrome:latest": "$D2", "library/caddy:2-alpine": "$D1"}, "tags": {"deluan/navidrome": ["0.64.0", "0.65.1", "latest"]}}
EOF
OUT=$(PITERFY_DIR="$SRV" PITERFY_DOCKER="$BIN/docker" PATH="$BIN:$PATH" bash "$REPORT" --stdout 2>&1); RC=$?
rc_is 0 "containers-report.sh"
exists "$SRV/discover/state/containers.json" "zapisał containers.json"
if printf '%s' "$OUT" | python3 -c '
import json, sys
d = json.load(sys.stdin)
by = {c["container"]: c for c in d["containers"]}
assert set(by) == {"piterfy-navidrome", "piterfy-caddy"}, sorted(by)
nd, cd = by["piterfy-navidrome"], by["piterfy-caddy"]
assert nd["version"] == "0.64.0" and nd["built"] is False and nd["repo_digests"][0].endswith("1111"[:4] * 16), nd
assert cd["built"] is True and cd["base_image"] == "caddy:2-alpine" and cd["base_repo_digests"], cd
' 2>"$T/py.err"; then ok "JSON ma wersję, skróty i obraz bazowy Caddy"; else bad "zły JSON raportu" "$(cat "$T/py.err")"; fi
ENVX="PITERFY_REGISTRY_FAKE=$T/fake-registry.json" run check
rc_is 0 "update.sh check"
has "navidrome .*0.64.0 → 0.65.1" "wykrywa nową wersję Navidrome"
has "(minor)" "klasyfikuje jako minor"
has "caddy .*aktualny\|caddy      aktualny" "Caddy z aktualną bazą"
has "1 do aktualizacji" "podsumowanie"
OUT=$(PITERFY_DIR="$SRV" PITERFY_DOCKER="$BIN/docker" PATH="$BIN:$PATH" bash "$REPORT" --bogus 2>&1); RC=$?
rc_is 1 "containers-report.sh: nieznana opcja"

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" = 0 ]
