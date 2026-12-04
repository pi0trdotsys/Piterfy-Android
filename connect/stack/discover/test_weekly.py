import json
import tempfile
import unittest
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

import discovery_learn
import weekly

NOW = datetime(2026, 11, 30, 8, 0, tzinfo=timezone.utc)      # poniedziałek
TODAY = NOW.date()
artist_key = discovery_learn.default_artist_key


def day(n):
    return (TODAY - timedelta(days=n)).isoformat()


def entry(artist, title, via="Wzór", days=2, status="done", pool="new", **extra):
    base = {"artist": artist, "title": title, "status": status, "via": via, "pool": pool, "date": day(days)}
    base.update(extra)
    return base


def history(*entries):
    return {f"{e['artist']}|{e['title']}": e for e in entries}


def learned_history():
    """40 polubionych ze wzoru „Taco Hemingway” i 40 odrzuconych ze wzoru „Inny wzór”, wszystko dojrzałe (60 dni)."""
    rows = {}
    for i in range(40):
        rows[f"g{i}"] = entry(f"Dobry{i}", f"T{i}", via="Taco Hemingway", days=60, verdict="liked")
        rows[f"b{i}"] = entry(f"Zly{i}", f"U{i}", via="Inny wzór", days=60, verdict="disliked")
    return rows


def tags_for():
    tags = {}
    for i in range(40):
        tags[artist_key(f"Dobry{i}")] = {"tags": {"pop rap": 90}}
        tags[artist_key(f"Zly{i}")] = {"tags": {"metal": 90}}
    return tags


class Discoveries(unittest.TestCase):
    def test_window_counts_without_snapshot(self):
        state = {"history": history(
            entry("A", "1", days=1), entry("B", "2", days=6, verdict="liked"), entry("C", "3", days=7),              # 7 dni temu: poza oknem
            entry("D", "4", days=3, status="trashed"), entry("E", "5", days=0, status="pending"),
            entry("F", "6", days=2, status="notfound"), entry("G", "7", days=2, chart="Top 100 Polska"))}
        d = weekly.week_discoveries(state, TODAY)
        self.assertEqual(d, {"added": 4, "liked": 1, "trashed": 1, "pending": 1})

    def test_snapshot_gives_decisions_of_the_week(self):
        state = {"history": history(entry("A", "1", days=40, verdict="liked"), entry("B", "2", days=40, verdict="liked"),
                                    entry("C", "3", days=40, verdict="liked"), entry("D", "4", days=40, status="trashed"),
                                    entry("E", "5", days=1)),
                 "weekly_snapshot": {"at": day(7) + "T08:00:00", "liked": 1, "trashed": 0, "dropped": 0}}
        d = weekly.week_discoveries(state, TODAY)
        self.assertEqual((d["added"], d["liked"], d["trashed"]), (1, 2, 1))

    def test_old_or_inconsistent_snapshot_is_ignored(self):
        h = history(entry("A", "1", days=1, verdict="liked"))
        old = {"history": h, "weekly_snapshot": {"at": day(30) + "T08:00:00", "liked": 0, "trashed": 0}}
        self.assertEqual(weekly.week_discoveries(old, TODAY)["liked"], 1)
        bigger = {"history": h, "weekly_snapshot": {"at": day(7) + "T08:00:00", "liked": 5, "trashed": 0}}   # suma zmalała: nie ufamy
        self.assertEqual(weekly.week_discoveries(bigger, TODAY)["liked"], 1)
        junk = {"history": h, "weekly_snapshot": "x"}
        self.assertEqual(weekly.week_discoveries(junk, TODAY)["liked"], 1)

    def test_empty_and_broken_state(self):
        self.assertEqual(weekly.week_discoveries({}, TODAY), {"added": 0, "liked": 0, "trashed": 0, "pending": 0})
        self.assertEqual(weekly.week_discoveries({"history": [1, 2]}, TODAY)["added"], 0)
        self.assertEqual(weekly.week_discoveries({"history": {"a": "x", "b": {"date": "zła"}}}, TODAY)["added"], 0)

    def test_snapshot_function_counts_discoveries_only(self):
        state = {"history": history(entry("A", "1", verdict="liked"), entry("B", "2", status="trashed"),
                                    entry("C", "3", verdict="liked", chart="Top"))}
        snap = weekly.snapshot(state, NOW, {"names": ["a", "b"]})
        self.assertEqual((snap["liked"], snap["trashed"], snap["dropped"]), (1, 1, 2))
        self.assertTrue(snap["at"].startswith("2026-11-30T08:00:00"))


class Learned(unittest.TestCase):
    def state(self):
        h = learned_history()
        h["x"] = entry("Nowy", "Utwór", via="Taco Hemingway", days=1)
        return {"history": h, "artist_tags": tags_for()}

    def test_top_and_weak_sources_and_tags(self):
        out = weekly.build_weekly(self.state(), NOW, artist_key=artist_key)["learned"]
        self.assertEqual(out["top_sources"][0]["name"], "Taco Hemingway")        # czytelny zapis z historii, nie klucz
        self.assertGreater(out["top_sources"][0]["factor"], 1.2)
        self.assertEqual(out["weak_sources"][0]["name"], "Inny wzór")
        self.assertLess(out["weak_sources"][0]["factor"], 0.8)
        self.assertEqual(out["top_tags"][0]["name"], "pop rap")
        self.assertEqual(out["weak_tags"][0]["name"], "metal")
        self.assertEqual(out["mature"], 80)
        self.assertEqual(out["familiar_share"], 0.3)
        self.assertLessEqual(len(out["top_sources"]), 3)

    def test_not_ready_gives_empty_lists_but_counts(self):
        state = {"history": history(entry("A", "1", days=60, verdict="liked"))}
        out = weekly.build_weekly(state, NOW)["learned"]
        self.assertEqual((out["top_sources"], out["weak_sources"], out["top_tags"], out["weak_tags"]), ([], [], [], []))
        self.assertEqual(out["mature"], 1)

    def test_accepts_a_prebuilt_learner(self):
        state = self.state()
        learner = discovery_learn.build(state["history"], state["artist_tags"], TODAY, artist_key)
        self.assertEqual(weekly.build_weekly(state, NOW, learner=learner)["learned"]["top_sources"][0]["name"], "Taco Hemingway")


class Podcasts(unittest.TestCase):
    def test_trials_days_left_and_counts(self):
        auto = {"shows": [{"name": "Easy Dutch", "status": "trial", "added": (NOW - timedelta(days=12)).isoformat()},
                          {"name": "Slow", "status": "trial", "added": (NOW - timedelta(days=40)).isoformat()},
                          {"name": "Stały", "status": "kept"}, {"status": "trial"}, "śmieć"]}
        out = weekly.podcasts_of(auto, {"names": ["a", "b", "c"]}, None, TODAY, 21)
        self.assertEqual([(t["name"], t["days_left"]) for t in out["trials"]], [("Easy Dutch", 9), ("Slow", 0)])
        self.assertEqual((out["kept"], out["dropped"]), (1, 3))

    def test_dropped_is_a_delta_with_a_snapshot(self):
        out = weekly.podcasts_of({}, {"names": ["a", "b", "c"]}, {"dropped": 2}, TODAY, 21)
        self.assertEqual(out["dropped"], 1)

    def test_missing_files(self):
        self.assertEqual(weekly.podcasts_of(None, None, None, TODAY, 21), {"trials": [], "kept": 0, "dropped": 0})

    def test_load_files_survive_corruption(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "a.json").write_text("{zepsute", encoding="utf-8")
            auto, block = weekly.load_podcast_files(Path(tmp) / "a.json", Path(tmp) / "brak.json")
            self.assertEqual((auto, block), ({"shows": []}, {"urls": [], "names": []}))


class ChartAndDisk(unittest.TestCase):
    def test_chart_progress_and_weekly_additions(self):
        state = {"charts": {"Top 100 Polska": {"matched": 178, "total": 1000}, "Mała": {"matched": 5, "total": 50},
                            "Skasowana": {"total": 9999, "removed": True}},
                 "history": history(entry("A", "1", days=1, chart="Top 100 Polska"), entry("B", "2", days=3, chart="Top 100 Polska", status="pending"),
                                    entry("C", "3", days=9, chart="Top 100 Polska"), entry("D", "4", days=1, chart="Top 100 Polska", status="notfound"),
                                    entry("E", "5", days=1, chart="Mała"))}
        self.assertEqual(weekly.chart_of(state, TODAY), {"name": "Top 100 Polska", "matched": 178, "total": 1000, "added_week": 2})

    def test_no_charts_is_null(self):
        self.assertIsNone(weekly.chart_of({}, TODAY))
        self.assertIsNone(weekly.chart_of({"charts": {"X": {"matched": 1}}}, TODAY))

    def test_disk_from_bytes_or_gb(self):
        self.assertEqual(weekly.disk_of({}, {"free": 165 * 1024 ** 3, "total": 1})["free_gb"], 165.0)
        self.assertEqual(weekly.disk_of({}, {"free_gb": 12.34})["free_gb"], 12.3)
        self.assertEqual(weekly.disk_of({}, None), {"free_gb": None, "forecast_days": None})

    def test_forecast_is_read_defensively(self):
        for raw, expected in ((240, 240), ({"forecast_days": 30}, 30), ({"days_left": 12.7}, 12), ({"x": 1}, None), (None, None),
                              ("tekst", None), (-5, None), (True, None), ({"days": "ok"}, None)):
            self.assertEqual(weekly.forecast_days(raw), expected, raw)
        self.assertEqual(weekly.disk_of({"disk_forecast": {"days": 40}}, {"free_gb": 1})["forecast_days"], 40)
        # rekord zapisywany przez budżet dysku (diskbudget.py → disk-budget.json) ma klucz `days_until_full`
        self.assertEqual(weekly.disk_of({"disk_forecast": {"state": "growing", "days_until_full": 47.6}}, {"free_gb": 1})["forecast_days"], 47)
        self.assertIsNone(weekly.disk_of({"disk_forecast": {"state": "stable", "days_until_full": None}}, {"free_gb": 1})["forecast_days"])


class ContainerUpdates(unittest.TestCase):
    def build(self, check):
        return weekly.build_weekly({"containers_check": check} if check is not None else {}, NOW, disk={"free_gb": 100})

    def test_key_is_absent_until_containers_were_checked(self):
        self.assertNotIn("updates", self.build(None))
        self.assertNotIn("updates", self.build({}))
        self.assertNotIn("updates", self.build({"checked": "2026-11-29", "updates": "źle"}))

    def test_up_to_date_is_an_empty_list(self):
        data = self.build({"checked": "2026-11-29T00:00+00:00", "updates": []})
        self.assertEqual(data["updates"], [])
        self.assertIn("Wszystkie kontenery są aktualne.", weekly.render_text(data))

    def test_updates_are_listed_with_the_command_and_garbage_is_dropped(self):
        rows = [{"name": "navidrome", "current": "0.64.0", "latest": "0.65.1", "kind": "minor", "image": "x"},
                {"name": "slskd", "current": "0.26.0", "latest": "nowy obraz", "kind": "digest"}, None, {"kind": "patch"}]
        data = self.build({"checked": "2026-11-29T00:00+00:00", "updates": rows})
        self.assertEqual(data["updates"], [{"name": "navidrome", "current": "0.64.0", "latest": "0.65.1", "kind": "minor"},
                                           {"name": "slskd", "current": "0.26.0", "latest": "nowy obraz", "kind": "digest"}])
        text = weekly.render_text(data)
        self.assertIn("navidrome: 0.64.0 → 0.65.1", text)
        self.assertIn("slskd: dostępny nowy obraz", text)
        self.assertIn("update.sh apply", text)
        json.dumps(data)

    def test_html_mentions_the_section(self):
        data = self.build({"checked": "2026-11-29T00:00+00:00", "updates": [{"name": "caddy", "current": "2.11.4", "latest": "2.11.5", "kind": "patch"}]})
        self.assertIn("Aktualizacje kontenerów", weekly.render_html(data))


class Shape(unittest.TestCase):
    def test_contract_keys_and_json(self):
        data = weekly.build_weekly({}, NOW, disk={"free_gb": 100})
        self.assertEqual(set(data), {"generated", "period_days", "discoveries", "learned", "podcasts", "chart", "disk"})
        self.assertEqual(data["period_days"], 7)
        self.assertEqual(set(data["discoveries"]), {"added", "liked", "trashed", "pending"})
        self.assertEqual(set(data["learned"]), {"top_sources", "weak_sources", "top_tags", "weak_tags", "familiar_share", "mature"})
        self.assertEqual(set(data["podcasts"]), {"trials", "kept", "dropped"})
        self.assertEqual(set(data["disk"]), {"free_gb", "forecast_days"})
        self.assertTrue(data["generated"].startswith("2026-11-30T08:00"))
        json.dumps(data)

    def test_garbage_state_never_raises(self):
        for state in (None, [], "x", {"history": None, "charts": [], "games": 5, "artist_tags": "x", "weekly_snapshot": []}):
            weekly.build_weekly(state, NOW)

    def test_naive_datetime_and_date_are_accepted(self):
        self.assertEqual(weekly.build_weekly({}, datetime(2026, 11, 30, 8, 0))["period_days"], 7)
        self.assertTrue(weekly.build_weekly({}, date(2026, 11, 30))["generated"].startswith("2026-11-30"))


class Rendering(unittest.TestCase):
    def data(self):
        state = {"history": {**learned_history(), "x": entry("Nowy", "Utwór", via="Taco Hemingway", days=1, verdict="liked")},
                 "artist_tags": tags_for(), "charts": {"Top 100 Polska": {"matched": 178, "total": 1000}},
                 "disk_forecast": {"forecast_days": 21}}
        auto = {"shows": [{"name": "Easy Dutch", "status": "trial", "added": (NOW - timedelta(days=12)).isoformat()}]}
        return weekly.build_weekly(state, NOW, disk={"free_gb": 165.7}, auto=auto, artist_key=artist_key)

    def test_text_has_every_section(self):
        text = weekly.render_text(self.data())
        for part in ("Odkrycia", "Czego się nauczyłem", "Wzory, które trafiają: Taco Hemingway ×", "Gatunki, które pasują: pop rap",
                     "Podcasty", "Easy Dutch (jeszcze 9 dni)", "Top 100 Polska", "W bibliotece 178 z 1000", "Wolne miejsce: 165.7 GB",
                     "pełny za ok. 21 dni"):
            self.assertIn(part, text)

    def test_subject_uses_polish_plurals(self):
        data = self.data()
        data["discoveries"].update(added=1, liked=1)
        self.assertIn("1 nowy utwór, 1 polubiony", weekly.subject(data))
        data["discoveries"].update(added=3, liked=2)
        self.assertIn("3 nowe utwory, 2 polubione", weekly.subject(data))
        data["discoveries"].update(added=12, liked=5)
        self.assertIn("12 nowych utworów, 5 polubionych", weekly.subject(data))

    def test_not_ready_text_says_so(self):
        text = weekly.render_text(weekly.build_weekly({}, NOW))
        self.assertIn("Jeszcze za mało rozstrzygniętych odkryć", text)
        self.assertNotIn("Dysk", text)                       # bez miejsca i prognozy nie ma sekcji

    def test_html_is_escaped(self):
        data = self.data()
        data["learned"]["top_sources"][0]["name"] = "<script>alert(1)</script>"
        html = weekly.render_html(data)
        self.assertNotIn("<script>", html)
        self.assertIn("&lt;script&gt;", html)
        self.assertIn("cid:piterfy-logo", html)

    def test_polish_plural_rules(self):
        self.assertEqual([weekly.plural(n, "a", "b", "c") for n in (0, 1, 2, 4, 5, 11, 12, 14, 22, 25)],
                         ["c", "a", "b", "b", "c", "c", "c", "c", "b", "c"])


class Schedule(unittest.TestCase):
    def test_monday_morning(self):
        self.assertEqual(weekly.due(datetime(2026, 11, 30, 7, 59), "", 1, 8)[0], False)
        due, key = weekly.due(datetime(2026, 11, 30, 8, 0), "", 1, 8)
        self.assertEqual((due, key), (True, "2026-W49"))

    def test_once_per_week_and_catch_up(self):
        self.assertFalse(weekly.due(datetime(2026, 11, 30, 9, 0), "2026-W49", 1, 8)[0])
        self.assertTrue(weekly.due(datetime(2026, 12, 2, 9, 0), "", 1, 8)[0])           # serwer spał w poniedziałek: środa też się liczy
        self.assertTrue(weekly.due(datetime(2026, 12, 7, 8, 5), "2026-W49", 1, 8)[0])   # nowy tydzień
        self.assertFalse(weekly.due(datetime(2026, 11, 29, 20, 0), "2026-W48", 1, 8)[0])   # niedziela: ten tydzień ISO (48) już poszedł
        self.assertEqual(weekly.due(datetime(2026, 11, 29, 20, 0), "", 1, 8), (True, "2026-W48"))   # a bez wysyłki dochodzi w kolejne dni

    def test_other_weekday(self):
        self.assertFalse(weekly.due(datetime(2026, 12, 4, 20, 0), "", 7, 9)[0])         # piątek, a wysyłka w niedzielę
        self.assertTrue(weekly.due(datetime(2026, 12, 6, 9, 0), "", 7, 9)[0])


class Wiring(unittest.TestCase):
    """refresh_weekly / send_weekly w discover.py: harmonogram, pierwszy start, ponawianie i brak kanałów."""

    def setUp(self):
        import os
        import sys
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "..", "discovery"))  # report_formatter
        import discover
        self.d = discover
        self.sent, self.mail_ok, self.tele_ok = [], True, True
        self.saved = (discover.send_mail, discover.health_alerts.send_telegram, discover.log, discover.datetime, discover.MAIL_TO,
                      discover.WEEKLY_MAIL, discover.WEEKLY_DAY, discover.WEEKLY_HOUR, discover.free_gb, discover.PODCAST_AUTO_FILE,
                      discover.PODCAST_BLOCK_FILE, dict(os.environ))
        discover.send_mail = lambda subject, body, html=None: (self.sent.append(("mail", subject, bool(html))), self.mail_ok)[1]
        discover.health_alerts.send_telegram = lambda text, token, chat, **kw: (self.sent.append(("telegram", text[:2], None)), (self.tele_ok, None))[1]
        discover.log = lambda message: None
        discover.MAIL_TO, discover.WEEKLY_MAIL, discover.WEEKLY_DAY, discover.WEEKLY_HOUR = "ja@example.com", 1, 1, 8
        discover.free_gb = lambda: 120.5
        self.tmp = tempfile.TemporaryDirectory()
        discover.PODCAST_AUTO_FILE, discover.PODCAST_BLOCK_FILE = Path(self.tmp.name) / "a.json", Path(self.tmp.name) / "b.json"
        for key in ("TELEGRAM_BOT_TOKEN", "TELEGRAM_CHAT_ID"):
            os.environ.pop(key, None)
        self.at(datetime(2026, 11, 30, 9, 0))                              # poniedziałek 9:00, tydzień 49

    def tearDown(self):
        import os
        d = self.d
        (d.send_mail, d.health_alerts.send_telegram, d.log, d.datetime, d.MAIL_TO, d.WEEKLY_MAIL, d.WEEKLY_DAY, d.WEEKLY_HOUR, d.free_gb,
         d.PODCAST_AUTO_FILE, d.PODCAST_BLOCK_FILE, env) = self.saved
        os.environ.clear()
        os.environ.update(env)
        self.tmp.cleanup()

    def at(self, moment):
        class Fixed(datetime):
            @classmethod
            def now(cls, tz=None):
                return moment.astimezone(tz) if tz else moment
        self.d.datetime = Fixed

    def test_sends_once_on_the_scheduled_day_and_stores_a_snapshot(self):
        state = {"weekly_sent": "2026-W48", "history": history(entry("A", "1", days=1, verdict="liked"))}
        self.d.refresh_weekly(state)
        self.assertEqual(len(self.sent), 1)
        self.assertEqual(self.sent[0][0], "mail")
        self.assertTrue(self.sent[0][2])                                    # z wersją HTML
        self.assertEqual(state["weekly_sent"], "2026-W49")
        self.assertEqual(state["weekly_snapshot"]["liked"], 1)
        self.d.refresh_weekly(state)                                         # drugi raz w tym samym tygodniu: nic
        self.assertEqual(len(self.sent), 1)

    def test_before_the_hour_nothing_is_sent(self):
        self.at(datetime(2026, 11, 30, 7, 0))
        state = {"weekly_sent": "2026-W48"}
        self.d.refresh_weekly(state)
        self.assertEqual(self.sent, [])

    def test_first_start_midweek_only_remembers_the_week(self):
        self.at(datetime(2026, 12, 2, 10, 0))                               # środa
        state = {}
        self.d.refresh_weekly(state)
        self.assertEqual(self.sent, [])
        self.assertEqual(state["weekly_sent"], "2026-W49")

    def test_first_start_on_the_scheduled_day_sends(self):
        state = {}
        self.d.refresh_weekly(state)
        self.assertEqual(len(self.sent), 1)

    def test_failed_delivery_is_retried_after_an_hour(self):
        self.mail_ok = False
        state = {"weekly_sent": "2026-W48"}
        self.d.refresh_weekly(state)
        self.assertEqual(state["weekly_sent"], "2026-W48")                  # nie uznajemy za wysłane
        self.assertGreater(state["weekly_retry_at"], 0)
        self.d.refresh_weekly(state)                                         # za wcześnie na ponowienie
        self.assertEqual(len(self.sent), 1)
        state["weekly_retry_at"] = 0
        self.mail_ok = True
        self.d.refresh_weekly(state)
        self.assertEqual((len(self.sent), state["weekly_sent"]), (2, "2026-W49"))
        self.assertNotIn("weekly_retry_at", state)

    def test_telegram_alone_is_enough(self):
        import os
        os.environ["TELEGRAM_BOT_TOKEN"], os.environ["TELEGRAM_CHAT_ID"] = "123:abc", "42"
        self.mail_ok = False
        state = {"weekly_sent": "2026-W48"}
        self.d.refresh_weekly(state)
        self.assertEqual([c for c, *_ in self.sent], ["telegram", "mail"])
        self.assertEqual(state["weekly_sent"], "2026-W49")                  # Telegram dotarł, więc tydzień zaliczony

    def test_cli_send_uses_both_channels_and_stores_the_week(self):
        import os
        os.environ["TELEGRAM_BOT_TOKEN"], os.environ["TELEGRAM_CHAT_ID"] = "123:abc", "42"
        data, _ = self.d.weekly_data({"history": {}})
        self.assertTrue(self.d.send_weekly(data))
        self.assertEqual({c for c, *_ in self.sent}, {"telegram", "mail"})

    def test_no_channel_configured_marks_the_week_without_trying(self):
        self.d.MAIL_TO = ""
        state = {"weekly_sent": "2026-W48"}
        self.d.refresh_weekly(state)
        self.assertEqual(self.sent, [])
        self.assertEqual(state["weekly_sent"], "2026-W49")

    def test_switched_off(self):
        self.d.WEEKLY_MAIL = 0
        state = {"weekly_sent": "2026-W48"}
        self.d.refresh_weekly(state)
        self.assertEqual((self.sent, state["weekly_sent"]), ([], "2026-W48"))

    def test_exceptions_never_escape(self):
        def boom(state, now=None):
            raise RuntimeError("zepsute")
        saved = self.d.weekly_data
        self.d.weekly_data = boom
        try:
            state = {"weekly_sent": "2026-W48"}
            self.d.refresh_weekly(state)
            self.assertGreater(state["weekly_retry_at"], 0)
        finally:
            self.d.weekly_data = saved

    def test_weekly_data_matches_the_stats_card_shape(self):
        data, block = self.d.weekly_data({"history": {}}, datetime(2026, 11, 30, 9, 0).astimezone())
        self.assertEqual(data["disk"]["free_gb"], 120.5)
        self.assertEqual(block, {"urls": [], "names": []})
        self.assertEqual(set(data), {"generated", "period_days", "discoveries", "learned", "podcasts", "chart", "disk"})


if __name__ == "__main__":
    unittest.main()
