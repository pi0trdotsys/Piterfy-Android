#!/usr/bin/env bash
# Testy deploy.sh bez prawdziwego serwera: ssh, scp i docker to atrapy działające na lokalnym katalogu.
# Uruchom: bash connect/stack/ops/deploy.test.sh   (bash 3.2 z macOS wystarcza; potrzebne git, node, python3)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DEPLOY="$HERE/deploy.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/deploy-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
export TMPDIR="$T/tmp"; mkdir -p "$TMPDIR"
export PITERFY_NO_VERIFY=1      # atrapy ssh/docker: wybór adresu (lib-host.sh) bez sprawdzania tożsamości, testuje go hosts.test.sh
BIN="$T/bin"; mkdir -p "$BIN"

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -25; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }
h() { if command -v md5sum >/dev/null 2>&1; then md5sum "$1" | cut -d' ' -f1; else md5 -r "$1" | cut -d' ' -f1; fi; }
filehas() { if grep -q -- "$2" "$1" 2>/dev/null; then ok "$3"; else bad "$3 (brak «$2» w $1)"; fi; }
exists() { if [ -e "$1" ]; then ok "$2"; else bad "$2 (brak $1)"; fi; }
absent() { if [ -e "$1" ]; then bad "$2 (istnieje $1)"; else ok "$2"; fi; }

# ── atrapy ───────────────────────────────────────────────────────────────────
cat > "$BIN/fakessh" <<'EOF'
#!/usr/bin/env bash
shift                      # nazwa hosta
exec bash -c "$*"          # prawdziwy ssh też skleja argumenty i uruchamia je w powłoce serwera
EOF
cat > "$BIN/fakescp" <<'EOF'
#!/usr/bin/env bash
args=(); for a in "$@"; do case "$a" in -*) ;; *) args+=("$a") ;; esac; done
n=${#args[@]}; dest=${args[$((n - 1))]}; dest=${dest#*:}
mkdir -p "$dest"
i=0; while [ "$i" -lt $((n - 1)) ]; do cp -R "${args[$i]}" "$dest"; i=$((i + 1)); done
EOF
cat > "$BIN/docker" <<'EOF'
#!/usr/bin/env bash
# atrapa dockera: "serwer" to katalog $SRV, stan to katalog $ST
last() { local x; for x in "$@"; do :; done; printf '%s' "$x"; }
case "${1:-}" in
  restart) shift; for c in "$@"; do echo "restart $c" >> "$ST/docker.log"; done ;;
  compose)
    shift; while [ "${1:-}" = "-f" ]; do shift 2; done
    sub=${1:-}; shift
    case "$sub" in
      build)
        svc=$(last "$@"); echo "compose build $svc" >> "$ST/docker.log"
        if [ -e "$ST/build-fail-once" ]; then rm -f "$ST/build-fail-once"; echo "ERROR: build zepsuty" >&2; exit 1; fi
        if [ -e "$ST/build-fail" ]; then echo "ERROR: build zepsuty" >&2; exit 1; fi
        # „obraz” to kopia kodu z katalogu build context; zepsuty cache (dj-stale) zostawia stary obraz
        if [ ! -e "$ST/dj-stale" ]; then mkdir -p "$ST/dj-image"; cp "$SRV"/discover/connectserver/*.py "$ST/dj-image/"; fi ;;
      up) svc=$(last "$@"); echo "compose up $svc" >> "$ST/docker.log" ;;
      *) echo "atrapa dockera: nieobsługiwane compose $sub" >&2; exit 99 ;;
    esac ;;
  inspect)
    name=$(last "$@")
    case "$*" in
      *config_files*) [ -e "$ST/no-label" ] || echo "$SRV/docker-compose.yml,$SRV/docker-compose.override.yml,$SRV/.dj-runtime.env"; exit 0 ;;
      *compose.service*) echo "piterfy-dj"; exit 0 ;;
    esac
    if [ -e "$ST/down-$name" ]; then s=false; t=exited; else s=true; t=running; fi
    case "$*" in *Running*) echo "$s" ;; *) echo "$t" ;; esac ;;
  logs)
    name=$(last "$@")
    case "$name" in
      *dj*) [ -e "$ST/dj-traceback" ] && echo "Traceback (most recent call last):" ;;
      *connect*) : ;;
      *beets*) [ -e "$ST/no-start-beets" ] || echo "beets: pilnuję /incoming" ;;
      *) [ -e "$ST/no-start" ] || echo "[2026-11-28 12:00:00] Start: codziennie od godziny 4:00" ;;
    esac ;;
  exec)
    shift; while [ "${1:-}" = "-i" ]; do shift; done; cname=$1; shift   # nazwa kontenera
    case "$*" in
      "md5sum /app/"*)
        f=${2#/app/}
        # piterfy-dj: kod wbudowany w obraz ($ST/dj-image); piterfy-connect: bind mount katalogu serwera
        case "$cname" in *connect*) src="$SRV/discover/connectserver/$f" ;; *) src="$ST/dj-image/$f" ;; esac
        [ -f "$src" ] || exit 1
        if command -v md5sum >/dev/null 2>&1; then sum=$(md5sum "$src" | cut -d" " -f1); else sum=$(md5 -r "$src" | cut -d" " -f1); fi
        echo "$sum  $2" ;;
      "python -I -c "*)
        code=$4; path=${5:-}; python3 -I -c "$code" "${path/#\/app/$SRV/discover}" ;;
      "python /app/discover.py --health-check")
        if grep -q BROKEN "$SRV/discover/discover.py"; then echo "Traceback: BROKEN" >&2; exit 1; fi; echo "Status: ok" ;;
      "python /app/discover.py --discovery-stats")
        if grep -q BROKEN "$SRV/discover/discover.py"; then exit 1; fi; echo "stats" ;;
      "test -f /app/discovery_learn.py") [ -f "$SRV/discover/discovery_learn.py" ] ;;
      "python -") cat > /dev/null
        if [ -e "$ST/peaks-fail" ]; then echo "trasa fal: HTTP 500"; exit 1; fi; echo "trasa fal: HTTP 200" ;;
      *) echo "atrapa dockera: nieobsługiwane: $*" >&2; exit 99 ;;
    esac ;;
  *) echo "atrapa dockera: nieobsługiwane: $*" >&2; exit 99 ;;
esac
EOF
chmod +x "$BIN/fakessh" "$BIN/fakescp" "$BIN/docker"

# ── środowisko: repozytorium, „serwer”, polecenia ────────────────────────────
w() { mkdir -p "$(dirname "$REPO/$1")"; printf '%s\n' "$2" > "$REPO/$1"; }   # w ŚCIEŻKA TREŚĆ
commit() { git -C "$REPO" add -A >/dev/null; git -C "$REPO" -c user.name=t -c user.email=t@t -c commit.gpgsign=false commit -q -m "$1"; git -C "$REPO" rev-parse HEAD; }
PJS_OLD="20261116-134813"
pjs() { printf "%s\n" "// piterfy $1" ";(() => { const s = document.createElement('script'); s.src = '/piterfy-ui/library.js?v=$2'; document.head.appendChild(s); })();"; }

new_env() {
  ROOT="$T/$1"; REPO="$ROOT/repo"; SRV="$ROOT/server/stack"; ST="$ROOT/state"
  mkdir -p "$REPO" "$ST" "$SRV/discover/beets" "$SRV/discover/navidrome-ui" "$SRV/discover/backups" "$SRV/ops" "$SRV/discover/connectserver" "$ST/dj-image"
  export ST SRV
  git -C "$REPO" init -q
  w connect/stack/discover/discover.py "print('discover v1')"
  w connect/stack/discover/health.py "print('health v1')"
  w connect/stack/discover/peaks_api.py "print('peaks_api v1')"
  w connect/stack/discover/test_discover.py "print('test v1')"
  w connect/stack/discover/beets/peaks.py "print('peaks v1')"
  w connect/stack/discover/beets/config.yaml "a: 1"
  w connect/stack/discover/podcasts.txt "Show | https://x/rss"
  w connect/stack/Caddyfile "# caddy v1"
  w connect/server/dj_worker.py "print('dj_worker v1')"
  w connect/server/dj_core.py "print('dj_core v1')"
  w connect/server/test_dj.py "print('test dj v1')"
  w connect/server/Dockerfile.dj "FROM python:3.12-slim"
  w connect/stack/ops/start.sh $'#!/bin/sh\necho start v1'
  mkdir -p "$REPO/connect/web"
  pjs v1 20261104-204612 > "$REPO/connect/web/piterfy.js"
  w connect/web/library.js "// lib v1"
  w connect/web/feel.js "// feel v1"
  w connect/web/appearance.css "/* css v1 */"
  w connect/web/x.test.cjs "// test"
  REV1=$(commit "Release 1"); git -C "$REPO" tag v1
  # serwer = wersja v1, ale piterfy.js ma starszy znacznik library.js (jak po poprzednich wdrożeniach)
  cp "$REPO/connect/stack/discover/discover.py" "$REPO/connect/stack/discover/health.py" "$REPO/connect/stack/discover/peaks_api.py" "$SRV/discover/"
  cp "$REPO/connect/stack/discover/podcasts.txt" "$SRV/discover/"
  cp "$REPO/connect/stack/discover/beets/peaks.py" "$SRV/discover/beets/"
  cp "$REPO/connect/stack/ops/start.sh" "$SRV/ops/"
  cp "$REPO/connect/server/dj_worker.py" "$REPO/connect/server/dj_core.py" "$REPO/connect/server/Dockerfile.dj" "$SRV/discover/connectserver/"
  cp "$REPO/connect/server/dj_worker.py" "$REPO/connect/server/dj_core.py" "$ST/dj-image/"      # obraz zbudowany z wersji v1
  cp "$REPO/connect/web/library.js" "$REPO/connect/web/feel.js" "$REPO/connect/web/appearance.css" "$SRV/discover/navidrome-ui/"
  pjs v1 "$PJS_OLD" > "$SRV/discover/navidrome-ui/piterfy.js"
}

run() {  # run ARGI… → OUT, RC
  OUT=$(PITERFY_REPO="$REPO" PITERFY_HOST=fakehost PITERFY_DIR="$SRV" PITERFY_SSH="$BIN/fakessh" PITERFY_SCP="$BIN/fakescp" \
        PITERFY_SMOKE_TIMEOUT=2 PITERFY_SMOKE_INTERVAL=1 PATH="$BIN:$PATH" ${ENVX:-} "$DEPLOY" "$@" 2>&1)
  RC=$?
}
image_has() { grep -q -- "$2" "$ST/dj-image/$1" 2>/dev/null; }
builds() { if [ -f "$ST/docker.log" ]; then grep -c "^compose build" "$ST/docker.log"; else echo 0; fi; }
snap() { (cd "$SRV" && find . -type f -not -path './discover/backups/*' | sort | while IFS= read -r f; do printf '%s %s\n' "$(h "$f")" "$f"; done); }
restarts() { if [ -f "$ST/docker.log" ]; then grep -c "^restart $1" "$ST/docker.log"; else echo 0; fi; }
deploy_dirs() { ls -1d "$SRV"/discover/backups/deploy-* 2>/dev/null | wc -l | tr -d ' '; }
last_dir() { ls -1d "$SRV"/discover/backups/deploy-* 2>/dev/null | sort | tail -1; }
stamp_of() { grep -o 'library.js?v=[0-9-]*' "$SRV/discover/navidrome-ui/piterfy.js" | sed 's/.*v=//'; }

# ═════════════════════════════════════════════════════════════════════════════
echo "S1: dry-run, baza z tagu Release, polecenia ręczne, brak zmian na serwerze"
new_env s1
w connect/stack/discover/discover.py "print('discover v2')"
w connect/stack/discover/beets/peaks.py "print('peaks v2')"
w connect/stack/discover/podcasts.txt "Show | https://x/rss | last=3"
w connect/stack/discover/test_discover.py "print('test v2')"
w connect/stack/Caddyfile "# caddy v2"
w connect/stack/discover/beets/config.yaml "a: 2"
w connect/web/library.js "// lib v2"
w connect/web/feel.js "// feel v2"
w connect/web/new.js "// new"
w connect/web/x.test.cjs "// test v2"
REV2=$(commit "change 2")
before=$(snap)
run deploy --dry-run
rc_is 0 "dry-run"
has "UWAGA: brak .deployed-rev" "podaje założoną bazę z tagu"
has "discover/discover.py" "planuje discover.py"
has "discover/beets/peaks.py" "planuje beets/peaks.py"
has "discover/navidrome-ui/new.js" "planuje nowy plik strony"
has "znacznik .*discover/navidrome-ui/piterfy.js" "zmiana library.js wymusza podbicie znacznika w piterfy.js"
hasnt "test_discover" "pomija testy Pythona"
hasnt "x.test.cjs" "pomija testy JS"
has "NIE WDRAŻA" "głośno przypomina o plikach niewdrażanych"
has "connect/stack/Caddyfile" "wymienia Caddyfile"
has "beets/config.yaml" "wymienia config beets"
has "Restart: piterfy-beets,piterfy-discover" "plan restartu"
eq "$(snap)" "$before" "dry-run nic nie zmienia na serwerze"
absent "$SRV/.deployed-rev" "dry-run nie zapisuje .deployed-rev"
eq "$(deploy_dirs)" "0" "dry-run nie tworzy kopii zapasowych"

# ═════════════════════════════════════════════════════════════════════════════
echo "S2: deploy, kopia zapasowa, restarty, znacznik, .deployed-rev, powtórka"
run deploy
rc_is 0 "deploy"
has "Wdro" "komunikat o powodzeniu"
has "sumy md5 zgodne" "weryfikacja sum"
eq "$(h "$SRV/discover/discover.py")" "$(h "$REPO/connect/stack/discover/discover.py")" "discover.py wdrożony"
eq "$(h "$SRV/discover/beets/peaks.py")" "$(h "$REPO/connect/stack/discover/beets/peaks.py")" "beets/peaks.py wdrożony"
eq "$(h "$SRV/discover/podcasts.txt")" "$(h "$REPO/connect/stack/discover/podcasts.txt")" "podcasts.txt wdrożony"
eq "$(h "$SRV/discover/navidrome-ui/new.js")" "$(h "$REPO/connect/web/new.js")" "nowy plik strony wdrożony"
absent "$SRV/discover/test_discover.py" "testy nie jadą na serwer"
absent "$SRV/discover/navidrome-ui/x.test.cjs" "testy JS nie jadą na serwer"
absent "$SRV/Caddyfile" "Caddyfile nie jest wdrażany"
st=$(stamp_of)
case "$st" in [0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9][0-9][0-9][0-9][0-9]*) ok "znacznik library.js podbity ($st)" ;; *) bad "znacznik library.js podbity (jest «${st}»)" ;; esac
[ "$st" != "$PJS_OLD" ] && ok "znacznik różni się od starego" || bad "znacznik różni się od starego"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV2" ".deployed-rev = wdrożona wersja"
eq "$(deploy_dirs)" "1" "powstała jedna kopia zapasowa"
D2=$(last_dir)
TAB=$'\t'
filehas "$D2/manifest.tsv" "discover/discover.py${TAB}1${TAB}" "manifest: discover.py istniał"
filehas "$D2/manifest.tsv" "discover/navidrome-ui/new.js${TAB}0${TAB}" "manifest: new.js jest nowy"
filehas "$D2/meta" "prev_rev=$REV1" "meta: poprzednia wersja"
filehas "$D2/files/discover/discover.py" "discover v1" "kopia zawiera starą treść discover.py"
eq "$(restarts piterfy-discover)" "1" "discover zrestartowany raz"
eq "$(restarts piterfy-beets)" "1" "beets zrestartowany raz"
run deploy
rc_is 0 "drugi deploy"
has "Nic do wdro" "nic do wdrożenia"
eq "$(restarts piterfy-discover)" "1" "bez zmian nie ma restartu"
eq "$(deploy_dirs)" "1" "bez zmian nie ma nowej kopii"

# ═════════════════════════════════════════════════════════════════════════════
echo "S3: rozjazd przerywa wdrożenie przed zmianą; --force robi kopię ręcznej wersji"
printf '%s\n' "# reka" >> "$SRV/discover/discover.py"
w connect/stack/discover/discover.py "print('discover v3')"
REV3=$(commit "change 3")
before=$(snap)
run deploy
rc_is 2 "deploy z rozjazdem"
has "ROZJAZD" "pokazuje rozjazd"
eq "$(snap)" "$before" "rozjazd: serwer nietknięty"
eq "$(deploy_dirs)" "1" "rozjazd: brak nowej kopii"
eq "$(restarts piterfy-discover)" "1" "rozjazd: brak restartu"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV2" "rozjazd: .deployed-rev bez zmian"
run deploy --force
rc_is 0 "deploy --force"
eq "$(h "$SRV/discover/discover.py")" "$(h "$REPO/connect/stack/discover/discover.py")" "--force wdrożył nową wersję"
filehas "$(last_dir)/files/discover/discover.py" "# reka" "kopia zachowała ręczną wersję"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV3" ".deployed-rev po --force"

# ═════════════════════════════════════════════════════════════════════════════
echo "S4: test po wdrożeniu nie przechodzi → automatyczne cofnięcie"
w connect/stack/discover/discover.py "print('BROKEN')"
w connect/stack/discover/discovery_learn.py "print('learn')"
w connect/web/feel.js "// feel v4"
REV4=$(commit "change 4 (zepsute)")
good_discover=$(h "$SRV/discover/discover.py"); good_feel=$(h "$SRV/discover/navidrome-ui/feel.js")
dirs_before=$(deploy_dirs); rs_before=$(restarts piterfy-discover)
run deploy
rc_is 3 "uszkodzone wdrożenie"
has "FAIL" "raport testu pokazuje porażkę"
has "automatyczne cofni" "informuje o automatycznym cofnięciu"
eq "$(h "$SRV/discover/discover.py")" "$good_discover" "discover.py przywrócony"
eq "$(h "$SRV/discover/navidrome-ui/feel.js")" "$good_feel" "feel.js przywrócony"
absent "$SRV/discover/discovery_learn.py" "nowy plik usunięty przy cofnięciu"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV3" ".deployed-rev bez zmian po cofnięciu"
exists "$(last_dir)/rolledback" "kopia oznaczona jako cofnięta"
eq "$(deploy_dirs)" "$((dirs_before + 1))" "kopia zachowana"
eq "$(restarts piterfy-discover)" "$((rs_before + 2))" "discover zrestartowany po wdrożeniu i po cofnięciu"
has "Test po cofni" "po cofnięciu stan jest sprawdzany"
echo "S4b: brak startu kontenera (log bez „Start:”) też cofa"
w connect/stack/discover/discover.py "print('discover v5')"
REV5=$(commit "change 5")
: > "$ST/no-start"
run deploy
rc_is 4 "start nie nastąpił także po cofnięciu → kod 4 (cofnięcie też nie przeszło testu)"
has "COFNI" "ostrzega, że cofnięcie nie przeszło testów"
rm -f "$ST/no-start"
eq "$(h "$SRV/discover/discover.py")" "$good_discover" "mimo to pliki przywrócone"
echo "S4c: trasa fal zwraca 500 → cofnięcie"
: > "$ST/peaks-fail"
run deploy
rc_is 4 "trasa fal 500 psuje także test po cofnięciu (atrapa nadal zwraca 500)"
rm -f "$ST/peaks-fail"
eq "$(h "$SRV/discover/discover.py")" "$good_discover" "pliki przywrócone po błędzie trasy fal"

# ═════════════════════════════════════════════════════════════════════════════
echo "S5: ręczne cofanie, łańcuch"
new_env s5
w connect/stack/discover/discover.py "print('discover v2')"; w connect/web/feel.js "// feel v2"; commit "c2" >/dev/null
run deploy; rc_is 0 "deploy v2"
D_a=$(last_dir)
w connect/stack/discover/discover.py "print('discover v3')"; w connect/web/feel.js "// feel v3"; REV_C3=$(commit "c3")
sleep 1
run deploy; rc_is 0 "deploy v3"
filehas "$SRV/discover/discover.py" "discover v3" "v3 na serwerze"
run status
has "Ostatnie wdro" "status listuje wdrożenia"
run rollback
rc_is 0 "rollback"
filehas "$SRV/discover/discover.py" "discover v2" "cofnięto do v2"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v2" "feel cofnięty do v2"
eq "$(head -1 "$SRV/.deployed-rev")" "$(git -C "$REPO" rev-parse HEAD~1)" ".deployed-rev wrócił do poprzedniej wersji"
exists "$(last_dir)/rolledback" "ostatnia kopia oznaczona jako cofnięta"
run rollback
rc_is 0 "drugi rollback (starsze wdrożenie)"
filehas "$SRV/discover/discover.py" "discover v1" "cofnięto do v1"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV1" ".deployed-rev = baza z tagu"
run rollback
rc_is 1 "nie ma już czego cofać"
has "brak wdro" "komunikat o braku wdrożeń"
echo "S5b: rollback pomija plik zmieniony po wdrożeniu"
new_env s5b
w connect/stack/discover/health.py "print('health v2')"; commit "c2" >/dev/null
run deploy; rc_is 0 "deploy"
printf '%s\n' "# potem" >> "$SRV/discover/health.py"
run rollback; rc_is 0 "rollback"
filehas "$SRV/discover/health.py" "health v1" "stary plik przywrócony z kopii (nadpisuje zmianę po wdrożeniu)"
w connect/stack/discover/discovery_learn.py "print('x')"; commit "c3" >/dev/null
run deploy; rc_is 0 "deploy z nowym plikiem"
printf '%s\n' "# potem" >> "$SRV/discover/discovery_learn.py"
run rollback; rc_is 0 "rollback"
has "pomijam discover/discovery_learn.py" "nowy plik zmieniony po wdrożeniu nie jest kasowany"
exists "$SRV/discover/discovery_learn.py" "plik został"

# ═════════════════════════════════════════════════════════════════════════════
echo "S6: retencja kopii zapasowych"
new_env s6
export PITERFY_KEEP_STAMPS=3
i=2; while [ "$i" -le 6 ]; do w connect/web/appearance.css "/* css v$i */"; commit "c$i" >/dev/null; run deploy; rc_is 0 "deploy $i"; i=$((i + 1)); done
unset PITERFY_KEEP_STAMPS
eq "$(deploy_dirs)" "3" "zostają 3 ostatnie kopie"

# ═════════════════════════════════════════════════════════════════════════════
echo "S7: kontrola lokalna przed ruszeniem serwera"
new_env s7
echo "to nie jest poprawny JS (" > "$REPO/connect/web/feel.js"; commit "zepsuty js" >/dev/null
before=$(snap)
run deploy
rc_is 1 "błąd składni JS"
has "składnia JS" "wskazuje plik"
eq "$(snap)" "$before" "serwer nietknięty"
eq "$(deploy_dirs)" "0" "brak kopii"
w connect/web/feel.js "// feel ok"; w connect/stack/discover/health.py "def ("; commit "zepsuty py" >/dev/null
run deploy
rc_is 1 "błąd składni Pythona"
has "składnia Pythona" "wskazuje plik"
eq "$(snap)" "$before" "serwer nietknięty (py)"
absent "$SRV/discover/backups/__pycache__" "brak śmieci"
absent "$REPO/connect/stack/discover/__pycache__" "nie tworzy __pycache__ w repozytorium"

# ═════════════════════════════════════════════════════════════════════════════
echo "S8: zamek wdrożenia"
new_env s8
w connect/stack/discover/health.py "print('health v2')"; commit "c2" >/dev/null
mkdir "$SRV/.deploy.lock"
before=$(snap)
run deploy
rc_is 1 "zamek istnieje"
has "deploy.lock" "wskazuje zamek"
eq "$(snap)" "$before" "serwer nietknięty"
exists "$SRV/.deploy.lock" "cudzy zamek nie jest usuwany"
rmdir "$SRV/.deploy.lock"
run deploy
rc_is 0 "po usunięciu zamka działa"
absent "$SRV/.deploy.lock" "własny zamek zdjęty po wdrożeniu"

# ═════════════════════════════════════════════════════════════════════════════
echo "S9: status"
new_env s9
w connect/stack/discover/health.py "print('health v2')"; commit "c2" >/dev/null
run status
rc_is 0 "status"
has "Commitów do wdro" "liczy commity"
has "piterfy-discover: running" "stan kontenerów"
run deploy; rc_is 0 "deploy"
run status
rc_is 0 "status po wdrożeniu"
has "brak plik" "po wdrożeniu nic nie czeka"
printf '%s\n' "# reka" >> "$SRV/discover/health.py"
w connect/stack/discover/health.py "print('health v3')"; commit "c3" >/dev/null
run status
rc_is 2 "status z rozjazdem"
has "ROZJAZD" "status pokazuje rozjazd"

# ═════════════════════════════════════════════════════════════════════════════
echo "S10: --only web i dobór restartów"
new_env s10
w connect/stack/discover/discover.py "print('discover v2')"; w connect/web/feel.js "// feel v2"; commit "c2" >/dev/null
run deploy --only web
rc_is 0 "deploy --only web"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v2" "strona wdrożona"
filehas "$SRV/discover/discover.py" "discover v1" "serwer Pythona nietknięty"
eq "$(restarts piterfy-discover)" "0" "--only web nie restartuje"
run deploy --only server
rc_is 0 "deploy --only server"
filehas "$SRV/discover/discover.py" "discover v2" "serwer Pythona wdrożony"
eq "$(restarts piterfy-discover)" "1" "discover zrestartowany"
eq "$(restarts piterfy-beets)" "0" "beets nie zrestartowany"
w connect/stack/discover/beets/peaks.py "print('peaks v2')"; commit "c3" >/dev/null
run deploy
rc_is 0 "zmiana tylko w beets"
eq "$(restarts piterfy-beets)" "1" "beets zrestartowany"
eq "$(restarts piterfy-discover)" "1" "discover nie restartowany ponownie"
w connect/web/appearance.css "/* v3 */"; commit "c4" >/dev/null
run deploy
rc_is 0 "zmiana tylko strony"
eq "$(restarts piterfy-discover)" "1" "strona: bez restartu discovera"
eq "$(restarts piterfy-beets)" "1" "strona: bez restartu beets"

# ═════════════════════════════════════════════════════════════════════════════
echo "S11: --dirty i ostrzeżenie o niezacommitowanych zmianach"
new_env s11
w connect/web/feel.js "// feel dirty"
run deploy
rc_is 0 "deploy bez --dirty"
has "niezacommitowane" "ostrzega o niezacommitowanych zmianach"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v1" "niezacommitowane nie pojechało"
run deploy --dirty
rc_is 0 "deploy --dirty"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel dirty" "--dirty wdrożył katalog roboczy"
w connect/stack/discover/health.py "print('untracked-edit')"
run deploy --dirty
rc_is 0 "--dirty z kolejną zmianą"
filehas "$SRV/discover/health.py" "untracked-edit" "kolejna zmiana wdrożona"

# ═════════════════════════════════════════════════════════════════════════════
echo "S12: kod DJ: plan, dry-run, deploy z przebudową obrazu i restartem piterfy-connect"
new_env s12
w connect/server/dj_worker.py "print('dj_worker v2')"
w connect/server/test_dj.py "print('test dj v2')"
w connect/server/Dockerfile.dj "FROM python:3.13-slim"
REV12=$(commit "dj v2")
before=$(snap)
run deploy --dry-run
rc_is 0 "dry-run z kodem DJ"
has "discover/connectserver/dj_worker.py" "planuje dj_worker.py"
hasnt "test_dj" "pomija testy kodu DJ"
has "Restart/przebudowa: piterfy-dj (obraz), piterfy-connect" "plan: przebudowa obrazu DJ i restart connect"
has "Dockerfile.dj" "Dockerfile.dj tylko wymieniony (nie jest wdrażany)"
has "NIE WDRAŻA" "przypomnienie o plikach niewdrażanych"
eq "$(snap)" "$before" "dry-run nic nie zmienia na serwerze"
eq "$(builds)" "0" "dry-run niczego nie buduje"
run deploy
rc_is 0 "deploy kodu DJ"
has "Przebudowa obrazu piterfy-dj" "informuje o przebudowie obrazu"
has "kod w kontenerze piterfy-dj zgodny" "test: kod w kontenerze DJ zgodny z plikami"
has "kod w kontenerze piterfy-connect zgodny" "test: kod w kontenerze connect zgodny z plikami"
has "log startu piterfy-dj bez Traceback" "test: log startu bez Traceback"
eq "$(h "$SRV/discover/connectserver/dj_worker.py")" "$(h "$REPO/connect/server/dj_worker.py")" "dj_worker.py wdrożony do connectserver"
absent "$SRV/discover/connectserver/test_dj.py" "testy DJ nie jadą na serwer"
filehas "$SRV/discover/connectserver/Dockerfile.dj" "python:3.12" "Dockerfile.dj nie został wdrożony"
if image_has dj_worker.py "dj_worker v2"; then ok "obraz zbudowany z nowego kodu"; else bad "obraz zbudowany z nowego kodu"; fi
eq "$(builds)" "1" "obraz przebudowany raz"
filehas "$ST/docker.log" "^compose up piterfy-dj" "kontener DJ odtworzony"
eq "$(restarts piterfy-connect)" "1" "piterfy-connect zrestartowany"
eq "$(restarts piterfy-discover)" "0" "discover nie restartowany"
eq "$(restarts piterfy-beets)" "0" "beets nie restartowany"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV12" ".deployed-rev po wdrożeniu DJ"
D12=$(last_dir)
filehas "$D12/manifest.tsv" "discover/connectserver/dj_worker.py" "manifest zawiera kod DJ"
filehas "$D12/meta" "rebuild_dj=1" "meta pamięta przebudowę obrazu"
filehas "$D12/files/discover/connectserver/dj_worker.py" "dj_worker v1" "kopia zawiera starą treść"
run deploy
rc_is 0 "powtórka"
has "Nic do wdro" "nic do wdrożenia"
eq "$(builds)" "1" "bez zmian nic się nie buduje"

echo "S12b: zmiany poza connect/server nie budują obrazu"
w connect/stack/discover/discover.py "print('discover v2')"; w connect/web/feel.js "// feel v2"; commit "bez dj" >/dev/null
run deploy
rc_is 0 "deploy bez kodu DJ"
eq "$(builds)" "1" "obraz DJ nietknięty"
eq "$(restarts piterfy-connect)" "1" "connect nie restartowany bez zmian DJ"
hasnt "Przebudowa obrazu" "brak komunikatu o przebudowie"

echo "S12c: zmiana TYLKO kodu DJ nie restartuje discovera i beets"
w connect/server/dj_core.py "print('dj_core v2')"; commit "dj core v2" >/dev/null
rs_d=$(restarts piterfy-discover); rs_b=$(restarts piterfy-beets)
run deploy
rc_is 0 "deploy samego dj_core"
eq "$(restarts piterfy-discover)" "$rs_d" "discover nie restartowany"
eq "$(restarts piterfy-beets)" "$rs_b" "beets nie restartowany"
eq "$(builds)" "2" "drugie przebudowanie obrazu"
if image_has dj_core.py "dj_core v2"; then ok "obraz ma nowy dj_core"; else bad "obraz ma nowy dj_core"; fi

# ═════════════════════════════════════════════════════════════════════════════
echo "S13: obraz nie zawiera nowego kodu (cache) → test wykrywa, wdrożenie cofnięte"
new_env s13
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
: > "$ST/dj-stale"
run deploy
rc_is 3 "stary obraz po wdrożeniu"
has "FAIL  kod w kontenerze piterfy-dj" "test pokazuje rozjazd kodu w kontenerze"
has "niezgodny kod w kontenerze piterfy-dj: dj_worker.py" "wskazuje plik z rozjazdem"
has "automatyczne cofni" "automatyczne cofnięcie"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "plik na serwerze przywrócony"
exists "$(last_dir)/rolledback" "kopia oznaczona jako cofnięta"
eq "$(builds)" "2" "obraz przebudowany też przy cofnięciu"
has "Test po cofni" "po cofnięciu kod w kontenerze jest sprawdzany"
eq "$(head -1 "$SRV/.deployed-rev")" "$REV1" ".deployed-rev bez zmian"
rm -f "$ST/dj-stale"

echo "S13b: Traceback w logu startu kontenera DJ → cofnięcie"
new_env s13b
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
: > "$ST/dj-traceback"
run deploy
rc_is 4 "Traceback w logu (atrapa nadal go zwraca także po cofnięciu)"
has "FAIL  log startu piterfy-dj" "test pokazuje Traceback"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "pliki mimo to przywrócone"
rm -f "$ST/dj-traceback"

echo "S13c: przebudowa obrazu nie powiodła się → cofnięcie plików i obrazu"
new_env s13c
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
: > "$ST/build-fail-once"
run deploy
rc_is 3 "pierwszy build pada, cofnięcie się udaje"
has "przebudowa obrazu piterfy-dj nie powiod" "informuje o błędzie przebudowy"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "plik przywrócony"
if image_has dj_worker.py "dj_worker v1"; then ok "obraz wrócił do starego kodu"; else bad "obraz wrócił do starego kodu"; fi
eq "$(builds)" "2" "build + build po cofnięciu"
echo "S13d: build pada także po cofnięciu → kod 4"
new_env s13d
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
: > "$ST/build-fail"
run deploy
rc_is 4 "build pada zawsze"
has "COFNI" "ostrzega o nieudanym cofnięciu"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "pliki przywrócone"
rm -f "$ST/build-fail"
echo "S13e: brak etykiety compose na kontenerze DJ"
new_env s13e
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
: > "$ST/no-label"
run deploy
has "brak etykiety com.docker.compose.project.config_files" "czytelny komunikat o braku etykiety"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "pliki przywrócone"
rm -f "$ST/no-label"

# ═════════════════════════════════════════════════════════════════════════════
echo "S14: ręczny rollback kodu DJ przywraca pliki i obraz"
new_env s14
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
run deploy; rc_is 0 "deploy v2"
if image_has dj_worker.py "dj_worker v2"; then ok "obraz v2"; else bad "obraz v2"; fi
run rollback
rc_is 0 "rollback kodu DJ"
has "Przebudowa obrazu piterfy-dj po cofni" "rollback przebudowuje obraz"
has "kod w kontenerze piterfy-dj zgodny" "po cofnięciu kod w kontenerze zgodny"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v1" "plik wrócił do v1"
if image_has dj_worker.py "dj_worker v1"; then ok "obraz wrócił do v1"; else bad "obraz wrócił do v1"; fi
eq "$(builds)" "2" "dwa buildy: wdrożenie i cofnięcie"
eq "$(restarts piterfy-connect)" "2" "connect zrestartowany przy wdrożeniu i cofnięciu"
exists "$(last_dir)/rolledback" "kopia oznaczona jako cofnięta"

# ═════════════════════════════════════════════════════════════════════════════
echo "S15: --only dj, server, web, all"
new_env s15
w connect/stack/discover/discover.py "print('discover v2')"; w connect/web/feel.js "// feel v2"; w connect/server/dj_worker.py "print('dj_worker v2')"
commit "wszystko v2" >/dev/null
run deploy --only dj
rc_is 0 "--only dj"
filehas "$SRV/discover/connectserver/dj_worker.py" "dj_worker v2" "DJ wdrożony"
filehas "$SRV/discover/discover.py" "discover v1" "discover nietknięty"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v1" "strona nietknięta"
eq "$(restarts piterfy-discover)" "0" "--only dj nie restartuje discovera"
eq "$(builds)" "1" "--only dj buduje obraz"
run deploy --only web
rc_is 0 "--only web"
eq "$(builds)" "1" "--only web nie buduje obrazu DJ"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v2" "strona wdrożona"
run deploy --only server
rc_is 0 "--only server"
filehas "$SRV/discover/discover.py" "discover v2" "serwer Pythona wdrożony"
eq "$(builds)" "1" "kod DJ był już wdrożony, nie buduje ponownie"
run deploy --only nic
rc_is 1 "zła wartość --only"
has "web, server, dj albo all" "komunikat o poprawnych wartościach"
new_env s15b
w connect/server/dj_worker.py "print('dj_worker v2')"; w connect/web/feel.js "// feel v2"; commit "dj+web" >/dev/null
run deploy --only server
rc_is 0 "--only server obejmuje kod DJ"
eq "$(builds)" "1" "--only server buduje obraz DJ"
filehas "$SRV/discover/navidrome-ui/feel.js" "feel v1" "--only server nie rusza strony"

# ═════════════════════════════════════════════════════════════════════════════
echo "S16: rozjazd kodu DJ na serwerze (ręczna edycja) przerywa wdrożenie; status pokazuje kontenery DJ"
new_env s16
printf '%s\n' "# reka" >> "$SRV/discover/connectserver/dj_worker.py"
w connect/server/dj_worker.py "print('dj_worker v2')"; commit "dj v2" >/dev/null
before=$(snap)
run deploy
rc_is 2 "rozjazd kodu DJ"
has "ROZJAZD" "pokazuje rozjazd"
eq "$(snap)" "$before" "serwer nietknięty"
eq "$(builds)" "0" "nic nie zbudowano"
run status
has "piterfy-dj: running" "status pokazuje kontener DJ"
has "piterfy-connect: running" "status pokazuje kontener connect"

echo "S17: skrypty kopii zapasowej (ops/backup*.sh, restore.sh, install-backup-cron.sh) trafiają na serwer"
new_env s17
w connect/stack/ops/backup.sh $'#!/usr/bin/env bash\necho backup v1'
w connect/stack/ops/backup-lib.sh $'#!/usr/bin/env bash\necho lib v1'
w connect/stack/ops/restore.sh $'#!/usr/bin/env bash\necho restore v1'
w connect/stack/ops/install-backup-cron.sh $'#!/usr/bin/env bash\necho cron v1'
commit "skrypty kopii" >/dev/null
run deploy --dry-run
rc_is 0 "plan wdrożenia skryptów kopii"
has "ops/backup.sh" "plan zawiera ops/backup.sh"; has "ops/backup-lib.sh" "plan zawiera ops/backup-lib.sh"
has "ops/restore.sh" "plan zawiera ops/restore.sh"; has "ops/install-backup-cron.sh" "plan zawiera ops/install-backup-cron.sh"
run deploy
rc_is 0 "wdrożenie skryptów kopii"
exists "$SRV/ops/backup.sh" "backup.sh na serwerze"; exists "$SRV/ops/backup-lib.sh" "backup-lib.sh na serwerze"
exists "$SRV/ops/restore.sh" "restore.sh na serwerze"; exists "$SRV/ops/install-backup-cron.sh" "install-backup-cron.sh na serwerze"

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" = 0 ]
