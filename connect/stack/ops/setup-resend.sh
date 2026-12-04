#!/usr/bin/env bash
# Piterfy ops: konfiguruje wysyłkę maili przez Resend dla Twojej domeny, prawie bez Twojej pracy.
#
#   ops/setup-resend.sh [--domain prosinski.eu] [--from piterfy@prosinski.eu] [--name Piterfy] [--region eu-west-1]
#                       [--host ADRES] [--test] [--no-restart] [--dry-run] [--print-records] [--verify-only] [--no-cloudflare]
#
# Potrzebujesz dwóch sekretów (podajesz je tutaj, bez echa, albo ze zmiennych środowiskowych; nie wklejasz ich do czatu):
#   RESEND_API_KEY        klucz z PEŁNYM dostępem: https://resend.com/api-keys  (Create API key → Full access)
#   CLOUDFLARE_API_TOKEN  token Zone → DNS → Edit ograniczony do strefy domeny: https://dash.cloudflare.com/profile/api-tokens
#                         (szablon „Edit zone DNS”, Zone Resources: tylko ta domena)
# Skrypt sam: tworzy domenę w Resend, wpisuje rekordy SPF/DKIM/MX w Cloudflare (nic nie usuwa i nie rusza poczty OVH na domenie
# głównej), czeka na weryfikację, tworzy klucz wysyłkowy (sending_access) i wpisuje go na serwer przez set-smtp.sh.
#   --print-records   bez tokenu Cloudflare: tylko tworzy domenę i wypisuje rekordy do ręcznego wpisania; potem --verify-only
#   --no-cloudflare   DNS wpisujesz ręcznie, skrypt czeka na weryfikację i robi resztę
#   --dry-run         nic nie zmienia (tylko odczyt), pokazuje plan
# Szczegóły, kody wyjścia i cofanie: connect/stack/ops/DEPLOY.md, rozdział „Maile przez Resend”.
set -euo pipefail
set +x
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)

need_cf=1
need_any=1
for a in "$@"; do
  case "$a" in
    --print-records|--verify-only|--no-cloudflare) need_cf=0 ;;
    --dry-run) need_cf=0; need_any=0 ;;
    -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
  esac
done

RK=${RESEND_API_KEY:-}
CT=${CLOUDFLARE_API_TOKEN:-}
ask_secret() {  # ask_secret ZMIENNA „opis” → czyta bez echa albo kończy błędem, gdy nie ma terminala
  local __var=$1 __prompt=$2 __val
  if [ -t 0 ]; then
    printf '%s (nie będzie widoczny) i Enter: ' "$__prompt" >&2
    IFS= read -r -s __val; echo >&2
  else
    echo "Brak $__var w środowisku, a nie ma terminala do zapytania." >&2
    return 1
  fi
  printf -v "$__var" '%s' "$__val"
}
if [ "$need_any" = 1 ] && [ -z "$RK" ]; then ask_secret RK "Wklej klucz API Resend z pełnym dostępem" || exit 2; fi
if [ "$need_cf" = 1 ] && [ -z "$CT" ]; then
  ask_secret CT "Wklej token API Cloudflare (Zone → DNS → Edit, tylko Twoja domena)" || { echo "Albo użyj --print-records (ręczne DNS)." >&2; exit 2; }
fi

# sekrety trafiają WYŁĄCZNIE do środowiska procesu pythona (nie do argumentów, nie do plików)
RESEND_API_KEY="$RK" CLOUDFLARE_API_TOKEN="$CT" exec python3 "$SCRIPT_DIR/setup-resend.py" "$@"
