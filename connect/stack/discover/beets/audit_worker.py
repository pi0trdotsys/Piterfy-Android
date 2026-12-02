"""Strona kontenera beets w audycie biblioteki (discover/audit_api.py): zapis tagów, okładki i cofanie zmian.

Kontener beets nie ma gniazda dockera, a discover nie widzi bibliotek `mediafile`, więc rozmawiają plikami w wspólnym katalogu
(`<katalog spectrum.json>/audit`: w discover to /app/beets/audit, w beets /config/audit), tak jak przy falach dźwięku:

  queue/<id>.req   prośba (JSON) zostawiona przez discover — plik pojawia się atomowo (zapis do .tmp i przemianowanie)
  queue/<id>.res   odpowiedź (JSON) zapisana przez Worker; discover ją czyta i kasuje
  backup/<token>.json   stare wartości tagów zmienionych na prośbę; z nich robi się cofnięcie
  lock             zamek: naraz tylko jedna naprawa

Obsługiwane `op`: "tags" (jedno pole w wielu plikach), "restore_tags", "cover" (okładka z pliku, iTunes albo Deezera jako cover.jpg
w folderze albumu), "undo_cover". Worker pracuje wyłącznie na plikach pod /music (`safe_rel`) i niczego nie kasuje poza okładką,
którą sam dodał (i tylko, gdy jej suma SHA-256 się zgadza).
"""

import hashlib
import json
import os
import re
import threading
import time
import unicodedata
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

VERSION = 1
REQUEST_MAX_AGE_S = 3600
RESPONSE_MAX_AGE_S = 3600
BACKUP_MAX_AGE_S = 90 * 24 * 3600
LOCK_STALE_S = 600
IMAGE_LIMIT = 6 * 1024 * 1024
TAG_FIELDS = ("artist", "albumartist", "album")
COVER_NAMES = ("cover", "folder", "front", "albumart", "album")
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp"}
USER_AGENT = "piterfy-audit/1.0 (+library maintenance)"


def log_default(message):
    print(f"[audit] {message}", flush=True)


# ── ścieżki ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

def bridge_dir():
    env = os.environ.get("AUDIT_DIR")
    if env:
        return Path(env)
    return Path(os.environ.get("SPECTRUM_FILE") or "/app/beets/spectrum.json").parent / "audit"


def queue_dir(directory):
    return Path(directory) / "queue"


def backup_dir(directory):
    return Path(directory) / "backup"


def safe_rel(music_dir, rel):
    """Ścieżka w bibliotece albo ValueError: nic spoza `music_dir` (to samo sprawdza audit.safe_rel po stronie discovera)."""
    text = str(rel or "")
    if not text or "\0" in text or text.startswith(("/", "\\")) or re.match(r"^[A-Za-z]:", text):
        raise ValueError("niedozwolona ścieżka")
    parts = Path(text.replace("\\", "/")).parts
    if not parts or ".." in parts or parts[0] in ("", ".") or text.startswith("./"):
        raise ValueError("niedozwolona ścieżka")
    root = Path(music_dir).resolve()
    path = (root / text).resolve()
    if root != path and root not in path.parents:
        raise ValueError("ścieżka poza biblioteką")
    return path


def valid_token(token):
    return bool(re.fullmatch(r"[A-Za-z0-9_-]{8,64}", str(token or "")))


def valid_value(value):
    text = str(value or "")
    return 0 < len(text) <= 200 and not any(ord(c) < 32 for c in text)


def fold(text):
    text = unicodedata.normalize("NFKD", str(text or "").casefold().translate(str.maketrans({"ł": "l", "ø": "o", "đ": "d", "ß": "ss"})))
    text = "".join(c for c in text if not unicodedata.combining(c)).replace("&", " and ")
    return " ".join(re.sub(r"[\W_]+", " ", text).split())


# ── zamek i wymiana plików (strona discovera i workera) ─────────────────────────────────────────────────────────────────────────

class Lock:
    """Zamek plikowy (O_EXCL). Przeterminowany (proces padł w trakcie) jest przejmowany."""

    def __init__(self, directory, timeout=0.0, now=time.time, sleep=time.sleep):
        self.path = Path(directory) / "lock"
        self.timeout, self.now, self.sleep = timeout, now, sleep
        self.held = False

    def acquire(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        deadline = self.now() + self.timeout
        while True:
            try:
                fd = os.open(str(self.path), os.O_CREAT | os.O_EXCL | os.O_WRONLY)
                with os.fdopen(fd, "w") as handle:
                    handle.write(json.dumps({"pid": os.getpid(), "at": self.now()}))
                self.held = True
                return True
            except FileExistsError:
                try:
                    if self.now() - self.path.stat().st_mtime > LOCK_STALE_S:
                        self.path.unlink(missing_ok=True)
                        continue
                except OSError:
                    continue
                if self.now() >= deadline:
                    return False
                self.sleep(0.2)

    def release(self):
        if self.held:
            self.path.unlink(missing_ok=True)
            self.held = False

    def __enter__(self):
        if not self.acquire():
            raise BlockingIOError("Trwa już inna naprawa biblioteki — spróbuj za chwilę.")
        return self

    def __exit__(self, *exc):
        self.release()


def submit(directory, payload, timeout=60.0, poll=0.4, now=time.time, sleep=time.sleep):
    """Zostawia prośbę dla Workera i czeka na odpowiedź. Zwraca jej JSON albo {"pending": True, "request": id}, gdy nie doczekała się."""
    folder = queue_dir(directory)
    folder.mkdir(parents=True, exist_ok=True)
    request_id = uuid.uuid4().hex
    body = json.dumps({**payload, "v": VERSION, "at": now()}, ensure_ascii=False)
    tmp = folder / f"{request_id}.tmp"
    tmp.write_text(body, encoding="utf-8")
    tmp.replace(folder / f"{request_id}.req")
    deadline = now() + timeout
    while True:
        response = folder / f"{request_id}.res"
        if response.exists():
            try:
                data = json.loads(response.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                data = {"ok": False, "error": "Nieczytelna odpowiedź kontenera beets."}
            response.unlink(missing_ok=True)
            return data
        if now() >= deadline:
            return {"pending": True, "request": request_id}
        sleep(poll)


# ── tagi i obrazy w plikach ───────────────────────────────────────────────────────────────────────────────────────────────────

class MediaFileBackend:
    """Prawdziwe odczyty i zapisy tagów przez `mediafile` (biblioteka beets)."""

    def _open(self, path):
        from mediafile import MediaFile
        return MediaFile(str(path))

    def read(self, path, field):
        return str(getattr(self._open(path), field, "") or "")

    def write(self, path, field, value):
        media = self._open(path)
        setattr(media, field, value)
        media.save()

    def image(self, path):
        """(bajty, rozszerzenie) pierwszego wbudowanego obrazu albo None."""
        for image in getattr(self._open(path), "images", None) or []:
            ext = {"image/jpeg": ".jpg", "image/png": ".png", "image/webp": ".webp"}.get(getattr(image, "mime_type", ""), "")
            if image.data and ext:
                return bytes(image.data), ext
        return None


def sniff_image(data):
    """Rozszerzenie po bajtach początkowych albo None, gdy to nie obraz."""
    if data[:3] == b"\xff\xd8\xff":
        return ".jpg"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return ".png"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return ".webp"
    return None


def http_get(url, timeout=15, limit=IMAGE_LIMIT):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        data = response.read(limit + 1)
    if len(data) > limit:
        raise ValueError("odpowiedź za duża")
    return data


def similar(a, b):
    """Czy nazwa z wyszukiwarki to ten sam wykonawca/album (jedna zawiera drugą po uproszczeniu pisowni)."""
    a, b = fold(a), fold(b)
    return bool(a and b) and (a == b or a in b or b in a)


def cover_candidates(artist, album, fetch=http_get):
    """Adresy okładek z iTunes i Deezera dla albumu (tylko trafienia, w których zgadza się i wykonawca, i album)."""
    urls = []
    try:
        query = urllib.parse.urlencode({"term": f"{artist} {album}", "entity": "album", "media": "music", "limit": 8})
        for row in json.loads(fetch("https://itunes.apple.com/search?" + query)).get("results", []):
            art = row.get("artworkUrl100") or ""
            if art and similar(row.get("collectionName"), album) and similar(row.get("artistName"), artist):
                urls.append(("itunes", re.sub(r"\d+x\d+bb", "1200x1200bb", art)))
    except (OSError, ValueError):
        pass
    try:
        query = urllib.parse.urlencode({"q": f'artist:"{artist}" album:"{album}"', "limit": 8})
        for row in json.loads(fetch("https://api.deezer.com/search/album?" + query)).get("data", []):
            art = row.get("cover_xl") or row.get("cover_big") or ""
            if art and similar(row.get("title"), album) and similar((row.get("artist") or {}).get("name"), artist):
                urls.append(("deezer", art))
    except (OSError, ValueError):
        pass
    return urls


def existing_cover(folder):
    try:
        for path in Path(folder).iterdir():
            if path.is_file() and path.suffix.lower() in IMAGE_EXT and path.stem.lower() in COVER_NAMES:
                return path
    except OSError:
        pass
    return None


# ── Worker ───────────────────────────────────────────────────────────────────────────────────────────────────────────────

class Worker:
    def __init__(self, music, directory, log=log_default, backend=None, fetch=http_get, now=time.time):
        self.music, self.directory = Path(music), Path(directory)
        self.log, self.backend, self.fetch, self.now = log, backend or MediaFileBackend(), fetch, now

    # prośby ----------------------------------------------------------------------------------------------------------------

    def handle(self, request):
        op = request.get("op")
        try:
            if op == "tags":
                return self.op_tags(request)
            if op == "restore_tags":
                return self.op_restore_tags(request)
            if op == "cover":
                return self.op_cover(request)
            if op == "undo_cover":
                return self.op_undo_cover(request)
        except (ValueError, OSError) as e:
            return {"ok": False, "error": str(e)[:200]}
        except Exception as e:  # np. uszkodzony plik w bibliotece mediafile — jedna prośba nie może zatrzymać Workera
            return {"ok": False, "error": f"{type(e).__name__}: {str(e)[:160]}"}
        return {"ok": False, "error": f"nieznana operacja: {op}"}

    def op_tags(self, request):
        field, old, new, token = request.get("field"), str(request.get("from") or ""), request.get("to"), request.get("token")
        files = request.get("files")
        if field not in TAG_FIELDS or not valid_value(new) or not valid_token(token) or not isinstance(files, list) or not files:
            raise ValueError("niepoprawna prośba o zmianę tagów")
        if len(files) > 50:
            raise ValueError("za dużo plików naraz")
        entries, skipped, errors = [], 0, []
        for rel in files:
            try:
                path = safe_rel(self.music, rel)
                if not path.is_file():
                    raise ValueError("brak pliku")
                current = self.backend.read(path, field)
            except Exception as e:  # nieczytelny plik pomijamy, nie przerywamy reszty
                errors.append(f"{rel}: {str(e)[:80]}")
                continue
            if current != old:
                skipped += 1      # ktoś zmienił tag od czasu audytu — nie nadpisujemy
                continue
            entries.append({"path": str(rel), "field": field, "old": current, "new": new, "done": False})
        backup = backup_dir(self.directory) / f"{token}.json"
        backup.parent.mkdir(parents=True, exist_ok=True)
        # kopia PRZED zapisem: gdyby proces padł w połowie, wiadomo, co cofnąć
        self.write_backup(backup, {"token": token, "at": self.now(), "kind": "tags", "files": entries})
        changed = 0
        for entry in entries:
            try:
                self.backend.write(safe_rel(self.music, entry["path"]), field, new)
                entry["done"] = True
                changed += 1
            except Exception as e:
                errors.append(f"{entry['path']}: {str(e)[:80]}")
        self.write_backup(backup, {"token": token, "at": self.now(), "kind": "tags", "files": entries})
        self.log(f"tagi „{field}”: zmieniono {changed}, pominięto {skipped}, błędy {len(errors)}")
        return {"ok": changed > 0 or not errors, "changed": changed, "skipped": skipped, "errors": errors[:10]}

    def op_restore_tags(self, request):
        token = request.get("token")
        if not valid_token(token):
            raise ValueError("niepoprawny token")
        backup = backup_dir(self.directory) / f"{token}.json"
        try:
            data = json.loads(backup.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            raise ValueError("nie ma kopii tych tagów (cofnięcie wygasło albo już było)")
        restored, skipped, errors = 0, 0, []
        for entry in data.get("files") or []:
            if not entry.get("done"):
                continue
            try:
                path = safe_rel(self.music, entry["path"])
                if not path.is_file() or self.backend.read(path, entry["field"]) != entry["new"]:
                    skipped += 1     # plik zmieniony od naszego zapisu: nie ruszamy
                    continue
                self.backend.write(path, entry["field"], entry["old"])
                restored += 1
            except Exception as e:
                errors.append(f"{entry.get('path')}: {str(e)[:80]}")
        if not errors:
            backup.unlink(missing_ok=True)
        self.log(f"cofnięcie tagów: przywrócono {restored}, pominięto {skipped}, błędy {len(errors)}")
        return {"ok": not errors, "restored": restored, "skipped": skipped, "errors": errors[:10]}

    def write_backup(self, path, data):
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        tmp.replace(path)

    def op_cover(self, request):
        folder = safe_rel(self.music, request.get("folder"))
        if not folder.is_dir():
            raise ValueError("nie ma folderu albumu")
        current = existing_cover(folder)
        if current is not None:
            return {"ok": True, "source": "exists", "file": current.relative_to(self.music.resolve()).as_posix(), "created": False}
        source, data, ext = None, None, None
        for rel in (request.get("songs") or [])[:30]:
            try:
                found = self.backend.image(safe_rel(self.music, rel))
            except Exception:
                continue
            if found and sniff_image(found[0]):
                source, (data, ext) = "embedded", (found[0], sniff_image(found[0]))
                break
        if data is None:
            for name, url in cover_candidates(request.get("artist") or "", request.get("album") or "", self.fetch):
                try:
                    blob = self.fetch(url)
                except (OSError, ValueError):
                    continue
                if sniff_image(blob) and len(blob) > 4000:
                    source, data, ext = name, blob, sniff_image(blob)
                    break
        if data is None:
            return {"ok": False, "error": "Nie znalazłem okładki ani w plikach, ani w iTunes i Deezerze."}
        target = folder / ("cover" + ext)
        with open(target, "xb") as handle:         # „x”: nigdy nie nadpisujemy cudzego pliku
            handle.write(data)
        digest = hashlib.sha256(data).hexdigest()
        rel = target.relative_to(self.music.resolve()).as_posix()
        self.log(f"okładka ({source}): {rel}")
        return {"ok": True, "source": source, "file": rel, "sha256": digest, "created": True}

    def op_undo_cover(self, request):
        path = safe_rel(self.music, request.get("file"))
        if path.suffix.lower() not in IMAGE_EXT or path.stem.lower() not in COVER_NAMES:
            raise ValueError("to nie wygląda na okładkę dodaną przez audyt")
        if not path.is_file():
            return {"ok": True, "removed": False}
        if hashlib.sha256(path.read_bytes()).hexdigest() != request.get("sha256"):
            raise ValueError("plik okładki został zmieniony po dodaniu — nie usuwam")
        path.unlink()
        return {"ok": True, "removed": True}

    # pętla ------------------------------------------------------------------------------------------------------------------

    def step(self):
        """Obsługuje jedną prośbę (najstarszą). Zwraca True, gdy coś zrobiono. Przeterminowane i uszkodzone wpisy kasuje."""
        folder = queue_dir(self.directory)
        try:
            names = sorted(folder.glob("*.req"), key=lambda p: p.stat().st_mtime)
        except OSError:
            return False
        for path in names:
            try:
                request = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(request, dict):
                    raise ValueError("nie obiekt")
            except (OSError, ValueError):
                path.unlink(missing_ok=True)
                continue
            if self.now() - float(request.get("at") or 0) > REQUEST_MAX_AGE_S:
                path.unlink(missing_ok=True)
                continue
            response = self.handle(request)
            if hasattr(self, "tracker"):
                self.tracker.progress()
            tmp = path.with_suffix(".tmp2")
            tmp.write_text(json.dumps(response, ensure_ascii=False), encoding="utf-8")
            tmp.replace(path.with_suffix(".res"))
            path.unlink(missing_ok=True)
            return True
        return False

    def prune(self):
        """Stare odpowiedzi i kopie tagów (starsze niż 90 dni) znikają same."""
        now = self.now()
        for folder, pattern, limit in ((queue_dir(self.directory), "*.res", RESPONSE_MAX_AGE_S),
                                       (backup_dir(self.directory), "*.json", BACKUP_MAX_AGE_S)):
            try:
                for path in folder.glob(pattern):
                    if now - path.stat().st_mtime > limit:
                        path.unlink(missing_ok=True)
            except OSError:
                pass

    def status(self):
        """Migawka dla worker-status.json (pisze ją osobny wątek)."""
        import workerstatus
        if not hasattr(self, "tracker"):
            self.tracker = workerstatus.Tracker()
        queue = workerstatus.count_files(queue_dir(self.directory), ".req")
        return self.tracker.snapshot("audit", queue, queue, heartbeat_at=round(getattr(self, "beat", self.now()), 1))

    def run_forever(self, idle=2.0, busy=0.1):
        self.log("audyt biblioteki: pilnuję kolejki próśb")
        last_prune = 0.0
        while True:
            try:
                self.beat = self.now()
                if self.now() - last_prune > 3600:
                    self.prune()
                    last_prune = self.now()
                time.sleep(busy if self.step() else idle)
            except Exception as e:
                self.log(f"audyt: {e}")
                time.sleep(30)


def start_background(music="/music", directory=None, log=log_default):
    """Uruchamia Worker w wątku demona; wołane z import_loop.py."""
    worker = Worker(os.environ.get("MUSIC_DIR", music), directory or os.environ.get("AUDIT_DIR") or "/config/audit", log)
    thread = threading.Thread(target=worker.run_forever, name="audit", daemon=True)
    thread.start()
    try:
        import workerstatus
        worker.tracker = workerstatus.Tracker()
        workerstatus.start_reporter(worker.directory, worker.status, log=log)
    except Exception as e:  # raport stanu nie może przeszkodzić audytowi
        log(f"stan workera audytu nie wystartował: {e}")
    return worker
