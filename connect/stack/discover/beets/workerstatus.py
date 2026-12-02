"""Tętno wątków tła kontenera beets (fale dźwięku, cechy DJ, audyt biblioteki) dla karty „Stan serwera”.

Każdy worker ma w swoim folderze (features/, peaks/, audit/) mały plik `worker-status.json`, odświeżany co ~60 s przez OSOBNY wątek
(`start_reporter`), więc zapętlony albo zawieszony worker nie ucisza własnego raportu. Discover (health_background.py) czyta te pliki i
porównuje: kiedy ostatnio był postęp, ile jest do zrobienia i czy procesor zużywa się bez postępu.

  worker            nazwa wątku ("djfeatures", "peaks", "audit")
  at                kiedy zapisano ten plik (unix, s)
  heartbeat_at      ostatnia oznaka życia pętli workera (null, gdy worker jej nie zgłasza)
  progress_at       kiedy ostatnio coś policzono; gdy nic nie czeka, liczy się jako „teraz” (bezczynność to nie awaria)
  cpu_s             sekundy CPU całego procesu (user+system), narastające
  cpu_at_progress   cpu_s w chwili ostatniego postępu: różnica to CPU zużyte „bez postępu”
  queue / backlog   prośby w kolejce / prośby plus zaległości do policzenia
  results           ile wyników leży w folderze
"""

import json
import os
import threading
import time
from pathlib import Path

try:
    import resource
except ImportError:  # nie na Linuksie
    resource = None

STATUS_NAME = "worker-status.json"


def cpu_seconds():
    """Sekundy CPU zużyte przez ten proces (wszystkie wątki)."""
    if resource is not None:
        usage = resource.getrusage(resource.RUSAGE_SELF)
        return round(usage.ru_utime + usage.ru_stime, 2)
    times = os.times()
    return round(times.user + times.system, 2)


def write(directory, data, name=STATUS_NAME):
    """Zapis atomowy (tmp + przemianowanie); błędy dysku nie mogą przewrócić workera."""
    try:
        folder = Path(directory)
        folder.mkdir(parents=True, exist_ok=True)
        tmp = folder / (name + ".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
        tmp.replace(folder / name)
        return True
    except OSError:
        return False


def read(directory, name=STATUS_NAME):
    try:
        data = json.loads((Path(directory) / name).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return data if isinstance(data, dict) else None


def count_files(folder, suffix=".json", skip=()):
    try:
        return sum(1 for entry in os.scandir(folder) if entry.name.endswith(suffix) and entry.name not in skip)
    except OSError:
        return 0


class Tracker:
    """Pamięta chwilę ostatniego postępu i CPU z tamtej chwili."""

    def __init__(self, now=time.time, cpu=cpu_seconds):
        self.now, self.cpu = now, cpu
        self.progress_at = now()
        self.cpu_at_progress = cpu()

    def progress(self):
        self.progress_at = self.now()
        self.cpu_at_progress = self.cpu()

    def snapshot(self, worker, queue, backlog, results=None, heartbeat_at=None):
        if backlog <= 0:
            self.progress()          # nic nie czeka: bezczynność nie jest przestojem
        return {"worker": worker, "at": round(self.now(), 1), "heartbeat_at": heartbeat_at,
                "progress_at": round(self.progress_at, 1), "cpu_s": self.cpu(), "cpu_at_progress": self.cpu_at_progress,
                "queue": int(queue), "backlog": int(backlog), "results": results}


def start_reporter(directory, build, every=60.0, log=print, sleep=time.sleep):
    """Wątek demona: co `every` s zapisuje `build()` do worker-status.json. Zwraca wątek."""
    def run():
        while True:
            try:
                write(directory, build())
            except Exception as e:  # raport nie może nigdy zatrzymać ani zaśmiecać pracy workera
                log(f"stan workera: {e}")
            sleep(every)

    thread = threading.Thread(target=run, name="worker-status", daemon=True)
    thread.start()
    return thread
