#!/usr/bin/env bash
# Nocna kopia zapasowa Piterfy: bazy (Navidrome, DJ, beets), stan discovera, konfiguracja i sekrety w jednym archiwum z weryfikacją.
#
#   ops/backup.sh [run]            wykonuje kopię (domyślnie); kod 0 = dobra, 1 = nieudana, 3 = dobra, ale kopia zdalna zawiodła, 4 = pominięta (trwa inna)
#   ops/backup.sh run --dry-run    tylko plan: co wejdzie do kopii, szacowany rozmiar, miejsce; niczego nie zapisuje
#   ops/backup.sh status           wypisuje ostatni DATA_DIR/backup-status.json
#
# Cron: ops/install-backup-cron.sh (domyślnie 03:15). Przywracanie: ops/restore.sh. Opis składników i tego, co pomijamy: backup-lib.sh.
# Wynik zapisuje DATA_DIR/backup-status.json ({"at","ok","bytes","target",…}); kartę „Stan serwera” i alerty (warn po 36 h, crit po 72 h
# bez udanej kopii albo od razu przy ok=false) robi discover (health.py) — skrypt nie wysyła własnych powiadomień.
#
# Ustawienia (zmienne środowiskowe):
#   PITERFY_BACKUP_ROOT (~/piterfy-stack/backups)   BACKUP_KEEP_DAILY (7)   BACKUP_KEEP_WEEKLY (4)   BACKUP_MIN_FREE_GB (5)
#   PITERFY_BACKUP_REMOTE   host:ścieżka dla rsync po ssh (domyślnie wyłączona; kopia na tym samym dysku nie chroni przed awarią dysku)
#   PITERFY_BACKUP_RSH      polecenie ssh dla rsync (domyślnie ssh), np. "ssh -i ~/.ssh/klucz"
#   PITERFY_BACKUP_COMPRESS (auto|zstd|gzip)   PITERFY_BACKUP_STATE_EXCLUDES   PITERFY_DIR   DATA_DIR
# Kopie zawierają SEKRETY (.env, hasła poczty): katalog 700, pliki 600; nigdy nie dodawaj ich do repozytorium i nie wysyłaj na obcy dysk bez szyfrowania.
set -u
umask 077
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=backup-lib.sh
. "$HERE/backup-lib.sh"

KEEP_DAILY=${BACKUP_KEEP_DAILY:-7}
KEEP_WEEKLY=${BACKUP_KEEP_WEEKLY:-4}
MIN_FREE_GB=${BACKUP_MIN_FREE_GB:-5}
REMOTE=${PITERFY_BACKUP_REMOTE:-}
RSH=${PITERFY_BACKUP_RSH:-ssh}
STATUS_FILE="$DATA_DIR/backup-status.json"

CMD=run; DRY=0
for a in "$@"; do
  case "$a" in
    run) CMD=run ;; status) CMD=status ;; --dry-run) DRY=1 ;;
    -h|--help) sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "nieznana opcja: $a (zob. ops/backup.sh --help)" >&2; exit 2 ;;
  esac
done

if [ "$CMD" = status ]; then
  if [ -f "$STATUS_FILE" ]; then cat "$STATUS_FILE"; echo; exit 0; fi
  echo "brak $STATUS_FILE: żadna kopia jeszcze się nie odbyła" >&2; exit 1
fi

STAMP=${PITERFY_BACKUP_STAMP:-$(date '+%Y%m%d-%H%M%S')}      # PITERFY_BACKUP_STAMP: tylko dla testów
FINAL="$BACKUP_ROOT/nightly-$STAMP"
PART="$FINAL.partial"
LOCK="$BACKUP_ROOT/.lock"
STAGE="$PART/stage"
T0=$(now_epoch)
ERRORS=""          # błędy składników wymaganych (kopia nieudana)
WARNINGS=""        # braki składników opcjonalnych
DONE_COMPONENTS="" # nazwy składników w archiwum
HAVE_LOCK=0

add_error() { ERRORS="${ERRORS}${ERRORS:+; }$1"; warn "$1"; }
add_warning() { WARNINGS="${WARNINGS}${WARNINGS:+; }$1"; warn "$1"; }
cleanup() {
  [ -d "$PART" ] && rm -rf "$PART"
  [ "$HAVE_LOCK" = 1 ] && rm -rf "$LOCK"
}
trap cleanup EXIT

write_status() {   # write_status ok(true|false) bytes remote(off|ok|failed) [wolne_bajty]
  [ -d "$DATA_DIR" ] || { warn "brak katalogu $DATA_DIR: nie zapiszę backup-status.json"; return 0; }
  local fallback
  # Katalog stanu discovera należy do roota (kontener działa jako root), a cron uruchamia kopię jako zwykły użytkownik: gdy zapis wprost
  # się nie uda, skrypt drukuje JSON, a my zapisujemy go przez `docker exec` w kontenerze discovera (bez zmiany uprawnień na serwerze).
  fallback=$(OK=$1 BYTES=$2 REMOTE_STATE=$3 FREE=${4:-0} TARGET=$FINAL STAMP=$STAMP DURATION=$(( $(now_epoch) - T0 )) \
    FILES=${DONE_COMPONENTS# } ERRS=$ERRORS WARNS=$WARNINGS AT=$(now_iso) OUT=$STATUS_FILE python3 - <<'PY'
import json, os
e = os.environ
data = {
    "version": 1, "at": e["AT"], "ok": e["OK"] == "true", "bytes": int(e["BYTES"] or 0), "target": e["TARGET"],
    "stamp": e["STAMP"], "components": [c for c in e["FILES"].split() if c], "duration_s": int(e["DURATION"]),
    "remote": e["REMOTE_STATE"], "free_bytes": int(e["FREE"] or 0),
    "errors": [x for x in e["ERRS"].split("; ") if x], "warnings": [x for x in e["WARNS"].split("; ") if x],
}
tmp = e["OUT"] + ".tmp"
try:
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False)
    os.chmod(tmp, 0o644)       # discover (w kontenerze) czyta ten plik; nie ma w nim sekretów
    os.replace(tmp, e["OUT"])
except OSError:
    print(json.dumps(data, ensure_ascii=False))
PY
)
  [ -n "$fallback" ] || return 0
  printf '%s\n' "$fallback" | docker exec -i "${PITERFY_DISCOVER_CONTAINER:-piterfy-discover}" \
    sh -c 'd=${DATA_DIR:-/app/state}; cat > "$d/backup-status.json.tmp" && mv "$d/backup-status.json.tmp" "$d/backup-status.json"' 2>/dev/null \
    || warn "nie mogę zapisać backup-status.json (ani wprost, ani przez docker exec): alarm „brak kopii” nie zobaczy tej kopii"
}
fail() { add_error "$1"; write_status false 0 off "$(free_bytes)"; log "KOPIA NIEUDANA: $ERRORS"; exit 1; }

free_bytes() { local kb; kb=$(df -Pk "$BACKUP_ROOT" 2>/dev/null | awk 'NR==2 {print $4}'); echo $(( ${kb:-0} * 1024 )); }   # mnożenie w bashu: awk (mawk) zapisałby duże liczby wykładniczo
dir_bytes() { local kb; kb=$(du -sk "$1" 2>/dev/null | awk '{print $1}'); echo $(( ${kb:-0} * 1024 )); }

# ── plan: co i ile ───────────────────────────────────────────────────────────────────────────────────────────
estimate_bytes() {
  local total=0 n
  for f in "$DJ_STATE/dj.sqlite" "$BEETS_DIR/library.db"; do [ -f "$f" ] && total=$((total + $(file_bytes "$f"))); done
  n=$(dir_bytes "$DATA_DIR"); total=$((total + ${n:-0}))
  total=$((total + 60 * 1024 * 1024))     # baza Navidrome i slskd z wolumenów (nie widać ich z hosta): zapas ~60 MB
  echo "$total"
}

mkdir -p "$BACKUP_ROOT" && chmod 700 "$BACKUP_ROOT" 2>/dev/null
[ -d "$BACKUP_ROOT" ] || { echo "nie mogę utworzyć $BACKUP_ROOT" >&2; exit 1; }

if [ "$DRY" = 1 ]; then
  EST=$(estimate_bytes); FREE=$(free_bytes)
  log "PLAN (--dry-run): niczego nie zapisuję"
  echo "  cel:            $FINAL"
  echo "  składniki:      navidrome (wolumen $NAVIDROME_C), dj, beets, discover, slskd (opcjonalnie), config (sekrety)"
  echo "  pomijane:       $STATE_EXCLUDES oraz cache okładek, voice DJ, fale/features, beets/backup, muzyka"
  echo "  szacunek:       $(human "$EST") przed kompresją"
  echo "  wolne miejsce:  $(human "${FREE:-0}") (wymagane: co najmniej ${MIN_FREE_GB} GB i 2× szacunek)"
  echo "  retencja:       $KEEP_DAILY ostatnich + $KEEP_WEEKLY tygodniowych (najnowsza z każdego z poprzednich tygodni)"
  echo "  kopia zdalna:   ${REMOTE:-wyłączona}"
  echo "  istniejące:     $(list_stamps | wc -l | tr -d ' ') kopii w $BACKUP_ROOT"
  exit 0
fi

# ── blokada przed równoległym uruchomieniem ─────────────────────────────────────────────────────────────────────
if ! mkdir "$LOCK" 2>/dev/null; then
  OLD=$(cat "$LOCK/pid" 2>/dev/null || echo "")
  AGE=$(( $(now_epoch) - $(mtime_of "$LOCK") ))
  if [ -n "$OLD" ] && kill -0 "$OLD" 2>/dev/null && [ "$AGE" -lt 21600 ]; then
    log "inna kopia już trwa (pid $OLD): pomijam"; exit 4
  fi
  warn "porzucona blokada (pid ${OLD:-?}, ${AGE}s): zdejmuję"
  rm -rf "$LOCK"; mkdir "$LOCK" 2>/dev/null || { log "nie mogę założyć blokady"; exit 4; }
fi
echo $$ > "$LOCK/pid"; HAVE_LOCK=1

# sprzątanie niedokończonych kopii sprzed dnia
find "$BACKUP_ROOT" -maxdepth 1 -name 'nightly-*.partial' -mtime +0 -exec rm -rf {} + 2>/dev/null

# ── miejsce na dysku ─────────────────────────────────────────────────────────────────────────────────────────
EST=$(estimate_bytes); FREE=$(free_bytes)
NEED=$(( EST * 2 )); MINB=$(( MIN_FREE_GB * 1024 * 1024 * 1024 ))
[ "$NEED" -lt "$MINB" ] && NEED=$MINB
if [ "${FREE:-0}" -lt "$NEED" ]; then
  fail "za mało miejsca na kopię: wolne $(human "${FREE:-0}"), potrzeba $(human "$NEED") (nic nie skasowałem)"
fi

mkdir -p "$STAGE/navidrome" "$STAGE/dj" "$STAGE/beets" "$STAGE/discover/state" "$STAGE/slskd" "$STAGE/config" || fail "nie mogę utworzyć $STAGE"
log "start kopii $STAMP → $FINAL (szacunek $(human "$EST"), wolne $(human "$FREE"))"

component_ok() { DONE_COMPONENTS="$DONE_COMPONENTS $1"; log "  ✓ $1"; }

# navidrome (wymagany): baza z wolumenu przez API SQLite
if vol_run "$NAVIDROME_C" sqlite /data/navidrome.db navidrome.db "$STAGE/navidrome" >/dev/null 2>&1 && [ -s "$STAGE/navidrome/navidrome.db" ] && sqlite_ok "$STAGE/navidrome/navidrome.db"; then
  component_ok navidrome
else
  add_error "navidrome: migawka bazy z kontenera $NAVIDROME_C nie powiodła się"
fi

# dj (wymagany)
if [ -f "$DJ_STATE/dj.sqlite" ] && snap_host_sqlite "$DJ_STATE/dj.sqlite" "$STAGE/dj/dj.sqlite" && sqlite_ok "$STAGE/dj/dj.sqlite"; then
  component_ok dj
else
  add_error "dj: migawka $DJ_STATE/dj.sqlite nie powiodła się"
fi

# beets (wymagany)
if [ -f "$BEETS_DIR/library.db" ] && snap_host_sqlite "$BEETS_DIR/library.db" "$STAGE/beets/library.db" && sqlite_ok "$STAGE/beets/library.db"; then
  component_ok beets
else
  add_error "beets: migawka $BEETS_DIR/library.db nie powiodła się"
fi

# discover (wymagany): DATA_DIR bez katalogów odtwarzalnych, plus lista podcastów i polubione
if [ -d "$DATA_DIR" ]; then
  EXC=""; for x in $STATE_EXCLUDES; do EXC="$EXC --exclude=./$x"; done
  # shellcheck disable=SC2086
  if tar -C "$DATA_DIR" $EXC --exclude='./backup-status.json.tmp' --exclude='*.log' -cf - . | tar -C "$STAGE/discover/state" -xf -; then
    [ -f "$PITERFY_DIR/discover/podcasts.txt" ] && cp "$PITERFY_DIR/discover/podcasts.txt" "$STAGE/discover/podcasts.txt"
    [ -f "$PITERFY_DIR/liked_songs.csv" ] && cp "$PITERFY_DIR/liked_songs.csv" "$STAGE/discover/liked_songs.csv"
    component_ok discover
  else
    add_error "discover: kopiowanie $DATA_DIR nie powiodło się"
  fi
else
  add_error "discover: brak katalogu $DATA_DIR"
fi

# slskd (opcjonalny): konfiguracja i historia transferów
SL=0
vol_run "$SLSKD_C" file /app/slskd.yml slskd.yml "$STAGE/slskd" >/dev/null 2>&1 && SL=1
vol_run "$SLSKD_C" sqlite /app/data/transfers.db transfers.db "$STAGE/slskd" >/dev/null 2>&1 && SL=1
if [ "$SL" = 1 ]; then component_ok slskd; else add_warning "slskd: nie udało się pobrać konfiguracji z $SLSKD_C (składnik opcjonalny)"; fi

# config (sekrety): .env jest wymagany, reszta opcjonalna
CFG=0; MISS=""
for f in .env .dj-runtime.env docker-compose.yml docker-compose.override.yml Caddyfile; do
  if [ -f "$PITERFY_DIR/$f" ]; then cp "$PITERFY_DIR/$f" "$STAGE/config/$f" && chmod 600 "$STAGE/config/$f" && CFG=$((CFG + 1)); else MISS="$MISS $f"; fi
done
[ -f "$MSMTPRC" ] && cp "$MSMTPRC" "$STAGE/config/msmtprc" && chmod 600 "$STAGE/config/msmtprc"
if [ -f "$STAGE/config/.env" ]; then component_ok config; else add_error "config: brak $PITERFY_DIR/.env"; fi
[ -n "$MISS" ] && add_warning "config: brak plików:$MISS"

[ -n "$ERRORS" ] && fail "składniki wymagane nie powiodły się: $ERRORS"

# ── archiwum + manifest + weryfikacja ────────────────────────────────────────────────────────────────────────────
COMP=$(pick_compression); ARCH=$(archive_name "$COMP")
log "pakuję ($COMP)"
tar -C "$STAGE" -cf - . | compress_to "$COMP" "$PART/$ARCH" || fail "pakowanie archiwum nie powiodło się"
chmod 600 "$PART/$ARCH"
rm -rf "$STAGE"
ABYTES=$(file_bytes "$PART/$ARCH"); ASUM=$(sha256_of "$PART/$ARCH")
[ "${ABYTES:-0}" -gt 0 ] || fail "archiwum jest puste"
COMPS=$(printf '%s\n' $DONE_COMPONENTS | paste -sd, -)
{
  echo "version=1"; echo "stamp=$STAMP"; echo "created=$(now_iso)"; echo "host=$(hostname)"
  echo "compression=$COMP"; echo "archive=$ARCH"; echo "archive_bytes=$ABYTES"; echo "archive_sha256=$ASUM"
  echo "components=$COMPS"; echo "warnings=$WARNINGS"
} > "$PART/manifest.txt"
printf '%s  %s\n' "$ASUM" "$ARCH" > "$PART/SHA256SUMS"
chmod 600 "$PART/manifest.txt" "$PART/SHA256SUMS"
log "weryfikuję kopię (suma, kompresja, lista plików, integralność baz po rozpakowaniu)"
VERR=$(verify_backup "$PART" 2>&1) || fail "weryfikacja kopii nie przeszła: $(printf '%s' "$VERR" | tr '\n' ' ')"
mv "$PART" "$FINAL" || fail "nie mogę zatwierdzić kopii ($PART → $FINAL)"
log "kopia gotowa: $FINAL ($(human "$ABYTES"))"

# ── retencja: dziennych + tygodniowych ───────────────────────────────────────────────────────────────────────────
DEL=$(python3 - "$KEEP_DAILY" "$KEEP_WEEKLY" $(list_stamps) <<'PY'
import datetime, sys
daily, weekly = int(sys.argv[1]), int(sys.argv[2])
stamps = sorted(sys.argv[3:], reverse=True)            # od najnowszej
keep = set(stamps[:daily])
if len(stamps) > daily:
    def week(s):
        d = datetime.datetime.strptime(s[:8], "%Y%m%d").isocalendar()
        return (d[0], d[1])
    cutoff = week(stamps[daily - 1]) if daily > 0 else (9999, 99)   # tydzień najstarszej z dziennych
    seen = []
    for s in stamps[daily:]:
        w = week(s)
        if w >= cutoff or w in seen:
            continue                                   # najnowsza z danego tygodnia jest pierwsza (lista malejąca)
        seen.append(w)
        if len(seen) <= weekly:
            keep.add(s)
for s in stamps:
    if s not in keep:
        print(s)
PY
)
for s in $DEL; do
  printf '%s' "$s" | grep -Eq "$RE_STAMP" || continue
  [ "$s" = "$STAMP" ] && continue
  log "retencja: usuwam nightly-$s"; rm -rf "$BACKUP_ROOT/nightly-$s"
done

# ── kopia zdalna (opcjonalna) ────────────────────────────────────────────────────────────────────────────────────
RSTATE=off
if [ -n "$REMOTE" ]; then
  log "kopiuję zdalnie → $REMOTE"
  if rsync -a --partial -e "$RSH" "$FINAL/" "$REMOTE/nightly-$STAMP/" >/dev/null 2>&1; then RSTATE=ok; log "  ✓ kopia zdalna"; else RSTATE=failed; add_warning "kopia zdalna na $REMOTE nie powiodła się"; fi
fi

write_status true "$ABYTES" "$RSTATE" "$(free_bytes)"
log "gotowe w $(( $(now_epoch) - T0 )) s"
[ "$RSTATE" = failed ] && exit 3
exit 0
