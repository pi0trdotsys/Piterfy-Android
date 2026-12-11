#!/usr/bin/env bash
# Testy set-smtp.sh i set-smtp.remote.sh bez prawdziwego serwera: ssh to atrapa (zapisuje argumenty i wejście, a polecenie
# wykonuje lokalnie na katalogu tymczasowym), docker to atrapa. Sprawdza m.in., że klucz nie trafia do argumentów.
# Uruchom: bash connect/stack/ops/set-smtp.test.sh   (bash 3.2 z macOS wystarcza)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SMTP="$HERE/set-smtp.sh"
REMOTE="$HERE/set-smtp.remote.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/set-smtp-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
BIN="$T/bin"; HOMEDIR="$T/home"; STACK="$HOMEDIR/piterfy-stack"
mkdir -p "$BIN" "$STACK"
SSHLOG="$T/ssh.log"; STDIN="$T/ssh.stdin"; DOCKERLOG="$T/docker.log"

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -25; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }
envhas()  { if grep -qxF -- "$1" "$STACK/.env"; then ok "$2"; else bad "$2 (brak linii «$1» w .env)" "$(sed 's/SMTP_PASSWORD=.*/SMTP_PASSWORD=***/' "$STACK/.env")"; fi; }
envhasnt() { if grep -q -- "$1" "$STACK/.env"; then bad "$2 (nie powinno być «$1»)"; else ok "$2"; fi; }

KEY="re_TESTKEYaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

# ── atrapy ───────────────────────────────────────────────────────────────────
cat > "$BIN/fakessh" <<EOF
#!/usr/bin/env bash
printf '%s\n' "\$*" >> "$SSHLOG"
cat > "$STDIN"
export HOME="$HOMEDIR" PATH="$BIN:\$PATH"
bash -c "\$2" < "$STDIN"
EOF
# powyżej: \$1 = cel, \$2 = polecenie; skrypt trafia na wejście bash -s
cat > "$BIN/docker" <<EOF
#!/usr/bin/env bash
echo "docker \$*" >> "$DOCKERLOG"
case "\$1" in
  inspect)
    case "\$2" in
      piterfy-discover) [ -z "\${FAKE_NO_LABEL:-}" ] && printf '%s' "$T/stack/compose.yml,$T/stack/override.yml" ;;
      piterfy-dj)       [ -z "\${FAKE_NO_LABEL:-}" ] && printf '%s' "$T/stack/compose.yml" ;;
    esac ;;
  compose) [ -n "\${FAKE_COMPOSE_FAIL:-}" ] && exit 1 ;;
esac
exit 0
EOF
chmod +x "$BIN/fakessh" "$BIN/docker"

fresh_env() {
  cat > "$STACK/.env" <<EOF
DISCOVER_MAIL_TO=ja@example.com
SMTP_HOST=old.example.com
SMTP_PASSWORD=stare-haslo
FOO=bar
# komentarz zostaje
MAIL_FROM_NAME=Stary
EMPTY=
EOF
  chmod 640 "$STACK/.env"
  rm -f "$STACK"/.env.bak-smtp-* "$SSHLOG" "$STDIN" "$DOCKERLOG"
  : > "$SSHLOG"; : > "$DOCKERLOG"
}
run_smtp() {  # run_smtp [opcje…]: klucz ze zmiennej, bez terminala
  OUT=$(RESEND_API_KEY="$KEY" PITERFY_SSH="$BIN/fakessh" PITERFY_HOST=fakehost PITERFY_NO_VERIFY=1 bash "$SMTP" "$@" </dev/null 2>&1); RC=$?
}

# ── S1: zwykły bieg ──────────────────────────────────────────────────────────
echo "S1: ustawienie SMTP w .env"
fresh_env
run_smtp --no-restart
rc_is 0 "set-smtp.sh kończy się sukcesem"
has "OK: ustawiono SMTP" "komunikat o sukcesie"
envhas "SMTP_HOST=smtp.resend.com" "SMTP_HOST ustawiony"
envhas "SMTP_PORT=465" "SMTP_PORT=465 (TLS)"
envhas "SMTP_USER=resend" "SMTP_USER=resend"
envhas "SMTP_PASSWORD=$KEY" "SMTP_PASSWORD to klucz"
envhas "SMTP_FROM=piterfy@prosinski.eu" "SMTP_FROM domyślny"
envhas "SMTP_TLS=on" "SMTP_TLS=on"
envhas "SMTP_TLS_STARTTLS=off" "SMTP_TLS_STARTTLS=off"
envhas "MAIL_FROM_NAME=Piterfy" "MAIL_FROM_NAME=Piterfy"
envhas "MAIL_FROM_ADDR=piterfy@prosinski.eu" "MAIL_FROM_ADDR"
envhas "DISCOVER_MAIL_TO=ja@example.com" "obce zmienne zachowane (DISCOVER_MAIL_TO)"
envhas "FOO=bar" "obce zmienne zachowane (FOO)"
envhas "# komentarz zostaje" "komentarz zachowany"
envhas "EMPTY=" "pusta wartość zachowana"
envhasnt "old.example.com" "stary SMTP_HOST usunięty"
envhasnt "stare-haslo" "stare hasło usunięte"
envhasnt "MAIL_FROM_NAME=Stary" "stara nazwa nadawcy usunięta"
eq "$(grep -c '^SMTP_HOST=' "$STACK/.env")" 1 "dokładnie jeden SMTP_HOST"
eq "$(ls "$STACK"/.env.bak-smtp-* 2>/dev/null | wc -l | tr -d ' ')" 1 "powstała kopia .env.bak-smtp-*"
if grep -q "stare-haslo" "$STACK"/.env.bak-smtp-* 2>/dev/null; then ok "kopia zawiera dawną zawartość"; else bad "kopia nie zawiera dawnej zawartości"; fi
eq "$(ls -A "$STACK" | grep -c '^\.env\.new')" 0 "brak plików tymczasowych .env.new.*"
perm() { stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1"; }   # GNU najpierw: na Linuksie `stat -f` to status systemu plików
eq "$(perm "$STACK/.env")" 640 "uprawnienia .env zachowane (640)"
eq "$(perm "$(ls "$STACK"/.env.bak-smtp-* | head -1)")" 640 "kopia ma te same uprawnienia"

# ── S2: klucz poza argumentami ───────────────────────────────────────────────
echo "S2: klucz nie trafia do argumentów"
if grep -qF -- "$KEY" "$SSHLOG"; then bad "klucz w argumentach ssh" "$(cat "$SSHLOG")"; else ok "klucz nie występuje w argumentach ssh"; fi
if grep -q "^KEY=" "$STDIN" && grep -qF -- "$KEY" "$STDIN"; then ok "klucz jedzie na wejściu ssh (KEY=…)"; else bad "klucza brak na wejściu ssh"; fi
hasnt "$KEY" "klucz nie jest wypisywany przez skrypt"
if grep -q 'set -x' "$SMTP" "$REMOTE"; then bad "w skryptach jest set -x"; else ok "brak set -x w skryptach"; fi
if grep -qF -- "bash -s --" "$SSHLOG"; then ok "ssh dostaje „bash -s” (skrypt na wejściu)"; else bad "ssh nie używa bash -s" "$(cat "$SSHLOG")"; fi
if grep -qF -- "~/piterfy-stack" "$SSHLOG"; then ok "tylda katalogu przekazana dosłownie (rozwija ją serwer)"; else bad "tylda zniknęła w poleceniu ssh" "$(cat "$SSHLOG")"; fi

# ── S3: drugi bieg ───────────────────────────────────────────────────────────
echo "S3: drugi bieg niczego nie dubluje"
sleep 1   # inny znacznik czasu kopii
run_smtp --no-restart --from nowy@prosinski.eu --name "Inna Nazwa"
rc_is 0 "drugi bieg"
for k in SMTP_HOST SMTP_PORT SMTP_USER SMTP_PASSWORD SMTP_FROM SMTP_TLS SMTP_TLS_STARTTLS MAIL_FROM_NAME MAIL_FROM_ADDR; do
  eq "$(grep -c "^$k=" "$STACK/.env")" 1 "dokładnie jedna linia $k"
done
envhas "SMTP_FROM=nowy@prosinski.eu" "nowy nadawca"
envhas "MAIL_FROM_NAME=Inna Nazwa" "nowa nazwa nadawcy"
eq "$(ls "$STACK"/.env.bak-smtp-* | wc -l | tr -d ' ')" 2 "druga kopia, pierwsza nietknięta"
envhas "FOO=bar" "obce zmienne nadal na miejscu"

# ── S4: restart kontenerów ───────────────────────────────────────────────────
echo "S4: odtworzenie kontenerów"
fresh_env
run_smtp
rc_is 0 "z restartem"
has "odtworzono piterfy-discover" "odtworzono piterfy-discover"
has "odtworzono piterfy-dj" "odtworzono piterfy-dj"
if grep -q "docker compose -f $T/stack/compose.yml -f $T/stack/override.yml up -d --no-deps piterfy-discover" "$DOCKERLOG"; then ok "compose z obiema plikami z etykiety"; else bad "zły wywołanie compose" "$(cat "$DOCKERLOG")"; fi
if grep -q "docker compose -f $T/stack/compose.yml up -d --no-deps piterfy-dj" "$DOCKERLOG"; then ok "compose dla piterfy-dj"; else bad "zły compose dla piterfy-dj" "$(cat "$DOCKERLOG")"; fi
fresh_env
run_smtp --no-restart
eq "$(grep -c 'compose' "$DOCKERLOG")" 0 "--no-restart nie woła docker compose"
fresh_env
FAKE_NO_LABEL=1 run_smtp
rc_is 0 "brak etykiet compose nie przerywa"
has "brak etykiet compose" "ostrzeżenie o braku etykiet"
envhas "SMTP_HOST=smtp.resend.com" ".env i tak zapisany"
fresh_env
FAKE_COMPOSE_FAIL=1 run_smtp
rc_is 0 "nieudany compose nie przerywa"
has "nie udało się odtworzyć" "ostrzeżenie o nieudanym restarcie"

# ── S5: walidacja i błędy ────────────────────────────────────────────────────
echo "S5: walidacja i błędy"
fresh_env
before=$(cat "$STACK/.env")
OUT=$(RESEND_API_KEY="nie-klucz" PITERFY_SSH="$BIN/fakessh" PITERFY_HOST=fakehost PITERFY_NO_VERIFY=1 bash "$SMTP" </dev/null 2>&1); RC=$?
rc_is 2 "zły format klucza"
eq "$(cat "$STACK/.env")" "$before" ".env nietknięty po złym kluczu"
eq "$(wc -c < "$SSHLOG" | tr -d ' ')" 0 "ssh nawet nie uruchomione"
run_smtp --from "zly adres"
rc_is 1 "zły adres nadawcy"
run_smtp --name 'Zła;Nazwa$(x)'
rc_is 1 "zła nazwa nadawcy (znaki specjalne)"
run_smtp --bogus
rc_is 1 "nieznana opcja"
rm -f "$STACK/.env"
run_smtp --no-restart
if [ "$RC" != 0 ]; then ok "brak .env: błąd (kod $RC)"; else bad "brak .env nie zgłosił błędu" "$OUT"; fi
has "Brak pliku .env" "czytelny komunikat o braku .env"
fresh_env

# ── S6: --dry-run ────────────────────────────────────────────────────────────
echo "S6: --dry-run"
before=$(cat "$STACK/.env")
OUT=$(PITERFY_SSH="$BIN/fakessh" PITERFY_HOST=fakehost PITERFY_NO_VERIFY=1 bash "$SMTP" --dry-run </dev/null 2>&1); RC=$?
rc_is 0 "dry-run bez klucza"
has "PLAN" "pokazuje plan"
hasnt "$KEY" "plan bez klucza"
eq "$(cat "$STACK/.env")" "$before" ".env bez zmian"
eq "$(wc -c < "$SSHLOG" | tr -d ' ')" 0 "ssh nieużyte"

# ── S7: set-smtp.remote.sh bezpośrednio, lokalnie ────────────────────────────
echo "S7: set-smtp.remote.sh uruchomiony lokalnie na katalogu tymczasowym"
fresh_env
OUT=$(KEY="$KEY" HOME="$HOMEDIR" PATH="$BIN:$PATH" bash "$REMOTE" "$STACK" "a@prosinski.eu" "Nazwa" 0 2>&1); RC=$?
rc_is 0 "remote.sh z jawnym katalogiem"
envhas "SMTP_FROM=a@prosinski.eu" "SMTP_FROM z argumentu"
OUT=$(KEY="$KEY" HOME="$HOMEDIR" PATH="$BIN:$PATH" bash "$REMOTE" '~/piterfy-stack' "b@prosinski.eu" "Nazwa" 0 2>&1); RC=$?
rc_is 0 "remote.sh z tyldą (rozwijaną na serwerze)"
envhas "SMTP_FROM=b@prosinski.eu" "tylda rozwinięta do HOME"
OUT=$(HOME="$HOMEDIR" PATH="$BIN:$PATH" bash "$REMOTE" "$STACK" "c@prosinski.eu" "Nazwa" 0 2>&1); RC=$?
rc_is 4 "bez KEY remote.sh odmawia"
envhasnt "c@prosinski.eu" ".env nie zmieniony bez klucza"
hasnt "$KEY" "klucz nie jest wypisywany przez remote.sh"

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" = 0 ]
