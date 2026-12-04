import json
import smtplib
import tempfile
import unittest
import urllib.error
from pathlib import Path

import services_status as ss

NOW = 1_800_000_000.0
ENV = {"LASTFM_API_KEY": "klucz", "TELEGRAM_BOT_TOKEN": "t", "TELEGRAM_CHAT_ID": "1", "DISCOVER_MAIL_TO": "a@b.pl"}


def row(ok=0, fail=0, streak=0, last_ok=None, last_error=None, error=None, code=None):
    return {"ok": ok, "fail": fail, "streak": streak, "last_ok_at": last_ok, "last_error_at": last_error, "last_error": error,
            "error_code": code}


def build(rows=None, api=None, env=None, blocked=0.0, voice=None, feeds=None):
    return {s["id"]: s for s in ss.build({"rows": rows or {}, "api": api or {}, "env": ENV if env is None else env,
                                          "lastfm_blocked_until": blocked, "voice": voice, "feeds": feeds}, NOW)}


class Record(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)

    def test_counts_success_and_failure_with_streak(self):
        ss.record("telegram", True, now=NOW)
        ss.record("telegram", False, "HTTP 401 Unauthorized", code=401, now=NOW + 1)
        ss.record("telegram", False, "HTTP 401 Unauthorized", code=401, now=NOW + 2)
        r = ss.snapshot()["telegram"]
        self.assertEqual((r["ok"], r["fail"], r["streak"], r["error_code"]), (1, 2, 2, 401))
        ss.record("telegram", True, now=NOW + 3)
        r = ss.snapshot()["telegram"]
        self.assertEqual((r["streak"], r["error_code"], r["last_ok_at"]), (0, None, NOW + 3))

    def test_code_of_reads_http_smtp_and_quota(self):
        err = urllib.error.HTTPError("u", 403, "Forbidden", {}, None)
        self.assertEqual(ss.code_of(err), 403)
        self.assertEqual(ss.code_of(smtplib.SMTPAuthenticationError(535, b"bad")), 535)
        self.assertEqual(ss.code_of("Last.fm artist.getSimilar: HTTP Error 403: Forbidden"), 403)
        self.assertEqual(ss.code_of("MyMemory: quotaFinished"), 429)
        self.assertIsNone(ss.code_of("timeout"))

    def test_record_never_raises(self):
        ss.record(None, True)
        ss.record("x", False, object())      # dziwny „błąd” nie psuje cudzego kodu

    def test_error_text_is_truncated(self):
        ss.record("mail", False, "x" * 500, now=NOW)
        self.assertEqual(len(ss.snapshot()["mail"]["last_error"]), 160)


class Storage(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def test_round_trip_and_restore_after_restart(self):
        ss.record("navidrome", False, "boom", code=500, now=NOW)
        self.assertTrue(ss.flush(self.tmp.name, NOW, force=True))
        ss.reset()
        saved = ss.load(self.tmp.name)
        self.assertEqual(saved["navidrome"]["fail"], 1)
        ss.restore(saved)
        self.assertEqual(ss.snapshot()["navidrome"]["last_error"], "boom")

    def test_restore_does_not_overwrite_live_rows(self):
        ss.record("mail", True, now=NOW)
        ss.restore({"mail": row(ok=9, fail=9, streak=9)})
        self.assertEqual(ss.snapshot()["mail"]["ok"], 1)

    def test_flush_is_throttled_but_state_change_forces_a_write(self):
        ss.record("mail", True, now=NOW)
        self.assertTrue(ss.flush(self.tmp.name, NOW))                       # zmiana stanu → zapis
        ss.record("mail", True, now=NOW + 1)
        self.assertFalse(ss.flush(self.tmp.name, NOW + 2))                  # ten sam stan i < FLUSH_S → brak zapisu
        self.assertTrue(ss.flush(self.tmp.name, NOW + ss.FLUSH_S + 1))      # po FLUSH_S zapis
        ss.record("mail", False, "x", now=NOW + ss.FLUSH_S + 2)
        self.assertTrue(ss.flush(self.tmp.name, NOW + ss.FLUSH_S + 3))      # zmiana ok → błąd

    def test_nothing_is_written_when_there_is_nothing_to_write(self):
        self.assertFalse(ss.flush(self.tmp.name, NOW, force=True))
        self.assertFalse((Path(self.tmp.name) / ss.NAME).exists())

    def test_write_is_atomic_and_load_survives_garbage(self):
        ss.save(self.tmp.name, {"a": row(ok=1)}, NOW)
        self.assertFalse(any(p.name.endswith(".tmp") for p in Path(self.tmp.name).iterdir()))
        (Path(self.tmp.name) / ss.NAME).write_text("{nie json", encoding="utf-8")
        self.assertEqual(ss.load(self.tmp.name), {})

    def test_unwritable_directory_is_ignored(self):
        self.assertFalse(ss.save("/nie/ma/takiego/katalogu", {"a": row()}, NOW))


class Build(unittest.TestCase):
    def test_unconfigured_services_are_not_listed(self):
        ids = build(env={})
        self.assertNotIn("lastfm", ids)
        self.assertNotIn("telegram", ids)
        self.assertNotIn("mail", ids)
        self.assertNotIn("tr_libretranslate", ids)
        self.assertNotIn("tr_ollama", ids)
        self.assertIn("tr_mymemory", ids)          # MyMemory jest domyślnie włączony
        self.assertIn("navidrome", ids)

    def test_mymemory_can_be_switched_off(self):
        self.assertNotIn("tr_mymemory", build(env={"TRANSLATE_MYMEMORY": "0"}))

    def test_voice_and_feeds_need_data(self):
        ids = build()
        self.assertNotIn("edge_tts", ids)
        self.assertNotIn("podcast_feeds", ids)
        ids = build(voice=row(ok=2), feeds=row(ok=1))
        self.assertEqual(ids["edge_tts"]["state"], "ok")
        self.assertEqual(ids["podcast_feeds"]["state"], "ok")

    def test_configured_service_without_calls_is_unknown(self):
        self.assertEqual(build()["telegram"]["state"], "unknown")

    def test_streak_below_the_threshold_stays_ok(self):
        s = build({"telegram": row(ok=5, fail=1, streak=1, last_error=NOW, error="x")})["telegram"]
        self.assertEqual(s["state"], "ok")

    def test_failure_streak_warns_and_carries_details(self):
        s = build({"navidrome": row(fail=3, streak=3, last_error=NOW - 60, error="Navidrome ping: boom", code=500)})["navidrome"]
        self.assertEqual((s["state"], s["streak"], s["error_code"]), ("crit", 3, 500))      # niezbędna, bez zamiennika → crit
        self.assertEqual(s["last_error"], "Navidrome ping: boom")
        self.assertFalse(s["using_fallback"])

    def test_denied_key_warns_after_two_in_a_row_and_gives_instruction(self):
        s = build({"telegram": row(fail=2, streak=2, last_error=NOW, error="HTTP 401 Unauthorized", code=401),
                   "mail": row(ok=3, last_ok=NOW)})["telegram"]
        self.assertEqual(s["state"], "warn")
        self.assertTrue(s["using_fallback"])                    # poczta działa
        self.assertEqual(s["fallback"], "poczta")
        self.assertIn("TELEGRAM_BOT_TOKEN", s["hint"])
        self.assertIn("docker compose up -d --no-deps piterfy-discover", s["hint"])

    def test_telegram_failing_while_mail_also_fails_is_not_a_fallback(self):
        ids = build({"telegram": row(fail=2, streak=2, error="x", code=500), "mail": row(fail=2, streak=2, error="y")})
        self.assertFalse(ids["telegram"]["using_fallback"])
        self.assertFalse(ids["mail"]["using_fallback"])

    def test_lastfm_forbidden_means_fallback_to_deezer(self):
        api = {"lastfm": {"ok": 0, "fail": 3, "streak": 3, "last_error": "artist.getSimilar: HTTP Error 403: Forbidden",
                          "last_error_at": NOW, "last_ok_at": None},
               "deezer": {"ok": 10, "fail": 0, "streak": 0, "last_error": None, "last_error_at": None, "last_ok_at": NOW}}
        s = build(api=api)["lastfm"]
        self.assertEqual((s["state"], s["using_fallback"], s["fallback"], s["error_code"]), ("warn", True, "Deezer", 403))
        self.assertIn("LASTFM_API_KEY", s["hint"])

    def test_lastfm_pause_after_denial_counts_as_fallback(self):
        api = {"lastfm": {"ok": 4, "fail": 0, "streak": 0, "last_ok_at": NOW - 7200}}
        s = build(api=api, blocked=NOW + 3600)["lastfm"]
        self.assertEqual((s["state"], s["using_fallback"]), ("warn", True))
        s = build(api=api, blocked=NOW - 1)["lastfm"]               # pauza minęła
        self.assertEqual(s["state"], "ok")

    def test_lastfm_and_deezer_both_down_is_critical(self):
        down = {"ok": 0, "fail": 6, "streak": 6, "last_error": "timeout", "last_error_at": NOW, "last_ok_at": None}
        ids = build(api={"lastfm": dict(down), "deezer": dict(down)})
        self.assertEqual(ids["lastfm"]["state"], "crit")

    def test_translation_backend_failing_while_another_works_uses_it_as_fallback(self):
        env = dict(ENV, LIBRETRANSLATE_URL="http://lt")
        ids = build({"tr_libretranslate": row(fail=3, streak=3, error="refused", last_error=NOW),
                     "tr_mymemory": row(ok=4, last_ok=NOW)}, env=env)
        self.assertEqual(ids["tr_libretranslate"]["state"], "warn")
        self.assertTrue(ids["tr_libretranslate"]["using_fallback"])
        self.assertEqual(ids["tr_mymemory"]["state"], "ok")

    def test_mymemory_quota_gets_a_hint(self):
        ids = build({"tr_mymemory": row(fail=3, streak=3, error="MyMemory: quotaFinished", last_error=NOW, code=429)})
        self.assertIn("LIBRETRANSLATE_URL", ids["tr_mymemory"]["hint"])

    def test_voice_failures_fall_back_to_music_only(self):
        s = build(voice=row(fail=3, streak=3, error="Command died", last_error=NOW))["edge_tts"]
        self.assertEqual((s["state"], s["using_fallback"], s["fallback"]), ("warn", True, "muzyka bez zapowiedzi"))

    def test_public_fields_match_the_documented_contract(self):
        s = build({"navidrome": row(ok=1, last_ok=NOW)})["navidrome"]
        for key in ("id", "name", "role", "state", "last_ok", "last_error", "error_code", "streak", "fallback", "using_fallback"):
            self.assertIn(key, s)


class Evaluate(unittest.TestCase):
    def alerts(self, **kwargs):
        services = list(build(**kwargs).values())
        return ss.evaluate(services, NOW)

    def test_summary_item_counts_states(self):
        items, alerts = self.alerts(rows={"navidrome": row(ok=3, last_ok=NOW)})
        self.assertEqual(items[0]["label"], "Usługi zewnętrzne")
        self.assertEqual(items[0]["level"], "ok")
        self.assertEqual(alerts, [])

    def test_blocked_telegram_token_alerts_with_instruction_and_is_quiet(self):
        _, alerts = self.alerts(rows={"telegram": row(fail=2, streak=2, last_error=NOW, error="HTTP 401 Unauthorized", code=401),
                                       "mail": row(ok=1, last_ok=NOW)})
        (alert,) = alerts
        self.assertEqual((alert["level"], alert["code"], alert["quiet"]), ("warn", "service_telegram_denied", True))
        self.assertIn("HTTP 401", alert["title"])
        self.assertIn("Popraw TELEGRAM_BOT_TOKEN w .env, potem docker compose up -d --no-deps piterfy-discover.", alert["detail"])
        self.assertIn("poczta", alert["detail"])      # skąd się dowiemy: kanał zastępczy

    def test_smtp_auth_failure_is_a_denied_key(self):
        _, alerts = self.alerts(rows={"mail": row(fail=2, streak=2, last_error=NOW, error="(535, b'bad')", code=535),
                                       "telegram": row(ok=1, last_ok=NOW)})
        self.assertEqual(alerts[0]["code"], "service_mail_denied")
        self.assertIn("SMTP_PASSWORD", alerts[0]["detail"])

    def test_navidrome_down_is_critical_and_not_quiet(self):
        _, alerts = self.alerts(rows={"navidrome": row(fail=4, streak=4, last_error=NOW, error="Connection refused", code=None)})
        (alert,) = alerts
        self.assertEqual((alert["level"], alert["code"], alert["quiet"]), ("crit", "service_navidrome_down", False))
        self.assertIn("Connection refused", alert["detail"])

    def test_navidrome_wrong_password_names_the_key(self):
        _, alerts = self.alerts(rows={"navidrome": row(fail=2, streak=2, last_error=NOW, error="ping: Wrong username or password", code=40)})
        self.assertEqual(alerts[0]["code"], "service_navidrome_denied")
        self.assertEqual(alerts[0]["level"], "crit")

    def test_lastfm_deezer_and_slskd_have_no_alerts_from_this_module(self):
        api = {"lastfm": {"ok": 0, "fail": 5, "streak": 5, "last_error": "HTTP Error 403: Forbidden", "last_error_at": NOW},
               "deezer": {"ok": 0, "fail": 5, "streak": 5, "last_error": "timeout", "last_error_at": NOW}}
        _, alerts = self.alerts(rows={"slskd": row(fail=3, streak=3, error="slskd nie odpowiada")}, api=api)
        self.assertEqual([a for a in alerts if a["code"].startswith(("service_lastfm", "service_deezer", "service_slskd"))], [])

    def test_all_translation_engines_down_alerts_once(self):
        env = dict(ENV, LIBRETRANSLATE_URL="http://lt")
        _, alerts = self.alerts(rows={"tr_libretranslate": row(fail=3, streak=3, error="x"), "tr_mymemory": row(fail=3, streak=3, error="y")},
                                env=env)
        self.assertEqual([a["code"] for a in alerts], ["services_translate_down"])
        self.assertTrue(alerts[0]["quiet"])

    def test_one_translation_engine_down_is_only_a_row_state(self):
        env = dict(ENV, LIBRETRANSLATE_URL="http://lt")
        items, alerts = self.alerts(rows={"tr_libretranslate": row(fail=3, streak=3, error="x"), "tr_mymemory": row(ok=2)}, env=env)
        self.assertEqual(alerts, [])
        self.assertEqual(items[0]["level"], "warn")

    def test_both_alert_channels_down_is_critical(self):
        _, alerts = self.alerts(rows={"telegram": row(fail=2, streak=2, error="a", code=500), "mail": row(fail=2, streak=2, error="b")})
        codes = {a["code"]: a for a in alerts}
        self.assertEqual(codes["services_alert_channels"]["level"], "crit")

    def test_voice_failure_warns_quietly(self):
        _, alerts = self.alerts(voice=row(fail=4, streak=4, error="timeout", last_error=NOW))
        (alert,) = alerts
        self.assertEqual((alert["level"], alert["code"], alert["quiet"]), ("warn", "service_edge_tts_errors", True))
        self.assertIn("muzyka bez zapowiedzi", alert["detail"])

    def test_no_services_no_output(self):
        self.assertEqual(ss.evaluate([], NOW), ([], []))


class Read(unittest.TestCase):
    def setUp(self):
        ss.reset()
        self.addCleanup(ss.reset)
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def test_live_rows_win_over_saved_rows(self):
        ss.save(self.tmp.name, {"mail": row(ok=1, fail=5, streak=5)}, NOW)
        ss.record("mail", True, now=NOW)
        rows = ss.read(self.tmp.name, ENV)["rows"]
        self.assertEqual(rows["mail"]["streak"], 0)

    def test_reads_voice_and_lastfm_pause_from_background(self):
        background = {"dj": {"voice": row(ok=2, last_ok=NOW)},
                      "lastfm": [{"source": "discover", "blocked_until": NOW + 100}, {"source": "dj", "blocked_until": NOW + 500}]}
        r = ss.read(self.tmp.name, ENV, background=background)
        self.assertEqual(r["voice"]["ok"], 2)
        self.assertEqual(r["lastfm_blocked_until"], NOW + 500)

    def test_broken_background_is_ignored(self):
        r = ss.read(self.tmp.name, ENV, background={"dj": "x", "lastfm": [None, {"blocked_until": "abc"}]})
        self.assertIsNone(r["voice"])
        self.assertEqual(r["lastfm_blocked_until"], 0.0)

    def test_saved_file_is_valid_json(self):
        ss.record("mail", True, now=NOW)
        ss.flush(self.tmp.name, NOW, force=True)
        data = json.loads((Path(self.tmp.name) / ss.NAME).read_text(encoding="utf-8"))
        self.assertIn("mail", data["services"])


if __name__ == "__main__":
    unittest.main()
