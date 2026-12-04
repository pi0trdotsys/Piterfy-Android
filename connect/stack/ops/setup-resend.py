#!/usr/bin/env python3
"""Piterfy ops: automat konfiguracji wysyłki maili przez Resend (logika; uruchamiaj przez setup-resend.sh).

Co robi, idempotentnie (można uruchamiać wielokrotnie, nic się nie dubluje):
  1. Resend API: znajduje domenę albo ją tworzy (region eu-west-1) i pobiera rekordy DNS, które trzeba dodać.
  2. Cloudflare API: dla każdego rekordu z Resend tworzy lub aktualizuje wpis w strefie DNS. NIGDY niczego nie usuwa i nie rusza
     rekordów, które nie są od Resend (domena ma pocztę OVH: MX mx2/mx3.mail.ovh.net i SPF na domenie głównej zostają nietknięte).
     Gdy Resend wymagałby zmiany rekordu na domenie głównej albo rekord jest niejednoznaczny, skrypt zatrzymuje się PRZED jakąkolwiek
     zmianą i wypisuje, co zrobić ręcznie (kod wyjścia 5).
  3. Prosi Resend o weryfikację domeny i odpytuje co 15 s (do 10 min) aż będzie „verified”.
  4. Tworzy klucz z ograniczonym uprawnieniem (sending_access, tylko ta domena) i przekazuje go do set-smtp.sh, które wpisuje
     ustawienia SMTP do .env na serwerze i odtwarza kontenery.

Sekrety: RESEND_API_KEY (pełny dostęp) i CLOUDFLARE_API_TOKEN (Zone → DNS → Edit tylko dla tej strefy) bierze ze środowiska. Nigdy
nie trafiają do argumentów procesów, plików ani komunikatów (wszystko przechodzi przez redact()). Klucz wysyłkowy jedzie do
set-smtp.sh w zmiennej środowiskowej tylko tego procesu potomnego.

Kody wyjścia: 0 ok · 1 błędne użycie · 2 brak/zły sekret · 3 błąd Resend · 4 błąd Cloudflare · 5 konflikt DNS do ręcznej zmiany ·
6 domena nie została zweryfikowana w limicie czasu · 7 set-smtp.sh nie przeszło.
"""
import argparse
import datetime
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
SECRETS = []
KEY_NAME = "piterfy-server"
TOKEN_RE = re.compile(r"re_[A-Za-z0-9_]{16,}")


class Stop(Exception):
    def __init__(self, code, message):
        Exception.__init__(self, message)
        self.code = code
        self.message = message


def register_secret(value):
    if value and len(value) >= 8 and value not in SECRETS:
        SECRETS.append(value)


def redact(text):
    text = str(text)
    for secret in SECRETS:
        text = text.replace(secret, "***")
    return TOKEN_RE.sub("re_***", text)


def say(message=""):
    print(redact(message), flush=True)


def warn(message):
    print(redact(message), file=sys.stderr, flush=True)


# ── HTTP (urllib: nagłówki z sekretem zostają w procesie, nie w argumentach) ───────────────────────────────────────────────

class ApiError(Exception):
    def __init__(self, status, message):
        Exception.__init__(self, message)
        self.status = status
        self.message = message


def http(base, token, method, path, payload=None, params=None):
    url = base.rstrip("/") + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    retry_sleep = float(os.environ.get("SETUP_RESEND_RETRY_SLEEP", "2"))
    for attempt in range(3):
        request = urllib.request.Request(url, data=data, method=method)
        request.add_header("Authorization", "Bearer " + token)
        request.add_header("User-Agent", "piterfy-ops")
        request.add_header("Accept", "application/json")
        if data is not None:
            request.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                status, body = response.status, response.read()
        except urllib.error.HTTPError as e:
            status, body = e.code, e.read()
        except (urllib.error.URLError, OSError) as e:
            raise ApiError(0, "brak połączenia z %s: %s" % (urllib.parse.urlparse(url).netloc, getattr(e, "reason", e)))
        if status in (429, 500, 502, 503, 504) and attempt < 2:
            time.sleep(retry_sleep * (attempt + 1))
            continue
        break
    try:
        parsed = json.loads(body.decode("utf-8")) if body else {}
    except ValueError:
        parsed = {}
    if status < 200 or status >= 300:
        raise ApiError(status, api_message(parsed, body))
    return parsed


def api_message(parsed, body):
    if isinstance(parsed, dict):
        if parsed.get("message"):
            return str(parsed["message"])[:300]
        errors = parsed.get("errors")
        if isinstance(errors, list) and errors:
            return "; ".join(str(e.get("message", e)) if isinstance(e, dict) else str(e) for e in errors)[:300]
        if parsed.get("error"):
            return str(parsed["error"])[:300]
    return (body or b"")[:200].decode("utf-8", "replace")


class Resend(object):
    def __init__(self, base, key):
        self.base, self.key = base, key

    def call(self, method, path, payload=None, params=None):
        try:
            return http(self.base, self.key, method, path, payload, params)
        except ApiError as e:
            hint = ""
            if e.status in (401, 403):
                hint = " (sprawdź RESEND_API_KEY: potrzebny klucz z pełnym dostępem, https://resend.com/api-keys)"
            raise Stop(3, "Resend %s %s: %s%s%s" % (method, path, ("HTTP %d: " % e.status) if e.status else "", e.message, hint))

    def list_domains(self):
        return (self.call("GET", "/domains") or {}).get("data") or []

    def get_domain(self, domain_id):
        return self.call("GET", "/domains/%s" % domain_id)

    def create_domain(self, name, region):
        return self.call("POST", "/domains", {"name": name, "region": region})

    def verify(self, domain_id):
        return self.call("POST", "/domains/%s/verify" % domain_id)

    def list_keys(self):
        return (self.call("GET", "/api-keys") or {}).get("data") or []

    def create_key(self, name, domain_id):
        return self.call("POST", "/api-keys", {"name": name, "permission": "sending_access", "domain_id": domain_id})


class Cloudflare(object):
    def __init__(self, base, token):
        self.base, self.token = base, token

    def call(self, method, path, payload=None, params=None):
        try:
            result = http(self.base, self.token, method, path, payload, params)
        except ApiError as e:
            hint = ""
            if e.status in (401, 403):
                hint = " (sprawdź CLOUDFLARE_API_TOKEN: potrzebne uprawnienie Zone → DNS → Edit dla strefy)"
            raise Stop(4, "Cloudflare %s %s: %s%s%s" % (method, path, ("HTTP %d: " % e.status) if e.status else "", e.message, hint))
        if isinstance(result, dict) and result.get("success") is False:
            raise Stop(4, "Cloudflare %s %s: %s" % (method, path, api_message(result, b"")))
        return result

    def zone_id(self, domain):
        zones = (self.call("GET", "/zones", params={"name": domain}) or {}).get("result") or []
        for zone in zones:
            if zone.get("name", "").lower() == domain:
                return zone["id"]
        raise Stop(4, "Cloudflare: nie znalazłem strefy %s na tym koncie (token musi mieć dostęp do strefy)." % domain)

    def records(self, zone, rtype, name):
        return (self.call("GET", "/zones/%s/dns_records" % zone, params={"type": rtype, "name": name, "per_page": 100}) or {}).get("result") or []

    def create(self, zone, record):
        return self.call("POST", "/zones/%s/dns_records" % zone, record)

    def update(self, zone, record_id, record):
        return self.call("PUT", "/zones/%s/dns_records/%s" % (zone, record_id), record)


# ── rekordy DNS ─────────────────────────────────────────────────────────────────────────────────────────────────────────────

class Rec(object):
    def __init__(self, rtype, full, value, priority, status):
        self.type, self.full, self.value, self.priority, self.status = rtype, full, value, priority, status

    def label(self):
        return "%s %s%s" % (self.type, self.full, (" (priorytet %s)" % self.priority) if self.type == "MX" else "")


def full_name(name, domain):
    n = (name or "@").strip().rstrip(".").lower()
    if n in ("@", ""):
        return domain
    if n == domain or n.endswith("." + domain):
        return n
    return n + "." + domain


def records_of(domain_obj, domain):
    out = []
    for r in (domain_obj.get("records") or []):
        rtype = (r.get("type") or "").upper()
        if rtype not in ("TXT", "MX", "CNAME"):
            continue
        priority = r.get("priority")
        out.append(Rec(rtype, full_name(r.get("name"), domain), str(r.get("value") or ""), int(priority) if str(priority or "").isdigit() else None,
                       r.get("status") or ""))
    return out


def norm(rtype, content):
    text = str(content or "").strip()
    if rtype == "TXT":
        text = re.sub(r'"\s+"', "", text)
        return text.strip('"').strip()
    return text.rstrip(".").lower()


def is_spf(value):
    return norm("TXT", value).lower().startswith("v=spf1")


def same(existing, rec):
    if norm(rec.type, existing.get("content")) != norm(rec.type, rec.value):
        return False
    if rec.type == "MX":
        return int(existing.get("priority") or 0) == int(rec.priority or 0)
    return True


def plan_record(rec, existing, domain):
    """(akcja, istniejące): ok | create | update | conflict | multi. Rekordów nie z Resend nigdy nie ruszamy."""
    for e in existing:
        if same(e, rec):
            return "ok", [e]
    apex = rec.full == domain
    if rec.type == "TXT" and is_spf(rec.value):
        rivals = [e for e in existing if is_spf(e.get("content"))]
    elif rec.type == "MX":
        rivals = existing if apex else []   # MX na subdomenie: dokładamy brakujący, istniejących nie zmieniamy
    else:
        rivals = existing
    if not rivals:
        return "create", []
    if apex:
        return "conflict", rivals
    if rec.type == "MX":
        return "create", []
    if len(rivals) == 1:
        return "update", rivals
    return "multi", rivals


def payload_for(rec, comment):
    body = {"type": rec.type, "name": rec.full, "content": rec.value, "ttl": 1, "proxied": False, "comment": comment}
    if rec.type == "MX":
        body["priority"] = int(rec.priority or 10)
    return body


def manual_help(items, domain):
    lines = ["Zatrzymuję się PRZED jakąkolwiek zmianą w DNS. Te rekordy wymagają decyzji (ręcznej zmiany):"]
    for rec, action, rivals in items:
        lines.append("  - %s: %s" % (rec.label(), "koliduje z istniejącym rekordem na domenie głównej" if action == "conflict"
                                      else "istnieje kilka rekordów o tej nazwie i typie"))
        for e in rivals:
            lines.append("      istnieje: %s" % norm(rec.type, e.get("content"))[:90])
        lines.append("      Resend chce: %s" % norm(rec.type, rec.value)[:90])
    lines.append("Rekordów na domenie głównej (poczta OVH: MX, SPF) celowo nie zmieniam. Opcje: dodaj brakujące rekordy ręcznie w Cloudflare "
                 "(zostaw SPF/MX poczty), albo użyj w Resend subdomeny (np. send.%s) jako domeny wysyłkowej. Po zmianie uruchom ponownie z --verify-only." % domain)
    return "\n".join(lines)


def print_records(recs):
    say("Rekordy DNS do dodania (Cloudflare → DNS → Records), proxy WYŁĄCZONE (szary obłok):")
    for rec in recs:
        say("  %-5s %-34s %s%s" % (rec.type, rec.full, ("priorytet %s  " % rec.priority) if rec.type == "MX" else "", rec.value))


# ── kroki ───────────────────────────────────────────────────────────────────────────────────────────────────────────────────

def ensure_domain(rs, domain, region, create):
    for d in rs.list_domains():
        if str(d.get("name", "")).lower() == domain:
            return rs.get_domain(d["id"]), False
    if not create:
        return None, False
    obj = rs.create_domain(domain, region)
    if not obj.get("records"):
        obj = rs.get_domain(obj["id"])
    return obj, True


def apply_dns(cf, domain, recs, dry):
    zone = cf.zone_id(domain)
    plan, blocked = [], []
    for rec in recs:
        existing = cf.records(zone, rec.type, rec.full)
        action, rivals = plan_record(rec, existing, domain)
        plan.append((rec, action, rivals))
        if action in ("conflict", "multi"):
            blocked.append((rec, action, rivals))
    if blocked:
        raise Stop(5, manual_help(blocked, domain))
    for rec, action, rivals in plan:
        if action == "ok":
            say("  = %s: już jest (bez zmian)" % rec.label())
        elif action == "create":
            if dry:
                say("  + %s: dodam" % rec.label())
            else:
                cf.create(zone, payload_for(rec, "Resend (piterfy setup-resend)"))
                say("  ✓ dodano %s" % rec.label())
        elif action == "update":
            if dry:
                say("  ~ %s: zaktualizuję treść (to rekord Resend)" % rec.label())
            else:
                cf.update(zone, rivals[0]["id"], payload_for(rec, "Resend (piterfy setup-resend)"))
                say("  ✓ zaktualizowano %s" % rec.label())
    return zone


def wait_verified(rs, domain_id, interval, timeout, domain):
    started = time.time()
    rs.verify(domain_id)
    last_verify = started
    while True:
        obj = rs.get_domain(domain_id)
        status = str(obj.get("status") or "")
        if status == "verified":
            return obj
        if status == "failed":
            raise Stop(6, "Resend oznaczył weryfikację domeny %s jako nieudaną (failed). Sprawdź rekordy DNS (--print-records) i uruchom "
                          "ponownie z --verify-only." % domain)
        if time.time() - started >= timeout:
            waiting = [r for r in records_of(obj, domain) if r.status != "verified"]
            lines = ["Domena %s nie zdążyła się zweryfikować w %d s (status: %s). Zwykle to propagacja DNS (do kilkunastu minut)." %
                     (domain, int(timeout), status or "?")]
            for rec in waiting:
                lines.append("  czeka: %s (%s)" % (rec.label(), rec.status or "?"))
            lines.append("Nic nie ustawiłem na serwerze. Poczekaj chwilę i uruchom ponownie z --verify-only.")
            raise Stop(6, "\n".join(lines))
        say("  … czekam na DNS (status %s), następne sprawdzenie za %d s" % (status or "?", int(interval)))
        time.sleep(interval)
        if time.time() - last_verify >= 60:
            rs.verify(domain_id)
            last_verify = time.time()


def pick_key_name(rs):
    names = set(str(k.get("name", "")) for k in rs.list_keys())
    if KEY_NAME not in names:
        return KEY_NAME
    now = datetime.datetime.now()
    for candidate in ("%s-%s" % (KEY_NAME, now.strftime("%Y%m%d")), "%s-%s" % (KEY_NAME, now.strftime("%Y%m%d-%H%M"))):
        if candidate not in names:
            return candidate
    return "%s-%s" % (KEY_NAME, now.strftime("%Y%m%d-%H%M%S"))


def run_set_smtp(token, args):
    command = os.environ.get("SETUP_RESEND_SMTP_CMD")
    command = command.split() if command else [os.path.join(HERE, "set-smtp.sh")]
    command += ["--from", args.sender, "--name", args.name]
    if args.host:
        command += ["--host", args.host]
    if args.test:
        command.append("--test")
    if args.no_restart:
        command.append("--no-restart")
    env = dict(os.environ)
    env["RESEND_API_KEY"] = token          # klucz WYSYŁKOWY, tylko dla tego procesu potomnego
    env.pop("CLOUDFLARE_API_TOKEN", None)
    result = subprocess.run(command, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    output = result.stdout.decode("utf-8", "replace")
    if output.strip():
        say(output.rstrip())
    return result.returncode


def parse(argv):
    p = argparse.ArgumentParser(prog="setup-resend.sh", add_help=True, description="Konfiguracja Resend dla domeny (zob. nagłówek pliku).")
    p.add_argument("--domain", default="prosinski.eu")
    p.add_argument("--from", dest="sender", default=None, help="adres nadawcy (domyślnie piterfy@DOMENA)")
    p.add_argument("--name", default="Piterfy")
    p.add_argument("--region", default="eu-west-1")
    p.add_argument("--dry-run", action="store_true")
    p.add_argument("--print-records", action="store_true")
    p.add_argument("--verify-only", action="store_true")
    p.add_argument("--no-cloudflare", action="store_true")
    p.add_argument("--test", action="store_true")
    p.add_argument("--no-restart", action="store_true")
    p.add_argument("--host", default=None)
    args = p.parse_args(argv)
    args.domain = args.domain.strip().lower()
    args.sender = (args.sender or "piterfy@" + args.domain).strip()
    if not re.fullmatch(r"[a-z0-9.-]+\.[a-z]{2,}", args.domain):
        raise Stop(1, "zła nazwa domeny: %s" % args.domain)
    if not re.fullmatch(r"[A-Za-z0-9._%+-]+@" + re.escape(args.domain), args.sender):
        raise Stop(1, "adres nadawcy musi należeć do domeny %s: %s" % (args.domain, args.sender))
    return args


def run(argv):
    args = parse(argv)
    rkey = os.environ.get("RESEND_API_KEY", "").strip()
    ctok = os.environ.get("CLOUDFLARE_API_TOKEN", "").strip()
    register_secret(rkey)
    register_secret(ctok)
    rbase = os.environ.get("RESEND_API", "https://api.resend.com")
    cbase = os.environ.get("CLOUDFLARE_API", "https://api.cloudflare.com/client/v4")
    interval = float(os.environ.get("SETUP_RESEND_INTERVAL", "15"))
    timeout = float(os.environ.get("SETUP_RESEND_TIMEOUT", "600"))
    domain = args.domain

    use_cf = not (args.print_records or args.verify_only or args.no_cloudflare)
    if not rkey and not args.dry_run:
        raise Stop(2, "Brak RESEND_API_KEY (klucz z pełnym dostępem: https://resend.com/api-keys). Podaj go w środowisku albo w promptcie.")
    if rkey and not TOKEN_RE.fullmatch(rkey):
        raise Stop(2, "RESEND_API_KEY nie wygląda na klucz Resend (powinien zaczynać się od „re_”).")
    if use_cf and not ctok and not args.dry_run:
        raise Stop(2, "Brak CLOUDFLARE_API_TOKEN (token Zone → DNS → Edit dla strefy %s: https://dash.cloudflare.com/profile/api-tokens). "
                      "Bez niego użyj --print-records (wypisze rekordy do ręcznego wpisania), a potem --verify-only." % domain)

    if args.dry_run:
        return dry_run(args, rkey, ctok, rbase, cbase, use_cf)

    rs = Resend(rbase, rkey)
    say("Domena %s, nadawca %s" % (domain, args.sender))
    obj, created = ensure_domain(rs, domain, args.region, create=not args.verify_only)
    if obj is None:
        raise Stop(3, "Domeny %s nie ma jeszcze w Resend. Uruchom bez --verify-only (albo z --print-records), żeby ją utworzyć." % domain)
    say("  %s domenę w Resend (id %s, status %s)" % ("✓ utworzono" if created else "= znaleziono", obj.get("id"), obj.get("status") or "?"))
    recs = records_of(obj, domain)
    verified = str(obj.get("status")) == "verified"

    if args.print_records:
        print_records(recs)
        say("Następnie: ops/setup-resend.sh --verify-only (zweryfikuje domenę, utworzy klucz i ustawi SMTP na serwerze).")
        return 0

    if not verified:
        if use_cf:
            say("Cloudflare: rekordy DNS dla %s" % domain)
            apply_dns(Cloudflare(cbase, ctok), domain, recs, dry=False)
        elif args.no_cloudflare:
            print_records(recs)
            say("(--no-cloudflare: DNS wpisz ręcznie; czekam na weryfikację)")
        say("Weryfikacja domeny w Resend…")
        wait_verified(rs, obj["id"], interval, timeout, domain)
        say("  ✓ domena zweryfikowana")
    else:
        say("  domena już zweryfikowana: pomijam DNS i weryfikację")

    key_name = pick_key_name(rs)
    created_key = rs.create_key(key_name, obj["id"])
    token = str(created_key.get("token") or "")
    if not TOKEN_RE.fullmatch(token):
        raise Stop(3, "Resend nie zwrócił poprawnego tokenu klucza „%s”." % key_name)
    register_secret(token)
    say("  ✓ utworzono klucz „%s” (sending_access, tylko %s)" % (key_name, domain))
    say("Ustawiam SMTP na serwerze (set-smtp.sh)…")
    code = run_set_smtp(token, args)
    if code != 0:
        raise Stop(7, "set-smtp.sh zakończyło się kodem %d. Klucz „%s” jest już w Resend, ale nie został zapisany (token widać tylko raz): usuń go "
                      "w panelu https://resend.com/api-keys i uruchom ponownie z --verify-only." % (code, key_name))
    say("Gotowe: maile idą z %s przez smtp.resend.com. Próbny mail: docker exec piterfy-discover python /app/discover.py --test-mail" % args.sender)
    return 0


def dry_run(args, rkey, ctok, rbase, cbase, use_cf):
    domain = args.domain
    say("PLAN (--dry-run): nic nie zmieniam, tylko czytam.")
    exists = None
    if rkey:
        rs = Resend(rbase, rkey)
        exists, _ = ensure_domain(rs, domain, args.region, create=False)
    else:
        say("  (brak RESEND_API_KEY: plan ogólny)")
    if exists is None:
        say("  1. Resend: utworzę domenę %s (region %s) i pobiorę rekordy DNS" % (domain, args.region))
    else:
        say("  1. Resend: domena %s istnieje (id %s, status %s)" % (domain, exists.get("id"), exists.get("status")))
    if use_cf:
        if exists is not None and ctok:
            say("  2. Cloudflare: sprawdzam rekordy (tylko odczyt):")
            apply_dns(Cloudflare(cbase, ctok), domain, records_of(exists, domain), dry=True)
        else:
            say("  2. Cloudflare: dodam rekordy z Resend (SPF/DKIM/MX na subdomenie); rekordów poczty OVH na domenie głównej nie ruszam")
    else:
        say("  2. DNS: pomijam (wpisujesz ręcznie)")
    say("  3. Zweryfikuję domenę (co %d s, do %d s)" % (int(float(os.environ.get("SETUP_RESEND_INTERVAL", "15"))), int(float(os.environ.get("SETUP_RESEND_TIMEOUT", "600")))))
    say("  4. Utworzę klucz „%s” (sending_access, tylko %s)" % (KEY_NAME, domain))
    say("  5. Uruchomię set-smtp.sh --from %s --name %s (SMTP do .env serwera, restart discover i DJ)" % (args.sender, args.name))
    return 0


def main():
    try:
        sys.exit(run(sys.argv[1:]))
    except Stop as e:
        warn("❌ " + e.message)
        sys.exit(e.code)
    except KeyboardInterrupt:
        warn("Przerwano.")
        sys.exit(130)


if __name__ == "__main__":
    main()
