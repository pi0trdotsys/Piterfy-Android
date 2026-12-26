"""Testy wspólnej wysyłki maili: ustawienia SMTP, nadawca, struktura MIME (logo jako cid), nagłówki i dostarczenie."""
import io
import smtplib
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import mail_send
import mail_templates

MSMTPRC = """defaults
tls on
tls_starttls on
account gmail
host smtp.gmail.com
port 587
user ja@gmail.com
from ja@gmail.com
password "tajne"
account default : gmail
"""


def write(text):
    folder = tempfile.mkdtemp()
    path = Path(folder) / "msmtprc"
    path.write_text(text, encoding="utf-8")
    return path


class Settings(unittest.TestCase):
    def test_reads_default_account_and_defaults_block(self):
        conf = mail_send.smtp_settings(write(MSMTPRC), {})
        self.assertEqual((conf["host"], conf["port"], conf["user"], conf["tls"]), ("smtp.gmail.com", "587", "ja@gmail.com", "on"))
        self.assertEqual(conf["password"], "tajne")

    def test_env_overrides_file(self):
        conf = mail_send.smtp_settings(write(MSMTPRC), {"SMTP_HOST": "inny.example", "SMTP_PASSWORD": "env"})
        self.assertEqual((conf["host"], conf["password"], conf["user"]), ("inny.example", "env", "ja@gmail.com"))

    def test_missing_file_uses_env_only(self):
        conf = mail_send.smtp_settings("/nie/ma/takiego", {"SMTP_HOST": "h"})
        self.assertEqual(conf["host"], "h")
        self.assertIsNone(conf["user"])


class Sender(unittest.TestCase):
    conf = {"from": "konto@gmail.com", "user": "konto@gmail.com"}

    def test_defaults_to_piterfy_and_account_address(self):
        self.assertEqual(mail_send.sender(self.conf, "to@x.pl", {}), ("Piterfy", "konto@gmail.com", ""))

    def test_overrides(self):
        env = {"MAIL_FROM_NAME": "Piterfy Dom", "MAIL_FROM_ADDR": "piterfy@moja.domena", "MAIL_REPLY_TO": "ja@moja.domena"}
        self.assertEqual(mail_send.sender(self.conf, "to@x.pl", env), ("Piterfy Dom", "piterfy@moja.domena", "ja@moja.domena"))

    def test_message_id_domain_follows_public_url(self):
        self.assertEqual(mail_send.public_domain({"PITERFY_PUBLIC_URL": "https://muzyka.example.org/app"}), "muzyka.example.org")
        self.assertEqual(mail_send.public_domain({}, "a@b.pl"), "b.pl")
        self.assertEqual(mail_send.public_domain({}), "piterfy.local")


class Message(unittest.TestCase):
    def build(self, env=None, subject="Temat ✓"):
        html, text = mail_templates.test_mail({"host": "h", "port": "587"}, env=env or {})
        return mail_send.build_message(subject, text, html, "to@x.pl", {"from": "konto@gmail.com"}, env or {}), html

    def test_structure_alternative_with_related_logo(self):
        message, _ = self.build()
        self.assertEqual(message.get_content_type(), "multipart/alternative")
        plain, related = message.get_payload()
        self.assertEqual(plain.get_content_type(), "text/plain")
        self.assertEqual(related.get_content_type(), "multipart/related")
        html_part, image = related.get_payload()
        self.assertEqual(html_part.get_content_type(), "text/html")
        self.assertEqual((image.get_content_type(), image["Content-ID"]), ("image/png", "<piterfy-logo>"))
        self.assertTrue(image.get_payload(decode=True).startswith(b"\x89PNG"))

    def test_no_related_part_when_html_has_no_logo(self):
        message = mail_send.build_message("t", "tekst", "<p>bez logo</p>", "to@x.pl", {"from": "k@g.pl"}, {})
        self.assertEqual([p.get_content_type() for p in message.get_payload()], ["text/plain", "text/html"])

    def test_headers(self):
        message, _ = self.build({"PITERFY_PUBLIC_URL": "https://muzyka.example.org", "MAIL_REPLY_TO": "ja@x.pl"})
        self.assertIn("Piterfy", message["From"])
        self.assertIn("konto@gmail.com", message["From"])
        self.assertEqual(message["Reply-To"], "ja@x.pl")
        self.assertEqual(message["Auto-Submitted"], "auto-generated")
        self.assertIn("@muzyka.example.org>", message["Message-ID"])
        self.assertTrue(message["Date"])
        self.assertEqual(message["Subject"], "Temat ✓")

    def test_no_reply_to_by_default(self):
        message, _ = self.build()
        self.assertIsNone(message["Reply-To"])


class Deliver(unittest.TestCase):
    def fake(self):
        server = mock.MagicMock()
        server.__enter__.return_value = server
        return server

    def test_starttls_login_and_send(self):
        server = self.fake()
        with mock.patch("smtplib.SMTP", return_value=server) as smtp:
            mail_send.deliver("msg", {"host": "h", "port": "587", "tls": "on", "user": "u", "password": "p"})
        smtp.assert_called_once()
        server.starttls.assert_called_once()
        server.login.assert_called_once_with("u", "p")
        server.send_message.assert_called_once_with("msg")

    def test_implicit_tls_uses_smtp_ssl(self):
        server = self.fake()
        with mock.patch("smtplib.SMTP_SSL", return_value=server) as ssl_smtp:
            mail_send.deliver("msg", {"host": "h", "tls": "on", "tls_starttls": "off", "user": "u", "password": "p"})
        self.assertEqual(ssl_smtp.call_args.args[:2], ("h", 465))

    def test_plain_without_login(self):
        server = self.fake()
        with mock.patch("smtplib.SMTP", return_value=server):
            mail_send.deliver("msg", {"host": "h", "tls": "off"})
        server.starttls.assert_not_called()
        server.login.assert_not_called()

    def test_errors_propagate_to_the_caller(self):
        server = self.fake()
        server.send_message.side_effect = smtplib.SMTPException("odrzucone")
        with mock.patch("smtplib.SMTP", return_value=server), self.assertRaises(smtplib.SMTPException):
            mail_send.deliver("msg", {"host": "h", "tls": "off"})


class Cli(unittest.TestCase):
    def run_cli(self, args, env, body="Treść\n• a"):
        out, err = io.StringIO(), io.StringIO()
        with mock.patch("sys.stdout", out), mock.patch("sys.stderr", err):
            code = mail_send.main(args, io.StringIO(body), env)
        return code, out.getvalue(), err.getvalue()

    def test_dry_run_reports_size_and_sends_nothing(self):
        env = {"SMTP_HOST": "h", "DISCOVER_MAIL_TO": "to@x.pl"}
        with mock.patch("smtplib.SMTP") as smtp:
            code, out, _ = self.run_cli(["--subject", "⚠️ Dysk", "--level", "warn", "--dry-run", "--msmtprc", "/nie/ma"], env)
        self.assertEqual(code, 0)
        self.assertIn("html", out)
        smtp.assert_not_called()

    def test_needs_recipient_and_smtp(self):
        self.assertEqual(self.run_cli(["--subject", "x", "--msmtprc", "/nie/ma"], {})[0], 2)
        self.assertEqual(self.run_cli(["--subject", "x", "--to", "a@b.pl", "--msmtprc", "/nie/ma"], {})[0], 2)

    def test_send_failure_is_exit_1(self):
        server = mock.MagicMock()
        server.__enter__.return_value = server
        server.send_message.side_effect = OSError("sieć")
        with mock.patch("smtplib.SMTP", return_value=server):
            code, _, err = self.run_cli(["--subject", "x", "--to", "a@b.pl", "--msmtprc", "/nie/ma"], {"SMTP_HOST": "h"})
        self.assertEqual(code, 1)
        self.assertIn("nie wysłałem", err)


if __name__ == "__main__":
    unittest.main()


class EnvFile(unittest.TestCase):
    """Alert dysku na hoście czyta ustawienia poczty z .env stosu, żeby wysyłać tak jak kontenery (np. przez Resend)."""

    ENV = """# komentarz
SMTP_HOST=smtp.resend.com
SMTP_PORT=465
SMTP_USER=resend
SMTP_PASSWORD="re_tajny_klucz"
export MAIL_FROM_ADDR='piterfy@prosinski.eu'
MAIL_REPLY_TO=
NAVIDROME_PASSWORD=nie-dla-poczty
MSMTPRC=/config/msmtprc
DISCOVER_MAIL_TO=ja@example.com
"""

    def test_reads_only_mail_settings_and_strips_quotes(self):
        values = mail_send.read_env_file(write(self.ENV))
        self.assertEqual(values["SMTP_HOST"], "smtp.resend.com")
        self.assertEqual(values["SMTP_PASSWORD"], "re_tajny_klucz")
        self.assertEqual(values["MAIL_FROM_ADDR"], "piterfy@prosinski.eu")
        self.assertEqual(values["DISCOVER_MAIL_TO"], "ja@example.com")
        self.assertNotIn("NAVIDROME_PASSWORD", values)
        self.assertNotIn("MSMTPRC", values)          # ścieżka z kontenera nie pasuje do hosta
        self.assertNotIn("MAIL_REPLY_TO", values)    # pusta wartość nie nadpisuje

    def test_missing_file_is_empty(self):
        self.assertEqual(mail_send.read_env_file("/nie/ma/.env"), {})

    def test_cli_sends_through_env_file_instead_of_msmtprc(self):
        server = mock.MagicMock()
        server.__enter__.return_value = server
        with mock.patch("smtplib.SMTP_SSL", return_value=server) as ssl_smtp, mock.patch("smtplib.SMTP") as plain:
            env_file = write(self.ENV + "SMTP_TLS=on\nSMTP_TLS_STARTTLS=off\n")
            code = mail_send.main(["--subject", "⚠️ Dysk", "--msmtprc", str(write(MSMTPRC)), "--env-file", str(env_file)],
                                  io.StringIO("Zajętość 91%"), {})
        self.assertEqual(code, 0)
        plain.assert_not_called()
        self.assertEqual(ssl_smtp.call_args[0][:2], ("smtp.resend.com", 465))
        server.login.assert_called_once_with("resend", "re_tajny_klucz")
        sent = server.send_message.call_args[0][0]
        self.assertIn("piterfy@prosinski.eu", sent["From"])
        self.assertEqual(sent["To"], "ja@example.com")

    def test_process_environment_wins_over_env_file(self):
        server = mock.MagicMock()
        server.__enter__.return_value = server
        with mock.patch("smtplib.SMTP", return_value=server) as plain:
            code = mail_send.main(["--subject", "x", "--to", "a@b.pl", "--msmtprc", "/nie/ma", "--env-file", str(write(self.ENV))],
                                  io.StringIO("t"), {"SMTP_HOST": "lokalny.example", "SMTP_PORT": "25"})
        self.assertEqual(code, 0)
        self.assertEqual(plain.call_args[0][:2], ("lokalny.example", 25))
