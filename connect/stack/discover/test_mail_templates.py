"""Testy treści maili: każdy rodzaj renderuje się z przykładowymi danymi, zachowuje kontrakty i nie przepuszcza surowego HTML-a."""
import unittest

import health_alerts
import mail_preview
import mail_templates as mt
import weekly

ENV = {"PITERFY_PUBLIC_URL": "https://piterfy.example.org"}
NOW = 1_800_000_000.0


class Everything(unittest.TestCase):
    def test_every_sample_renders_within_the_gmail_limit(self):
        samples = mail_preview.samples()
        self.assertGreaterEqual(len(samples), 15)
        for name, (_, (html, text)) in samples.items():
            with self.subTest(name):
                self.assertTrue(html.startswith("<!doctype html>"))
                self.assertLess(len(html.encode("utf-8")), 90_000)
                self.assertIn("cid:piterfy-logo", html)
                self.assertTrue(text.strip())
                self.assertNotIn("<script", html.lower())

    def test_preview_tool_writes_files(self):
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as folder:
            names = mail_preview.write_all(folder, ["health", "weekly"])
            self.assertEqual(names, ["health-alert", "health-repeat", "health-recovered", "weekly"])
            page = (Path(folder) / "weekly.html").read_text(encoding="utf-8")
            self.assertIn("data:image/png;base64,", page)       # podgląd w przeglądarce pokazuje logo
            self.assertNotIn("cid:", page)
            self.assertTrue((Path(folder) / "index.html").is_file())


class Generic(unittest.TestCase):
    def test_level_and_title_come_from_the_subject(self):
        self.assertEqual(mt.level_from_subject("⚠️ x"), "warn")
        self.assertEqual(mt.level_from_subject("❌ x"), "crit")
        self.assertEqual(mt.level_from_subject("✅ x"), "ok")
        self.assertEqual(mt.level_from_subject("x"), "info")
        self.assertEqual(mt.strip_emoji("⚠️ Awaria"), "Awaria")

    def test_plain_text_becomes_blocks(self):
        blocks = mt.blocks_from_plain("Akapit\njeszcze\n\n• jeden\n• dwa\n\nSprawdź: docker logs --tail 5 x\nsudo reboot")
        self.assertEqual([b["t"] for b in blocks], ["para", "bullets", "para", "code"])
        self.assertEqual(blocks[1]["items"], ["jeden", "dwa"])

    def test_generic_mail_escapes_the_body(self):
        html, text = mt.generic_mail("⚠️ <b>x</b>", "<img src=x onerror=alert(1)>", env={})
        self.assertNotIn("<img src=x", html)
        self.assertIn("&lt;img", html)
        self.assertIn("<img src=x", text)


class Health(unittest.TestCase):
    RESULT = {"items": [{"label": "Wolne miejsce", "value": "41 GB"}]}

    def test_alert_has_advice_and_command(self):
        alerts = [{"code": "library_space", "level": "crit", "title": "Mało miejsca", "detail": "41 GB"}]
        html, text = mt.health_mail({"kind": "alert", "since": NOW, "alerts": alerts}, self.RESULT, NOW, env=ENV)
        for needle in ("Awaria serwera", "Mało miejsca", "41 GB", "Co zrobić", "df -h", "Otwórz Piterfy", "https://piterfy.example.org/app/"):
            self.assertIn(needle, html)
        self.assertIn("Mało miejsca", text)

    def test_unknown_alert_code_has_no_invented_advice(self):
        self.assertEqual(mt.advice_for({"code": "cos_nowego", "title": "Coś", "detail": ""}), (None, None))

    def test_warn_only_is_a_warning_and_repeat_says_so(self):
        alerts = [{"code": "x", "level": "warn", "title": "Coś", "detail": ""}]
        html, _ = mt.health_mail({"kind": "repeat", "since": NOW - 7200, "alerts": alerts}, self.RESULT, NOW, env=ENV)
        self.assertIn("Ostrzeżenie serwera trwa", html)
        self.assertIn("2 h", html)

    def test_recovered(self):
        html, _ = mt.health_mail({"kind": "recovered", "since": NOW - 5400, "alerts": []}, self.RESULT, NOW, env=ENV)
        self.assertIn("Serwer znów w normie", html)
        self.assertIn("1 h 30 min", html)

    def test_matches_the_plain_message_kinds(self):
        """health_alerts.format_message (Telegram i temat) i szablon obsługują te same rodzaje akcji."""
        alerts = [{"code": "x", "level": "crit", "title": "T", "detail": "d"}]
        for kind in ("alert", "repeat", "recovered"):
            action = {"kind": kind, "since": NOW - 60, "alerts": alerts if kind != "recovered" else []}
            subject, body = health_alerts.format_message(action, self.RESULT, NOW)
            html, text = mt.health_mail(action, self.RESULT, NOW, env=ENV)
            self.assertTrue(subject and body and html and text)

    def test_duration(self):
        self.assertEqual([mt.duration(s) for s in (30, 3600, 5400, 3 * 86400)], ["0 min", "1 h 00 min", "1 h 30 min", "3 dni"])


class Weekly(unittest.TestCase):
    def test_all_sections_of_the_weekly_data_are_in_html_and_text(self):
        html, text = mt.weekly_mail(mail_preview._weekly_data(), env=ENV, now=NOW)
        for needle in ("nowe utwory", "Czego się nauczyłem", "podobni do ulubionych", "Podcasty", "Radio Naukowe", "Top 100 Polska", "Dysk",
                       "ok. 48 dni", "Aktualizacje kontenerów", "navidrome", "0.64.0 → 0.65.1", "ops/update.sh apply"):
            with self.subTest(needle):
                self.assertIn(needle, html)
        self.assertIn("navidrome", text)

    def test_not_ready_state_says_so(self):
        data = weekly.build_weekly({}, __import__("datetime").datetime(2026, 12, 4, 8), disk={"free_gb": 100})
        html, _ = mt.weekly_mail(data, env=ENV, now=NOW)
        self.assertIn("Jeszcze za mało rozstrzygniętych odkryć", html)

    def test_render_html_wrapper(self):
        self.assertIn("cid:piterfy-logo", weekly.render_html(mail_preview._weekly_data()))


class Discovery(unittest.TestCase):
    LINES = mail_preview._report_lines()

    def test_parse_report(self):
        rep = mt.parse_report(self.LINES)
        self.assertEqual(rep["date"], "04.12.2026")
        self.assertEqual([h.split(" (")[0] for h, _ in rep["sections"]][:3], ["Pobrane", "Wciąż w kolejce", "Nie ma w Soulseek"])
        first = rep["sections"][0][1][0]
        self.assertEqual((first["artist"], first["title"]), ("Slowdive", "Sugar for the Pill"))
        self.assertTrue(rep["playlist"])

    def test_html_is_escaped(self):
        html, _ = mt.discovery_mail(self.LINES, env=ENV, now=NOW)
        self.assertNotIn("<script>alert(1)</script>", html)
        self.assertIn("Sugar for the Pill", html)

    def test_low_space_warning_is_visible(self):
        html, _ = mt.discovery_mail(["# Odkrywanie 04.12.2026", "⚠️ Za mało miejsca na dysku."], env=ENV, now=NOW)
        self.assertIn("Za mało miejsca", html)


class Others(unittest.TestCase):
    def test_slskd(self):
        down = mt.slskd_mail(True, 45, "stan: Disconnected", env=ENV, now=NOW)[0]
        self.assertIn("45 min", down)
        self.assertIn("docker logs --tail 50 piterfy-slskd", down)
        self.assertIn("znów połączony", mt.slskd_mail(False, env=ENV, now=NOW)[0])

    def test_run_failed_escapes_the_error(self):
        html, text = mt.run_failed_mail("<b>boom</b>", env=ENV, now=NOW)
        self.assertNotIn("<b>boom</b>", html)
        self.assertIn("boom", text)

    def test_podcasts(self):
        added = mt.podcast_mail("added", {"name": "Radio", "reason": "bo tak"}, env=ENV, now=NOW)[0]
        self.assertIn("Nowy podcast na próbę", added)
        dropped = mt.podcast_mail("dropped", {"name": "Radio"}, "brak odsłuchów", env=ENV, now=NOW)[0]
        self.assertIn("Brak odsłuchów.", dropped)

    def test_dj_block_has_one_rate_button_with_the_link(self):
        link = "https://piterfy.example.org/piterfy-api/connect/dj-feedback?token=t%2F1"
        html, text = mt.dj_block_mail({"title": "Blok", "tracks": [{"artist": "A", "title": "T"}]}, link, env=ENV, now=NOW)
        self.assertIn("token=t%2F1", html)
        self.assertNotIn("choice=", html)                     # GET na linku niczego nie zmienia, ocena zapada na stronie
        self.assertIn(link, text)

    def test_backup(self):
        ok = mt.backup_mail({"ok": True, "size": 1024 ** 3, "files": 10}, env=ENV, now=NOW)[0]
        self.assertIn("Kopia zapasowa zrobiona", ok)
        self.assertIn("1.0 GB", ok)
        bad = mt.backup_mail({"ok": False, "errors": ["brak miejsca"]}, env=ENV, now=NOW)[0]
        self.assertIn("nie powiodła się", bad)
        self.assertIn("brak miejsca", bad)
        mt.backup_mail(None, env=ENV, now=NOW)                # brak pliku stanu nie wywraca szablonu

    def test_containers(self):
        self.assertIn("navidrome", mt.containers_mail([{"name": "navidrome", "current": "1", "latest": "2", "kind": "major"}], env=ENV, now=NOW)[0])
        self.assertIn("aktualne", mt.containers_mail([], env=ENV, now=NOW)[0])

    def test_test_mail_never_prints_a_password(self):
        html, text = mt.test_mail({"host": "smtp.x", "port": "587", "user": "u", "password": "SEKRET"}, env={"MAIL_FROM_NAME": "Piterfy"}, now=NOW)
        self.assertNotIn("SEKRET", html + text)
        self.assertIn("smtp.x:587", html)


if __name__ == "__main__":
    unittest.main()
