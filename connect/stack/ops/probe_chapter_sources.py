#!/usr/bin/env python3
"""Ile kanałów z listy podcastów ma jakiekolwiek źródło spisu treści (rozdziałów) i transkrypcji — pomiar na żywych feedach.

Użycie (z dowolnego katalogu, wymaga sieci):
    python3 connect/stack/ops/probe_chapter_sources.py wynik.json [connect/stack/discover/podcasts.txt]

Dla każdego kanału sprawdza najnowsze 8 odcinków feedu (transkrypcja `podcast:transcript`, `podcast:chapters`, znaczniki czasu w opisie)
oraz pierwsze 384 KB pliku najnowszego odcinka (ramki ID3 CHAP). Drukuje podsumowanie JSON (liczby kanałów na źródło, „którekolwiek”, lista
kanałów bez żadnego) i zapisuje wynik per kanał do pliku. Nic nie pobiera poza nagłówkiem pliku i nic nie zapisuje w bibliotece.
"""
import json
import os
import sys
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "discover"))
import episode_chapters as ec  # noqa: E402
import podcasts  # noqa: E402

HEAD_BYTES = 393216


def open_(url, rng=None, timeout=40):
    headers = {"User-Agent": podcasts.USER_AGENT}
    if rng:
        headers["Range"] = rng
    safe = urllib.parse.quote(url, safe="%/:=&?~#+!$,;'@()*[]")
    return urllib.request.urlopen(urllib.request.Request(safe, headers=headers), timeout=timeout)


def probe(show):
    out = {"name": show["name"], "feed": False, "tr": 0, "rss": 0, "notes": 0, "id3": 0, "episodes": 0}
    try:
        with open_(show["url"]) as response:
            feed = podcasts.parse_feed(response.read(15_000_000))
    except Exception as e:  # feed nie odpowiada albo jest uszkodzony: liczymy jako „brak”
        out["error"] = str(e)[:70]
        return out
    out["feed"] = True
    episodes = feed["episodes"][:8]
    out["episodes"] = len(episodes)
    out["tr"] = sum(1 for e in episodes if e.get("transcripts"))
    out["rss"] = sum(1 for e in episodes if e.get("chapters"))
    out["notes"] = sum(1 for e in episodes if ec.parse_notes(e.get("notes")))
    if episodes:
        try:
            with open_(episodes[0]["url"], rng=f"bytes=0-{HEAD_BYTES - 1}", timeout=25) as response:
                head = response.read(HEAD_BYTES)
            out["id3"] = len(ec.parse_id3_chapters(head)) if head[:3] == b"ID3" else 0
        except Exception:
            out["id3"] = 0
    return out


def main(argv):
    if not argv:
        print(__doc__)
        return 2
    path = argv[1] if len(argv) > 1 else os.path.join(HERE, "..", "discover", "podcasts.txt")
    shows = podcasts.load_shows(path, log=lambda *a: None)
    with ThreadPoolExecutor(8) as pool:
        results = list(pool.map(probe, shows))
    ok = [r for r in results if r["feed"]]
    has = lambda r: {"id3": r["id3"] > 0, "rss": r["rss"] > 0, "notes": r["notes"] > 0, "transcript": r["tr"] > 0}  # noqa: E731
    summary = {"shows": len(shows), "feeds_ok": len(ok)}
    for key in ("id3", "rss", "notes", "transcript"):
        summary[key] = sum(1 for r in ok if has(r)[key])
    summary["any_source"] = sum(1 for r in ok if any(has(r).values()))
    summary["without_any"] = [r["name"] for r in ok if not any(has(r).values())]
    summary["failed_feeds"] = [r["name"] for r in results if not r["feed"]]
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    with open(argv[0], "w", encoding="utf-8") as handle:
        json.dump(results, handle, ensure_ascii=False)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
