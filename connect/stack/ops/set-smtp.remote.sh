#!/usr/bin/env bash
# Piterfy ops: część WYKONYWANA NA SERWERZE przez set-smtp.sh. Klucz dostaje jako zmienną KEY dopisaną na początku skryptu
# na wejściu ssh (nie w argumentach procesu); resztę ustawień dostaje w argumentach: DIR FROM NAME RESTART(0|1). Zmienia tylko
# linie SMTP_* i MAIL_FROM_* w .env, robi kopię .env.bak-smtp-<czas> i zachowuje uprawnienia pliku. Klucza nie wypisuje.
set -euo pipefail
DIR=$1; FROM=$2; NAME=$3; RESTART=${4:-1}
case "$DIR" in "~"*) DIR="$HOME${DIR#\~}" ;; esac   # „~/piterfy-stack” z maszyny lokalnej rozwijamy dopiero tutaj, na serwerze
cd "$DIR"
[ -f .env ] || { echo "Brak pliku .env w $DIR" >&2; exit 3; }
[ -n "${KEY:-}" ] || { echo "Brak klucza (KEY)" >&2; exit 4; }
stamp=$(date +%Y%m%d-%H%M%S)
cp -p .env ".env.bak-smtp-$stamp"
umask 077
tmp=$(mktemp ./.env.new.XXXXXX)
trap 'rm -f "$tmp"' EXIT
grep -vE '^(SMTP_HOST|SMTP_PORT|SMTP_USER|SMTP_PASSWORD|SMTP_FROM|SMTP_TLS|SMTP_TLS_STARTTLS|MAIL_FROM_NAME|MAIL_FROM_ADDR)=' .env > "$tmp" || true
{
  echo "SMTP_HOST=smtp.resend.com"
  echo "SMTP_PORT=465"
  echo "SMTP_USER=resend"
  echo "SMTP_PASSWORD=$KEY"
  echo "SMTP_FROM=$FROM"
  echo "SMTP_TLS=on"
  echo "SMTP_TLS_STARTTLS=off"
  echo "MAIL_FROM_NAME=$NAME"
  echo "MAIL_FROM_ADDR=$FROM"
} >> "$tmp"
if chmod --reference=.env "$tmp" 2>/dev/null; then :; else chmod "$(stat -c %a .env 2>/dev/null || stat -f %Lp .env 2>/dev/null || echo 600)" "$tmp"; fi
mv "$tmp" .env
trap - EXIT
echo "OK: ustawiono SMTP (smtp.resend.com:465, nadawca $FROM); kopia: .env.bak-smtp-$stamp"
if [ "$RESTART" = 1 ]; then
  for c in piterfy-discover piterfy-dj; do
    files=$(docker inspect "$c" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2>/dev/null || true)
    [ -n "$files" ] || { echo "Uwaga: brak etykiet compose dla $c, pomijam restart (zrób ręcznie: docker compose up -d --no-deps $c)" >&2; continue; }
    args=()
    IFS=',' read -r -a parts <<< "$files"
    for f in "${parts[@]}"; do args+=(-f "$f"); done
    if docker compose "${args[@]}" up -d --no-deps "$c" >/dev/null 2>&1; then echo "OK: odtworzono $c"; else echo "Uwaga: nie udało się odtworzyć $c" >&2; fi
  done
fi
