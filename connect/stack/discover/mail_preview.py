"""Podgląd maili Piterfy bez wysyłania: `python3 mail_preview.py [katalog]` zapisuje po jednym pliku HTML (i .txt) dla każdego rodzaju maila
z przykładowymi danymi oraz `index.html` ze spisem. Logo (cid:) jest podmieniane na obraz osadzony w pliku, więc strony otwierają się
w przeglądarce tak, jak wyglądałyby w skrzynce. Nic nie łączy się z siecią ani z serwerem SMTP.

  python3 mail_preview.py /tmp/podglad            # wszystkie rodzaje
  python3 mail_preview.py /tmp/podglad health     # tylko wybrane (po nazwie)
  python3 mail_preview.py --send adres@x.pl health # wyślij próbkę przez SMTP z ~/.msmtprc (świadomie, jedna wiadomość na rodzaj)
"""

import base64
import sys
import time
from html import escape
from pathlib import Path

import mail_logo
import mail_templates as mt

ENV = {"PITERFY_PUBLIC_URL": "https://piterfy.example.org", "PITERFY_SERVER_NAME": "serwer-piotra"}
NOW = time.mktime((2026, 12, 4, 8, 15, 0, 0, 0, -1))


def _health_data():
    result = {"items": [{"label": "Biblioteka", "value": "12 480 utworów"}, {"label": "Wolne miejsce", "value": "41 GB"},
                        {"label": "Obciążenie", "value": "0,8 / 4 rdzenie"}, {"label": "Ostatnia kopia", "value": "dziś 03:10"}]}
    alerts = [{"code": "library_space", "level": "crit", "title": "Kończy się miejsce na dysku muzyki",
               "detail": "Zostało 41 GB, przy obecnym tempie dysk będzie pełny za 9 dni."},
              {"code": "backup_remote", "level": "warn", "title": "Kopia zdalna nie powiodła się",
               "detail": "Połączenie SSH z hostem kopii zostało odrzucone."},
              {"code": "lastfm_denied", "level": "warn", "title": "Last.fm odrzuca klucz API", "detail": "Błąd 10: Invalid API key."}]
    return result, alerts


def _weekly_data():
    return {"generated": "2026-12-04T08:00+01:00", "period_days": 7,
            "discoveries": {"added": 24, "liked": 9, "trashed": 4, "pending": 3},
            "learned": {"mature": 57, "familiar_share": 0.34,
                        "top_sources": [{"name": "podobni do ulubionych", "factor": 1.62, "n": 14}, {"name": "tag: shoegaze", "factor": 1.41, "n": 9}],
                        "weak_sources": [{"name": "listy przebojów", "factor": 0.55, "n": 11}],
                        "top_tags": [{"name": "dream pop", "factor": 1.55, "n": 8}], "weak_tags": [{"name": "metalcore", "factor": 0.41, "n": 6}]},
            "podcasts": {"trials": [{"name": "Radio Naukowe", "days_left": 12}, {"name": "Rozmowy w toku", "days_left": 4}], "kept": 5, "dropped": 2},
            "chart": {"name": "Top 100 Polska", "matched": 178, "total": 1000, "added_week": 14},
            "disk": {"free_gb": 212.5, "forecast_days": 48},
            "updates": [{"name": "navidrome", "current": "0.64.0", "latest": "0.65.1", "kind": "minor"},
                        {"name": "slskd", "current": "0.26.0", "latest": "nowy obraz", "kind": "digest"}]}


def _report_lines():
    return ["# Odkrywanie 04.12.2026", "Na podstawie: Boards of Canada, Slowdive, Beach House", "Playlista „Odkrycia” zaktualizowana.",
            "## Pobrane (3)",
            "- Slowdive — Sugar for the Pill  ·  podobni do Beach House; tag dream pop",
            "- Cocteau Twins — Heaven or Las Vegas  ·  wzór z Twoich polubień",
            "- Alvvays — Archie, Marry Me  ·  <script>alert(1)</script> to tylko tekst",
            "## Wciąż w kolejce (1)", "- Mogwai — Auto Rock  ·  czeka na slskd",
            "## Nie ma w Soulseek (1)", "- Zespół Którego Nie Ma — Piosenka",
            "## Czego się nauczyłem (2)", "- Lubisz shoegaze ×1.4", "- Listy przebojów chybiają ×0.55",
            "Wolne miejsce na dysku: 212 GB"]


def samples():
    """{nazwa: (opis, (html, tekst))} dla każdego rodzaju maila."""
    result, alerts = _health_data()
    kw = {"env": ENV, "now": NOW}
    out = {
        "health-alert": ("Alarm: awaria serwera", mt.health_mail({"kind": "alert", "since": NOW, "alerts": alerts}, result, NOW, env=ENV)),
        "health-repeat": ("Przypomnienie o trwającej awarii",
                          mt.health_mail({"kind": "repeat", "since": NOW - 7 * 3600, "alerts": alerts[1:2]}, result, NOW, env=ENV)),
        "health-recovered": ("Serwer wrócił do normy", mt.health_mail({"kind": "recovered", "since": NOW - 5400, "alerts": []}, result, NOW, env=ENV)),
        "weekly": ("Podsumowanie tygodnia", mt.weekly_mail(_weekly_data(), **kw)),
        "discovery": ("Dzienny raport z odkryć", mt.discovery_mail(_report_lines(), **kw)),
        "slskd-down": ("slskd odłączony", mt.slskd_mail(True, 45, "stan: Disconnected", **kw)),
        "slskd-up": ("slskd wrócił", mt.slskd_mail(False, **kw)),
        "run-failed": ("Przebieg się nie udał", mt.run_failed_mail("Navidrome nie odpowiada: connection refused", **kw)),
        "podcast-added": ("Nowy podcast na próbę", mt.podcast_mail("added", {"name": "Radio Naukowe", "reason": "Lubisz audycje o nauce i technologii."}, **kw)),
        "podcast-dropped": ("Podcast usunięty", mt.podcast_mail("dropped", {"name": "Wieczorne rozmowy"}, "nie odsłuchałeś żadnego odcinka w 21 dni", **kw)),
        "dj-block": ("Podsumowanie bloku DJ",
                     mt.dj_block_mail({"title": "Piątkowy wieczór", "tracks": [{"artist": "Slowdive", "title": "Alison"}, {"artist": "Beach House", "title": "Space Song"},
                                                                              {"artist": "Alvvays", "title": "Dreams Tonite"}]},
                                      "https://piterfy.example.org/piterfy-api/connect/dj-feedback?token=abc", **kw)),
        "backup-ok": ("Kopia zapasowa udana", mt.backup_mail({"ok": True, "at": NOW, "size": 1.4 * 1024 ** 3, "files": 5231, "remote": "host", "remote_ok": True}, **kw)),
        "backup-failed": ("Kopia zapasowa nieudana", mt.backup_mail({"ok": False, "at": NOW, "last_ok": NOW - 86400 * 2,
                                                                    "errors": ["rsync: brak miejsca na urządzeniu docelowym"]}, **kw)),
        "containers": ("Aktualizacje kontenerów", mt.containers_mail(_weekly_data()["updates"], **kw)),
        "test": ("Próbny mail", mt.test_mail({"host": "smtp.gmail.com", "port": "587", "user": "piterfy@example.org"}, **kw)),
        "disk": ("Dysk prawie pełny (skrypt hosta)", mt.generic_mail("⚠️ Piterfy: zajętość dysku 87%",
                 "Zajętość dysku 87% (próg 80%).\n\nFilesystem Size Used Avail Use% Mounted on\n/dev/sda1 916G 800G 116G 87% /\n\nZwolnij miejsce albo dołóż dysk.",
                 level="warn", label="Dysk", **kw)),
    }
    return out


def _inline_logo(html):
    data = "data:image/png;base64," + base64.b64encode(mail_logo.logo_png()).decode("ascii")
    return html.replace(f"cid:{mail_logo.LOGO_CID}", data)


def write_all(folder, only=None):
    """Zapisuje podglądy do `folder`; zwraca listę nazw plików. `only`: nazwy (prefiksy) rodzajów do wygenerowania."""
    folder = Path(folder)
    folder.mkdir(parents=True, exist_ok=True)
    written, rows = [], []
    for name, (title, (html, text)) in samples().items():
        if only and not any(name.startswith(o) for o in only):
            continue
        (folder / f"{name}.html").write_text(_inline_logo(html), encoding="utf-8")
        (folder / f"{name}.txt").write_text(text, encoding="utf-8")
        written.append(name)
        rows.append(f'<li><a href="{escape(name)}.html">{escape(title)}</a> <small>({len(html.encode("utf-8")) // 1024} KB html · '
                    f'<a href="{escape(name)}.txt">tekst</a>)</small></li>')
    (folder / "index.html").write_text('<!doctype html><meta charset="utf-8"><title>Podgląd maili Piterfy</title>'
                                       '<body style="font:16px/1.7 system-ui;max-width:640px;margin:40px auto;padding:0 16px"><h1>Maile Piterfy</h1><ul>'
                                       + "".join(rows) + "</ul></body>", encoding="utf-8")
    return written


def main(argv=None):
    argv = list(sys.argv[1:] if argv is None else argv)
    if argv[:1] == ["--send"]:
        import mail_send
        if len(argv) < 3:
            print("użycie: mail_preview.py --send adres nazwa [nazwa …]", file=sys.stderr)
            return 2
        to, names = argv[1], argv[2:]
        conf = mail_send.smtp_settings(str(Path.home() / ".msmtprc"))
        for name, (title, (html, text)) in samples().items():
            if any(name.startswith(n) for n in names):
                mail_send.send(f"[podgląd] {title}", text, html, to, conf)
                print("wysłano:", name)
        return 0
    folder = argv[0] if argv else "mail-preview"
    names = write_all(folder, argv[1:] or None)
    print(f"Zapisano {len(names)} podglądów w {folder}/ (otwórz index.html).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
