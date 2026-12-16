import json
import subprocess
import tempfile
import unittest
from pathlib import Path

import dj_status


class RateTest(unittest.TestCase):
    def test_rate_between_samples(self):
        self.assertEqual(dj_status.rate_kbps((100.0, 0), 60 * 1024 * 400, 160.0), 400.0)

    def test_no_previous_sample_or_counter_reset_gives_none(self):
        self.assertIsNone(dj_status.rate_kbps(None, 100, 10.0))
        self.assertIsNone(dj_status.rate_kbps((10.0, 500), 100, 20.0))      # licznik się cofnął (restart)
        self.assertIsNone(dj_status.rate_kbps((10.0, 0), 100, 10.0))        # zerowy odstęp
        self.assertIsNone(dj_status.rate_kbps((10.0, 0), None, 20.0))

    def test_read_write_bytes_parses_proc_io(self):
        folder = tempfile.mkdtemp()
        path = Path(folder) / 'io'
        path.write_text('rchar: 1\nwchar: 2\nwrite_bytes: 4096\ncancelled_write_bytes: 0\n')
        self.assertEqual(dj_status.read_write_bytes(path), 4096)
        self.assertIsNone(dj_status.read_write_bytes(Path(folder) / 'brak'))


class VoiceTest(unittest.TestCase):
    """Liczniki syntezy mowy (edge-tts) trafiają do status.json, skąd czyta je karta „Usługi zewnętrzne”."""

    def setUp(self):
        self.saved = dict(dj_status.VOICE)
        self.addCleanup(lambda: (dj_status.VOICE.clear(), dj_status.VOICE.update(self.saved)))
        dj_status.VOICE.update(ok=0, fail=0, streak=0, last_ok_at=None, last_error_at=None, last_error=None, error_code=None)

    def test_no_attempts_means_no_voice_section(self):
        self.assertIsNone(dj_status.voice_snapshot())

    def test_success_failure_and_streak(self):
        dj_status.voice_record(True, now=100.0)
        dj_status.voice_record(False, 'Command died', now=200.0)
        dj_status.voice_record(False, 'timeout ' + 'x' * 300, now=300.0)
        voice = dj_status.voice_snapshot()
        self.assertEqual((voice['ok'], voice['fail'], voice['streak']), (1, 2, 2))
        self.assertEqual((voice['last_ok_at'], voice['last_error_at']), (100.0, 300.0))
        self.assertEqual(len(voice['last_error']), 160)
        dj_status.voice_record(True, now=400.0)
        self.assertEqual(dj_status.voice_snapshot()['streak'], 0)

    def test_status_file_carries_the_voice_counters(self):
        folder = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__('shutil').rmtree(folder, True))
        reporter = dj_status.Reporter(folder, lambda: 1.0, lambda: (0, 0), now=lambda: 50.0, read_bytes=lambda: None)
        self.assertNotIn('voice', reporter.write())
        dj_status.voice_record(False, 'boom', now=60.0)
        data = json.loads((Path(folder) / 'status.json').read_text()) if reporter.write() else {}
        self.assertEqual(data['voice']['fail'], 1)


class VoiceErrorTest(unittest.TestCase):
    def test_uses_last_stderr_line(self):
        error = subprocess.CalledProcessError(1, ['python'], stderr='edge-tts, próba 1: X\nedge-tts, próba 2: WSServerHandshakeError: 403\n'.encode())
        self.assertEqual(dj_status.voice_error(error), 'edge-tts, próba 2: WSServerHandshakeError: 403')

    def test_falls_back_to_the_exception_without_stderr(self):
        timeout = subprocess.TimeoutExpired(['python'], 60)
        self.assertIs(dj_status.voice_error(timeout), timeout)
        empty = subprocess.CalledProcessError(1, ['p'], stderr=b'')
        self.assertIs(dj_status.voice_error(empty), empty)


class ReporterTest(unittest.TestCase):
    def make(self, clock, counter, lastfm=(0, 0)):
        folder = tempfile.mkdtemp()
        self.addCleanup(lambda: __import__('shutil').rmtree(folder, True))
        reporter = dj_status.Reporter(folder, lambda: 123.4, lambda: lastfm, now=lambda: clock['t'], read_bytes=lambda: counter['b'])
        return folder, reporter

    def test_samples_accumulate_and_are_capped(self):
        clock, counter = {'t': 1000.0}, {'b': 0}
        _, reporter = self.make(clock, counter)
        first = reporter.snapshot()
        self.assertIsNone(first['write_kbps'])
        for _ in range(20):
            clock['t'] += 60.0
            counter['b'] += 60 * 1024 * 5
            snap = reporter.snapshot()
        self.assertEqual(snap['write_kbps'], 5.0)
        self.assertEqual(snap['samples'], [5.0] * dj_status.SAMPLES)

    def test_write_creates_status_json_atomically(self):
        clock, counter = {'t': 50.0}, {'b': 10}
        folder, reporter = self.make(clock, counter, lastfm=(9999.0, 2))
        reporter.write()
        data = json.loads((Path(folder) / 'status.json').read_text())
        self.assertEqual((data['loop_at'], data['lastfm_blocked_until'], data['lastfm_denied']), (123.4, 9999.0, 2))
        self.assertFalse((Path(folder) / 'status.json.tmp').exists())

    def test_run_forever_survives_write_errors(self):
        class Boom:
            def write(self):
                raise OSError('dysk')
        calls = []

        def sleep(_):
            calls.append(1)
            if len(calls) >= 3:
                raise StopIteration
        with self.assertRaises(StopIteration):
            dj_status.run_forever(Boom(), every=0, sleep=sleep)
        self.assertEqual(len(calls), 3)


if __name__ == '__main__':
    unittest.main()
