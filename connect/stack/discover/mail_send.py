"""Wspólna wysyłka maili Piterfy: ustawienia SMTP, składanie wiadomości (z logo jako obrazek wbudowany) i dostarczenie.

Używa tego kod discovera (`discover.send_mail`) i kontenera DJ (`dj_notify.email`, przez `/legacy`), więc oba wysyłają te same, jednolite
maile. Moduł nic nie loguje i nie zna stanu aplikacji: wyjątki sieci i SMTP wracają do wołającego, który je opisuje po swojemu.

Ustawienia SMTP: konto z `~/.msmtprc` (to samo, którego używa msmtp na serwerze), nadpisywane zmiennymi `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`,
`SMTP_PASSWORD`, `SMTP_FROM`, `SMTP_TLS`, `SMTP_TLS_STARTTLS`. Nadawca (wygląd w skrzynce) jest osobno konfigurowalny:
  MAIL_FROM_NAME   nazwa nadawcy (domyślnie „Piterfy”)
  MAIL_FROM_ADDR   adres nadawcy (domyślnie jak dziś: `from` albo `user` konta SMTP). UWAGA: Gmail i inni dostawcy podmieniają obcy adres na
                   konto, z którego się logujemy, chyba że jest ono skonfigurowane jako alias — sama zmiana tutaj nie zmieni domeny nadawcy.
  MAIL_REPLY_TO    adres odpowiedzi (opcjonalnie)
Nagłówki: Date, Message-ID z domeną z PITERFY_PUBLIC_URL, `Auto-Submitted: auto-generated`, `X-Auto-Response-Suppress: All`, `X-Mailer: Piterfy`.
"""

import os
import re
import smtplib
import ssl
import sys
from email.message import EmailMessage
from email.utils import formataddr, formatdate, make_msgid
from pathlib import Path
from urllib.parse import urlsplit

from mail_logo import LOGO_CID, logo_png

SMTP_KEYS = ("host", "port", "user", "password", "from", "tls", "tls_starttls")


def smtp_settings(msmtprc=None, env=None):
    """Konto SMTP z msmtprc (`defaults` + konto domyślne albo jedyne), nadpisywane zmiennymi SMTP_*. Zwraca słownik (klucze jak w msmtprc)."""
    env = os.environ if env is None else env
    accounts, current, default = {}, None, None
    path = Path(msmtprc) if msmtprc else None
    if path is not None and path.is_file():
        for line in path.read_text(encoding="utf-8").splitlines():
            key, value = (re.split(r"\s+", line.strip(), maxsplit=1) + [""])[:2]
            value = value.strip().strip('"')
            if not key or key.startswith("#"):
                continue
            if key == "defaults":
                current = accounts.setdefault("", {})
            elif key == "account" and value.startswith("default") and ":" in value:
                default = value.split(":", 1)[1].strip()
            elif key == "account":
                current = accounts.setdefault(value, {})
            elif current is not None:
                current[key] = value
    name = default or ("default" if "default" in accounts else next((a for a in accounts if a), ""))
    conf = {**accounts.get("", {}), **accounts.get(name, {})}
    for key in SMTP_KEYS:
        conf[key] = env.get(f"SMTP_{key.upper()}") or conf.get(key)
    return conf


def public_domain(env=None, fallback_addr=""):
    """Domena do Message-ID: host z PITERFY_PUBLIC_URL, a bez niego domena adresu nadawcy albo `piterfy.local`."""
    env = os.environ if env is None else env
    host = urlsplit(str(env.get("PITERFY_PUBLIC_URL") or "")).hostname
    if host:
        return host
    if "@" in str(fallback_addr):
        return str(fallback_addr).rsplit("@", 1)[1].strip(">") or "piterfy.local"
    return "piterfy.local"


def sender(conf, to, env=None):
    """(nazwa, adres, reply_to) nadawcy z MAIL_FROM_NAME / MAIL_FROM_ADDR / MAIL_REPLY_TO i konta SMTP."""
    env = os.environ if env is None else env
    name = (env.get("MAIL_FROM_NAME") or "Piterfy").strip() or "Piterfy"
    addr = (env.get("MAIL_FROM_ADDR") or "").strip() or conf.get("from") or conf.get("user") or to
    return name, addr, (env.get("MAIL_REPLY_TO") or "").strip()


def build_message(subject, text, html, to, conf, env=None):
    """EmailMessage: multipart/alternative (tekst + HTML), a HTML w multipart/related z logo jako obrazkiem wbudowanym (cid), jeśli go używa."""
    env = os.environ if env is None else env
    name, addr, reply_to = sender(conf, to, env)
    message = EmailMessage()
    message["Subject"] = subject
    message["To"] = to
    message["From"] = formataddr((name, addr))
    message["Date"] = formatdate(localtime=True)
    message["Message-ID"] = make_msgid(domain=public_domain(env, addr))
    message["Auto-Submitted"] = "auto-generated"
    message["X-Auto-Response-Suppress"] = "All"
    message["X-Mailer"] = "Piterfy"
    if reply_to:
        message["Reply-To"] = reply_to
    message.set_content(text)
    message.add_alternative(html, subtype="html")
    if f"cid:{LOGO_CID}" in html:
        html_part = message.get_payload()[1]
        html_part.add_related(logo_png(), "image", "png", cid=f"<{LOGO_CID}>", disposition="inline", filename="piterfy.png")
    return message


def deliver(message, conf, timeout=30):
    """Wysyła gotową wiadomość przez SMTP z `conf` (STARTTLS albo SSL; logowanie, gdy jest użytkownik). Rzuca OSError / SMTPException."""
    tls = conf.get("tls") == "on"
    starttls = (conf.get("tls_starttls") or "on") != "off"
    port = int(conf.get("port") or (465 if tls and not starttls else 587 if tls else 25))
    context = ssl.create_default_context()
    if tls and not starttls:
        server = smtplib.SMTP_SSL(conf["host"], port, timeout=timeout, context=context)
    else:
        server = smtplib.SMTP(conf["host"], port, timeout=timeout)
        if tls:
            server.starttls(context=context)
    with server:
        if conf.get("user") and conf.get("auth") != "off":
            server.login(conf["user"], conf.get("password") or "")
        server.send_message(message)


def send(subject, text, html, to, conf, env=None, timeout=30):
    """Składa i wysyła. Zwraca składaną wiadomość (do podglądu w testach)."""
    message = build_message(subject, text, html, to, conf, env)
    deliver(message, conf, timeout)
    return message


ENV_FILE_PREFIXES = ("SMTP_", "MAIL_", "PITERFY_")
ENV_FILE_KEYS = ("DISCOVER_MAIL_TO",)


def read_env_file(path):
    """Ustawienia poczty z pliku `.env` stosu (te same, których używają kontenery): tylko SMTP_*, MAIL_*, PITERFY_* i DISCOVER_MAIL_TO.

    Plik nie jest wykonywany jak skrypt powłoki: czytamy linie `KLUCZ=wartość` (opcjonalnie `export `, wartość w cudzysłowach albo bez),
    pomijamy komentarze i puste wartości. Brak pliku to pusty słownik. Dzięki temu skrypty na hoście (alert dysku) wysyłają tak samo
    jak kontenery, np. przez Resend po `ops/set-smtp.sh`, zamiast przez stare konto z `~/.msmtprc`.
    """
    values = {}
    path = Path(path) if path else None
    if path is None or not path.is_file():
        return values
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if key.startswith("export "):
            key = key[len("export "):].strip()
        if not (key.startswith(ENV_FILE_PREFIXES) or key in ENV_FILE_KEYS):
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        if value:
            values[key] = value
    return values


# ── wiersz poleceń: `python3 mail_send.py --subject T [--level warn] [--label Dysk] < treść` (np. dla skryptów powłoki na hoście) ──

def main(argv=None, stdin=None, env=None):
    import argparse

    import mail_templates

    env = os.environ if env is None else env
    parser = argparse.ArgumentParser(description="Wyślij mail Piterfy (jednolity szablon) z treścią ze standardowego wejścia.")
    parser.add_argument("--to", default=None)
    parser.add_argument("--subject", required=True)
    parser.add_argument("--level", default="info", choices=["ok", "info", "warn", "crit"])
    parser.add_argument("--label", default="Powiadomienie")
    parser.add_argument("--msmtprc", default=env.get("MSMTPRC") or str(Path.home() / ".msmtprc"))
    parser.add_argument("--env-file", default=env.get("PITERFY_ENV_FILE") or None,
                        help="plik .env stosu: SMTP_*, MAIL_*, PITERFY_* i DISCOVER_MAIL_TO z niego (zmienne środowiska mają pierwszeństwo)")
    parser.add_argument("--dry-run", action="store_true", help="tylko wypisz temat i długość, nic nie wysyłaj")
    args = parser.parse_args(argv)
    if args.env_file:
        env = {**read_env_file(args.env_file), **{k: v for k, v in env.items() if v}}
    args.to = args.to or env.get("DISCOVER_MAIL_TO", "")
    body = (stdin if stdin is not None else sys.stdin).read()
    if not args.to:
        print("brak adresu: podaj --to albo ustaw DISCOVER_MAIL_TO", file=sys.stderr)
        return 2
    conf = smtp_settings(args.msmtprc, env)
    if not conf.get("host"):
        print("brak ustawień SMTP (msmtprc albo SMTP_HOST)", file=sys.stderr)
        return 2
    html, text = mail_templates.generic_mail(args.subject, body, level=args.level, label=args.label, env=env)
    if args.dry_run:
        print(f"{args.subject}: html {len(html)} B, tekst {len(text)} B")
        return 0
    try:
        send(args.subject, text, html, args.to, conf, env)
    except (OSError, smtplib.SMTPException) as e:
        print(f"nie wysłałem: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
