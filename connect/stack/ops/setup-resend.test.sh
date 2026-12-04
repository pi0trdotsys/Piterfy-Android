#!/usr/bin/env bash
# Testy setup-resend.sh (+ setup-resend.py) bez prawdziwych API: Resend i Cloudflare to lokalny serwer python (atrapa) wskazany
# zmiennymi RESEND_API i CLOUDFLARE_API; set-smtp.sh to atrapa zapisująca swoje argumenty i środowisko. Prawdziwy ruch sieciowy
# idzie tylko na 127.0.0.1.
# Uruchom: bash connect/stack/ops/setup-resend.test.sh   (bash 3.2 z macOS wystarcza; potrzebne python3 i curl)
set -u

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
SETUP="$HERE/setup-resend.sh"
T=$(mktemp -d "${TMPDIR:-/tmp}/setup-resend-test.XXXXXX")
SRV_PID=""
trap '[ -n "$SRV_PID" ] && { kill "$SRV_PID" 2>/dev/null; wait "$SRV_PID" 2>/dev/null; }; rm -rf "$T"' EXIT

PASS=0; FAIL=0
ok()   { PASS=$((PASS + 1)); printf '  ok    %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); printf '  FAIL  %s\n' "$1"; if [ -n "${2:-}" ]; then printf '%s\n' "$2" | sed 's/^/        | /' | head -25; fi; }
eq()   { if [ "$1" = "$2" ]; then ok "$3"; else bad "$3 (oczekiwano «$2», jest «$1»)" "${OUT:-}"; fi; }
has()  { if printf '%s' "$OUT" | grep -q -- "$1"; then ok "$2"; else bad "$2 (brak «$1» w wyniku)" "$OUT"; fi; }
hasnt() { if printf '%s' "$OUT" | grep -q -- "$1"; then bad "$2 (nie powinno być «$1»)" "$OUT"; else ok "$2"; fi; }
rc_is() { eq "$RC" "$1" "$2 (kod wyjścia $1)"; }

FULL="re_FULLACCESSKEYaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
CFT="cfTESTtokenAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
SENDING_PREFIX="re_SENDINGKEYbbbbbbbbbbbb"

# ── atrapa API (Resend pod /resend, Cloudflare pod /cf) ───────────────────────────────────────────────────────────────────
cat > "$T/fake_api.py" <<'PYEOF'
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urlparse, parse_qs

FULL = "re_FULLACCESSKEYaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
CFT = "cfTESTtokenAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
S = {}


def reset(cfg):
    S.clear()
    S.update(cfg=cfg, log=[], domains=[], keys=[], nid=100, nkey=0, verify_called=False, polls=0)
    S["cf"] = [
        {"id": "r1", "type": "MX", "name": "prosinski.eu", "content": "mx2.mail.ovh.net", "priority": 5},
        {"id": "r2", "type": "MX", "name": "prosinski.eu", "content": "mx3.mail.ovh.net", "priority": 100},
        {"id": "r3", "type": "TXT", "name": "prosinski.eu", "content": "v=spf1 include:mx.ovh.com -all"},
        {"id": "r4", "type": "TXT", "name": "prosinski.eu", "content": "1|www.prosinski.eu"},
    ] + [dict(r) for r in cfg.get("cf_extra", [])]
    if cfg.get("domain_exists"):
        S["domains"].append(make_domain("dom-1", cfg.get("preverified", False)))


def resend_records(verified):
    spf_name = "@" if S["cfg"].get("apex_conflict") else "send"
    status = "verified" if verified else "not_started"
    return [
        {"record": "DKIM", "name": "resend._domainkey", "type": "TXT", "ttl": "Auto", "status": status, "value": "p=MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDfake", "priority": None},
        {"record": "SPF", "name": "send", "type": "MX", "ttl": "Auto", "status": status, "value": "feedback-smtp.eu-west-1.amazonses.com", "priority": 10},
        {"record": "SPF", "name": spf_name, "type": "TXT", "ttl": "Auto", "status": status, "value": "v=spf1 include:amazonses.com ~all", "priority": None},
    ]


def make_domain(did, verified):
    return {"object": "domain", "id": did, "name": "prosinski.eu", "status": "verified" if verified else "not_started", "region": "eu-west-1",
            "records": resend_records(verified)}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"{}") if n else {}

    def handle_any(self, method):
        url = urlparse(self.path)
        path, q = url.path, parse_qs(url.query)
        if path == "/__reset":
            reset(self.body())
            return self.send(200, {"ok": True})
        if path == "/__state":
            return self.send(200, {"log": S["log"], "cf": S["cf"], "domains": S["domains"], "keys": S["keys"], "verify_called": S["verify_called"]})
        svc = "resend" if path.startswith("/resend") else "cf" if path.startswith("/cf") else "?"
        auth = self.headers.get("Authorization", "")
        want = "Bearer " + (FULL if svc == "resend" else CFT)
        S["log"].append({"svc": svc, "method": method, "path": path, "auth": auth == want, "ua": self.headers.get("User-Agent", "")})
        if S["cfg"].get("resend_401") and svc == "resend":
            return self.send(401, {"name": "restricted_api_key", "message": "API key is invalid"})
        if auth != want:
            return self.send(401 if svc == "resend" else 403, {"message": "unauthorized"} if svc == "resend" else {"success": False, "errors": [{"message": "Invalid access token"}]})
        return (self.resend if svc == "resend" else self.cloudflare)(method, path.split("/", 2)[2] if svc == "resend" else path[3:], q)

    def resend(self, method, path, q):
        path = "/" + path.strip("/") if path else "/"
        if path.startswith("/resend"):
            path = path[len("/resend"):]
        if method == "GET" and path == "/domains":
            return self.send(200, {"object": "list", "data": [{"id": d["id"], "name": d["name"], "status": d["status"]} for d in S["domains"]]})
        if method == "POST" and path == "/domains":
            b = self.body()
            d = make_domain("dom-%d" % (len(S["domains"]) + 1), False)
            d["name"], d["region"] = b.get("name"), b.get("region")
            S["domains"].append(d)
            return self.send(201, {"id": d["id"], "name": d["name"], "status": d["status"], "region": d["region"], "records": d["records"]})
        parts = path.strip("/").split("/")
        if parts[0] == "domains" and len(parts) >= 2:
            d = next((x for x in S["domains"] if x["id"] == parts[1]), None)
            if d is None:
                return self.send(404, {"message": "not found"})
            if method == "POST" and len(parts) == 3 and parts[2] == "verify":
                S["verify_called"], S["polls"] = True, 0
                d["status"] = "pending"
                return self.send(200, {"object": "domain", "id": d["id"]})
            if method == "GET" and len(parts) == 2:
                if S["verify_called"] and d["status"] != "verified":
                    S["polls"] += 1
                    if not S["cfg"].get("never_verify") and S["polls"] >= S["cfg"].get("verify_after", 1):
                        d["status"], d["records"] = "verified", resend_records(True)
                return self.send(200, d)
        if parts[0] == "api-keys":
            if method == "GET":
                return self.send(200, {"object": "list", "data": [{"id": k["id"], "name": k["name"]} for k in S["keys"]]})
            if method == "POST":
                b = self.body()
                if b.get("permission") != "sending_access" or not b.get("domain_id"):
                    return self.send(422, {"message": "invalid permission or domain_id"})
                S["nkey"] += 1
                k = {"id": "key-%d" % S["nkey"], "name": b.get("name"), "permission": b.get("permission"), "domain_id": b.get("domain_id")}
                S["keys"].append(k)
                return self.send(201, {"id": k["id"], "token": "re_SENDINGKEYbbbbbbbbbbbb%d" % S["nkey"]})
        return self.send(404, {"message": "no route " + path})

    def cloudflare(self, method, path, q):
        if method == "DELETE":
            return self.send(405, {"success": False, "errors": [{"message": "DELETE not allowed in test"}]})
        if path == "/client/v4/zones" or path == "/client/v4/zones/":
            zones = [] if S["cfg"].get("no_zone") else [{"id": "zone1", "name": "prosinski.eu"}]
            name = (q.get("name") or [""])[0]
            return self.send(200, {"success": True, "result": [z for z in zones if not name or z["name"] == name]})
        base = "/client/v4/zones/zone1/dns_records"
        if path == base and method == "GET":
            t, n = (q.get("type") or [None])[0], (q.get("name") or [None])[0]
            res = [dict(r) for r in S["cf"] if (not t or r["type"] == t) and (not n or r["name"] == n)]
            if S["cfg"].get("quote_txt"):
                for r in res:
                    if r["type"] == "TXT":
                        r["content"] = '"' + r["content"] + '"'
            return self.send(200, {"success": True, "result": res})
        if path == base and method == "POST":
            b = self.body()
            if b.get("ttl") != 1 or b.get("proxied") is not False or (b.get("type") == "MX" and not b.get("priority")):
                return self.send(400, {"success": False, "errors": [{"message": "bad record payload"}]})
            S["nid"] += 1
            r = dict(b, id="n%d" % S["nid"])
            S["cf"].append(r)
            return self.send(200, {"success": True, "result": r})
        if path.startswith(base + "/") and method == "PUT":
            rid = path.rsplit("/", 1)[1]
            b = self.body()
            for i, r in enumerate(S["cf"]):
                if r["id"] == rid:
                    S["cf"][i] = dict(b, id=rid)
                    return self.send(200, {"success": True, "result": S["cf"][i]})
            return self.send(404, {"success": False, "errors": [{"message": "no record"}]})
        return self.send(404, {"success": False, "errors": [{"message": "no route " + path}]})

    def do_GET(self):
        self.handle_any("GET")

    def do_POST(self):
        self.handle_any("POST")

    def do_PUT(self):
        self.handle_any("PUT")

    def do_DELETE(self):
        self.handle_any("DELETE")


reset({})
srv = HTTPServer(("127.0.0.1", 0), H)
open(sys.argv[1], "w").write(str(srv.server_address[1]))
srv.serve_forever()
PYEOF

# set-smtp.sh (atrapa): zapisuje argumenty i prefiks klucza z ŚRODOWISKA, nic nie wypisuje poza „OK”
cat > "$T/fake-set-smtp" <<EOF
#!/usr/bin/env bash
printf 'ARGS %s\n' "\$*" >> "$T/smtp.log"
printf 'KEYPREFIX %s\n' "\${RESEND_API_KEY:0:26}" >> "$T/smtp.log"
if [ -n "\${CLOUDFLARE_API_TOKEN:-}" ]; then echo "CF-TOKEN-LEAKED" >> "$T/smtp.log"; fi
if [ -n "\${FAKE_SMTP_FAIL:-}" ]; then echo "fake set-smtp: błąd" >&2; exit 9; fi
echo "OK: ustawiono SMTP (atrapa)"
EOF
chmod +x "$T/fake-set-smtp"

python3 "$T/fake_api.py" "$T/port" &
SRV_PID=$!
for _ in $(seq 1 50); do [ -s "$T/port" ] && break; sleep 0.1; done
PORT=$(cat "$T/port" 2>/dev/null || echo 0)
BASE="http://127.0.0.1:$PORT"
export RESEND_API="$BASE/resend" CLOUDFLARE_API="$BASE/cf/client/v4"
[ "$PORT" != 0 ] && ok "atrapa API działa (port $PORT)" || { bad "atrapa API nie wystartowała"; exit 1; }

reset() { curl -s -X POST --data "${1:-{\}}" "$BASE/__reset" >/dev/null; : > "$T/smtp.log"; }
st() { curl -s "$BASE/__state" | python3 -c "import json,sys; s=json.load(sys.stdin); print($1)"; }
ALL=""
run_setup() {  # run_setup [opcje…]: z obydwoma sekretami, krótkie czasy, bez terminala
  OUT=$(RESEND_API_KEY="$FULL" CLOUDFLARE_API_TOKEN="$CFT" SETUP_RESEND_INTERVAL=1 SETUP_RESEND_TIMEOUT=5 SETUP_RESEND_RETRY_SLEEP=0 \
        SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" "$@" </dev/null 2>&1); RC=$?
  ALL="$ALL"$'\n'"$OUT"
}
mutations() { st "len([l for l in s['log'] if l['method'] in ('POST','PUT','DELETE')])"; }
cf_mutations() { st "len([l for l in s['log'] if l['svc']=='cf' and l['method'] in ('POST','PUT','DELETE')])"; }
cf_calls() { st "len([l for l in s['log'] if l['svc']=='cf'])"; }
cf_count() { st "len([r for r in s['cf'] if r['name']=='$1' and r['type']=='$2'])"; }

# ── S1: nowa domena → DNS → weryfikacja → klucz → set-smtp ───────────────────────────────────────────────────────────────
echo "S1: nowa domena, pełny przebieg"
reset '{}'
run_setup
rc_is 0 "przebieg kończy się sukcesem"
eq "$(st "len(s['domains'])")" 1 "domena utworzona w Resend"
eq "$(st "s['domains'][0]['region']")" eu-west-1 "region eu-west-1"
eq "$(cf_count resend._domainkey.prosinski.eu TXT)" 1 "DKIM TXT dodany w Cloudflare (pełna nazwa)"
eq "$(cf_count send.prosinski.eu TXT)" 1 "SPF TXT dodany na subdomenie send"
eq "$(cf_count send.prosinski.eu MX)" 1 "MX dodany na subdomenie send"
eq "$(st "[r['priority'] for r in s['cf'] if r['name']=='send.prosinski.eu' and r['type']=='MX'][0]")" 10 "MX ma priorytet 10"
eq "$(st "sorted(r['content'] for r in s['cf'] if r['name']=='prosinski.eu')")" "['1|www.prosinski.eu', 'mx2.mail.ovh.net', 'mx3.mail.ovh.net', 'v=spf1 include:mx.ovh.com -all']" "rekordy główne (poczta OVH) nietknięte"
eq "$(st "all(r.get('proxied') is False and r.get('ttl')==1 for r in s['cf'] if r['id'].startswith('n'))")" True "nowe rekordy: proxied=false, ttl=auto"
eq "$(st "s['verify_called']")" True "wywołano weryfikację"
eq "$(st "s['keys'][0]['permission']")" sending_access "klucz tylko do wysyłania"
eq "$(st "s['keys'][0]['domain_id']")" dom-1 "klucz ograniczony do domeny"
eq "$(st "s['keys'][0]['name']")" piterfy-server "nazwa klucza piterfy-server"
eq "$(st "len([l for l in s['log'] if l['method']=='DELETE'])")" 0 "żadnego DELETE"
eq "$(st "all(l['auth'] for l in s['log'])")" True "każde wywołanie z poprawnym tokenem Bearer"
eq "$(st "all(l['ua']=='piterfy-ops' for l in s['log'] if l['svc']!='?')")" True "User-Agent piterfy-ops"
if grep -q -- "--from piterfy@prosinski.eu --name Piterfy" "$T/smtp.log"; then ok "set-smtp.sh uruchomione z --from i --name"; else bad "set-smtp.sh nie dostało --from/--name" "$(cat "$T/smtp.log")"; fi
if grep -q "KEYPREFIX $SENDING_PREFIX" "$T/smtp.log"; then ok "do set-smtp.sh jedzie klucz WYSYŁKOWY (nie pełny)"; else bad "zły klucz w set-smtp.sh" "$(cat "$T/smtp.log")"; fi
if grep -q "CF-TOKEN-LEAKED" "$T/smtp.log"; then bad "token Cloudflare wyciekł do set-smtp.sh"; else ok "token Cloudflare nie trafia do set-smtp.sh"; fi
if grep '^ARGS' "$T/smtp.log" | grep -q "re_\|$CFT"; then bad "sekret w argumentach set-smtp.sh"; else ok "brak sekretów w argumentach set-smtp.sh"; fi

# ── S2: idempotencja ─────────────────────────────────────────────────────────────────────────────────────────────────────
echo "S2: drugi bieg niczego nie dubluje"
before=$(st "len(s['cf'])")
: > "$T/smtp.log"
run_setup
rc_is 0 "drugi bieg kończy się sukcesem"
eq "$(st "len(s['domains'])")" 1 "domena nie utworzona drugi raz"
eq "$(st "len(s['cf'])")" "$before" "żadnych nowych rekordów DNS"
eq "$(st "len(s['keys'])")" 2 "drugi klucz utworzony (nowy token, bo starego nie da się odczytać)"
eq "$(st "s['keys'][1]['name'].startswith('piterfy-server-')")" True "drugi klucz ma nazwę z datą"
has "znaleziono domenę" "komunikat: domena znaleziona"
has "domena już zweryfikowana" "zweryfikowaną domenę pomija"

# ── S3: rekord Resend o starej treści → aktualizacja tylko jego ────────────────────────────────────────────────────────────
echo "S3: istniejący DKIM o innej treści: aktualizacja tylko rekordu Resend"
reset '{"quote_txt": true, "cf_extra": [{"id":"d1","type":"TXT","name":"resend._domainkey.prosinski.eu","content":"p=OLDKEY"},{"id":"d2","type":"TXT","name":"_dmarc.prosinski.eu","content":"v=DMARC1; p=none"}]}'
run_setup
rc_is 0 "przebieg kończy się sukcesem"
eq "$(st "[r['content'] for r in s['cf'] if r['id']=='d1'][0]")" "p=MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDfake" "DKIM zaktualizowany (PUT)"
eq "$(cf_count resend._domainkey.prosinski.eu TXT)" 1 "bez duplikatu DKIM"
eq "$(st "[r['content'] for r in s['cf'] if r['id']=='d2'][0]")" "v=DMARC1; p=none" "cudzy rekord DMARC nietknięty"
eq "$(st "[r['content'] for r in s['cf'] if r['id']=='r3'][0]")" "v=spf1 include:mx.ovh.com -all" "SPF OVH na domenie głównej nietknięty"
has "zaktualizowano TXT resend._domainkey" "komunikat o aktualizacji"

# ── S4: konflikt z rekordem na domenie głównej ───────────────────────────────────────────────────────────────────────────
echo "S4: Resend wymaga SPF na domenie głównej: zatrzymanie z instrukcją"
reset '{"apex_conflict": true}'
run_setup
rc_is 5 "konflikt na domenie głównej"
has "PRZED jakąkolwiek zmianą" "komunikat: zatrzymanie przed zmianami"
has "ręcznej\|ręcznie" "instrukcja ręcznej zmiany"
has "mx.ovh.com" "pokazuje istniejący SPF OVH"
eq "$(cf_mutations)" 0 "w Cloudflare nic nie zmieniono"
eq "$(st "len(s['keys'])")" 0 "klucz nie został utworzony"
eq "$(wc -l < "$T/smtp.log" | tr -d ' ')" 0 "set-smtp.sh nie zostało wywołane"

# ── S5: weryfikacja nie przechodzi ───────────────────────────────────────────────────────────────────────────────────────
echo "S5: domena nie weryfikuje się w limicie czasu"
reset '{"never_verify": true}'
run_setup
rc_is 6 "timeout weryfikacji"
has "propagacja DNS" "komunikat o propagacji"
has "czeka: TXT" "wypisuje, które rekordy czekają"
has "--verify-only" "podpowiada --verify-only"
eq "$(st "len(s['keys'])")" 0 "klucz nie został utworzony"
eq "$(wc -l < "$T/smtp.log" | tr -d ' ')" 0 "nic nie ustawiono na serwerze (set-smtp.sh niewywołane)"

# ── S6: brak tokenu Cloudflare ───────────────────────────────────────────────────────────────────────────────────────────
echo "S6: brak tokenu Cloudflare"
reset '{}'
OUT=$(RESEND_API_KEY="$FULL" CLOUDFLARE_API_TOKEN="" SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" </dev/null 2>&1); RC=$?
ALL="$ALL"$'\n'"$OUT"
rc_is 2 "domyślny tryb bez tokenu i terminala"
has "print-records" "podpowiada --print-records"
eq "$(mutations)" 0 "nic nie zmieniono"
OUT=$(RESEND_API_KEY="$FULL" CLOUDFLARE_API_TOKEN="" SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" --print-records </dev/null 2>&1); RC=$?
ALL="$ALL"$'\n'"$OUT"
rc_is 0 "--print-records bez tokenu Cloudflare"
has "resend._domainkey.prosinski.eu" "wypisuje nazwę DKIM"
has "send.prosinski.eu" "wypisuje nazwę SPF/MX"
has "priorytet 10" "wypisuje priorytet MX"
eq "$(cf_calls)" 0 "żadnego wywołania Cloudflare"
eq "$(st "len(s['domains'])")" 1 "domena utworzona w Resend"
eq "$(st "len(s['keys'])")" 0 "klucz nie utworzony"

# ── S7: --dry-run ────────────────────────────────────────────────────────────────────────────────────────────────────────
echo "S7: --dry-run niczego nie zmienia"
reset '{}'
run_setup --dry-run
rc_is 0 "dry-run (domena nie istnieje)"
has "PLAN" "wypisuje plan"
eq "$(mutations)" 0 "żadnych POST/PUT/DELETE"
reset '{"domain_exists": true}'
run_setup --dry-run
rc_is 0 "dry-run (domena istnieje)"
has "+ TXT resend._domainkey.prosinski.eu: dodam" "plan pokazuje rekordy do dodania w Cloudflare"
eq "$(mutations)" 0 "nadal żadnych zmian"
eq "$(st "len(s['cf'])")" 4 "Cloudflare bez zmian"

# ── S8: --verify-only ────────────────────────────────────────────────────────────────────────────────────────────────────
echo "S8: --verify-only po ręcznym DNS"
reset '{"domain_exists": true}'
OUT=$(RESEND_API_KEY="$FULL" SETUP_RESEND_INTERVAL=1 SETUP_RESEND_TIMEOUT=5 SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" --verify-only </dev/null 2>&1); RC=$?
ALL="$ALL"$'\n'"$OUT"
rc_is 0 "verify-only bez tokenu Cloudflare"
eq "$(cf_calls)" 0 "bez wywołań Cloudflare"
eq "$(st "len(s['keys'])")" 1 "klucz utworzony"
if grep -q "^ARGS" "$T/smtp.log"; then ok "set-smtp.sh wywołane"; else bad "set-smtp.sh niewywołane"; fi
reset '{}'
OUT=$(RESEND_API_KEY="$FULL" SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" --verify-only </dev/null 2>&1); RC=$?
rc_is 3 "verify-only bez istniejącej domeny"
has "nie ma jeszcze w Resend" "czytelny komunikat"

# ── S9: --no-cloudflare ──────────────────────────────────────────────────────────────────────────────────────────────────
echo "S9: --no-cloudflare wypisuje rekordy i czeka na weryfikację"
reset '{}'
OUT=$(RESEND_API_KEY="$FULL" SETUP_RESEND_INTERVAL=1 SETUP_RESEND_TIMEOUT=5 SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" --no-cloudflare </dev/null 2>&1); RC=$?
ALL="$ALL"$'\n'"$OUT"
rc_is 0 "no-cloudflare"
has "wpisz ręcznie" "mówi, że DNS jest ręczny"
eq "$(cf_calls)" 0 "żadnych wywołań Cloudflare"

# ── S10: błędy API ───────────────────────────────────────────────────────────────────────────────────────────────────────
echo "S10: złe klucze i brak strefy"
reset '{"resend_401": true}'
run_setup
rc_is 3 "Resend odrzuca klucz"
has "RESEND_API_KEY" "podpowiada sprawdzenie klucza"
reset '{"no_zone": true}'
run_setup
rc_is 4 "brak strefy w Cloudflare"
has "nie znalazłem strefy" "czytelny komunikat o strefie"
reset '{}'
OUT=$(RESEND_API_KEY="$FULL" CLOUDFLARE_API_TOKEN="zlyTokenZlyTokenZlyTokenZlyToken12345" SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" </dev/null 2>&1); RC=$?
ALL="$ALL"$'\n'"$OUT"
rc_is 4 "zły token Cloudflare"
has "CLOUDFLARE_API_TOKEN" "podpowiada sprawdzenie tokenu"
OUT=$(RESEND_API_KEY="nie-klucz" CLOUDFLARE_API_TOKEN="$CFT" bash "$SETUP" </dev/null 2>&1); RC=$?
rc_is 2 "klucz Resend w złym formacie"
reset '{}'
FAKE_SMTP_FAIL=1 run_setup
rc_is 7 "set-smtp.sh kończy się błędem"
has "usuń go" "mówi, co zrobić z nieużytym kluczem"

# ── S11: sekrety w poleceniach i wyjściu ───────────────────────────────────────────────────────────────────────────────────
echo "S11: sekrety nie wyciekają"
for secret in "$FULL" "$CFT" "re_SENDINGKEYbbbbbbbbbbbb1" "re_SENDINGKEYbbbbbbbbbbbb2"; do
  if printf '%s' "$ALL" | grep -qF -- "$secret"; then bad "sekret «${secret:0:12}…» w wypisanym tekście"; else ok "sekret «${secret:0:12}…» nie występuje w wyjściu skryptu"; fi
done
reset '{"never_verify": true}'
(RESEND_API_KEY="$FULL" CLOUDFLARE_API_TOKEN="$CFT" SETUP_RESEND_INTERVAL=1 SETUP_RESEND_TIMEOUT=4 SETUP_RESEND_SMTP_CMD="$T/fake-set-smtp" bash "$SETUP" >/dev/null 2>&1 </dev/null) &
BG=$!
sleep 2
PS_OUT=$(ps -axo args= | grep -E "setup-resend" | grep -v grep)
if [ -n "$PS_OUT" ]; then ok "proces setup-resend działa i da się go obejrzeć w ps"; else bad "nie znalazłem procesu setup-resend w ps (test argumentów nieważny)"; fi
if printf '%s' "$PS_OUT" | grep -qF -e "$FULL" -e "$CFT" -e "re_"; then bad "sekret w argumentach procesu (ps)" "$PS_OUT"; else ok "żadnych sekretów w argumentach procesów (ps)"; fi
wait "$BG" 2>/dev/null
if grep -nE 'set -x|curl' "$HERE/setup-resend.sh" "$HERE/setup-resend.py" | grep -vE '^\S+:[0-9]+:\s*#' | grep -vE 'set \+x' | grep -q .; then
  bad "setup-resend używa set -x albo curl (sekrety mogłyby trafić do argumentów)" "$(grep -nE 'set -x|curl' "$HERE/setup-resend.sh" "$HERE/setup-resend.py")"
else ok "w kodzie brak set -x i curl (wywołania HTTP bez sekretów w argumentach)"; fi

echo
echo "Razem: $PASS ok, $FAIL błędów"
[ "$FAIL" = 0 ]
