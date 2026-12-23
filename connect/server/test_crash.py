import json
from pathlib import Path
import tempfile
import unittest
from connect_core import Rejected
from crash_core import CrashReports, HOUR_LIMIT, MAX_STORED, report


def entry(at=1000, **extra):
    row = dict(at=at, thread='main', type='java.lang.IllegalStateException', message='boom', version='4.29.0-piterfy.74',
               stack='java.lang.IllegalStateException: boom\n\tat android.view.View.x(View.java:1)\n\tat com.eddyizm.tempus.A.b(A.kt:3)')
    row.update(extra)
    return row


class CrashReportTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.now = 1_000_000
        self.reports = CrashReports(self.temp.name, lambda: self.now)

    def send(self, *entries, user='one'):
        return self.reports.handle(user, dict(entries=list(entries), app='piterfy', android='17', model='Xiaomi'))

    def rows(self):
        return [row for path in Path(self.temp.name).glob('crash-*.json') for row in json.loads(path.read_text('utf-8'))]

    def test_repeated_upload_is_stored_once(self):
        self.assertEqual({'stored': 2, 'known': 0}, self.send(entry(1), entry(2)))
        self.assertEqual({'stored': 1, 'known': 2}, self.send(entry(1), entry(2), entry(3)))
        self.assertEqual(3, len(self.rows()))

    def test_accounts_are_separate_and_the_user_name_is_not_in_the_file(self):
        self.send(entry(), user='alice')
        self.send(entry(), user='bob')
        files = list(Path(self.temp.name).glob('crash-*.json'))
        self.assertEqual(2, len(files))
        self.assertFalse(any('alice' in path.name or 'alice' in path.read_text('utf-8') for path in files))

    def test_secrets_are_masked_again_on_the_server(self):
        self.send(entry(message='GET https://u:pw@host/rest/ping?u=me&t=abcdef failed',
                        stack='X-ND-Authorization: Bearer abc.def.ghi\npassword=hunter2 token=qwerty\n\tat a.b(C.java:1)'))
        stored = json.dumps(self.rows())
        for secret in ('u:pw', 'abcdef', 'abc.def.ghi', 'hunter2', 'qwerty'):
            self.assertNotIn(secret, stored)
        self.assertIn('at a.b(C.java:1)', stored)

    def test_bad_input_is_rejected_and_nothing_is_written(self):
        for body in ({}, {'entries': []}, {'entries': 'x'}, {'entries': [1]}, {'entries': [entry()] * 16},
                     {'entries': [entry(stack='x' * 9000)]}, {'entries': [entry(at='now')]}, {'entries': [entry(type='')]}):
            with self.assertRaises(Rejected):
                self.reports.handle('one', body)
        self.assertEqual([], self.rows())

    def test_crash_loop_is_limited_per_hour_and_old_reports_give_way(self):
        for i in range(HOUR_LIMIT):
            self.send(entry(i))
        with self.assertRaises(Rejected) as error:
            self.send(entry(999))
        self.assertEqual(429, error.exception.status)
        for hour in range(1, 4):
            self.now += 3601
            for i in range(HOUR_LIMIT):
                self.send(entry(hour * 1000 + i))
        self.assertEqual(MAX_STORED, len(self.rows()))
        self.assertGreaterEqual(min(row['at'] for row in self.rows()), 2000)

    def test_summary_groups_the_same_crash_from_different_versions(self):
        self.send(entry(1, version='a'), entry(2, version='b'), entry(3, type='java.lang.NullPointerException'))
        groups = self.reports.summary()
        self.assertEqual([2, 1], [group['count'] for group in groups])
        self.assertIn('wersje: a, b', report(groups))
        self.assertEqual('Brak raportów awarii.', report([]))

    def test_damaged_file_does_not_block_new_reports(self):
        self.send(entry(1))
        next(Path(self.temp.name).glob('crash-*.json')).write_text('{broken', encoding='utf-8')
        self.assertEqual(1, self.send(entry(2))['stored'])


class CrashRouteTests(unittest.TestCase):
    """Trasa HTTP: bez ważnego tokenu nic nie jest zapisywane, a konto bierze się z tokenu, nie z treści."""

    def call(self, user, body):
        import io
        import connect_api
        with tempfile.TemporaryDirectory() as directory:
            old, connect_api.crashes = connect_api.crashes, CrashReports(directory)
            try:
                data = json.dumps(body).encode()
                sent = []

                class Handler:
                    headers = {'Content-Length': str(len(data))}
                    rfile = io.BytesIO(data)
                    route = staticmethod(lambda: '/piterfy-api/connect/crash')
                    authorized_user = staticmethod(lambda: user)
                    send = staticmethod(lambda *args: sent.append(args))
                connect_api.handle(Handler())
                return sent, [path.name for path in Path(directory).glob('crash-*.json')]
            finally:
                connect_api.crashes = old

    def test_signed_in_report_is_stored_under_the_token_account(self):
        import hashlib
        sent, files = self.call('alice', {'entries': [entry()], 'user': 'bob'})
        self.assertEqual(200, sent[0][0])
        self.assertEqual(['crash-' + hashlib.sha256(b'alice').hexdigest() + '.json'], files)

    def test_unauthorized_request_stores_nothing(self):
        self.assertEqual(([], []), self.call(None, {'entries': [entry()]}))

    def test_bad_body_is_a_clean_400(self):
        sent, files = self.call('alice', {'entries': [entry(type='')]})
        self.assertEqual((400, []), (sent[0][0], files))


if __name__ == '__main__':
    unittest.main()
