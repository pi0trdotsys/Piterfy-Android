import json
from pathlib import Path
import tempfile
import unittest
from connect_core import Broker, Rejected


class ConnectTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.now = 100
        self.b = Broker(self.tmp.name, lambda: self.now)

    def poll(self, device, user="alice", **kwargs):
        return self.b.poll(user, {"device": {"id": device, "name": device}, **kwargs})

    def command(self, state, action, **kwargs):
        return self.b.command("alice", {"version": state["version"], "requestId": str(self.now) + action + str(kwargs), "action": action, **kwargs})

    def start(self):
        self.poll("phone")
        return self.poll("web", report={"items": [{"id": "a", "duration": 300}, {"id": "a", "duration": 300}, {"id": "b", "duration": 300}], "index": 1, "position": 12000, "playing": True})

    def test_handoff_waits_for_pause_and_keeps_duplicate_occurrence(self):
        state = self.start()
        pending = self.command(state, "transfer", target="phone")
        self.assertEqual("web", pending["owner"])
        self.assertEqual("web", self.poll("phone")["owner"])
        final = self.poll("web", stopAck=pending["pending"]["id"], report={**state, "position": 13200, "playing": False})
        self.assertEqual("phone", final["owner"])
        self.assertEqual(13200, final["position"])
        self.assertEqual(1, final["index"])
        self.assertTrue(final["playing"])

    def test_stale_owner_cannot_overwrite_new_queue(self):
        state = self.start()
        updated = self.command(state, "next")
        result = self.poll("web", version=state["version"], report=state)
        self.assertEqual(updated["index"], result["index"])
        with self.assertRaises(Rejected):
            self.command(state, "pause")

    def test_connect_keeps_podcast_type_and_adding_another_kind_is_refused(self):
        from connect_core import snapshot
        self.assertEqual('podcast',snapshot(dict(items=[dict(id='ep',type='podcast')]))['items'][0]['type'])
        state=self.start()
        with self.assertRaises(Rejected):self.b.command('alice',dict(action='edit',edit='append',items=[dict(id='ep',type='podcast')],version=state['version'],requestId='wrong-kind'))

    def test_mixed_queue_stays_connected_and_can_be_handed_over(self):
        mixed = [dict(id='song', duration=200), dict(id='ep', type='podcast', duration=1400), dict(id='song2', duration=200)]
        self.poll("phone")
        state = self.poll("car", report=dict(items=mixed, index=1, position=137000, playing=True))
        self.assertEqual("car", state["owner"])
        self.assertEqual(['music', 'podcast', 'music'], [x['type'] for x in state['items']])
        pending = self.command(state, "transfer", target="phone")
        final = self.poll("car", stopAck=pending["pending"]["id"], report={**state, "position": 140000, "playing": False})
        self.assertEqual(("phone", 1, 140000, True), (final["owner"], final["index"], final["position"], final["playing"]))
        # both kinds may be added now, and the only episode can be removed and restored
        for n, kind in enumerate(('music', 'podcast')):
            final = self.command(final, "edit", edit="append", items=[dict(id='new%d' % n, type=kind)])
        self.assertEqual(5, len(final["items"]))

    def test_undo_restores_the_only_episode_of_a_mixed_queue(self):
        state = self.poll("phone", report=dict(items=[dict(id='a'), dict(id='ep', type='podcast'), dict(id='b')], index=0, playing=True))
        removed = self.command(state, "edit", edit="remove", **{"from": 1, "to": 2})
        restored = self.b.command("alice", dict(action="edit", edit="insert", items=[state["items"][1]], index=1, version=removed["version"], requestId="undo-ep"))
        self.assertEqual(['a', 'ep', 'b'], [x['id'] for x in restored['items']])

    def test_mixed_queue_survives_a_server_restart(self):
        self.poll("phone", report=dict(items=[dict(id='a'), dict(id='ep', type='podcast')], index=1, playing=True))
        self.assertEqual(['a', 'ep'], [x['id'] for x in Broker(self.tmp.name, lambda: self.now).poll("alice", {"device": {"id": "web"}})["items"]])

    def test_undo_insert_preserves_duplicate_current_occurrence_and_position(self):
        state=self.start()
        removed=self.command(state,'edit',edit='remove',**{'from':0,'to':1})
        restored=self.b.command('alice',dict(action='edit',edit='insert',items=[state['items'][0]],index=0,version=removed['version'],requestId='undo-one'))
        self.assertEqual(['a','a','b'],[row['id'] for row in restored['items']])
        self.assertEqual(1,restored['index']);self.assertEqual(12000,restored['position'])
        self.assertTrue(restored['playing'])
        with self.assertRaises(Rejected):self.b.command('alice',dict(action='edit',edit='insert',items=[state['items'][0]],index=0,version=removed['version'],requestId='stale-undo'))

    def test_offline_handoff_waits_full_lease(self):
        state = self.command(self.start(), "transfer", target="phone")
        self.now += 10
        self.assertEqual("web", self.poll("phone")["owner"])
        self.now += 6
        self.assertEqual("phone", self.poll("phone")["owner"])

    def test_expired_target_is_not_started(self):
        self.command(self.start(), "transfer", target="phone")
        self.now += 16
        state = self.poll("web")
        self.assertIsNone(state["owner"])
        self.assertFalse(state["playing"])

    def test_accounts_are_isolated(self):
        self.start()
        other = self.poll("phone", user="bob")
        self.assertEqual([], other["items"])
        self.assertEqual(1, len(other["devices"]))

    def test_restart_keeps_queue_but_never_resumes_old_owner(self):
        self.start()
        self.b = Broker(self.tmp.name, lambda: self.now)
        state = self.poll("phone")
        self.assertEqual(["a", "a", "b"], [x["id"] for x in state["items"]])
        self.assertIsNone(state["owner"])
        self.assertFalse(state["playing"])

    def test_idempotent_command_and_queue_edits(self):
        state = self.start()
        body = {"version": state["version"], "requestId": "once", "action": "next"}
        first = self.b.command("alice", body)
        self.assertEqual(first, self.b.command("alice", body))
        state = self.command(first, "edit", edit="move", **{"from": 2, "to": 0})
        self.assertEqual(0, state["index"])
        state = self.command(state, "edit", edit="remove", **{"from": 0, "to": 1})
        self.assertEqual(0, state["position"])
        self.assertEqual(["a", "a"], [x["id"] for x in state["items"]])

    def test_invalid_inputs_leave_state_unchanged(self):
        state = self.start()
        for args in ({"action": "seek", "position": float("nan")},
                     {"action": "edit", "edit": "move", "from": -1, "to": 0},
                     {"action": "edit", "edit": "replace", "items": [{"id": "a"}] * 501}):
            with self.assertRaises(Rejected):
                self.command(state, **args)
        self.assertEqual(state["version"], self.poll("phone")["version"])


if __name__ == "__main__":
    unittest.main()
