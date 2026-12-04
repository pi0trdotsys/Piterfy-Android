#!/usr/bin/env bash
# Piterfy ops: ustawia wysyłkę maili przez Resend (smtp.resend.com) w pliku .env na serwerze.
#
#   ops/set-smtp.sh [--from piterfy@prosinski.eu] [--name Piterfy] [--host ADRES] [--no-restart] [--test] [--dry-run]
#
# Klucz API (zaczyna się od „re_”) podajesz TUTAJ, w swoim terminalu: skrypt prosi o niego bez echa (albo bierze ze zmiennej
# RESEND_API_KEY). Klucz idzie na serwer przez wejście ssh, więc nie ma go w argumentach procesów, w logach ani w czacie.
# Skrypt dopisuje do .env na serwerze: SMTP_HOST/PORT/USER/PASSWORD/FROM/TLS i MAIL_FROM_NAME/ADDR (kopia .env.bak-smtp-…),
# po czym odtwarza kontenery piterfy-discover i piterfy-dj, żeby wczytały ustawienia. Z --test wysyła potem próbnego maila na
# DISCOVER_MAIL_TO. --dry-run pokazuje, co by zrobił, i nic nie zmienia.
# Wcześniej w panelu Resend: dodaj domenę (np. prosinski.eu), wpisz SPF/DKIM w DNS, poczekaj na „Verified”, utwórz klucz
# „Sending access”. Adres nadawcy musi należeć do zweryfikowanej domeny. Wszystko to robi za Ciebie ops/setup-resend.sh.
set -euo pipefail
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
FROM="piterfy@prosinski.eu"; NAME="Piterfy"; RESTART=1; TEST=0; DRY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --from) shift; FROM=${1:-} ;;
    --name) shift; NAME=${1:-} ;;
    --host) shift; export PITERFY_HOST=${1:-} ;;
    --no-restart) RESTART=0 ;;
    --test) TEST=1 ;;
    --dry-run) DRY=1 ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    *) echo "nieznana opcja: $1" >&2; exit 1 ;;
  esac
  shift
done
printf '%s' "$FROM" | grep -Eq '^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$' || { echo "zły adres nadawcy: $FROM" >&2; exit 1; }
printf '%s' "$NAME" | grep -Eq '^[A-Za-z0-9 ._-]{1,40}$' || { echo "nazwa nadawcy: tylko litery, cyfry, spacja . _ - (do 40 znaków)" >&2; exit 1; }

KEY=${RESEND_API_KEY:-}
if [ -z "$KEY" ] && [ "$DRY" = 0 ]; then
  if [ -t 0 ]; then
    printf 'Wklej klucz API Resend (nie będzie widoczny) i naciśnij Enter: ' >&2
    IFS= read -r -s KEY; echo >&2
  else
    IFS= read -r KEY
  fi
fi
if [ "$DRY" = 0 ]; then
  printf '%s' "$KEY" | grep -Eq '^re_[A-Za-z0-9_]{16,}$' || { echo "To nie wygląda na klucz Resend (powinien zaczynać się od „re_”). Nic nie zmieniono." >&2; exit 2; }
fi

# shellcheck source=lib-host.sh
. "$SCRIPT_DIR/lib-host.sh"
pf_select_host
echo "Serwer: $HOST (${PF_WHO:-?})" >&2
DIR=${PITERFY_DIR:-'~/piterfy-stack'}     # tyldę rozwija dopiero serwer (set-smtp.remote.sh)
if [ "$DRY" = 1 ]; then
  echo "PLAN (--dry-run): w $HOST:$DIR/.env ustawię SMTP_HOST=smtp.resend.com SMTP_PORT=465 SMTP_USER=resend SMTP_PASSWORD=*** SMTP_FROM=$FROM MAIL_FROM_NAME=$NAME" >&2
  echo "PLAN: kopia .env.bak-smtp-<czas>; restart: $([ "$RESTART" = 1 ] && echo 'piterfy-discover, piterfy-dj' || echo 'brak')" >&2
  exit 0
fi

# klucz i skrypt jadą na wejściu ssh (nie w argumentach procesu)
{ printf 'KEY=%q\n' "$KEY"; printf 'export KEY\n'; cat "$SCRIPT_DIR/set-smtp.remote.sh"; } \
  | $SSH "$HOST" "bash -s -- $(printf '%q' "$DIR") $(printf '%q' "$FROM") $(printf '%q' "$NAME") $RESTART"
KEY=""

if [ "$TEST" = 0 ] && [ -t 0 ]; then
  printf 'Wysłać próbnego maila na Twój adres (DISCOVER_MAIL_TO)? [t/N] ' >&2
  read -r ans; case "$ans" in t|T|tak|y|Y) TEST=1 ;; esac
fi
if [ "$TEST" = 1 ]; then
  echo "Wysyłam próbnego maila…" >&2
  $SSH "$HOST" "docker exec piterfy-discover python /app/discover.py --test-mail" 2>&1 | tail -5
fi
