"""Raporty awarii aplikacji przysłane za zgodą użytkownika (osobny plik na konto, bez sekretów i bez adresów IP).

Aplikacja maskuje hasła i tokeny przed wysłaniem; serwer maskuje je drugi raz, bo to on trzyma plik. Ten sam wpis przysłany
ponownie (ponowienie po utracie sieci) nie tworzy duplikatu. Podgląd na serwerze:
    docker exec piterfy-connect python /app/crash_core.py
"""
import hashlib
import json
import os
from pathlib import Path
import re
import sys
import threading
import time

from connect_core import Rejected, number, text

MAX_BATCH = 15        # tyle trzyma dziennik na telefonie
MAX_STORED = 100      # najnowsze na konto
MAX_STACK = 8000
HOUR_LIMIT = 60       # nowych wpisów na godzinę i konto: pętla awarii nie zapełni dysku

SECRETS = (
    (re.compile(r'(?i)\b(authorization|proxy-authorization|cookie|set-cookie|x-nd-authorization)\b\s*[:=]\s*[^\r\n]*'), r'\1: [redacted]'),
    (re.compile(r'(?i)\b(bearer)\s+[A-Za-z0-9._~+/=\-]{6,}'), r'\1 [redacted]'),
    (re.compile(r'(?i)(\b[a-z][a-z0-9+.\-]*://)[^\s/@?#"\'<>]+@'), r'\1[redacted]@'),
    (re.compile(r'(?i)(\b[a-z][a-z0-9+.\-]*://[^\s?#"\'<>()]*)\?[^\s"\'<>()]*'), r'\1?[redacted]'),
    (re.compile(r'(?i)(?<![A-Za-z0-9_])(password|passwd|pwd|token|access_token|salt|api_?key|secret)\s*=\s*[^&\s"\'<>,;)]*'), r'\1=[redacted]'),
)


def mask(value):
    for pattern, replacement in SECRETS:
        value = pattern.sub(replacement, value)
    return value


def clean(raw):
    if not isinstance(raw, dict):
        raise Rejected('invalid_body', 400)
    row = {key: mask(text(raw.get(key, ''), limit)) for key, limit in
           (('thread', 80), ('type', 200), ('message', 600), ('stack', MAX_STACK), ('version', 40))}
    row['at'] = int(number(raw.get('at'), 0, 10 ** 14))
    if not row['type']:
        raise Rejected('invalid_body', 400)
    row['id'] = hashlib.sha256('\n'.join((str(row['at']), row['thread'], row['type'], row['stack'])).encode()).hexdigest()[:16]
    return row


def signature(row):
    """Ta sama awaria w różnych chwilach: klasa wyjątku i pierwsza linia stosu z naszego kodu (albo pierwsza w ogóle)."""
    frames = [line.strip() for line in row['stack'].splitlines() if line.strip().startswith('at ')]
    own = next((line for line in frames if 'eddyizm.tempus' in line or 'eu.prosinski' in line), frames[0] if frames else '')
    return row['type'] + ' ' + own


class CrashReports:
    def __init__(self, directory, clock=time.time):
        self.directory = Path(directory)
        self.clock = clock
        self.lock = threading.Lock()

    def _path(self, user):
        return self.directory / ('crash-' + hashlib.sha256(user.encode()).hexdigest() + '.json')

    def _load(self, path):
        try:
            rows = json.loads(path.read_text('utf-8'))
            return [row for row in rows if isinstance(row, dict) and 'id' in row] if isinstance(rows, list) else []
        except (OSError, ValueError):
            return []

    def handle(self, user, body):
        entries = body.get('entries')
        if not isinstance(entries, list) or not 0 < len(entries) <= MAX_BATCH:
            raise Rejected('invalid_body', 400)
        device = {key: text(body.get(key, ''), 80) for key in ('app', 'android', 'model')}
        fresh = [dict(clean(entry), **device) for entry in entries]
        now = int(self.clock())
        with self.lock:
            path = self._path(user)
            rows = self._load(path)
            known = {row['id'] for row in rows}
            recent = sum(1 for row in rows if row.get('received', 0) > now - 3600)
            added = []
            for row in fresh:
                if row['id'] in known:
                    continue
                if recent + len(added) >= HOUR_LIMIT:
                    raise Rejected('too_many_reports', 429)
                known.add(row['id'])
                added.append(dict(row, received=now))
            if added:
                rows = sorted(rows + added, key=lambda row: row.get('at', 0), reverse=True)[:MAX_STORED]
                self.directory.mkdir(parents=True, exist_ok=True)
                temporary = path.with_suffix('.tmp')
                temporary.write_text(json.dumps(rows, ensure_ascii=False), encoding='utf-8')
                os.chmod(temporary, 0o600)
                temporary.replace(path)
        return {'stored': len(added), 'known': len(fresh) - len(added)}

    def summary(self):
        """Awarie pogrupowane po podpisie, najczęstsze pierwsze; każda z ostatnim pełnym stosem."""
        groups = {}
        for path in sorted(self.directory.glob('crash-*.json')):
            for row in self._load(path):
                group = groups.setdefault(signature(row), {'count': 0, 'versions': set(), 'last': row})
                group['count'] += 1
                group['versions'].add(row.get('version') or '?')
                if row.get('at', 0) >= group['last'].get('at', 0):
                    group['last'] = row
        return sorted(groups.values(), key=lambda group: (-group['count'], -group['last'].get('at', 0)))


def report(groups):
    if not groups:
        return 'Brak raportów awarii.'
    out = []
    for group in groups:
        last = group['last']
        when = time.strftime('%Y-%m-%d %H:%M', time.localtime(last.get('at', 0) / 1000))
        out.append('%d× · ostatnio %s · wersje: %s · %s, Android %s\n%s' % (group['count'], when, ', '.join(sorted(group['versions'])),
                   last.get('model') or '?', last.get('android') or '?', last.get('stack') or last.get('type')))
    return '\n\n'.join(out)


if __name__ == '__main__':
    print(report(CrashReports(sys.argv[1] if len(sys.argv) > 1 else os.environ.get('CONNECT_STATE_DIR', '/state')).summary()))
