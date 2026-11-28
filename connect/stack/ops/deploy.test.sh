#!/usr/bin/env bash
# Testy deploy.sh bez prawdziwego serwera: ssh, scp i docker to atrapy działające na lokalnym katalogu.
# Uruchom: bash connect/stack/ops/deploy.test.sh   (bash 3.2 z macOS wystarcza; potrzebne git, node, python3)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DEPLOY="$HERE/deploy.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/deploy-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
export TMPDIR="$T/tmp"; mkdir -p "$TMPDIR"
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
  inspect)
    name=$(last "$@")
    if [ -e "$ST/down-$name" ]; then s=false; t=exited; else s=true; t=running; fi
    case "$*" in *Running*) echo "$s" ;; *) echo "$t" ;; esac ;;
  logs)
    name=$(last "$@")
    case "$name" in
      *beets*) [ -e "$ST/no-start-beets" ] || echo "beets: pilnuję /incoming" ;;
      *) [ -e "$ST/no-start" ] || echo "[2026-11-28 12:00:00] Start: codziennie od godziny 4:00" ;;
    esac ;;
  exec)
    shift; while [ "${1:-}" = "-i" ]; do shift; done; shift   # nazwa kontenera
    case "$*" in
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
  mkdir -p "$REPO" "$ST" "$SRV/discover/beets" "$SRV/discover/navidrome-ui" "$SRV/discover/backups" "$SRV/ops"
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
  cp "$REPO/connect/web/library.js" "$REPO/connect/web/feel.js" "$REPO/connect/web/appearance.css" "$SRV/discover/navidrome-ui/"
  pjs v1 "$PJS_OLD" > "$SRV/discover/navidrome-ui/piterfy.js"
}

run() {  # run ARGI… → OUT, RC
  OUT=$(PITERFY_REPO="$REPO" PITERFY_HOST=fakehost PITERFY_DIR="$SRV" PITERFY_SSH="$BIN/fakessh" PITERFY_SCP="$BIN/fakescp" \
        PITERFY_SMOKE_TIMEOUT=2 PITERFY_SMOKE_INTERVAL=1 PATH="$BIN:$PATH" ${ENVX:-} "$DEPLOY" "$@" 2>&1)
  RC=$?
}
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
case "$st" in [0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9][0-9][0-9][0-9][0-9]*) ok "znacznik library.js podbity ($st)" ;; *) bad "znacznik library.js podbity (jest «$st»)" ;; esac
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

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" = 0 ]
