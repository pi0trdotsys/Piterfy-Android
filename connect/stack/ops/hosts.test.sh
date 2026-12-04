#!/usr/bin/env bash
# Testy wyboru adresu serwera i narzędzi sieciowych bez prawdziwego serwera: lib-host.sh, where-is-server.sh, check-server.sh,
# netwatch.sh oraz użycie listy adresów w deploy.sh i update.sh. ssh, docker, tailscale, ip i ping to atrapy.
# Uruchom: bash connect/stack/ops/hosts.test.sh   (bash 3.2 z macOS wystarcza; potrzebny python3)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
DISCOVER="$HERE/../discover"
T=$(mktemp -d "${TMPDIR:-/tmp}/hosts-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
BIN="$T/bin"; mkdir -p "$BIN" "$T/bin-nodocker" "$T/home-good/piterfy-stack" "$T/home-other"
LOG="$T/ssh.log"; : > "$LOG"

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -25; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }
loghas()  { if grep -q -- "$1" "$LOG"; then ok "$2"; else bad "$2 (brak «$1» w logu ssh)" "$(cat "$LOG")"; fi; }
loghasnt() { if grep -q -- "$1" "$LOG"; then bad "$2 (nie powinno być «$1»)" "$(cat "$LOG")"; else ok "$2"; fi; }

# ── atrapy ───────────────────────────────────────────────────────────────────
# fakessh CEL polecenie…: zachowanie zależy od nazwy celu
cat > "$BIN/fakessh" <<EOF
#!/usr/bin/env bash
target=\$1; shift
echo "\$target" >> "$LOG"
run() { if [ "\${1:-}" = bash ]; then "\$@"; else bash -c "\$*"; fi; }   # prawdziwy ssh też skleja polecenie i uruchamia je w powłoce
case "\$target" in
  *nohost*)   exit 255 ;;
  *other*)    export HOME="$T/home-other"; run "\$@" ;;
  *nodocker*) export HOME="$T/home-good" PATH="$T/bin-nodocker:\$PATH"; run "\$@" ;;
  *)          export HOME="$T/home-good" PATH="$BIN:\$PATH"; run "\$@" ;;
esac
EOF
cat > "$BIN/fakescp" <<'EOF'
#!/usr/bin/env bash
exit 0
EOF
cat > "$BIN/docker" <<EOF
#!/usr/bin/env bash
case "\${1:-}" in
  inspect) exit 0 ;;
  ps) cat "$T/containers" ;;
  *) exit 0 ;;
esac
EOF
cat > "$T/bin-nodocker/docker" <<'EOF'
#!/usr/bin/env bash
exit 1
EOF
printf '%s\n' piterfy-navidrome piterfy-discover piterfy-beets piterfy-dj piterfy-connect piterfy-caddy piterfy-slskd > "$T/containers"
chmod +x "$BIN"/* "$T/bin-nodocker/docker"

# wspólne środowisko: bez prawdziwego ~/.ssh/config i bez pliku z listą adresów użytkownika
export PITERFY_SSH_CONFIG="$T/no-ssh-config" PITERFY_HOSTS_FILE="$T/no-hosts-file" PITERFY_SSH="$BIN/fakessh" PITERFY_SCP="$BIN/fakescp"
export PITERFY_DIR='~/piterfy-stack' PITERFY_ALIAS=aliasnohost HOME_REAL="$HOME"
unset PITERFY_HOST PITERFY_HOSTS PITERFY_NO_VERIFY PITERFY_CHECK_FAKE

lib() { bash -c "source '$HERE/lib-host.sh'; $1" 2>&1; }

# ── 1. kolejność i parsowanie listy kandydatów ───────────────────────────────
echo "Kandydaci"
printf '%s\n' '# moje adresy' 'plik-d   # komentarz za adresem' '' '   plik-e   ' 'a' > "$T/hosts"
OUT=$(PITERFY_HOST=a PITERFY_HOSTS="b c a" PITERFY_HOSTS_FILE="$T/hosts" PITERFY_ALIAS=thinkcentre lib pf_candidates | tr '\n' ' ')
eq "$OUT" "a b c plik-d plik-e thinkcentre " "kolejność: PITERFY_HOST, PITERFY_HOSTS, plik, alias; bez duplikatów, komentarze i spacje obcięte"
OUT=$(PF_HOST_ARG=tylko-ten PITERFY_HOST=a PITERFY_HOSTS="b" lib pf_candidates | tr '\n' ' ')
eq "$OUT" "tylko-ten " "--host wymusza jeden adres"
OUT=$(PITERFY_ALIAS=thinkcentre lib pf_candidates | tr '\n' ' ')
eq "$OUT" "thinkcentre " "bez niczego zostaje alias thinkcentre"

# ── 2. wybór: pierwszy nie odpowiada, drugi to inny komputer, trzeci jest serwerem ──
echo "Wybór serwera"
: > "$LOG"
OUT=$(PITERFY_HOSTS="nohost1 other1 good1 good2" lib 'pf_select_host; echo "HOST=$HOST"')
has "HOST=user@good1" "wybrany trzeci adres (z użytkownikiem dopisanym do samego IP/nazwy)"
has "user@nohost1: brak połączenia" "powód odrzucenia pierwszego: brak połączenia"
has "user@other1: to inny komputer" "drugi odrzucony jako inny komputer (brak katalogu stosu)"
has "dopisz go na początek listy" "podpowiedź, jak dopisać adres na stałe"
loghas "user@good1" "spróbowano trzeciego adresu"
loghasnt "good2" "czwartego już nie próbowano (pierwszy pasujący wygrywa)"
eq "$(sed -n 1p "$LOG")" "user@nohost1" "kolejność prób: pierwszy adres z listy"

: > "$LOG"
OUT=$(PITERFY_HOSTS="nodocker1 good1" lib 'pf_select_host; echo "HOST=$HOST"')
has "user@nodocker1: to inny komputer (brak kontenera piterfy-discover)" "host z katalogiem stosu, ale bez kontenera discovera, jest odrzucany"
has "HOST=user@good1" "wybrany następny adres"

OUT=$(PITERFY_HOSTS="good1" lib 'pf_select_host; echo "HOST=$HOST"')
has "Serwer: user@good1" "pierwszy adres działa: jedna spokojna linia"
hasnt "wcześniejsze adresy nie zadziałały" "bez ostrzeżeń, gdy pierwszy adres działa"

OUT=$(PITERFY_HOSTS="nohost1 other1" PITERFY_ALIAS=nohost2 lib 'pf_select_host; echo "HOST=$HOST"'); RC=$?
has "nie znalazłem serwera Piterfy" "brak serwera: czytelny błąd"
has "user@nohost2: brak połączenia" "błąd wylicza także alias"
has "--host user@ADRES" "błąd podpowiada --host"
has "where-is-server.sh" "błąd wskazuje narzędzie diagnostyczne"
hasnt "HOST=" "po błędzie skrypt nie idzie dalej"

: > "$LOG"
OUT=$(PF_HOST_ARG=nohost9 PITERFY_HOSTS="good1" lib 'pf_select_host; echo "HOST=$HOST"')
has "nie znalazłem serwera" "--host jest wyłączny: dobry adres z listy nie jest brany po cichu"
loghasnt "good1" "nie próbowano adresów spoza --host"

: > "$LOG"
OUT=$(PITERFY_NO_VERIFY=1 PITERFY_HOSTS="nohost1 good1" lib 'pf_select_host; echo "HOST=$HOST"')
has "HOST=user@nohost1" "PITERFY_NO_VERIFY=1: pierwszy kandydat bez sprawdzania (tryb testów)"
eq "$(wc -l < "$LOG" | tr -d ' ')" "0" "PITERFY_NO_VERIFY=1: bez żadnego połączenia"

# ── 3. opcje ssh dla adresu spoza ~/.ssh/config i dla aliasu z konfiguracji ─
echo "Opcje ssh"
cat > "$T/fakerealssh" <<EOF
#!/usr/bin/env bash
echo "\$*" >> "$LOG"
cat >/dev/null
echo fakehostname
EOF
chmod +x "$T/fakerealssh"
mkdir -p "$T/realbin"; cp "$T/fakerealssh" "$T/realbin/ssh"; cp "$T/fakerealssh" "$T/realbin/scp"
printf 'Host myalias\n    HostName x.example\n' > "$T/sshcfg"
touch "$T/key"
: > "$LOG"
OUT=$(env -u PITERFY_SSH -u PITERFY_SCP PATH="$T/realbin:$PATH" PITERFY_SSH_CONFIG="$T/sshcfg" PITERFY_SSH_KEY="$T/key" PITERFY_HOSTS="10.1.2.3" \
  bash -c "source '$HERE/lib-host.sh'; pf_select_host; echo \"SSH=\$SSH\"; echo \"SCP=\$SCP\"" 2>&1)
has "SSH=ssh -o BatchMode=yes -o ConnectTimeout=5" "BatchMode i ConnectTimeout 5 s"
has "StrictHostKeyChecking=accept-new" "nowy adres: accept-new"
has "IdentitiesOnly=yes -i $T/key" "nowy adres: klucz z PITERFY_SSH_KEY z IdentitiesOnly"
has "SCP=scp -o BatchMode=yes" "scp dostaje te same opcje"
loghas "user@10.1.2.3 bash -s" "samo IP dostaje użytkownika i weryfikację bash -s"

: > "$LOG"
OUT=$(env -u PITERFY_SSH -u PITERFY_SCP PATH="$T/realbin:$PATH" PITERFY_SSH_CONFIG="$T/sshcfg" PITERFY_SSH_KEY="$T/key" PITERFY_HOSTS="myalias" \
  bash -c "source '$HERE/lib-host.sh'; pf_select_host; echo \"HOST=\$HOST\"; echo \"SSH=\$SSH\"" 2>&1)
has "HOST=myalias" "alias z ~/.ssh/config zostaje bez zmian"
hasnt "IdentitiesOnly" "alias z konfiguracji: bez dokładanego klucza"
hasnt "accept-new" "alias z konfiguracji: bez accept-new (decyduje konfiguracja)"

OUT=$(env -u PITERFY_SSH -u PITERFY_SCP PATH="$T/realbin:$PATH" PITERFY_SSH_CONFIG="$T/sshcfg" PITERFY_SSH_KEY="$T/brak-klucza" PITERFY_HOSTS="10.1.2.3" PITERFY_CONNECT_TIMEOUT=2 \
  bash -c "source '$HERE/lib-host.sh'; pf_select_host; echo \"SSH=\$SSH\"" 2>&1)
hasnt " -i " "brak pliku klucza: bez -i"
has "ConnectTimeout=2" "PITERFY_CONNECT_TIMEOUT zmienia limit"

# ── 4. deploy.sh i update.sh używają listy adresów ───────────────────────────
echo "deploy.sh i update.sh"
: > "$LOG"
OUT=$(PITERFY_HOSTS="nohost1" PITERFY_ALIAS=nohost2 bash "$HERE/deploy.sh" status 2>&1); RC=$?
rc_is 1 "deploy.sh status bez serwera"
has "nie znalazłem serwera Piterfy" "deploy.sh: czytelny błąd zamiast „nie mogę połączyć się z thinkcentre”"
OUT=$(PITERFY_HOSTS="nohost1" PITERFY_ALIAS=nohost2 bash "$HERE/update.sh" status 2>&1); RC=$?
rc_is 1 "update.sh status bez serwera"
has "nie znalazłem serwera Piterfy" "update.sh: ten sam błąd"
OUT=$(bash "$HERE/deploy.sh" status --host 2>&1); RC=$?
rc_is 1 "--host bez adresu"
has "wymaga adresu" "--host bez adresu: komunikat"
OUT=$(bash "$HERE/deploy.sh" deploy --help 2>&1); RC=$?
rc_is 0 "--help działa bez serwera"
has "--host ADRES" "pomoc opisuje --host"
: > "$LOG"
OUT=$(PITERFY_HOSTS="nohost1" bash "$HERE/deploy.sh" status --host good1 2>&1); RC=$?
loghas "user@good1" "deploy.sh --host: użyto podanego adresu"
loghasnt "nohost1" "deploy.sh --host: lista adresów pominięta"

# ── 5. where-is-server.sh ────────────────────────────────────────────────────
echo "where-is-server.sh"
cat > "$BIN/fakets" <<'EOF'
#!/usr/bin/env bash
cat <<'TS'
100.99.31.61    pc                   piotr@  linux    -
100.104.59.47   octopi               piotr@  linux    -
100.109.14.125  thinkpad             piotr@  windows  offline, last seen 94d ago
TS
EOF
cat > "$BIN/fakeresolve" <<'EOF'
#!/usr/bin/env bash
case "$1" in *nohost*) ;; *) echo 10.9.8.7 ;; esac
EOF
chmod +x "$BIN/fakets" "$BIN/fakeresolve"
OUT=$(PITERFY_TAILSCALE="$BIN/fakets" PITERFY_RESOLVE="$BIN/fakeresolve" PITERFY_HOSTS="nohost1.ts.net other1 100.99.31.61" bash "$HERE/where-is-server.sh" 2>&1); RC=$?
rc_is 0 "where-is-server.sh znalazł serwer"
has "1. user@nohost1.ts.net" "pierwszy adres na liście"
has "nohost1.ts.net się NIE rozwiązuje" "pierwszy: DNS się nie rozwiązuje"
has "brak połączenia ssh" "pierwszy: brak połączenia"
has "inny komputer (brak katalogu stosu)" "drugi: odpowiada inny komputer"
has "Tailscale:  pc (100.99.31.61) linux, online" "trzeci: Tailscale mówi, że pc jest online"
has "Serwer:     TAK, host" "trzeci: to serwer"
has "Używany będzie: user@100.99.31.61" "podsumowanie"
OUT=$(PITERFY_TAILSCALE="$BIN/fakets" PITERFY_RESOLVE="$BIN/fakeresolve" PITERFY_HOSTS="nohost1" PITERFY_ALIAS=nohost2 bash "$HERE/where-is-server.sh" 2>&1); RC=$?
rc_is 1 "where-is-server.sh: brak serwera"
has "Serwera nie znaleziono" "komunikat o braku serwera"
has "octopi (100.104.59.47)" "podpowiedź: linuksowe urządzenie online w Tailscale"
has "pc (100.99.31.61)" "podpowiedź obejmuje węzeł pc (to mógł być serwer po zmianie nazwy)"
hasnt "thinkpad" "podpowiedź pomija urządzenia offline i nie-linuksowe"
has "echo user@ADRES >>" "podpowiedź, jak dopisać adres"

# ── 6. check-server.sh: histereza i brak spamu ───────────────────────────────
echo "check-server.sh"
cat > "$BIN/fakenotify" <<EOF
#!/usr/bin/env bash
printf '%s | %s\n' "\$1" "\$2" >> "$T/notify.log"
EOF
chmod +x "$BIN/fakenotify"
export PITERFY_CHECK_STATE="$T/check.state" PITERFY_NOTIFY_CMD="$BIN/fakenotify" PITERFY_CHECK_CONF="$T/no-conf"
T0=1800000000
chk() {  # chk CZAS_OD_T0 up|down:opis
  OUT=$(PITERFY_NOW=$((T0 + $1)) PITERFY_CHECK_FAKE="$2" bash "$HERE/check-server.sh" 2>&1); RC=$?
}
notifies() { if [ -f "$T/notify.log" ]; then wc -l < "$T/notify.log" | tr -d ' '; else echo 0; fi; }
rm -f "$T/notify.log" "$T/check.state"
chk 0 up;                  rc_is 0 "serwer ok"; eq "$(notifies)" 0 "ok: bez powiadomień"
chk 60 "down:ssh nie odpowiada"; rc_is 1 "pierwsza porażka"; eq "$(notifies)" 0 "pierwsza porażka: bez powiadomienia"
chk 360 "down:ssh nie odpowiada"; eq "$(notifies)" 0 "druga porażka po 5 minutach: jeszcze bez powiadomienia"
chk 720 "down:ssh nie odpowiada"
eq "$(notifies)" 1 "trzecia porażka po 11 minutach: JEDNO powiadomienie"
has "awaria od 11 min" "linia stanu mówi, jak długo trwa awaria"
filehas() { if grep -q -- "$2" "$1"; then ok "$3"; else bad "$3 (brak «$2» w $1)" "$(cat "$1")"; fi; }
filehas "$T/notify.log" "nie odpowiada" "powiadomienie nazywa problem"
filehas "$T/notify.log" "ssh nie odpowiada" "powiadomienie zawiera opis awarii"
chk 780 "down:ssh nie odpowiada"; chk 1200 "down:ssh nie odpowiada"
eq "$(notifies)" 1 "dalsze porażki: bez spamu"
chk $((720 + 6 * 3600 + 10)) "down:ssh nie odpowiada"
eq "$(notifies)" 2 "po 6 godzinach awarii: jedno przypomnienie"
filehas "$T/notify.log" "nadal nie odpowiada" "przypomnienie ma inny tytuł"
chk $((720 + 6 * 3600 + 400)) up
eq "$(notifies)" 3 "powrót: jedna wiadomość „serwer wrócił”"
filehas "$T/notify.log" "wrócił" "wiadomość o powrocie"
has "ok (wrócił po" "linia stanu mówi o powrocie"
chk $((720 + 6 * 3600 + 460)) up
eq "$(notifies)" 3 "po powrocie kolejne kontrole nic nie wysyłają"
filehas "$T/check.state" "fail_since=$" "stan awarii wyczyszczony po powrocie"

rm -f "$T/notify.log" "$T/check.state"
chk 0 "down:brak docker"; chk 400 up
eq "$(notifies)" 0 "krótka awaria (poniżej progu) i powrót: zero powiadomień"
rm -f "$T/notify.log" "$T/check.state"
chk 0 "down:x"; chk 1200 "down:x"
eq "$(notifies)" 1 "dwie kontrole z odstępem 20 minut: powiadomienie (próg czasu i dwie porażki)"
rm -f "$T/notify.log" "$T/check.state"
chk 0 "down:x"; chk 30 "down:x"; chk 600 "down:x"
eq "$(notifies)" 1 "porażki co 30 s i po 10 minutach: dokładnie jedno powiadomienie"

# prawdziwa ścieżka kontroli: ssh + docker ps (atrapy)
rm -f "$T/notify.log" "$T/check.state"
export PITERFY_NOW=$T0; unset PITERFY_CHECK_FAKE
OUT=$(PITERFY_HOSTS="good1" bash "$HERE/check-server.sh" 2>&1); RC=$?
rc_is 0 "kontrola przez ssh: wszystkie kontenery działają"
grep -v piterfy-dj "$T/containers" > "$T/containers.new"; mv "$T/containers.new" "$T/containers"
OUT=$(PITERFY_HOSTS="good1" bash "$HERE/check-server.sh" 2>&1); RC=$?
rc_is 1 "brakuje kontenera"
has "nie działają kontenery: piterfy-dj" "komunikat wskazuje brakujący kontener"
printf '%s\n' piterfy-navidrome piterfy-discover piterfy-beets piterfy-dj piterfy-connect piterfy-caddy piterfy-slskd > "$T/containers"
OUT=$(PITERFY_HOSTS="nohost1" PITERFY_ALIAS=nohost2 bash "$HERE/check-server.sh" 2>&1); RC=$?
rc_is 1 "serwer poza siecią"
has "nie odpowiada pod żadnym adresem" "komunikat o braku odpowiedzi"
unset PITERFY_NOW

# ── 7. netwatch.sh ───────────────────────────────────────────────────────────
echo "netwatch.sh"
cat > "$T/ts.json" <<'EOF'
{"BackendState":"Running","Self":{"HostName":"pc","DNSName":"pc.tail761586.ts.net.","TailscaleIPs":["100.99.31.61","fd7a:115c:a1e0::4301:1fd5"],"Online":true,"Relay":"waw"},"Health":[]}
EOF
cat > "$BIN/fakeip" <<'EOF'
#!/usr/bin/env bash
case "$*" in
  *"route show default"*) echo "default via 192.168.100.1 dev enp1s0f0 proto dhcp src 192.168.100.63 metric 100" ;;
  *"addr show"*)
    echo "2: enp1s0f0    inet 192.168.100.63/24 brd 192.168.100.255 scope global dynamic enp1s0f0"
    echo "3: tailscale0    inet 100.99.31.61/32 scope global tailscale0"
    echo "4: docker0    inet 172.17.0.1/16 brd 172.17.255.255 scope global docker0"
    echo "5: br-d56eed47d6d6    inet 172.18.0.1/16 brd 172.18.255.255 scope global br-d56eed47d6d6" ;;
esac
EOF
cat > "$BIN/fakeping" <<'EOF'
#!/usr/bin/env bash
if [ "${NW_PING_FAIL:-0}" = 1 ]; then echo "1 packets transmitted, 0 received"; exit 1; fi
echo "64 bytes from $4: icmp_seq=1 ttl=64 time=1.23 ms"
EOF
chmod +x "$BIN/fakeip" "$BIN/fakeping"
printf '3600.50 12000.00\n' > "$T/uptime"
nw() {  # nw CZAS [zmienne…]
  local now=$1; shift
  env NETWATCH_OUT="$T/nw/netwatch.json" NETWATCH_NOW="$now" NETWATCH_TAILSCALE_JSON="$T/ts.json" NETWATCH_IP="$BIN/fakeip" \
      NETWATCH_PING="$BIN/fakeping" NETWATCH_UPTIME_FILE="$T/uptime" "$@" bash "$HERE/netwatch.sh" 2>&1
}
jget() { python3 -c "import json,sys; d=json.load(open('$T/nw/netwatch.json')); v=eval(sys.argv[1]); print(v)" "$1" 2>&1; }
OUT=$(nw 1800000000); RC=$?
rc_is 0 "netwatch zapisał plik"
eq "$(jget "d['tailscale']['backend_state']")" "Running" "stan Tailscale"
eq "$(jget "d['tailscale']['dns_name']")" "pc.tail761586.ts.net" "nazwa DNS bez końcowej kropki"
eq "$(jget "d['tailscale']['ips'][0]")" "100.99.31.61" "adres Tailscale"
eq "$(jget "d['lan']['ips']")" "['192.168.100.63']" "adres LAN bez mostów dockera i tailscale0"
eq "$(jget "d['lan']['gateway']")" "192.168.100.1" "brama z tablicy tras"
eq "$(jget "d['lan']['gateway_ok']")" "True" "ping do bramy"
eq "$(jget "d['internet']['ok']")" "True" "ping do internetu"
eq "$(jget "d['uptime_s']")" "3600.5" "uptime z pliku"
eq "$(jget "d['boot_at']")" "1799996399.5" "czas startu systemu = teraz − uptime"
eq "$(jget "d['at']")" "1800000000.0" "czas pomiaru"
exists_tmp() { if [ -e "$T/nw/netwatch.json.tmp" ]; then bad "$1 (został plik tymczasowy)"; else ok "$1"; fi; }
exists_tmp "zapis atomowy: bez pliku tymczasowego"
OUT=$(nw 1800000060 NW_PING_FAIL=1)
eq "$(jget "d['lan']['gateway_ok']")" "False" "porażka pingu do bramy"
eq "$(jget "d['lan']['gateway_ok_at']")" "1800000000.0" "czas ostatniego udanego pingu do bramy zostaje z poprzedniego pomiaru"
eq "$(jget "d['internet']['ok_at']")" "1800000000.0" "czas ostatniego udanego pingu do internetu zostaje"
OUT=$(nw 1800000120)
eq "$(jget "d['lan']['gateway_ok_at']")" "1800000120.0" "po powrocie łączności czas ostatniego udanego pingu się odświeża"
OUT=$(nw 1800000180 NETWATCH_TAILSCALE_JSON="$T/brak.json")
eq "$(jget "d['tailscale']['backend_state']")" "None" "brak odpowiedzi Tailscale: stan nieznany"
eq "$(jget "'brak pliku' in d['tailscale']['error']")" "True" "brak odpowiedzi Tailscale: błąd opisany w pliku"
OUT=$(nw 1800000240 NETWATCH_UPTIME_FILE="$T/nie-ma")
eq "$(jget "d['uptime_s']")" "None" "brak /proc/uptime: uptime nieznany, plik i tak zapisany"
# plik z netwatch.sh jest czytelny dla karty zdrowia (kontrakt między skryptem a health_network.py)
nw 1800000300 >/dev/null
OUT=$(cd "$DISCOVER" && python3 -c "
import health_network as hn, json
data = hn.read('$T/nw')
items, alerts = hn.evaluate(data, 1800000320)
print('ALERTS', [a['code'] for a in alerts]); print('ITEMS', [i['label'] for i in items])")
has "ALERTS \[\]" "karta zdrowia czyta plik z netwatch.sh bez alarmów"
has "Sieć" "karta zdrowia pokazuje pozycję „Sieć”"

printf '\nRazem: %d ok, %d błędów\n' "$PASS" "$FAIL"
[ "$FAIL" = 0 ]
