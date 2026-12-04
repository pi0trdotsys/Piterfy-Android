#!/usr/bin/env bash
# Wspólne funkcje backup.sh i restore.sh (ładowane przez `source`, nie uruchamiane samodzielnie).
# Przed załadowaniem skrypt wołający ustawia HERE (katalog ops).
#
# Układ kopii (jeden katalog na kopię, uprawnienia 700, pliki 600 — w środku są sekrety z .env):
#   <BACKUP_ROOT>/nightly-YYYYmmdd-HHMMSS/
#       backup.tar.zst (albo .tar.gz)   cała kopia w jednym archiwum
#       manifest.txt                    klucz=wartość: stamp, data, kompresja, rozmiar, suma SHA-256, lista składników
#       SHA256SUMS                      suma archiwum (do `sha256sum -c`)
# Wnętrze archiwum (składniki, `restore.sh --only <nazwa>`):
#   navidrome/navidrome.db              baza Navidrome (playlisty, oceny, gwiazdki) — migawka przez API SQLite z wolumenu Dockera
#   dj/dj.sqlite                        baza trybu DJ (sesje, pamięć zapowiedzi) — migawka SQLite
#   beets/library.db                    baza beets (migawka SQLite)
#   discover/state/…                    DATA_DIR discovera (stan, ustawienia, słowniczek, powiadomienia, statystyki, Connect…)
#   discover/podcasts.txt, discover/liked_songs.csv
#   slskd/slskd.yml, slskd/transfers.db konfiguracja i historia transferów Soulseek (opcjonalne)
#   config/…                            .env, .dj-runtime.env, docker-compose*.yml, Caddyfile, ~/.msmtprc (SEKRETY)
# Świadomie POMIJANE (duże albo odtwarzalne): cache okładek i artwork Navidrome, voice DJ, fale/peaks, cechy DJ (features),
# widmo (spectrum.json), stare kopie beets/backup, transkrypty, wyniki pomijania reklam, rozdziały z RSS, cache słówek,
# logi, muzyka (to inna kopia: dysk USB) i pobrane/niedokończone pliki Soulseek.

: "${HERE:?HERE musi być ustawione przed załadowaniem backup-lib.sh}"
PITERFY_DIR=${PITERFY_DIR:-$(cd "$HERE/.." && pwd)}
BACKUP_ROOT=${PITERFY_BACKUP_ROOT:-$PITERFY_DIR/backups}
DATA_DIR=${DATA_DIR:-$PITERFY_DIR/discover/state}
DJ_STATE=${PITERFY_DJ_STATE:-$PITERFY_DIR/discover/dj-state}
BEETS_DIR=${PITERFY_BEETS_DIR:-$PITERFY_DIR/discover/beets}
NAVIDROME_C=${PITERFY_NAVIDROME_CONTAINER:-piterfy-navidrome}
SLSKD_C=${PITERFY_SLSKD_CONTAINER:-piterfy-slskd}
DJ_C=${PITERFY_DJ_CONTAINER:-piterfy-dj}
BEETS_C=${PITERFY_BEETS_CONTAINER:-piterfy-beets}
DISCOVER_C=${PITERFY_DISCOVER_CONTAINER:-piterfy-discover}
PY_IMAGE=${PITERFY_BACKUP_PY_IMAGE:-python:3.12-alpine}   # obraz, który serwer już ma (discover); służy do migawek z wolumenów
DOCKER=${PITERFY_DOCKER:-docker}
SQLITE=${PITERFY_SQLITE:-sqlite3}
MSMTPRC=${PITERFY_MSMTPRC:-$HOME/.msmtprc}
# Pliki w DATA_DIR pomijane w kopii (ścieżki względem DATA_DIR, rozdzielone spacją):
STATE_EXCLUDES=${PITERFY_BACKUP_STATE_EXCLUDES:-"transcripts skips podcast-chapters lang-lookup"}

NAMES_ALL="navidrome dj beets discover slskd config"
NAMES_DEFAULT_RESTORE="navidrome dj beets discover slskd"      # config (sekrety) tylko na wyraźne życzenie: --only config
RE_STAMP='^[0-9]{8}-[0-9]{6}$'

log() { printf '[%s] %s\n' "$(date '+%F %T')" "$*"; }
warn() { printf '[%s] UWAGA: %s\n' "$(date '+%F %T')" "$*" >&2; }
now_iso() { date '+%Y-%m-%dT%H:%M:%S'; }
now_epoch() { date +%s; }
have() { command -v "$1" >/dev/null 2>&1; }

sha256_of() {
  if have sha256sum; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}
file_bytes() { wc -c < "$1" | tr -d ' '; }
mtime_of() { stat -c %Y "$1" 2>/dev/null || stat -f %m "$1" 2>/dev/null || echo 0; }   # GNU stat albo BSD (macOS)
human() { python3 -c 'import sys; n=float(sys.argv[1]); u=["B","KB","MB","GB","TB"]; i=0
while n>=1024 and i<4: n/=1024; i+=1
print(("%.0f %s" if i==0 else "%.1f %s") % (n,u[i]))' "${1:-0}"; }

# Migawka kompresji: zstd, gdy jest (szybszy i mniejszy), inaczej gzip.
pick_compression() {
  case "${PITERFY_BACKUP_COMPRESS:-auto}" in
    zstd) echo zstd ;; gzip) echo gzip ;;
    *) if have zstd; then echo zstd; else echo gzip; fi ;;
  esac
}
archive_name() { if [ "$1" = zstd ]; then echo backup.tar.zst; else echo backup.tar.gz; fi; }
compress_to() {   # compress_to KOMPRESJA PLIK  (stdin → PLIK)
  if [ "$1" = zstd ]; then zstd -q -T0 -3 -o "$2"; else gzip -c > "$2"; fi
}
test_compressed() {  # test_compressed KOMPRESJA PLIK
  if [ "$1" = zstd ]; then zstd -q -t "$2" 2>/dev/null; else gzip -t "$2" 2>/dev/null; fi
}
decompress_cat() {   # decompress_cat KOMPRESJA PLIK  (→ stdout)
  if [ "$1" = zstd ]; then zstd -q -d -c "$2"; else gzip -d -c "$2"; fi
}

# ── SQLite ──────────────────────────────────────────────────────────────────────────────────────────────────
sqlite_ok() { [ "$("$SQLITE" "$1" 'PRAGMA integrity_check;' 2>/dev/null | head -1)" = "ok" ]; }
snap_host_sqlite() {   # snap_host_sqlite ŹRÓDŁO CEL — spójna migawka żywej bazy (API .backup, nie kopia pliku)
  case "$2" in *"'"*) echo "apostrof w ścieżce: $2" >&2; return 1 ;; esac
  rm -f "$2"
  "$SQLITE" "$1" ".backup '$2'" || return 1
  chmod 600 "$2"
}

# Kod Pythona uruchamiany w kontenerze z obrazu PY_IMAGE z woluminami kontenera usługi (--volumes-from): migawki i
# przywracanie plików wolumenów, do których użytkownik hosta nie ma dostępu (Navidrome, slskd).
read -r -d '' PYVOL <<'PY' || true
import os, shutil, sqlite3
kind = os.environ['KIND']; src = os.environ.get('SRC', ''); dst = os.environ.get('DST', '')
out = os.environ.get('OUT', '/out')
uid = int(os.environ.get('HOST_UID', '0')); gid = int(os.environ.get('HOST_GID', '0'))
def own(p):
    try: os.chown(p, uid, gid)
    except OSError: pass
if kind == 'sqlite':
    target = os.path.join(out, dst)
    if os.path.exists(target): os.remove(target)
    s = sqlite3.connect(src); d = sqlite3.connect(target); s.backup(d); d.close(); s.close()
    os.chmod(target, 0o600); own(target)
elif kind == 'file':
    target = os.path.join(out, dst); shutil.copyfile(src, target); os.chmod(target, 0o600); own(target)
elif kind == 'check':
    c = sqlite3.connect(src); r = c.execute('PRAGMA integrity_check').fetchone()[0]; c.close()
    raise SystemExit(0 if r == 'ok' else 3)
elif kind == 'restore':
    tmp = dst + '.restore-tmp'; shutil.copyfile(src, tmp)
    for ext in ('-wal', '-shm', '-journal'):
        try: os.remove(dst + ext)
        except FileNotFoundError: pass
    os.replace(tmp, dst)
else:
    raise SystemExit('nieznany rodzaj: ' + kind)
PY

vol_run() {   # vol_run KONTENER KIND ŹRÓDŁO_W_KONTENERZE CEL [KATALOG_WYJŚCIOWY_HOSTA [KATALOG_WEJŚCIOWY_HOSTA]]
  local c=$1 kind=$2 src=$3 dst=$4 outdir=${5:-} indir=${6:-} args
  args=(run --rm --volumes-from "$c" -e "KIND=$kind" -e "SRC=$src" -e "DST=$dst" -e "HOST_UID=$(id -u)" -e "HOST_GID=$(id -g)")
  [ -n "$outdir" ] && args+=(-v "$outdir:/out")
  [ -n "$indir" ] && args+=(-v "$indir:/in:ro")
  "$DOCKER" "${args[@]}" "$PY_IMAGE" python -c "$PYVOL"
}

# ── odczyt manifestu ─────────────────────────────────────────────────────────────────────────────────────────
mf_get() { sed -n "s/^$2=//p" "$1/manifest.txt" 2>/dev/null | head -1; }
list_stamps() {   # poprawne kopie (katalogi nightly-<stamp> z manifestem), od najstarszej
  local d b
  for d in "$BACKUP_ROOT"/nightly-*; do
    [ -d "$d" ] || continue
    b=${d##*/nightly-}
    printf '%s' "$b" | grep -Eq "$RE_STAMP" || continue
    [ -f "$d/manifest.txt" ] || continue
    printf '%s\n' "$b"
  done | sort
}
resolve_stamp() {   # latest | stamp → stamp
  local want=$1
  if [ "$want" = latest ]; then list_stamps | tail -1; else printf '%s' "$want" | grep -Eq "$RE_STAMP" && [ -f "$BACKUP_ROOT/nightly-$want/manifest.txt" ] && printf '%s\n' "$want"; fi
}

# Weryfikacja kopii: suma SHA-256, test kompresji, lista plików w archiwum, integralność każdej bazy SQLite po rozpakowaniu.
# verify_backup KATALOG [KATALOG_TYMCZASOWY_NA_ROZPAKOWANIE_BAZ]; błędy na stderr; 0 = kopia dobra.
verify_backup() {
  local dir=$1 comp arch sum want members tmp rc=0 own_tmp=0 f c
  tmp=${2:-}
  comp=$(mf_get "$dir" compression); arch=$(mf_get "$dir" archive); want=$(mf_get "$dir" archive_sha256)
  [ -n "$comp" ] && [ -n "$arch" ] || { echo "manifest.txt niepełny" >&2; return 1; }
  [ -s "$dir/$arch" ] || { echo "brak albo pusty plik $arch" >&2; return 1; }
  sum=$(sha256_of "$dir/$arch")
  [ "$sum" = "$want" ] || { echo "suma SHA-256 archiwum nie zgadza się z manifestem" >&2; return 1; }
  test_compressed "$comp" "$dir/$arch" || { echo "archiwum jest uszkodzone (test kompresji)" >&2; return 1; }
  members=$(decompress_cat "$comp" "$dir/$arch" | tar -tf - 2>/dev/null) || { echo "nie da się odczytać listy plików archiwum" >&2; return 1; }
  for c in $(mf_get "$dir" components | tr ',' ' '); do
    printf '%s\n' "$members" | grep -q "^\(\./\)\{0,1\}$c/" || { echo "w archiwum brak składnika: $c" >&2; return 1; }
  done
  if [ -z "$tmp" ]; then tmp=$(mktemp -d "${TMPDIR:-/tmp}/pf-verify.XXXXXX"); own_tmp=1; else mkdir -p "$tmp"; fi
  decompress_cat "$comp" "$dir/$arch" | tar -C "$tmp" -xf - --wildcards '*.db' '*.sqlite' 2>/dev/null \
    || decompress_cat "$comp" "$dir/$arch" | tar -C "$tmp" -xf - 2>/dev/null || { echo "nie da się rozpakować archiwum" >&2; rc=1; }
  if [ "$rc" = 0 ]; then
    while IFS= read -r f; do
      sqlite_ok "$f" || { echo "baza uszkodzona po rozpakowaniu: ${f#$tmp/}" >&2; rc=1; }
    done < <(find "$tmp" -type f \( -name '*.db' -o -name '*.sqlite' \) 2>/dev/null)
  fi
  [ "$own_tmp" = 1 ] && rm -rf "$tmp"
  return $rc
}
