# shellcheck shell=bash
# Piterfy ops: wybór adresu serwera. Ładowane (source) przez deploy.sh, update.sh, where-is-server.sh i check-server.sh.
#
# Po restarcie serwer potrafi zmienić nazwę albo adres w sieci (Tailscale: server → pc, DHCP w LAN), a jeden HostName w
# ~/.ssh/config przestaje wtedy działać. Zamiast jednego adresu skrypty próbują LISTY adresów po kolei i biorą pierwszy, który
# odpowiada ORAZ jest właściwym serwerem Piterfy (istnieje katalog PITERFY_DIR i kontener piterfy-discover), więc nic nie trafia
# na przypadkowe urządzenie. Sieci nie skanujemy: próbujemy tylko adresów z Twojej listy.
#
# Kolejność kandydatów (bez duplikatów):
#   1. --host ADRES        na jedno wywołanie (wtedy tylko ten adres)
#   2. PITERFY_HOST        jeden adres ze zmiennej środowiska
#   3. PITERFY_HOSTS       kilka adresów oddzielonych spacjami
#   4. plik ~/.config/piterfy/hosts   (albo PITERFY_HOSTS_FILE): po jednym adresie w linii, # zaczyna komentarz
#   5. alias „thinkcentre” z ~/.ssh/config (PITERFY_ALIAS)
# Adres to alias z ~/.ssh/config, nazwa DNS albo IP; bez „użytkownik@” skrypt dopisuje PITERFY_SSH_USER (domyślnie user).
#
# Klucz: dla adresu spoza ~/.ssh/config (nowy IP, nowa nazwa) dodajemy `-i PITERFY_SSH_KEY -o IdentitiesOnly=yes`
# (domyślnie ~/.ssh/id_ed25519_piotr_rosinski, jeśli istnieje) oraz StrictHostKeyChecking=accept-new: nowy klucz hosta jest
# zapisywany tylko dla adresów z Twojej listy, a zmieniony klucz znanego hosta nadal zatrzymuje połączenie.
# Ustawienia: PITERFY_CONNECT_TIMEOUT (5 s)  PITERFY_SSH_CONFIG (~/.ssh/config)  PITERFY_NO_VERIFY=1 (testy: bez sprawdzania
# tożsamości, pierwszy kandydat)  PITERFY_SSH / PITERFY_SCP (własne polecenia, używane dosłownie, np. atrapy w testach).
#
# API:  pf_candidates                  → kandydaci na stdout, po jednym
#       pf_try_select                  → ustawia HOST, SSH, SCP, PF_WHO, PF_TRIED; kod 0, gdy znaleziono serwer, 1 gdy nie
#       pf_select_host                 → jak wyżej, ale przy braku serwera kończy skrypt czytelnym błędem
#       pf_verify SSH_CMD TARGET       → 0 i nazwa hosta na stdout, gdy TARGET to serwer Piterfy

PF_CONNECT_TIMEOUT=${PITERFY_CONNECT_TIMEOUT:-5}

pf_hosts_file() { printf '%s' "${PITERFY_HOSTS_FILE:-${XDG_CONFIG_HOME:-$HOME/.config}/piterfy/hosts}"; }

pf_candidates() {
  local seen=" " c f
  pf__emit() { case "$seen" in *" $1 "*) ;; *) seen="$seen$1 "; printf '%s\n' "$1" ;; esac; }
  if [ -n "${PF_HOST_ARG:-}" ]; then pf__emit "$PF_HOST_ARG"; return 0; fi
  [ -n "${PITERFY_HOST:-}" ] && pf__emit "$PITERFY_HOST"
  for c in ${PITERFY_HOSTS:-}; do pf__emit "$c"; done
  f=$(pf_hosts_file)
  if [ -r "$f" ]; then
    while IFS= read -r c || [ -n "$c" ]; do
      c=${c%%#*}
      c=$(printf '%s' "$c" | tr -d '[:space:]')
      [ -n "$c" ] && pf__emit "$c"
    done < "$f"
  fi
  pf__emit "${PITERFY_ALIAS:-thinkcentre}"
  return 0
}

# czy adres (bez użytkownika) jest aliasem z ~/.ssh/config
pf_in_ssh_config() {
  local h=${1#*@} cfg=${PITERFY_SSH_CONFIG:-$HOME/.ssh/config}
  [ -r "$cfg" ] || return 1
  awk -v h="$h" 'tolower($1) == "host" { for (i = 2; i <= NF; i++) if ($i == h) f = 1 } END { exit f ? 0 : 1 }' "$cfg"
}

# cel ssh: alias bez zmian, w innym wypadku z użytkownikiem
pf_target() {
  local c=$1
  case "$c" in *@*) printf '%s' "$c"; return ;; esac
  if pf_in_ssh_config "$c"; then printf '%s' "$c"; else printf '%s@%s' "${PITERFY_SSH_USER:-user}" "$c"; fi
}

pf_key_opts() {  # opcje klucza dla adresu spoza ~/.ssh/config
  local key=${PITERFY_SSH_KEY:-$HOME/.ssh/id_ed25519_piotr_rosinski}
  printf -- '-o StrictHostKeyChecking=accept-new'
  [ -r "$key" ] && printf -- ' -o IdentitiesOnly=yes -i %s' "$key"
  return 0
}

pf_ssh_for() {  # polecenie ssh dla kandydata
  if [ -n "${PITERFY_SSH:-}" ]; then printf '%s' "$PITERFY_SSH"; return; fi
  local s="ssh -o BatchMode=yes -o ConnectTimeout=$PF_CONNECT_TIMEOUT -o ServerAliveInterval=5 -o ServerAliveCountMax=3"
  pf_in_ssh_config "$1" || s="$s $(pf_key_opts)"
  printf '%s' "$s"
}

pf_scp_for() {
  if [ -n "${PITERFY_SCP:-}" ]; then printf '%s' "$PITERFY_SCP"; return; fi
  local s="scp -o BatchMode=yes -o ConnectTimeout=$PF_CONNECT_TIMEOUT"
  pf_in_ssh_config "$1" || s="$s $(pf_key_opts)"
  printf '%s' "$s"
}

# Tożsamość: katalog stosu i kontener discovera muszą istnieć. Nazwa hosta trafia na stdout.
pf_verify() {
  local ssh_cmd=$1 target=$2 dir=${PITERFY_DIR:-'~/piterfy-stack'} ctr=${PITERFY_DISCOVER_CONTAINER:-piterfy-discover}
  {
    printf 'd=%q\nc=%q\n' "$dir" "$ctr"
    cat <<'EOF'
[ "${d:0:1}" = "~" ] && d="$HOME${d:1}"
[ -d "$d" ] || { echo "brak katalogu $d" >&2; exit 11; }
docker inspect "$c" >/dev/null 2>&1 || { echo "brak kontenera $c" >&2; exit 12; }
hostname
EOF
  } | $ssh_cmd "$target" bash -s
}

PF_TRIED=""
pf_try_select() {
  local cand target ssh_cmd out rc first=1
  PF_TRIED=""
  while IFS= read -r cand; do
    target=$(pf_target "$cand")
    ssh_cmd=$(pf_ssh_for "$cand")
    if [ "${PITERFY_NO_VERIFY:-0}" = 1 ]; then
      HOST=$target; SSH=$ssh_cmd; SCP=$(pf_scp_for "$cand"); PF_WHO=""
      return 0
    fi
    out=$(pf_verify "$ssh_cmd" "$target" 2>/dev/null) && rc=0 || rc=$?
    if [ "$rc" = 0 ]; then
      HOST=$target; SSH=$ssh_cmd; SCP=$(pf_scp_for "$cand"); PF_WHO=$(printf '%s' "$out" | tail -1)
      if [ "$first" = 0 ]; then
        printf '⚠️  Używam %s (host %s); wcześniejsze adresy nie zadziałały:%s\n' "$target" "$PF_WHO" "$PF_TRIED" >&2
        printf '   Żeby następnym razem nie czekać, dopisz go na początek listy: echo %s >> %s\n' "$target" "$(pf_hosts_file)" >&2
      else
        printf 'Serwer: %s (host %s)\n' "$target" "$PF_WHO" >&2
      fi
      return 0
    fi
    case "$rc" in
      11) PF_TRIED="$PF_TRIED"$'\n'"   - $target: to inny komputer (brak katalogu stosu), pomijam" ;;
      12) PF_TRIED="$PF_TRIED"$'\n'"   - $target: to inny komputer (brak kontenera piterfy-discover), pomijam" ;;
      255) PF_TRIED="$PF_TRIED"$'\n'"   - $target: brak połączenia (ssh nie odpowiada w ${PF_CONNECT_TIMEOUT} s)" ;;
      *) PF_TRIED="$PF_TRIED"$'\n'"   - $target: błąd ($rc)" ;;
    esac
    first=0
  done < <(pf_candidates)
  return 1
}

pf_select_host() {
  if pf_try_select; then return 0; fi
  local msg="nie znalazłem serwera Piterfy pod żadnym z adresów:${PF_TRIED}"$'\n'"   Podaj adres jednorazowo: --host user@ADRES, albo dopisz go do listy: echo user@ADRES >> $(pf_hosts_file)"$'\n'"   Gdzie jest serwer? ops/where-is-server.sh (sprawdza Tailscale i listę adresów, niczego nie skanuje)."
  if declare -F die >/dev/null 2>&1; then die 1 "$msg"; fi
  printf '❌ %s\n' "$msg" >&2
  exit 1
}
