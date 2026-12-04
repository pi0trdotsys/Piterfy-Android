"""Sieć serwera na karcie zdrowia: Tailscale, brama LAN, nieaktualne dane i niedawny restart (dane z ops/netwatch.sh)."""
import json
import tempfile
import unittest
from pathlib import Path

import health
import health_network as hn

NOW = 1_800_000_000.0


def sample(**over):
    data = {
        "v": 1, "at": NOW - 30, "host": "server", "uptime_s": 86_400.0, "boot_at": NOW - 86_400 - 30,
        "tailscale": {"backend_state": "Running", "self_name": "pc", "dns_name": "pc.tail761586.ts.net",
                      "ips": ["100.99.31.61", "fd7a:115c:a1e0::4301:1fd5"], "online": True, "relay": "waw", "health": [], "error": None},
        "lan": {"ips": ["192.168.100.63"], "gateway": "192.168.100.1", "gateway_ok": True, "gateway_rtt_ms": 1.0, "gateway_ok_at": NOW - 30},
        "internet": {"ok": True, "rtt_ms": 11.0, "target": "1.1.1.1", "ok_at": NOW - 30},
    }
    for key, value in over.items():
        if isinstance(value, dict) and isinstance(data.get(key), dict):
            data[key] = {**data[key], **value}
        else:
            data[key] = value
    return data


def codes(alerts):
    return [a["code"] for a in alerts]


class Evaluate(unittest.TestCase):
    def test_healthy_network_has_no_alerts_and_shows_the_node(self):
        items, alerts = hn.evaluate(sample(), NOW)
        self.assertEqual(alerts, [])
        values = " | ".join(i["value"] for i in items)
        self.assertIn("pc.tail761586.ts.net", values)
        self.assertIn("100.99.31.61", values)
        self.assertNotIn("fd7a", values)                   # adres IPv6 nie zaśmieca karty
        self.assertTrue(all(i["level"] == "ok" for i in items))

    def test_tailscale_not_running_warns_with_a_hint(self):
        _, alerts = hn.evaluate(sample(tailscale={"backend_state": "NeedsLogin", "online": False}), NOW)
        self.assertEqual(codes(alerts), ["network_tailscale"])
        self.assertEqual(alerts[0]["level"], "warn")
        self.assertIn("NeedsLogin", alerts[0]["title"])
        self.assertIn("tailscale up", alerts[0]["detail"])

    def test_running_but_offline_node_also_warns(self):
        _, alerts = hn.evaluate(sample(tailscale={"online": False}), NOW)
        self.assertEqual(codes(alerts), ["network_tailscale"])

    def test_tailscale_command_missing_warns(self):
        _, alerts = hn.evaluate(sample(tailscale={"backend_state": None, "error": "polecenie tailscale niedostępne"}), NOW)
        self.assertEqual(codes(alerts), ["network_tailscale"])
        self.assertIn("niedostępne", alerts[0]["title"])

    def test_tailscale_health_messages_warn(self):
        _, alerts = hn.evaluate(sample(tailscale={"health": ["DNS nie działa"]}), NOW)
        self.assertEqual(codes(alerts), ["network_tailscale_health"])
        self.assertIn("DNS", alerts[0]["detail"])

    def test_stale_file_warns_only_after_ten_minutes(self):
        self.assertEqual(hn.evaluate(sample(at=NOW - 9 * 60), NOW)[1], [])
        items, alerts = hn.evaluate(sample(at=NOW - 11 * 60), NOW)
        self.assertEqual(codes(alerts), ["network_stale"])
        self.assertIn("11 min", alerts[0]["title"])
        self.assertEqual(len(items), 1)                    # stare dane nie udają, że wiemy cokolwiek o Tailscale

    def test_missing_date_counts_as_stale(self):
        data = sample()
        del data["at"]
        self.assertEqual(codes(hn.evaluate(data, NOW)[1]), ["network_stale"])

    def test_recent_restart_is_information_not_an_alert(self):
        items, alerts = hn.evaluate(sample(boot_at=NOW - 5 * 60), NOW)
        self.assertEqual(alerts, [])
        restart = [i for i in items if i["label"] == "Ostatni restart"]
        self.assertEqual(len(restart), 1)
        self.assertIn("5 min", restart[0]["value"])
        self.assertEqual(restart[0]["level"], "ok")

    def test_old_boot_shows_uptime_only(self):
        items, _ = hn.evaluate(sample(boot_at=NOW - 3 * 86_400), NOW)
        self.assertFalse([i for i in items if i["label"] == "Ostatni restart"])
        self.assertTrue([i for i in items if i["label"] == "Działa od"])

    def test_gateway_down_warns_after_ten_minutes_of_silence(self):
        short = sample(lan={"gateway_ok": False, "gateway_ok_at": NOW - 5 * 60})
        self.assertNotIn("network_gateway", codes(hn.evaluate(short, NOW)[1]))
        long = sample(lan={"gateway_ok": False, "gateway_ok_at": NOW - 25 * 60})
        _, alerts = hn.evaluate(long, NOW)
        self.assertIn("network_gateway", codes(alerts))
        self.assertIn("25 min", [a for a in alerts if a["code"] == "network_gateway"][0]["detail"])

    def test_gateway_never_seen_warns(self):
        _, alerts = hn.evaluate(sample(lan={"gateway_ok": False, "gateway_ok_at": None}), NOW)
        self.assertIn("network_gateway", codes(alerts))

    def test_unknown_gateway_state_is_not_a_warning(self):
        _, alerts = hn.evaluate(sample(lan={"gateway_ok": None}), NOW)          # brak polecenia ping
        self.assertEqual(alerts, [])

    def test_all_alerts_are_warnings_never_critical(self):
        bad = sample(at=NOW - 3600, tailscale={"backend_state": "Stopped"}, lan={"gateway_ok": False, "gateway_ok_at": None})
        for data in (bad, sample(tailscale={"backend_state": "Stopped"})):
            self.assertTrue(all(a["level"] == "warn" for a in hn.evaluate(data, NOW)[1]))

    def test_no_data_gives_no_opinion(self):
        self.assertEqual(hn.evaluate(None, NOW), ([], []))

    def test_missing_file_is_only_information(self):
        items, alerts = hn.evaluate({"missing": True}, NOW)
        self.assertEqual(alerts, [])
        self.assertIn("netwatch", items[0]["value"])

    def test_unreadable_file_warns(self):
        _, alerts = hn.evaluate({"error": "netwatch.json: Expecting value"}, NOW)
        self.assertEqual(codes(alerts), ["network_unreadable"])

    def test_garbage_fields_do_not_crash(self):
        weird = {"at": NOW, "tailscale": "źle", "lan": [], "boot_at": "wczoraj", "uptime_s": None}
        items, alerts = hn.evaluate(weird, NOW)
        self.assertEqual(codes(alerts), ["network_tailscale"])
        self.assertTrue(items)


class Read(unittest.TestCase):
    def test_reads_missing_valid_and_broken_files(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(hn.read(d), {"missing": True})
            (Path(d) / hn.FILE_NAME).write_text(json.dumps(sample()), encoding="utf-8")
            self.assertEqual(hn.read(d)["host"], "server")
            (Path(d) / hn.FILE_NAME).write_text("{nie json", encoding="utf-8")
            self.assertIn("error", hn.read(d))
            (Path(d) / hn.FILE_NAME).write_text("[1]", encoding="utf-8")
            self.assertIn("error", hn.read(d))


class InHealthCard(unittest.TestCase):
    """Wpięcie w health.evaluate: osobny blok, status całości liczy się jak zawsze."""

    def test_network_items_and_alerts_reach_the_card(self):
        result = health.evaluate({"network": sample(tailscale={"backend_state": "NeedsLogin", "online": False})}, NOW)
        self.assertIn("network_tailscale", codes(result["alerts"]))
        self.assertEqual(result["status"], "warn")
        self.assertTrue([i for i in result["items"] if i["label"] == "Sieć"])

    def test_healthy_network_keeps_the_card_green(self):
        result = health.evaluate({"network": sample()}, NOW)
        self.assertEqual([a for a in result["alerts"] if a["code"].startswith("network")], [])

    def test_without_network_reading_nothing_changes(self):
        result = health.evaluate({}, NOW)
        self.assertFalse([i for i in result["items"] if i["label"] in ("Sieć", "Działa od", "Ostatni restart")])

    def test_report_reads_netwatch_from_the_data_dir(self):
        with tempfile.TemporaryDirectory() as data, tempfile.TemporaryDirectory() as music:
            fresh = sample(at=NOW - 10)
            (Path(data) / hn.FILE_NAME).write_text(json.dumps(fresh), encoding="utf-8")
            result = health.report(music, data, now=NOW, env={}, probe=False)
            self.assertTrue([i for i in result["items"] if i["label"] == "Sieć" and "pc.tail761586.ts.net" in i["value"]])
            (Path(data) / hn.FILE_NAME).write_text(json.dumps(sample(at=NOW - 3600)), encoding="utf-8")
            result = health.report(music, data, now=NOW, env={}, probe=False)
            self.assertIn("network_stale", codes(result["alerts"]))


if __name__ == "__main__":
    unittest.main()
