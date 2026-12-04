#!/usr/bin/env bash
# Przywracanie kopii zapasowej Piterfy (zob. backup.sh i backup-lib.sh).
#
#   ops/restore.sh list [--verify]                          kopie, od najnowszej (--verify: pełna weryfikacja każdej)
#   ops/restore.sh restore <stamp|latest> [opcje]           przywraca kopię
#       --only navidrome,dj,beets,discover,slskd,config     tylko wskazane składniki (domyślnie wszystkie OPRÓCZ config: sekrety
#                                                           nadpisujesz tylko wyraźnie, `--only config`)
#       --dry-run                                           weryfikuje kopię i pokazuje plan, niczego nie zmienia
#       --yes                                               bez pytania (wymagane poza terminalem)
#
# Kolejność: weryfikacja kopii (odmawia przy uszkodzeniu) → kopia bezpieczeństwa tego, co zostanie nadpisane
# (<BACKUP_ROOT>/pre-restore-<stamp>-<czas>) → zatrzymanie tylko potrzebnych kontenerów → przywrócenie → uruchomienie ich
# ponownie → testy (kontenery działają, integralność baz SQLite). Muzyki (dysk USB) kopia nie obejmuje.
set -u
umask 077
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=backup-lib.sh
. "$HERE/backup-lib.sh"

usage() { sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; }
CMD=${1:-}; [ -n "$CMD" ] && shift
case "$CMD" in -h|--help|help|"") usage; exit 0 ;; esac

stamp_date() { mf_get "$BACKUP_ROOT/nightly-$1" created; }

if [ "$CMD" = list ]; then
  VERIFY=0; for a in "$@"; do case "$a" in --verify) VERIFY=1 ;; *) echo "nieznana opcja: $a" >&2; exit 2 ;; esac; done
  STAMPS=$(list_stamps | sort -r)
  [ -n "$STAMPS" ] || { echo "brak kopii w $BACKUP_ROOT"; exit 0; }
  printf '%-16s %-20s %9s  %s\n' STAMP DATA ROZMIAR SKŁADNIKI
  for s in $STAMPS; do
    d="$BACKUP_ROOT/nightly-$s"; line=$(printf '%-16s %-20s %9s  %s' "$s" "$(mf_get "$d" created)" "$(human "$(mf_get "$d" archive_bytes)")" "$(mf_get "$d" components)")
    if [ "$VERIFY" = 1 ]; then
      if verify_backup "$d" >/dev/null 2>&1; then line="$line  [OK]"; else line="$line  [USZKODZONA]"; fi
    fi
    printf '%s\n' "$line"
  done
  exit 0
fi

[ "$CMD" = restore ] || { echo "nieznane polecenie: $CMD" >&2; usage >&2; exit 2; }

WANT=${1:-}; [ -n "$WANT" ] && shift
[ -n "$WANT" ] || { echo "podaj stamp kopii albo 'latest' (zob. ops/restore.sh list)" >&2; exit 2; }
ONLY=""; DRY=0; YES=0
while [ $# -gt 0 ]; do
  case "$1" in
    --only) shift; ONLY=${1:-}; [ -n "$ONLY" ] || { echo "--only wymaga listy składników" >&2; exit 2; } ;;
    --dry-run) DRY=1 ;; --yes) YES=1 ;;
    *) echo "nieznana opcja: $1" >&2; exit 2 ;;
  esac
  shift
done

STAMP=$(resolve_stamp "$WANT") || true
[ -n "$STAMP" ] || { echo "nie znaleziono kopii «${WANT}» w $BACKUP_ROOT (zob. ops/restore.sh list)" >&2; exit 1; }
DIR="$BACKUP_ROOT/nightly-$STAMP"
AVAILABLE=$(mf_get "$DIR" components | tr ',' ' ')

# składniki do przywrócenia
if [ -z "$ONLY" ]; then
  SELECT=""; for n in $NAMES_DEFAULT_RESTORE; do case " $AVAILABLE " in *" $n "*) SELECT="$SELECT $n" ;; esac; done
else
  SELECT=""
  for n in $(printf '%s' "$ONLY" | tr ',' ' '); do
    case " $NAMES_ALL " in *" $n "*) ;; *) echo "nieznany składnik: $n (dostępne: $NAMES_ALL)" >&2; exit 2 ;; esac
    case " $AVAILABLE " in *" $n "*) SELECT="$SELECT $n" ;; *) echo "kopia $STAMP nie zawiera składnika: $n (ma: $AVAILABLE)" >&2; exit 1 ;; esac
  done
fi
[ -n "$SELECT" ] || { echo "nic do przywrócenia (kopia ma: $AVAILABLE)" >&2; exit 1; }

WORK=$(mktemp -d "${TMPDIR:-/tmp}/pf-restore.XXXXXX")
STOPPED=""
restart_stopped() { for c in $STOPPED; do "$DOCKER" start "$c" >/dev/null 2>&1 && log "  uruchomiono $c" || warn "nie udało się uruchomić $c: zrób to ręcznie (docker start $c)"; done; STOPPED=""; }
trap 'restart_stopped; rm -rf "$WORK"' EXIT

log "kopia $STAMP ($(stamp_date "$STAMP")), składniki do przywrócenia:$SELECT"
log "weryfikuję kopię"
VERR=$(verify_backup "$DIR" "$WORK/db" 2>&1) || { echo "KOPIA USZKODZONA — odmawiam przywracania: $(printf '%s' "$VERR" | tr '\n' ' ')" >&2; exit 1; }
mkdir -p "$WORK/x"
COMP=$(mf_get "$DIR" compression); ARCH=$(mf_get "$DIR" archive)
decompress_cat "$COMP" "$DIR/$ARCH" | tar -C "$WORK/x" -xf - || { echo "nie udało się rozpakować kopii" >&2; exit 1; }
X="$WORK/x"

containers_for() {
  case "$1" in navidrome) echo "$NAVIDROME_C" ;; dj) echo "$DJ_C" ;; beets) echo "$BEETS_C" ;; discover) echo "$DISCOVER_C" ;; slskd) echo "$SLSKD_C" ;; config) ;; esac
}
targets_for() {
  case "$1" in
    navidrome) echo "wolumen $NAVIDROME_C: /data/navidrome.db" ;;
    dj) echo "$DJ_STATE/dj.sqlite" ;;
    beets) echo "$BEETS_DIR/library.db" ;;
    discover) echo "$DATA_DIR/ (pliki z kopii), $PITERFY_DIR/discover/podcasts.txt, $PITERFY_DIR/liked_songs.csv" ;;
    slskd) echo "wolumen $SLSKD_C: /app/slskd.yml, /app/data/transfers.db" ;;
    config) echo "$PITERFY_DIR/.env i pozostałe pliki konfiguracji, $MSMTPRC" ;;
  esac
}
NEED_STOP=""; for n in $SELECT; do for c in $(containers_for "$n"); do case " $NEED_STOP " in *" $c "*) ;; *) NEED_STOP="$NEED_STOP $c" ;; esac; done; done

echo "PLAN przywracania kopii $STAMP:"
for n in $SELECT; do printf '  %-10s → %s\n' "$n" "$(targets_for "$n")"; done
echo "  kontenery do zatrzymania na czas przywracania:${NEED_STOP:- (żadne)}"
echo "  kopia bezpieczeństwa nadpisywanych plików: $BACKUP_ROOT/pre-restore-$STAMP-<czas>"
if [ "$DRY" = 1 ]; then log "--dry-run: kopia zweryfikowana, niczego nie zmieniłem"; exit 0; fi

if [ "$YES" != 1 ]; then
  if [ -t 0 ]; then
    printf 'Wpisz TAK, aby przywrócić: '; read -r ans; [ "$ans" = TAK ] || { echo "przerwano"; exit 1; }
  else
    echo "poza terminalem wymagane jest --yes" >&2; exit 2
  fi
fi

put_file() {   # put_file ŹRÓDŁO CEL — przez plik tymczasowy i mv (działa też, gdy plik docelowy należy do roota)
  mkdir -p "$(dirname "$2")" && cp "$1" "$2.restore-tmp" && mv -f "$2.restore-tmp" "$2"
}

# ── kopia bezpieczeństwa tego, co zostanie nadpisane (przed zatrzymaniem kontenerów: żywe migawki) ─────────────────
SAFE="$BACKUP_ROOT/pre-restore-$STAMP-$(date '+%Y%m%d-%H%M%S')"
mkdir -p "$SAFE" && chmod 700 "$SAFE" || { echo "nie mogę utworzyć $SAFE" >&2; exit 1; }
log "kopia bezpieczeństwa → $SAFE"
for n in $SELECT; do
  mkdir -p "$SAFE/$n"
  case "$n" in
    navidrome) vol_run "$NAVIDROME_C" sqlite /data/navidrome.db navidrome.db "$SAFE/navidrome" >/dev/null 2>&1 || warn "bez kopii bezpieczeństwa bazy Navidrome (nie udała się migawka)" ;;
    slskd) vol_run "$SLSKD_C" file /app/slskd.yml slskd.yml "$SAFE/slskd" >/dev/null 2>&1; vol_run "$SLSKD_C" sqlite /app/data/transfers.db transfers.db "$SAFE/slskd" >/dev/null 2>&1 ;;
    dj) [ -f "$DJ_STATE/dj.sqlite" ] && snap_host_sqlite "$DJ_STATE/dj.sqlite" "$SAFE/dj/dj.sqlite" ;;
    beets) [ -f "$BEETS_DIR/library.db" ] && snap_host_sqlite "$BEETS_DIR/library.db" "$SAFE/beets/library.db" ;;
    discover)
      ( cd "$X/discover/state" 2>/dev/null && find . -type f | while IFS= read -r f; do
          [ -f "$DATA_DIR/$f" ] && { mkdir -p "$SAFE/discover/state/$(dirname "$f")"; cp "$DATA_DIR/$f" "$SAFE/discover/state/$f"; }
        done )
      for f in "$PITERFY_DIR/discover/podcasts.txt" "$PITERFY_DIR/liked_songs.csv"; do [ -f "$f" ] && cp "$f" "$SAFE/discover/"; done ;;
    config)
      for f in .env .dj-runtime.env docker-compose.yml docker-compose.override.yml Caddyfile; do [ -f "$PITERFY_DIR/$f" ] && cp "$PITERFY_DIR/$f" "$SAFE/config/$f"; done
      [ -f "$MSMTPRC" ] && cp "$MSMTPRC" "$SAFE/config/msmtprc" ;;
  esac
done

# ── zatrzymanie, przywrócenie, uruchomienie ──────────────────────────────────────────────────────────────────────
for c in $NEED_STOP; do
  if [ "$("$DOCKER" inspect --format '{{.State.Running}}' "$c" 2>/dev/null)" = true ]; then
    log "zatrzymuję $c"; "$DOCKER" stop "$c" >/dev/null 2>&1 && STOPPED="$STOPPED $c" || { echo "nie udało się zatrzymać $c — przerywam (nic nie nadpisano)" >&2; exit 1; }
  fi
done

FAILED=""
fail_step() { FAILED="${FAILED}${FAILED:+; }$1"; warn "$1"; }
for n in $SELECT; do
  log "przywracam $n"
  case "$n" in
    navidrome) vol_run "$NAVIDROME_C" restore /in/navidrome.db /data/navidrome.db "" "$X/navidrome" >/dev/null 2>&1 || fail_step "navidrome: nie udało się podmienić bazy w wolumenie" ;;
    slskd)
      [ -f "$X/slskd/slskd.yml" ] && { vol_run "$SLSKD_C" restore /in/slskd.yml /app/slskd.yml "" "$X/slskd" >/dev/null 2>&1 || fail_step "slskd: slskd.yml"; }
      [ -f "$X/slskd/transfers.db" ] && { vol_run "$SLSKD_C" restore /in/transfers.db /app/data/transfers.db "" "$X/slskd" >/dev/null 2>&1 || fail_step "slskd: transfers.db"; } ;;
    dj) rm -f "$DJ_STATE/dj.sqlite-wal" "$DJ_STATE/dj.sqlite-shm"; put_file "$X/dj/dj.sqlite" "$DJ_STATE/dj.sqlite" || fail_step "dj: dj.sqlite" ;;
    beets) rm -f "$BEETS_DIR/library.db-wal" "$BEETS_DIR/library.db-shm" "$BEETS_DIR/library.db-journal"; put_file "$X/beets/library.db" "$BEETS_DIR/library.db" || fail_step "beets: library.db" ;;
    discover)
      ( cd "$X/discover/state" && find . -type f | while IFS= read -r f; do put_file "$X/discover/state/$f" "$DATA_DIR/$f" || echo "BŁĄD $f"; done ) | grep -q BŁĄD && fail_step "discover: nie wszystkie pliki stanu"
      [ -f "$X/discover/podcasts.txt" ] && put_file "$X/discover/podcasts.txt" "$PITERFY_DIR/discover/podcasts.txt"
      [ -f "$X/discover/liked_songs.csv" ] && put_file "$X/discover/liked_songs.csv" "$PITERFY_DIR/liked_songs.csv" ;;
    config)
      for f in "$X"/config/.[!.]* "$X"/config/*; do
        [ -f "$f" ] || continue; b=${f##*/}
        if [ "$b" = msmtprc ]; then put_file "$f" "$MSMTPRC"; chmod 600 "$MSMTPRC"; else put_file "$f" "$PITERFY_DIR/$b"; chmod 600 "$PITERFY_DIR/$b"; fi
      done ;;
  esac
done

restart_stopped

# ── testy po przywróceniu ────────────────────────────────────────────────────────────────────────────────────────
log "testy po przywróceniu"
for c in $NEED_STOP; do
  if [ "$("$DOCKER" inspect --format '{{.State.Running}}' "$c" 2>/dev/null)" = true ]; then log "  ✓ kontener $c działa"; else fail_step "kontener $c nie działa po przywróceniu"; fi
done
for n in $SELECT; do
  case "$n" in
    navidrome) vol_run "$NAVIDROME_C" check /data/navidrome.db "" >/dev/null 2>&1 && log "  ✓ integralność bazy Navidrome" || fail_step "integralność bazy Navidrome" ;;
    slskd) [ -f "$X/slskd/transfers.db" ] && { vol_run "$SLSKD_C" check /app/data/transfers.db "" >/dev/null 2>&1 && log "  ✓ integralność transfers.db" || fail_step "integralność transfers.db"; } ;;
    dj) sqlite_ok "$DJ_STATE/dj.sqlite" && log "  ✓ integralność dj.sqlite" || fail_step "integralność dj.sqlite" ;;
    beets) sqlite_ok "$BEETS_DIR/library.db" && log "  ✓ integralność library.db" || fail_step "integralność library.db" ;;
  esac
done

if [ -n "$FAILED" ]; then
  echo "PRZYWRACANIE ZAKOŃCZONE BŁĘDAMI: $FAILED" >&2
  echo "Stan sprzed przywracania: $SAFE (skopiuj plik z powrotem ręcznie, jeśli trzeba)." >&2
  exit 1
fi
log "przywrócono kopię $STAMP. Stan sprzed przywracania: $SAFE"
exit 0
