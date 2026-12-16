#!/usr/bin/env bash
# Testy backup.sh, restore.sh i install-backup-cron.sh bez prawdziwego serwera: docker, rsync i crontab to atrapy, a bazy SQLite
# są prawdziwymi plikami w katalogu tymczasowym (backup → weryfikacja → przywracanie działa na prawdziwych danych).
# Uruchom: bash connect/stack/ops/backup.test.sh   (bash 3.2 z macOS wystarcza; potrzebne sqlite3, python3, tar, gzip)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
BACKUP="$HERE/backup.sh"; RESTORE="$HERE/restore.sh"; CRON="$HERE/install-backup-cron.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/backup-test.XXXXXX")
trap 'jobs -p | xargs kill 2>/dev/null; rm -rf "$T"' EXIT
export TMPDIR="$T/tmp"; mkdir -p "$TMPDIR"
BIN="$T/bin"; mkdir -p "$BIN"

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -25; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }
exists() { if [ -e "$1" ]; then ok "$2"; else bad "$2 (brak $1)"; fi; }
absent() { if [ -e "$1" ]; then bad "$2 (istnieje $1)"; else ok "$2"; fi; }
mode_of() { stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1"; }
q() { sqlite3 "$1" "$2"; }

# ── atrapy ───────────────────────────────────────────────────────────────────
cat > "$BIN/docker" <<'EOF'
#!/usr/bin/env bash
# atrapa dockera: wolumeny kontenerów to katalogi $ST/vol-<kontener> (widziane w kontenerze jako /data albo /app)
case "${1:-}" in
  stop) echo "stop $2" >> "$ST/docker.log"; touch "$ST/down-$2" ;;
  start) echo "start $2" >> "$ST/docker.log"; [ -e "$ST/no-start-$2" ] && exit 1; rm -f "$ST/down-$2" ;;
  inspect) name=${@: -1}; if [ -e "$ST/down-$name" ]; then echo false; else echo true; fi ;;
  exec) echo "exec $*" >> "$ST/docker.log"; [ -e "$ST/exec-fail" ] && exit 1; cat > "$ST/exec-status.json" ;;
  run)
    shift; vf=""; outdir=""; indir=""
    while [ $# -gt 0 ]; do
      case "$1" in
        --rm) shift ;; --volumes-from) vf=$2; shift 2 ;; -e) export "$2"; shift 2 ;;
        -v) case "$2" in *:/out) outdir=${2%%:/out} ;; *:/in:ro) indir=${2%%:/in:ro} ;; esac; shift 2 ;;
        *) break ;;
      esac
    done
    shift                                   # obraz
    code=$3                                 # python -c KOD
    base="$ST/vol-$vf"
    [ -d "$base" ] || { echo "Error: No such container: $vf" >&2; exit 125; }
    [ -e "$ST/vol-fail-$vf" ] && { echo "docker run: awaria" >&2; exit 1; }
    map() { case "$1" in /data/*) echo "$base/${1#/data/}" ;; /app/*) echo "$base/${1#/app/}" ;; /in/*) echo "$indir/${1#/in/}" ;; *) echo "$1" ;; esac; }
    echo "run $KIND $vf $SRC" >> "$ST/docker.log"
    export SRC=$(map "$SRC")
    case "$KIND" in restore) export DST=$(map "$DST") ;; esac
    export OUT=$outdir
    python3 -c "$code" ;;
  *) echo "atrapa dockera: nieobsługiwane: $*" >&2; exit 99 ;;
esac
EOF
cat > "$BIN/rsync" <<'EOF'
#!/usr/bin/env bash
# atrapa rsync: kopiuje katalog źródłowy do $RSYNC_DEST; $ST/rsync-fail wymusza błąd
[ -e "$ST/rsync-fail" ] && { echo "rsync: connection refused" >&2; exit 12; }
args=(); for a in "$@"; do case "$a" in -*|ssh*) ;; *) args+=("$a") ;; esac; done
src=${args[0]}; dest=${args[1]#*:}
mkdir -p "$RSYNC_DEST/$(basename "$dest")" && cp -R "$src". "$RSYNC_DEST/$(basename "$dest")/"
EOF
cat > "$BIN/crontab" <<'EOF'
#!/usr/bin/env bash
# atrapa crontab: zawartość w $ST/crontab
if [ "${1:-}" = "-l" ]; then [ -f "$ST/crontab" ] && cat "$ST/crontab" || { echo "no crontab for user" >&2; exit 1; }
else cp "$1" "$ST/crontab"; echo "install" >> "$ST/crontab.log"; fi
EOF
chmod +x "$BIN/docker" "$BIN/rsync" "$BIN/crontab"
export PATH="$BIN:$PATH"

# ── środowisko: „serwer” z prawdziwymi bazami ─────────────────────────────────
mkdb() {   # mkdb PLIK TABELA LICZBA_WIERSZY [wal]
  rm -f "$1" "$1-wal" "$1-shm"
  sqlite3 "$1" "CREATE TABLE $2(id INTEGER PRIMARY KEY, v TEXT);" "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c WHERE x<$3) INSERT INTO $2(v) SELECT 'wiersz '||x FROM c;"
}
new_env() {
  ROOT="$T/$1"; SRV="$ROOT/stack"; ST="$ROOT/state"; HOMEDIR="$ROOT/home"
  mkdir -p "$SRV/discover/state/vocab" "$SRV/discover/state/transcripts" "$SRV/discover/state/skips" "$SRV/discover/state/connect" \
           "$SRV/discover/dj-state/voice" "$SRV/discover/beets/backup" "$SRV/discover/beets/peaks" "$SRV/ops" "$ST" "$HOMEDIR" \
           "$ST/vol-piterfy-navidrome/cache" "$ST/vol-piterfy-slskd/data" "$ROOT/rsync-remote"
  export ST SRV HOME="$HOMEDIR" PITERFY_DIR="$SRV" DATA_DIR="$SRV/discover/state" RSYNC_DEST="$ROOT/rsync-remote"
  export PITERFY_BACKUP_ROOT="$SRV/backups" PITERFY_MSMTPRC="$HOMEDIR/.msmtprc"
  unset PITERFY_BACKUP_REMOTE PITERFY_BACKUP_COMPRESS BACKUP_MIN_FREE_GB BACKUP_KEEP_DAILY BACKUP_KEEP_WEEKLY PITERFY_BACKUP_STAMP
  export BACKUP_MIN_FREE_GB=0
  mkdb "$ST/vol-piterfy-navidrome/navidrome.db" playlists 40
  q "$ST/vol-piterfy-navidrome/navidrome.db" "CREATE TABLE annotation(item TEXT, rating INT); INSERT INTO annotation VALUES('a',5),('b',4);"
  head -c 3000 /dev/urandom > "$ST/vol-piterfy-navidrome/cache/duzy-cache.bin"                       # cache: nie wchodzi do kopii
  printf 'username: slskd\npassword: TAJNE-SLSKD\n' > "$ST/vol-piterfy-slskd/slskd.yml"
  mkdb "$ST/vol-piterfy-slskd/data/transfers.db" transfers 5
  mkdb "$SRV/discover/dj-state/dj.sqlite" sessions 12
  head -c 2000 /dev/urandom > "$SRV/discover/dj-state/voice/klip.wav"                                 # voice: pomijane
  mkdb "$SRV/discover/beets/library.db" items 30
  head -c 5000 /dev/urandom > "$SRV/discover/beets/backup/stara-kopia.db"                            # beets/backup: pomijane
  printf '{"stan":"dobry"}' > "$DATA_DIR/state.json"
  printf '{"items":[{"word":"hola"}]}' > "$DATA_DIR/vocab/konto1.json"
  printf 'dlugi transkrypt' > "$DATA_DIR/transcripts/odcinek.json"                                    # transcripts: pomijane
  printf 'reklamy' > "$DATA_DIR/skips/odcinek.json"
  printf 'user-data' > "$DATA_DIR/connect/biblioteka.json"
  printf 'Show | https://x/rss\n' > "$SRV/discover/podcasts.txt"
  printf 'artysta,tytul\n' > "$SRV/liked_songs.csv"
  printf 'NAVIDROME_PASSWORD=TAJNE-ENV\nLASTFM_API_KEY=klucz\n' > "$SRV/.env"; chmod 600 "$SRV/.env"
  printf 'services: {}\n' > "$SRV/docker-compose.yml"
  printf 'password TAJNE-SMTP\n' > "$HOMEDIR/.msmtprc"
  rm -rf "$SRV/backups"
}
bk() { OUT=$(bash "$BACKUP" "$@" 2>&1); RC=$?; }
rs() { OUT=$(bash "$RESTORE" "$@" 2>&1); RC=$?; }
latest_dir() { ls -d "$SRV/backups"/nightly-* 2>/dev/null | grep -v partial | tail -1; }
status_field() { python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); v=d.get(sys.argv[2]); print(json.dumps(v) if isinstance(v,(list,dict)) else v)' "$DATA_DIR/backup-status.json" "$1"; }
arch_list() { d=$(latest_dir); a=$(sed -n 's/^archive=//p' "$d/manifest.txt"); c=$(sed -n 's/^compression=//p' "$d/manifest.txt")
  if [ "$c" = zstd ]; then zstd -q -d -c "$d/$a"; else gzip -d -c "$d/$a"; fi | tar -tf - 2>/dev/null; }

# ═════════════════════════════════════════════════════════════════════════════
echo "S1: kopia, spójne migawki, wykluczenia, uprawnienia, status"
new_env s1
# żywa baza DJ w trybie WAL, której część wierszy jest tylko w pliku -wal (kopiowanie samego pliku by ją zgubiło)
python3 - "$SRV/discover/dj-state/dj.sqlite" <<'PY' &
import sqlite3, sys, time
c = sqlite3.connect(sys.argv[1]); c.execute("PRAGMA journal_mode=WAL"); c.execute("PRAGMA wal_autocheckpoint=0")
c.execute("INSERT INTO sessions(v) VALUES ('tylko w wal 1'), ('tylko w wal 2')"); c.commit()
time.sleep(40)
PY
HOLD=$!; sleep 1
bk
rc_is 0 "kopia kończy się powodzeniem"
has "kopia gotowa" "log mówi o gotowej kopii"
hasnt "TAJNE" "sekrety nie trafiają do logu"
D=$(latest_dir)
if [ -f "$D/backup.tar.zst" ] || [ -f "$D/backup.tar.gz" ]; then ok "archiwum istnieje"; else bad "brak archiwum w $D"; fi
exists "$D/manifest.txt" "manifest"; exists "$D/SHA256SUMS" "sumy kontrolne"
eq "$(mode_of "$D")" "700" "katalog kopii ma uprawnienia 700"
eq "$(mode_of "$D"/backup.tar.*)" "600" "archiwum ma uprawnienia 600"
eq "$(mode_of "$SRV/backups")" "700" "katalog główny kopii ma uprawnienia 700"
eq "$(sed -n 's/^components=//p' "$D/manifest.txt")" "navidrome,dj,beets,discover,slskd,config" "manifest wymienia składniki"
LIST=$(arch_list)
OUT=$LIST; has "navidrome/navidrome.db" "w archiwum jest baza Navidrome"
has "dj/dj.sqlite" "w archiwum jest baza DJ"; has "beets/library.db" "w archiwum jest baza beets"
has "discover/state/state.json" "w archiwum jest stan discovera"; has "discover/state/vocab/konto1.json" "w archiwum jest słowniczek"
has "discover/state/connect/biblioteka.json" "w archiwum są dane Connect"
has "config/.env" "w archiwum jest .env"; has "config/msmtprc" "w archiwum jest msmtprc"; has "slskd/slskd.yml" "w archiwum jest slskd.yml"
hasnt "transcripts" "transkrypty pominięte"; hasnt "skips" "wyniki pomijania reklam pominięte"
hasnt "klip.wav" "voice DJ pominięte"; hasnt "stara-kopia" "beets/backup pominięte"; hasnt "duzy-cache" "cache Navidrome pominięty"
# migawka zawiera wiersze z WAL
X="$T/s1-x"; mkdir -p "$X"; D=$(latest_dir)
if [ -f "$D/backup.tar.zst" ]; then zstd -q -d -c "$D/backup.tar.zst" | tar -C "$X" -xf -; else gzip -d -c "$D/backup.tar.gz" | tar -C "$X" -xf -; fi
eq "$(q "$X/dj/dj.sqlite" 'SELECT count(*) FROM sessions')" "14" "migawka DJ zawiera wiersze, które były tylko w pliku WAL"
eq "$(q "$X/navidrome/navidrome.db" 'SELECT count(*) FROM annotation')" "2" "migawka Navidrome (z wolumenu) jest kompletna"
eq "$(q "$X/beets/library.db" 'PRAGMA integrity_check')" "ok" "migawka beets przechodzi integrity_check"
eq "$(cat "$X/config/.env" | head -1)" "NAVIDROME_PASSWORD=TAJNE-ENV" ".env w kopii jest zgodny z oryginałem"
kill $HOLD 2>/dev/null; wait $HOLD 2>/dev/null
eq "$(status_field ok)" "True" "status: ok=true"
eq "$(python3 -c "import json; print(json.load(open('$DATA_DIR/backup-status.json'))['bytes'] > 0)")" "True" "status: bytes > 0"
eq "$(status_field remote)" "off" "status: kopia zdalna wyłączona"
eq "$(status_field components)" '["navidrome", "dj", "beets", "discover", "slskd", "config"]' "status: lista składników"
exists "$DATA_DIR/backup-status.json" "plik backup-status.json w DATA_DIR"
absent "$SRV/backups/.lock" "blokada zdjęta po kopii"
# status czytany przez health.py (ten sam format)
HC=$(cd "$HERE/../discover" && python3 - "$DATA_DIR" <<'PY'
import sys, time, health
b = health.read_backup(sys.argv[1])
r = health.evaluate({"library": None, "discover": {}, "alerts": {}, "api": {}, "backup": b, "lastfm_configured": False}, time.time())
print([a["code"] for a in r["alerts"] if a["code"].startswith("backup")], b["ok"])
PY
)
eq "$HC" "[] True" "health.py czyta status i nie zgłasza alarmu o kopii"

# ═════════════════════════════════════════════════════════════════════════════
echo "S2: przywracanie (round-trip na prawdziwych bazach)"
new_env s2
bk; rc_is 0 "kopia do przywracania"
STAMP=$(basename "$(latest_dir)"); STAMP=${STAMP#nightly-}
# „awaria”: zmieniamy wszystko po kopii
q "$ST/vol-piterfy-navidrome/navidrome.db" "DELETE FROM playlists; DELETE FROM annotation;"
q "$SRV/discover/dj-state/dj.sqlite" "DELETE FROM sessions;"
q "$SRV/discover/beets/library.db" "DELETE FROM items WHERE id > 5;"
printf '{"stan":"zepsuty"}' > "$DATA_DIR/state.json"; rm -f "$DATA_DIR/vocab/konto1.json"
printf 'NAVIDROME_PASSWORD=NOWE\n' > "$SRV/.env"
rs list
has "$STAMP" "list pokazuje kopię"; has "navidrome,dj,beets,discover,slskd,config" "list pokazuje składniki"
rs list --verify; has "\[OK\]" "list --verify potwierdza kopię"
rs restore latest --dry-run
rc_is 0 "restore --dry-run"; has "PLAN przywracania" "dry-run pokazuje plan"; has "niczego nie zmieniłem" "dry-run niczego nie zmienia"
eq "$(q "$SRV/discover/dj-state/dj.sqlite" 'SELECT count(*) FROM sessions')" "0" "po dry-run baza DJ nadal zepsuta"
: > "$ST/docker.log"
rs restore latest
rc_is 2 "poza terminalem bez --yes: odmowa"
rs restore latest --yes
rc_is 0 "restore --yes kończy się powodzeniem"; RESTORE_OUT=$OUT
eq "$(q "$ST/vol-piterfy-navidrome/navidrome.db" 'SELECT count(*) FROM playlists')" "40" "Navidrome (wolumen) przywrócone"
eq "$(q "$ST/vol-piterfy-navidrome/navidrome.db" 'SELECT count(*) FROM annotation')" "2" "oceny Navidrome przywrócone"
eq "$(q "$SRV/discover/dj-state/dj.sqlite" 'SELECT count(*) FROM sessions')" "12" "baza DJ przywrócona"
eq "$(q "$SRV/discover/beets/library.db" 'SELECT count(*) FROM items')" "30" "baza beets przywrócona"
eq "$(cat "$DATA_DIR/state.json")" '{"stan":"dobry"}' "stan discovera przywrócony"
exists "$DATA_DIR/vocab/konto1.json" "słowniczek przywrócony"
eq "$(head -1 "$SRV/.env")" "NAVIDROME_PASSWORD=NOWE" ".env NIE jest nadpisywany domyślnie (config tylko z --only config)"
LOGD=$(cat "$ST/docker.log")
OUT=$LOGD; has "stop piterfy-navidrome" "zatrzymano Navidrome"; has "start piterfy-navidrome" "uruchomiono Navidrome ponownie"
has "stop piterfy-dj" "zatrzymano DJ"; has "start piterfy-beets" "uruchomiono beets ponownie"
has "stop piterfy-discover" "zatrzymano discover"; has "start piterfy-slskd" "uruchomiono slskd ponownie"
absent "$ST/down-piterfy-navidrome" "żaden kontener nie został zatrzymany na stałe"
SAFE=$(ls -d "$SRV/backups"/pre-restore-* 2>/dev/null | head -1)
[ -n "$SAFE" ] && ok "kopia bezpieczeństwa sprzed przywracania istnieje" || bad "brak katalogu pre-restore"
eq "$(q "$SAFE/dj/dj.sqlite" 'SELECT count(*) FROM sessions')" "0" "kopia bezpieczeństwa ma stan sprzed przywracania (DJ)"
eq "$(cat "$SAFE/discover/state/state.json")" '{"stan":"zepsuty"}' "kopia bezpieczeństwa ma stary state.json"
eq "$(mode_of "$SAFE")" "700" "kopia bezpieczeństwa ma uprawnienia 700"
OUT=$RESTORE_OUT; has "integralność bazy Navidrome" "testy po przywróceniu: integralność"; has "kontener piterfy-dj działa" "testy po przywróceniu: kontenery"
# config tylko na życzenie
rs restore latest --only config --yes
rc_is 0 "restore --only config"
eq "$(head -1 "$SRV/.env")" "NAVIDROME_PASSWORD=TAJNE-ENV" "--only config przywraca .env"
eq "$(mode_of "$SRV/.env")" "600" ".env po przywróceniu ma 600"

# ═════════════════════════════════════════════════════════════════════════════
echo "S3: --only, nieznane składniki i stampy"
new_env s3
bk; rc_is 0 "kopia"
q "$ST/vol-piterfy-navidrome/navidrome.db" "DELETE FROM playlists;"; q "$SRV/discover/dj-state/dj.sqlite" "DELETE FROM sessions;"
: > "$ST/docker.log"
rs restore latest --only dj --yes
rc_is 0 "restore --only dj"
eq "$(q "$SRV/discover/dj-state/dj.sqlite" 'SELECT count(*) FROM sessions')" "12" "przywrócono tylko DJ"
eq "$(q "$ST/vol-piterfy-navidrome/navidrome.db" 'SELECT count(*) FROM playlists')" "0" "Navidrome nietknięte przy --only dj"
OUT=$(cat "$ST/docker.log"); has "stop piterfy-dj" "zatrzymano tylko piterfy-dj"; hasnt "stop piterfy-navidrome" "Navidrome nie zatrzymywane"; hasnt "stop piterfy-beets" "beets nie zatrzymywane"
rs restore latest --only nic --yes; rc_is 2 "nieznany składnik: odmowa"
rs restore 20200101-000000 --yes; rc_is 1 "nieistniejąca kopia: błąd"; has "nie znaleziono kopii" "komunikat o braku kopii"
rs restore; rc_is 2 "brak argumentu: pomoc"

# ═════════════════════════════════════════════════════════════════════════════
echo "S4: uszkodzona kopia nie jest przywracana"
new_env s4
bk; rc_is 0 "kopia"
D=$(latest_dir); A=$(ls "$D"/backup.tar.*)
q "$SRV/discover/dj-state/dj.sqlite" "DELETE FROM sessions;"
python3 - "$A" <<'PY'
import sys
p = sys.argv[1]; b = bytearray(open(p, "rb").read()); b[len(b) // 2] ^= 0xFF; open(p, "wb").write(bytes(b))
PY
rs restore latest --yes
rc_is 1 "uszkodzone archiwum: odmowa"; has "USZKODZONA" "komunikat o uszkodzonej kopii"
eq "$(q "$SRV/discover/dj-state/dj.sqlite" 'SELECT count(*) FROM sessions')" "0" "uszkodzona kopia niczego nie zmieniła"
absent "$SRV/backups/pre-restore-"* "nie powstał katalog pre-restore"
rs list --verify; has "USZKODZONA" "list --verify oznacza uszkodzoną kopię"
# zła suma przy nienaruszonym archiwum (manifest sfałszowany)
new_env s4b
bk
D=$(latest_dir); sed -i.bak 's/^archive_sha256=.*/archive_sha256=0000/' "$D/manifest.txt"
rs restore latest --yes --dry-run; rc_is 1 "zła suma SHA-256: odmowa"; has "SHA-256" "komunikat o sumie"

# ═════════════════════════════════════════════════════════════════════════════
echo "S5: nieudana kopia (uszkodzona baza źródłowa) nie psuje starych kopii"
new_env s5
bk; rc_is 0 "pierwsza kopia"
OLD=$(latest_dir)
head -c 4096 /dev/urandom > "$SRV/discover/beets/library.db"
export PITERFY_BACKUP_STAMP=20991231-030000
bk
rc_is 1 "kopia z uszkodzoną bazą kończy się błędem"; has "beets" "komunikat wskazuje beets"
eq "$(status_field ok)" "False" "status: ok=false"
OUT=$(status_field errors); has "beets" "status: lista błędów"
absent "$SRV/backups/nightly-20991231-030000" "nie powstała niepełna kopia"
absent "$SRV/backups/nightly-20991231-030000.partial" "nie został katalog .partial"
exists "$OLD" "poprzednia kopia nietknięta"
absent "$SRV/backups/.lock" "blokada zdjęta po błędzie"
HC=$(cd "$HERE/../discover" && python3 - "$DATA_DIR" <<'PY'
import sys, time, health
b = health.read_backup(sys.argv[1])
r = health.evaluate({"library": None, "discover": {}, "alerts": {}, "api": {}, "backup": b, "lastfm_configured": False}, time.time())
print([(a["level"], a["code"]) for a in r["alerts"] if a["code"].startswith("backup")])
PY
)
eq "$HC" "[('crit', 'backup_stale')]" "health.py zamienia nieudaną kopię w alarm krytyczny"
unset PITERFY_BACKUP_STAMP
# brak wymaganego składnika: wolumen Navidrome niedostępny
new_env s5b
touch "$ST/vol-fail-piterfy-navidrome"
bk; rc_is 1 "niedostępny wolumen Navidrome: kopia nieudana"; has "navidrome" "komunikat wskazuje Navidrome"
rm -f "$ST/vol-fail-piterfy-navidrome"
# brak składnika opcjonalnego (slskd) nie psuje kopii
touch "$ST/vol-fail-piterfy-slskd"
bk; rc_is 0 "niedostępny slskd (opcjonalny): kopia nadal dobra"
eq "$(status_field ok)" "True" "status ok mimo braku slskd"; OUT=$(status_field warnings); has "slskd" "status: ostrzeżenie o slskd"
# brak katalogu stanu discovera
new_env s5c; rm -rf "$DATA_DIR"
bk; rc_is 1 "brak DATA_DIR: kopia nieudana"

# ═════════════════════════════════════════════════════════════════════════════
echo "S6: retencja 7 dziennych + 4 tygodniowe"
new_env s6
mkdir -p "$SRV/backups"; chmod 700 "$SRV/backups"
d=1; while [ "$d" -le 29 ]; do
  s=$(printf '202611%02d-030000' "$d"); mkdir -p "$SRV/backups/nightly-$s"
  printf 'stamp=%s\ncompression=gzip\narchive=backup.tar.gz\n' "$s" > "$SRV/backups/nightly-$s/manifest.txt"; d=$((d + 1))
done
mkdir -p "$SRV/backups/inny-katalog" "$SRV/backups/pre-restore-x"; touch "$SRV/backups/nightly-zly-format"
export PITERFY_BACKUP_STAMP=20261130-031500
bk; rc_is 0 "kopia z retencją"
KEPT=$(ls "$SRV/backups" | grep '^nightly-2026' | sed 's/nightly-//; s/-.*//' | tr '\n' ' ')
eq "$KEPT" "20261101 20261108 20261115 20261122 20261124 20261125 20261126 20261127 20261128 20261129 20261130 " "zostaje 7 ostatnich + po jednej z 4 wcześniejszych tygodni"
exists "$SRV/backups/inny-katalog" "obce katalogi nietknięte"; exists "$SRV/backups/pre-restore-x" "katalogi pre-restore nietknięte"; exists "$SRV/backups/nightly-zly-format" "plik o złej nazwie nietknięty"
unset PITERFY_BACKUP_STAMP
# retencja konfigurowalna
new_env s6b
mkdir -p "$SRV/backups"; chmod 700 "$SRV/backups"
for s in 20261120-030000 20261121-030000 20261122-030000 20261123-030000; do mkdir -p "$SRV/backups/nightly-$s"; printf 'stamp=%s\n' "$s" > "$SRV/backups/nightly-$s/manifest.txt"; done
export PITERFY_BACKUP_STAMP=20261124-030000 BACKUP_KEEP_DAILY=2 BACKUP_KEEP_WEEKLY=0
bk; rc_is 0 "kopia z retencją 2+0"
eq "$(ls "$SRV/backups" | grep -c '^nightly-2026')" "2" "BACKUP_KEEP_DAILY=2 zostawia dwie"
unset PITERFY_BACKUP_STAMP BACKUP_KEEP_DAILY BACKUP_KEEP_WEEKLY

# ═════════════════════════════════════════════════════════════════════════════
echo "S7: miejsce na dysku i blokada"
new_env s7
bk; rc_is 0 "kopia"
OLD=$(latest_dir)
export BACKUP_MIN_FREE_GB=99999999 PITERFY_BACKUP_STAMP=20991231-030000
bk; rc_is 1 "za mało miejsca: kopia nie startuje"; has "za mało miejsca" "komunikat o miejscu"
OUT=$(status_field errors); has "miejsca" "status: błąd o miejscu"
exists "$OLD" "stara kopia nie została skasowana przy braku miejsca"
absent "$SRV/backups/nightly-20991231-030000.partial" "brak katalogu .partial"
export BACKUP_MIN_FREE_GB=0; unset PITERFY_BACKUP_STAMP
# blokada: żywy proces trzyma lock
mkdir -p "$SRV/backups/.lock"; sleep 30 & LP=$!; echo $LP > "$SRV/backups/.lock/pid"
export PITERFY_BACKUP_STAMP=20991231-030001
bk; rc_is 4 "trwa inna kopia: pomijam"; has "już trwa" "komunikat o trwającej kopii"
absent "$SRV/backups/nightly-20991231-030001" "druga kopia nie powstała"
exists "$SRV/backups/.lock" "cudza blokada nie została zdjęta"
kill $LP 2>/dev/null; wait $LP 2>/dev/null
# porzucona blokada (proces nie żyje)
echo 999999 > "$SRV/backups/.lock/pid"
bk; rc_is 0 "porzucona blokada jest zdejmowana, kopia przechodzi"; has "porzucona blokada" "ostrzeżenie o porzuconej blokadzie"
unset PITERFY_BACKUP_STAMP

# ═════════════════════════════════════════════════════════════════════════════
echo "S8: --dry-run, status, gzip, kopia zdalna"
new_env s8
bk run --dry-run
rc_is 0 "backup --dry-run"; has "PLAN" "plan"; has "pomijane" "plan wymienia wykluczenia"; has "retencja" "plan wymienia retencję"
absent "$SRV/backups/nightly-"* "dry-run nie tworzy kopii"; absent "$DATA_DIR/backup-status.json" "dry-run nie zapisuje statusu"
bk status; rc_is 1 "status bez kopii: błąd"
export PITERFY_BACKUP_COMPRESS=gzip
bk; rc_is 0 "kopia gzip"
exists "$(latest_dir)/backup.tar.gz" "archiwum .tar.gz"
q "$SRV/discover/dj-state/dj.sqlite" "DELETE FROM sessions;"
rs restore latest --only dj --yes; rc_is 0 "przywracanie z gzip"
eq "$(q "$SRV/discover/dj-state/dj.sqlite" 'SELECT count(*) FROM sessions')" "12" "baza DJ z archiwum gzip przywrócona"
unset PITERFY_BACKUP_COMPRESS
bk status; rc_is 0 "status po kopii"; has '"ok": true' "status wypisuje JSON"
# kopia zdalna
export PITERFY_BACKUP_REMOTE="nas:/backup/piterfy" PITERFY_BACKUP_STAMP=20261201-030000
bk; rc_is 0 "kopia zdalna powiodła się"; eq "$(status_field remote)" "ok" "status: remote=ok"
exists "$RSYNC_DEST/nightly-20261201-030000/manifest.txt" "pliki skopiowane na zdalny host"
touch "$ST/rsync-fail"; export PITERFY_BACKUP_STAMP=20261201-030001
bk; rc_is 3 "błąd kopii zdalnej: kod 3 (lokalna jest)"; eq "$(status_field remote)" "failed" "status: remote=failed"; eq "$(status_field ok)" "True" "lokalna kopia nadal ok=true"
exists "$SRV/backups/nightly-20261201-030001/manifest.txt" "kopia lokalna zachowana mimo błędu zdalnej"
HC=$(cd "$HERE/../discover" && python3 - "$DATA_DIR" <<'PY'
import sys, time, health
b = health.read_backup(sys.argv[1])
r = health.evaluate({"library": None, "discover": {}, "alerts": {}, "api": {}, "backup": b, "lastfm_configured": False}, time.time())
print([(a["level"], a["code"]) for a in r["alerts"] if a["code"].startswith("backup")])
PY
)
eq "$HC" "[('warn', 'backup_remote')]" "health.py: błąd kopii zdalnej to ostrzeżenie"
rm -f "$ST/rsync-fail"; unset PITERFY_BACKUP_REMOTE PITERFY_BACKUP_STAMP

# ═════════════════════════════════════════════════════════════════════════════
echo "S9: install-backup-cron.sh"
new_env s9
printf '# moj crontab\n0 8 * * * /usr/local/bin/check_disk.sh\n@reboot ~/piterfy-stack/ops/start-after-usb.sh\n' > "$ST/crontab"
cron() { OUT=$(bash "$CRON" "$@" 2>&1); RC=$?; }
cron --dry-run
rc_is 0 "--dry-run"; has "backup.sh run" "pokazuje wpis do dodania"; has "piterfy-backup" "wpis ma znacznik"; has "15 3" "domyślna godzina 03:15"
eq "$(grep -c piterfy-backup "$ST/crontab")" "0" "--dry-run niczego nie zapisał"
cron
rc_is 0 "instalacja"; eq "$(grep -c piterfy-backup "$ST/crontab")" "1" "wpis dodany"
eq "$(grep -c check_disk "$ST/crontab")" "1" "inne wpisy zostały"; eq "$(grep -c '^@reboot' "$ST/crontab")" "1" "@reboot został"
cron; has "bez zmian" "ponowna instalacja: bez zmian (idempotentna)"; eq "$(grep -c piterfy-backup "$ST/crontab")" "1" "wpis nie zdublowany"
cron --time 04:30
rc_is 0 "zmiana godziny"; eq "$(grep -c piterfy-backup "$ST/crontab")" "1" "wpis zaktualizowany, nie zdublowany"; eq "$(grep piterfy-backup "$ST/crontab" | cut -d' ' -f1,2)" "30 4" "nowa godzina 04:30"
cron --show; has "30 4" "--show pokazuje wpis"
cron --time 25:99; rc_is 2 "zła godzina odrzucona"
cron --remove --dry-run; eq "$(grep -c piterfy-backup "$ST/crontab")" "1" "--remove --dry-run niczego nie usuwa"
cron --remove
rc_is 0 "usunięcie"; eq "$(grep -c piterfy-backup "$ST/crontab")" "0" "wpis usunięty"; eq "$(grep -c check_disk "$ST/crontab")" "1" "inne wpisy zostały po usunięciu"
cron --remove; has "wpisu nie było" "usuwanie nieistniejącego wpisu: bez zmian"
rm -f "$ST/crontab"; cron; rc_is 0 "instalacja przy braku crontaba"; eq "$(grep -c piterfy-backup "$ST/crontab")" "1" "wpis w nowym crontabie"

# ═════════════════════════════════════════════════════════════════════════════
echo "S9b: katalog stanu należy do roota: status trafia do discovera przez docker exec"
if [ "$(id -u)" = 0 ]; then
  ok "pominięto: jako root katalog zawsze jest zapisywalny"
else
  new_env s9b
  chmod 555 "$DATA_DIR"
  bk; rc_is 0 "kopia przy katalogu stanu tylko do odczytu"
  chmod 755 "$DATA_DIR"
  absent "$DATA_DIR/backup-status.json" "status nie zapisany wprost"
  exists "$ST/exec-status.json" "status zapisany przez docker exec"
  eq "$(python3 -c "import json; print(json.load(open('$ST/exec-status.json'))['ok'])")" "True" "status przez exec: ok=true"
  eq "$(python3 -c "import json; print(json.load(open('$ST/exec-status.json'))['bytes'] > 0)")" "True" "status przez exec: bytes > 0"
  grep -q 'exec -i piterfy-discover' "$ST/docker.log" && ok "docker exec idzie do kontenera piterfy-discover" || bad "brak docker exec do piterfy-discover"
  rm -f "$ST/exec-status.json"; : > "$ST/exec-fail"; chmod 555 "$DATA_DIR"
  bk; chmod 755 "$DATA_DIR"
  rc_is 0 "kopia się udaje, nawet gdy nie da się zapisać statusu"; has "nie mogę zapisać backup-status.json" "ostrzeżenie o niezapisanym statusie"
fi

# ═════════════════════════════════════════════════════════════════════════════
echo "S10: skrypty trafiają na serwer przez deploy.sh (kategoria ops)"
if grep -q 'connect/stack/ops/\*\.sh)' "$HERE/deploy.sh"; then ok "deploy.sh klasyfikuje connect/stack/ops/*.sh jako «ops»"; else bad "deploy.sh nie wdraża skryptów ops"; fi
for f in backup.sh restore.sh install-backup-cron.sh backup-lib.sh; do [ -f "$HERE/$f" ] && ok "$f jest w katalogu ops (trafi na serwer)" || bad "brak $f"; done

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" -eq 0 ]
