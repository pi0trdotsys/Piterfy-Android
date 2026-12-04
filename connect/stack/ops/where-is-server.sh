#!/usr/bin/env bash
# Piterfy: gdzie jest serwer? Sprawdza po kolei adresy z listy (--host, PITERFY_HOST, PITERFY_HOSTS, ~/.config/piterfy/hosts,
# alias thinkcentre; patrz lib-host.sh) i dla każdego pokazuje: czy nazwa się rozwiązuje, co o niej mówi Tailscale, czy ssh
# odpowiada i czy po drugiej stronie jest serwer Piterfy (nazwa hosta, katalog stosu, kontener discovera). Niczego nie skanuje:
# próbuje wyłącznie adresów z Twojej listy, a podpowiedzi o urządzeniach bierze z `tailscale status`.
#
#   ops/where-is-server.sh [--host ADRES]        tabela adresów i wynik
# Kod wyjścia: 0 serwer znaleziony, 1 nie znaleziony. Ustawienia: patrz lib-host.sh (PITERFY_CONNECT_TIMEOUT, PITERFY_SSH_KEY…).

set -u
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=lib-host.sh
. "$SCRIPT_DIR/lib-host.sh"

while [ $# -gt 0 ]; do
  case "$1" in
    --host) shift; PF_HOST_ARG=${1:-}; [ -n "$PF_HOST_ARG" ] || { echo "--host wymaga adresu" >&2; exit 1; } ;;
    -h|--help) sed -n '2,10p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "nieznany argument: $1" >&2; exit 1 ;;
  esac
  shift
done

TS_CMD=${PITERFY_TAILSCALE:-}
if [ -z "$TS_CMD" ]; then
  if command -v tailscale >/dev/null 2>&1; then TS_CMD=tailscale
  elif [ -x /Applications/Tailscale.app/Contents/MacOS/Tailscale ]; then TS_CMD=/Applications/Tailscale.app/Contents/MacOS/Tailscale; fi
fi
TS_STATUS=""
[ -n "$TS_CMD" ] && TS_STATUS=$("$TS_CMD" status 2>/dev/null || true)

is_ip() { case "$1" in *[!0-9.]*|"") return 1 ;; *) return 0 ;; esac; }

resolve_name() {  # nazwa → adres (albo pusto)
  local name=$1 out=""
  if [ -n "${PITERFY_RESOLVE:-}" ]; then "$PITERFY_RESOLVE" "$name" 2>/dev/null | head -1; return 0; fi
  if command -v getent >/dev/null 2>&1; then out=$(getent hosts "$name" 2>/dev/null | awk '{print $1; exit}')
  elif command -v dscacheutil >/dev/null 2>&1; then out=$(dscacheutil -q host -a name "$name" 2>/dev/null | awk '/^ip_address:/{print $2; exit}')
  elif command -v host >/dev/null 2>&1; then out=$(host "$name" 2>/dev/null | awk '/has address/{print $4; exit}'); fi
  printf '%s' "$out"
}

tailscale_line() {  # wiersz z `tailscale status` dla IP albo krótkiej nazwy
  local key=$1 short=${1%%.*}
  [ -n "$TS_STATUS" ] || return 0
  printf '%s\n' "$TS_STATUS" | awk -v k="$key" -v s="$short" '$1 == k || $2 == s {print; exit}'
}

echo "Adresy do sprawdzenia (kolejność prób):"
FOUND=""; N=0
LISTED=" "
while IFS= read -r cand; do
  N=$((N + 1))
  target=$(pf_target "$cand"); host=${target#*@}
  LISTED="$LISTED$host "
  printf '\n%d. %s\n' "$N" "$target"
  if is_ip "$host"; then
    printf '   DNS:        (adres IP)\n'
  else
    ip=$(resolve_name "$host")
    if [ -n "$ip" ]; then printf '   DNS:        %s → %s\n' "$host" "$ip"; else printf '   DNS:        %s się NIE rozwiązuje (nazwa zniknęła z DNS albo Tailscale jest wyłączony)\n' "$host"; fi
  fi
  line=$(tailscale_line "$host")
  if [ -n "$line" ]; then
    printf '   Tailscale:  %s\n' "$(printf '%s' "$line" | awk '{ s=$5; for (i=6;i<=NF;i++) s=s" "$i; if (s ~ /offline/) st=s; else st="online"; print $2" ("$1") "$4", "st }')"
  elif [ -n "$TS_STATUS" ]; then
    printf '   Tailscale:  brak takiego urządzenia na liście (adres spoza sieci Tailscale albo urządzenie zmieniło nazwę)\n'
  fi
  t0=$SECONDS
  ssh_cmd=$(pf_ssh_for "$cand")
  out=$(pf_verify "$ssh_cmd" "$target" 2>/dev/null); rc=$?
  dt=$((SECONDS - t0))
  case "$rc" in
    0) printf '   Serwer:     TAK, host %s (stos i kontener discovera są na miejscu), odpowiedź w ~%s s\n' "$(printf '%s' "$out" | tail -1)" "$dt"
       [ -n "$FOUND" ] || FOUND=$target ;;
    11) printf '   Serwer:     NIE: ssh działa, ale to inny komputer (brak katalogu stosu), ~%s s\n' "$dt" ;;
    12) printf '   Serwer:     NIE: ssh działa, ale to inny komputer (brak kontenera piterfy-discover), ~%s s\n' "$dt" ;;
    255) printf '   Serwer:     NIE: brak połączenia ssh (limit %s s)\n' "$PF_CONNECT_TIMEOUT" ;;
    *) printf '   Serwer:     NIE: błąd %s\n' "$rc" ;;
  esac
done < <(pf_candidates)

echo
if [ -n "$FOUND" ]; then
  echo "Używany będzie: $FOUND"
  exit 0
fi
echo "Serwera nie znaleziono pod żadnym z adresów."
is_listed() { case "$LISTED" in *" $1 "*) return 0 ;; *) return 1 ;; esac; }
if [ -n "$TS_STATUS" ]; then
  hints=""
  while IFS= read -r l; do
    [ -n "$l" ] || continue
    hip=$(printf '%s' "$l" | awk '{print $1}')
    is_listed "$hip" && continue
    hname=$(printf '%s' "$l" | awk '{print $2}')
    hints="$hints   $hname ($hip)"$'\n'
  done < <(printf '%s\n' "$TS_STATUS" | awk '$4 == "linux" && $0 !~ /offline/')
  if [ -n "$hints" ]; then
    echo "Urządzenia z Linuksem online w Tailscale (to może być serwer pod nową nazwą; niczego tam nie sprawdzałem):"
    printf '%s' "$hints"
  fi
fi
echo "Dopisz właściwy adres: echo user@ADRES >> $(pf_hosts_file)   (albo jednorazowo: --host user@ADRES)"
exit 1
