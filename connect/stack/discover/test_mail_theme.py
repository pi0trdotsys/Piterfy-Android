"""Testy szablonu maili: bezpieczeństwo (escape, adresy), logo, limity rozmiaru, wersja tekstowa, tryb ciemny i telefon."""
import re
import unittest
from pathlib import Path

import mail_logo
import mail_theme as t


def render(blocks, **kw):
    return t.render("test", kw.pop("title", "Tytuł"), kw.pop("preheader", "Zajawka"), blocks, **kw)


class Logo(unittest.TestCase):
    def test_embedded_logo_is_the_repo_icon(self):
        repo = Path(__file__).resolve().parents[2] / "web" / "icon-192.png"
        if repo.is_file():
            self.assertEqual(mail_logo.logo_png(), repo.read_bytes())
        self.assertTrue(mail_logo.logo_png().startswith(b"\x89PNG"))

    def test_html_references_logo_by_cid_only(self):
        html, _ = render([t.b_para("x")])
        self.assertIn(f"cid:{mail_logo.LOGO_CID}", html)
        self.assertNotRegex(html, r'src="https?://')        # żadnych obrazków z sieci (blokowane i śledzące)


class Safety(unittest.TestCase):
    def test_dynamic_text_is_escaped_everywhere(self):
        evil = "<script>alert(1)</script>"
        blocks = [t.b_section(evil), t.b_para(evil), t.b_bullets([evil]), t.b_kv([(evil, evil)]), t.b_stats([{"value": evil, "label": evil}]),
                  t.b_alerts([{"level": "crit", "title": evil, "detail": evil, "advice": evil, "command": evil}]),
                  t.b_bars([{"label": evil, "value": 1, "max": 2, "caption": evil}]), t.b_callout(evil, "warn", evil), t.b_code(evil),
                  t.b_tracks([{"title": evil, "artist": evil, "note": evil}])]
        html, text = render(blocks, title=evil, preheader=evil, subtitle=evil, label=evil, footer_note=evil)
        self.assertNotIn("<script>", html)
        self.assertIn("&lt;script&gt;", html)
        self.assertIn("<script>", text)                     # tekst jest zwykłym tekstem: bez encji

    def test_button_urls_are_restricted_to_http(self):
        html, _ = render([t.b_buttons([("Zły", "javascript:alert(1)", "primary"), ("Dobry", "https://x.example/a?b=1&c=2", "secondary")])])
        self.assertNotIn("javascript:", html)
        self.assertIn("https://x.example/a?b=1&amp;c=2", html)

    def test_cta_with_bad_scheme_is_dropped(self):
        html, _ = render([t.b_para("x")], cta=("Klik", "javascript:alert(1)"))
        self.assertNotIn("javascript:", html)

    def test_safe_url(self):
        self.assertEqual(t.safe_url("https://a.b/c"), "https://a.b/c")
        self.assertEqual(t.safe_url("ftp://a.b"), "")
        self.assertEqual(t.safe_url(""), "")


class Layout(unittest.TestCase):
    def test_has_mobile_and_dark_mode_rules_and_preheader(self):
        html, _ = render([t.b_para("x")], preheader="Ukryta zajawka")
        self.assertIn("prefers-color-scheme:dark", html)
        self.assertIn("max-width", html)
        self.assertIn("Ukryta zajawka", html)
        self.assertIn('lang="pl"', html)
        self.assertIn('name="color-scheme"', html)

    def test_level_changes_the_header_colour(self):
        self.assertNotEqual(render([t.b_para("x")], level="ok")[0], render([t.b_para("x")], level="crit")[0])

    def test_text_version_is_readable(self):
        _, text = render([t.b_section("Sekcja"), t.b_para("Akapit"), t.b_bullets(["a", "b"]), t.b_kv([("Klucz", "Wartość")]),
                          t.b_code("df -h"), t.b_tracks([{"title": "Utwór", "artist": "Wykonawca"}], numbered=True)],
                         title="Nagłówek", cta=("Otwórz", "https://x.example/app/"))
        for needle in ("Nagłówek", "SEKCJA", "Akapit", "• a", "Klucz", "Wartość", "df -h", "Utwór", "Wykonawca", "https://x.example/app/"):
            self.assertIn(needle, text)
        self.assertNotRegex(text, r"<[a-z]+[ >]")           # żadnych znaczników w części tekstowej

    def test_empty_blocks_still_render(self):
        html, text = render([])
        self.assertIn("Tytuł", html)
        self.assertIn("Tytuł", text)


class Limits(unittest.TestCase):
    def test_huge_lists_are_shortened_below_the_gmail_clip(self):
        rows = [(f"Pozycja {i}", "x" * 80) for i in range(3000)]
        tracks = [{"title": f"Utwór {i}", "artist": "Ktoś", "note": "powód " * 10} for i in range(3000)]
        html, text = render([t.b_kv(rows), t.b_tracks(tracks), t.b_bullets([f"punkt {i}" for i in range(3000)])])
        self.assertLessEqual(len(html.encode("utf-8")), t.MAX_HTML)
        self.assertRegex(html + text, r"\+\s*\d+")           # „+ N więcej”

    def test_plural(self):
        self.assertEqual([t.plural(n, "a", "b", "c") for n in (1, 2, 5, 12, 22)], ["a", "b", "c", "c", "b"])

    def test_multiline_escapes_and_breaks(self):
        out = str(t.multiline("a<b\nc"))
        self.assertIn("a&lt;b", out)
        self.assertIn("<br", out)


class Bars(unittest.TestCase):
    def test_bar_width_is_clamped(self):
        html, _ = render([t.b_bars([{"label": "a", "value": 999, "max": 1}, {"label": "b", "value": -5, "max": 1}, {"label": "c", "value": 1, "max": 0}])])
        widths = [int(w) for w in re.findall(r"width:(\d+)%", html)]
        self.assertTrue(all(0 <= w <= 100 for w in widths), widths)


if __name__ == "__main__":
    unittest.main()
