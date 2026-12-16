"""Stan procesu DJ dla karty „Stan serwera”: co minutę zapis do <DJ_STATE_DIR>/status.json (w discoverze: /app/dj-state/status.json).

Zapis dysku liczymy z /proc/self/io (write_bytes: bajty, które proces rzeczywiście kazał zapisać na dysk), bo to właśnie ciągły zapis
(400 KB/s bez zmian danych, grudzień 2026) był tu awarią. Kilkanaście ostatnich próbek leży w pliku, żeby discover mógł odróżnić
chwilowy skok od stałego zapisu bez własnej pamięci.
"""
import json
import threading
import time
from pathlib import Path

SAMPLES = 12            # tyle ostatnich próbek (po jednej na minutę) trzymamy w pliku

# Głos DJ (edge-tts): liczniki syntezy mowy w tym procesie; discover pokazuje je na karcie „Usługi zewnętrzne” (services_status.py).
VOICE = {'ok': 0, 'fail': 0, 'streak': 0, 'last_ok_at': None, 'last_error_at': None, 'last_error': None, 'error_code': None}
_voice_lock = threading.Lock()


def voice_record(ok, error=None, now=None):
    """Zlicza jedną próbę syntezy mowy (nie dotyczy odtworzenia z pamięci podręcznej)."""
    now = time.time() if now is None else now
    with _voice_lock:
        if ok:
            VOICE.update(ok=VOICE['ok'] + 1, streak=0, last_ok_at=round(now, 1), error_code=None)
        else:
            VOICE.update(fail=VOICE['fail'] + 1, streak=VOICE['streak'] + 1, last_error_at=round(now, 1),
                         last_error=str(error or 'błąd')[:160])


def voice_error(error):
    """Powód porażki syntezy: ostatnia linia stderr procesu (nazwa wyjątku edge-tts), a nie samo „returned non-zero exit status”."""
    raw = getattr(error, 'stderr', None)
    if isinstance(raw, bytes):
        raw = raw.decode('utf-8', 'replace')
    lines = [line.strip() for line in (raw or '').splitlines() if line.strip()]
    return lines[-1] if lines else error


def voice_snapshot():
    with _voice_lock:
        return dict(VOICE) if VOICE['ok'] + VOICE['fail'] else None


def read_write_bytes(path='/proc/self/io'):
    """write_bytes z /proc/self/io albo None (inny system)."""
    try:
        for line in Path(path).read_text().splitlines():
            if line.startswith('write_bytes:'):
                return int(line.split(':', 1)[1])
    except (OSError, ValueError):
        pass
    return None


def rate_kbps(previous, write_bytes, now):
    """KB/s między próbką `previous` = (czas, write_bytes) a obecną; None bez poprzedniej, przy cofnięciu licznika albo zerowym odstępie."""
    if previous is None or write_bytes is None:
        return None
    seconds, written = now - previous[0], write_bytes - previous[1]
    if seconds <= 0 or written < 0:
        return None
    return round(written / 1024.0 / seconds, 1)


class Reporter:
    def __init__(self, directory, loop_at, lastfm, now=time.time, read_bytes=read_write_bytes):
        """`loop_at()`: kiedy ostatnio obiegła pętla robocza; `lastfm()`: (blocked_until, denied) z modułu wyszukiwania."""
        self.path = Path(directory) / 'status.json'
        self.loop_at, self.lastfm, self.now, self.read_bytes = loop_at, lastfm, now, read_bytes
        self.previous, self.samples = None, []

    def snapshot(self):
        now, written = self.now(), self.read_bytes()
        rate = rate_kbps(self.previous, written, now)
        if written is not None:
            self.previous = (now, written)
        if rate is not None:
            self.samples = (self.samples + [rate])[-SAMPLES:]
        blocked_until, denied = self.lastfm()
        data = {'at': round(now, 1), 'write_bytes': written, 'write_kbps': rate, 'samples': list(self.samples),
                'loop_at': round(float(self.loop_at() or 0), 1), 'lastfm_blocked_until': round(float(blocked_until or 0), 1),
                'lastfm_denied': int(denied or 0)}
        voice = voice_snapshot()
        if voice:
            data['voice'] = voice
        return data

    def write(self):
        data = self.snapshot()
        tmp = self.path.with_name(self.path.name + '.tmp')
        tmp.write_text(json.dumps(data, separators=(',', ':')), encoding='utf-8')
        tmp.replace(self.path)
        return data


def run_forever(reporter, every=60.0, sleep=time.sleep):
    while True:
        try:
            reporter.write()
        except Exception:      # raport stanu nie może przeszkodzić pracy DJ
            pass
        sleep(every)
