"""Stan odmów Last.fm po stronie discovera: DATA_DIR/lastfm-status.json, żeby karta „Stan serwera” mogła napisać
„Last.fm odrzuca klucz (403), pauza do 06:30”. Zapis tylko przy zmianie stanu (odmowa, początek pauzy, powrót do normy)."""

import json
import time
from pathlib import Path

NAME = "lastfm-status.json"


def save(data_dir, denied, blocked_until, last_code, now=None):
    """Zapisuje stan; błędy dysku (np. kontener tylko do odczytu) są ignorowane. Zwraca True, gdy zapisano."""
    now = time.time() if now is None else now
    try:
        folder = Path(data_dir)
        tmp = folder / (NAME + ".tmp")
        tmp.write_text(json.dumps({"at": round(now, 1), "denied": int(denied or 0), "blocked_until": round(float(blocked_until or 0), 1),
                                   "last_code": last_code}, separators=(",", ":")), encoding="utf-8")
        tmp.replace(folder / NAME)
        return True
    except OSError:
        return False
