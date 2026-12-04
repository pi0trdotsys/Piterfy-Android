#!/bin/sh
set -eu

: "${DISK_ALERT_TO:?Set the recipient of the disk alert}"
threshold=${DISK_ALERT_THRESHOLD:-80}
path=${DISK_ALERT_PATH:-/}
usage=$(df --output=pcent "$path" | tail -1 | tr -dc '0-9')

if [ "$usage" -ge "$threshold" ]; then
    subject="Piterfy: zajętość dysku ${usage}%"
    report=$(df -h "$path")
    here=$(cd "$(dirname "$0")" && pwd)
    sender="${here}/../discover/mail_send.py"
    level=warn
    [ "$usage" -ge 95 ] && level=crit
    # Jednolity mail Piterfy (logo, szablon) przez wspólny moduł; bez python3 albo bez modułu zostaje zwykły mail przez msmtp.
    if command -v python3 >/dev/null 2>&1 && [ -f "$sender" ] &&
        printf 'Zajętość dysku %s%% (próg %s%%).\n\n%s\n\nZwolnij miejsce albo dołóż dysk.\n' "$usage" "$threshold" "$report" |
        python3 "$sender" --to "$DISK_ALERT_TO" --subject "⚠️ ${subject}" --level "$level" --label "Dysk"; then
        exit 0
    fi
    printf 'To: %s\nSubject: %s\n\n%s\n' "$DISK_ALERT_TO" "$subject" "$report" |
        msmtp -a "${DISK_ALERT_ACCOUNT:-gmail}" "$DISK_ALERT_TO"
fi
