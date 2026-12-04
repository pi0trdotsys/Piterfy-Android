#!/usr/bin/env bash
# Dopisuje (albo usuwa) wpis crona nocnej kopii zapasowej w crontabie bieżącego użytkownika. Idempotentne: wpis ma znacznik
# „# piterfy-backup”, więc ponowne uruchomienie go aktualizuje, a nie dubluje. Pokazuje różnicę przed zmianą.
#
#   ops/install-backup-cron.sh [--time HH:MM] [--dry-run]    instaluje / aktualizuje (domyślnie 03:15)
#   ops/install-backup-cron.sh --remove [--dry-run]          usuwa wpis
#   ops/install-backup-cron.sh --show                        pokazuje obecny wpis
#
# Zmienne: PITERFY_DIR (katalog stosu; domyślnie katalog nad ops/), BACKUP_LOG (domyślnie ops/backup.log), PITERFY_CRONTAB (polecenie crontab).
# Sam skrypt nie uruchamia kopii. Uwaga: inne wpisy crontaba zostają bez zmian.
set -u
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
PITERFY_DIR=${PITERFY_DIR:-$(cd "$HERE/.." && pwd)}
CRONTAB=${PITERFY_CRONTAB:-crontab}
MARK="# piterfy-backup"
TIME="03:15"; MODE=install; DRY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --time) shift; TIME=${1:-}; ;;
    --dry-run) DRY=1 ;; --remove) MODE=remove ;; --show) MODE=show ;;
    -h|--help) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "nieznana opcja: $1" >&2; exit 2 ;;
  esac
  shift
done
printf '%s' "$TIME" | grep -Eq '^([01][0-9]|2[0-3]):[0-5][0-9]$' || { echo "zła godzina «${TIME}» (oczekuję HH:MM)" >&2; exit 2; }
HH=${TIME%%:*}; MM=${TIME##*:}; HH=$((10#$HH)); MM=$((10#$MM))
LOG=${BACKUP_LOG:-$PITERFY_DIR/ops/backup.log}
LINE="$MM $HH * * * bash $PITERFY_DIR/ops/backup.sh run >> $LOG 2>&1 $MARK"

T=$(mktemp -d "${TMPDIR:-/tmp}/pf-cron.XXXXXX"); trap 'rm -rf "$T"' EXIT
"$CRONTAB" -l > "$T/old" 2>/dev/null || : > "$T/old"      # brak crontaba = pusty
grep -v -F "$MARK" "$T/old" > "$T/rest" || true

if [ "$MODE" = show ]; then grep -F "$MARK" "$T/old" || echo "(brak wpisu kopii zapasowej)"; exit 0; fi

cp "$T/rest" "$T/new"
[ "$MODE" = install ] && printf '%s\n' "$LINE" >> "$T/new"

if cmp -s "$T/old" "$T/new"; then echo "crontab bez zmian ($( [ "$MODE" = install ] && echo "wpis już jest" || echo "wpisu nie było" ))"; exit 0; fi
echo "Zmiana w crontabie:"
diff -u "$T/old" "$T/new" | sed '1,2d' | sed 's/^/  /'
if [ "$DRY" = 1 ]; then echo "--dry-run: nic nie zapisałem"; exit 0; fi
"$CRONTAB" "$T/new" || { echo "nie udało się zapisać crontaba" >&2; exit 1; }
echo "zapisano"
