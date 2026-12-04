#!/usr/bin/env bash
# Piterfy: czy serwer żyje? Uruchamiane NA MACU (z launchd co kilka minut; przykład: ops/launchd/*.plist.example, instrukcja w
# docs i na końcu tego nagłówka). Jedno wywołanie = jedna kontrola:
#   1. ssh do serwera z listy adresów (lib-host.sh: po zmianie nazwy lub adresu próbuje kolejnych) i weryfikacja tożsamości,
#   2. kontenery Piterfy działają (docker ps na serwerze: domyślnie navidrome, discover, beets, dj, connect, caddy, slskd),
#   3. opcjonalnie publiczny adres HTTPS (PITERFY_PUBLIC_URL) odpowiada kodem < 500.
# Pojedyncze potknięcie nie budzi nikogo: powiadomienie wychodzi dopiero, gdy awaria trwa nieprzerwanie co najmniej
# PITERFY_CHECK_MINUTES (10) minut I padły co najmniej 2 kolejne kontrole; potem raz na PITERFY_CHECK_REPEAT_H (6) godzin
# przypomnienie, a po powrocie jedna wiadomość „serwer wrócił". Bez spamu: stan awarii trzyma plik stanu.
#
# Powiadomienia: terminal-notifier albo osascript (powiadomienie macOS) + opcjonalnie Telegram (TELEGRAM_BOT_TOKEN i
# TELEGRAM_CHAT_ID w środowisku albo w ~/.config/piterfy/check.conf; token nigdy nie trafia do logu).
# Konfiguracja (opcjonalnie) ~/.config/piterfy/check.conf: zwykłe przypisania bash, np.
#   PITERFY_PUBLIC_URL=https://piterfy.prosinski.eu/   PITERFY_CHECK_MINUTES=10   TELEGRAM_BOT_TOKEN=…   TELEGRAM_CHAT_ID=…
# Ustawienia: PITERFY_CHECK_STATE (~/.local/state/piterfy/check-server.state)  PITERFY_CHECK_CONTAINERS (lista oddzielona spacjami)
#   PITERFY_CHECK_FAKE (testy: up | down:opis)  PITERFY_NOW (testy: czas w sekundach)  PITERFY_NOTIFY_CMD (testy: polecenie zamiast powiadomień)
# Wyjście: jedna linia stanu na stdout. Kod: 0 serwer ok, 1 awaria (także gdy jeszcze nie powiadomiono).
#
# Instalacja (NIE robi jej żaden skrypt): skopiuj ops/launchd/eu.prosinski.piterfy.check-server.plist.example do
# ~/Library/LaunchAgents/eu.prosinski.piterfy.check-server.plist, wpisz w nim ścieżkę do tego skryptu, potem
#   launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/eu.prosinski.piterfy.check-server.plist
# Wyłączenie: launchctl bootout gui/$(id -u)/eu.prosinski.piterfy.check-server

set -u
SCRIPT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
CONF=${PITERFY_CHECK_CONF:-${XDG_CONFIG_HOME:-$HOME/.config}/piterfy/check.conf}
# shellcheck disable=SC1090
[ -r "$CONF" ] && . "$CONF"
# shellcheck source=lib-host.sh
. "$SCRIPT_DIR/lib-host.sh"

STATE=${PITERFY_CHECK_STATE:-${XDG_STATE_HOME:-$HOME/.local/state}/piterfy/check-server.state}
MINUTES=${PITERFY_CHECK_MINUTES:-10}
REPEAT_H=${PITERFY_CHECK_REPEAT_H:-6}
MIN_FAILS=${PITERFY_CHECK_MIN_FAILS:-2}
CONTAINERS=${PITERFY_CHECK_CONTAINERS:-"piterfy-navidrome piterfy-discover piterfy-beets piterfy-dj piterfy-connect piterfy-caddy piterfy-slskd"}
NOW=${PITERFY_NOW:-$(date +%s)}

while [ $# -gt 0 ]; do
  case "$1" in
    --host) shift; PF_HOST_ARG=${1:-} ;;
    -h|--help) sed -n '2,20p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "nieznany argument: $1" >&2; exit 1 ;;
  esac
  shift
done

# ── stan (klucz=wartość) ──────────────────────────────────────────────────────

st_get() { [ -r "$STATE" ] && sed -n "s/^$1=//p" "$STATE" | tail -1; return 0; }
st_write() {  # fail_since fails notified_at last_detail
  mkdir -p "$(dirname "$STATE")"
  printf 'fail_since=%s\nfails=%s\nnotified_at=%s\nlast_detail=%s\n' "$1" "$2" "$3" "$4" > "$STATE.tmp" && mv "$STATE.tmp" "$STATE"
}

# ── powiadomienia ─────────────────────────────────────────────────────────────

notify() {  # tytuł, treść
  local title=$1 text=$2
  if [ -n "${PITERFY_NOTIFY_CMD:-}" ]; then "$PITERFY_NOTIFY_CMD" "$title" "$text" || true; return 0; fi
  if command -v terminal-notifier >/dev/null 2>&1; then
    terminal-notifier -title "$title" -message "$text" -group piterfy-check >/dev/null 2>&1 || true
  elif command -v osascript >/dev/null 2>&1; then
    osascript -e "display notification \"${text//\"/\\\"}\" with title \"${title//\"/\\\"}\"" >/dev/null 2>&1 || true
  fi
  if [ -n "${TELEGRAM_BOT_TOKEN:-}" ] && [ -n "${TELEGRAM_CHAT_ID:-}" ]; then
    # token tylko w adresie żądania; błędy curl nie wypisują adresu (-sS pokazuje komunikat bez URL-a)
    curl -sS -m 15 -o /dev/null --data-urlencode "chat_id=$TELEGRAM_CHAT_ID" --data-urlencode "text=$title"$'\n'"$text" \
      "https://api.telegram.org/bot${TELEGRAM_BOT_TOKEN}/sendMessage" 2>&1 | sed "s#${TELEGRAM_BOT_TOKEN}#…#g" >&2 || true
  fi
  return 0
}

# ── kontrola ──────────────────────────────────────────────────────────────────

duration() {  # sekundy → „12 min” / „2 godz. 05 min”
  local m=$(( $1 / 60 ))
  if [ "$m" -lt 60 ]; then printf '%s min' "$m"; else printf '%s godz. %02d min' $(( m / 60 )) $(( m % 60 )); fi
}

probe() {  # → 0 gdy wszystko działa; na stdout opis problemu
  if [ -n "${PITERFY_CHECK_FAKE:-}" ]; then
    case "$PITERFY_CHECK_FAKE" in up) return 0 ;; down:*) printf '%s' "${PITERFY_CHECK_FAKE#down:}"; return 1 ;; *) printf 'nieznana atrapa'; return 1 ;; esac
  fi
  if ! pf_try_select; then
    printf 'serwer nie odpowiada pod żadnym adresem z listy (ssh)'
    return 1
  fi
  local running missing="" c out
  running=$($SSH "$HOST" "docker ps --format '{{.Names}}'" 2>/dev/null) || { printf 'ssh działa, ale docker nie odpowiada'; return 1; }
  for c in $CONTAINERS; do
    printf '%s\n' "$running" | grep -qx "$c" || missing="$missing $c"
  done
  if [ -n "$missing" ]; then printf 'nie działają kontenery:%s' "$missing"; return 1; fi
  if [ -n "${PITERFY_PUBLIC_URL:-}" ]; then
    out=$(curl -sS -m 12 -o /dev/null -w '%{http_code}' "$PITERFY_PUBLIC_URL" 2>&1) || { printf 'publiczny adres nie odpowiada: %s' "$out"; return 1; }
    case "$out" in 000|5??) printf 'publiczny adres zwraca %s' "$out"; return 1 ;; esac
  fi
  return 0
}

detail=$(probe) && ok=1 || ok=0

fail_since=$(st_get fail_since); fails=$(st_get fails); notified_at=$(st_get notified_at)
fails=${fails:-0}

if [ "$ok" = 1 ]; then
  if [ -n "$notified_at" ] && [ -n "$fail_since" ]; then
    notify "✅ Serwer Piterfy wrócił" "Nie było go przez $(duration $(( NOW - fail_since )))."
    echo "ok (wrócił po $(duration $(( NOW - fail_since ))))"
  else
    echo "ok"
  fi
  st_write "" 0 "" ""
  exit 0
fi

# awaria
[ -n "$fail_since" ] || fail_since=$NOW
fails=$(( fails + 1 ))
age=$(( NOW - fail_since ))
action=none
if [ "$fails" -ge "$MIN_FAILS" ] && [ "$age" -ge $(( MINUTES * 60 )) ]; then
  if [ -z "$notified_at" ]; then action=alert
  elif [ $(( NOW - notified_at )) -ge $(( REPEAT_H * 3600 )) ]; then action=repeat; fi
fi
case "$action" in
  alert)  notify "🔴 Serwer Piterfy nie odpowiada" "Od $(duration "$age"): $detail"; notified_at=$NOW ;;
  repeat) notify "🔴 Serwer Piterfy nadal nie odpowiada" "Już $(duration "$age"): $detail"; notified_at=$NOW ;;
esac
st_write "$fail_since" "$fails" "$notified_at" "$detail"
echo "awaria od $(duration "$age") (kontrola $fails): $detail"
exit 1
