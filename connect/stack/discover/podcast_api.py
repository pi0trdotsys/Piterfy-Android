"""Trasy HTTP dla odtwarzacza podcastów (wszystkie z tokenem Navidrome, jak transcript/why/peaks):

  GET /piterfy-api/transcript/<id>/translate?lang=pl   tłumaczenie transkrypcji obok oryginału (transcript_translate.py)
      → {"lang","status":"ready|pending|unavailable","lines":[{"i","text"}]}
  GET /piterfy-api/podcast/<id>/chapters               rozdziały odcinka (episode_chapters.py): ID3, RSS, opis odcinka, transkrypcja
      → {"chapters":[{"start","title","end","source":"id3|rss|notes|transcript"}]}  (`source` opcjonalne)
  GET /piterfy-api/podcast/<id>/skips                  reklamy i sponsorzy do pominięcia (ad_skips.py)
      → {"status":"ready|pending|none","segments":[{"start","end","kind","confidence","source"}]}

`<id>` to id utworu w Navidrome (to samo, co w GET /piterfy-api/transcript/<id>). Nieznany utwór: 404; odcinek bez rozdziałów, reklam
albo transkrypcji: 200 z pustą listą (i status "none" / "unavailable"), żeby klient nie traktował braku danych jak błędu.
"""

import json
import threading
import urllib.parse
from pathlib import Path

import ad_skips
import episode_chapters
import transcript_translate
import transcripts

CACHE_NO = {"Cache-Control": "no-cache"}
CACHE_SHORT = {"Cache-Control": "private, max-age=300"}


def register_routes(profile_api, music_dir, data_dir=None, log=print, translator=None):
    """Dopisuje trzy trasy do serwera profile_api. `translator` można podmienić w testach."""
    transcript_folder = transcripts.directory(data_dir)
    chapters_folder = episode_chapters.directory(data_dir)
    skips_folder = ad_skips.directory(data_dir)
    translator = translator or transcript_translate.Translator(transcript_translate.directory(data_dir))
    skip_locks, skip_guard = {}, threading.Lock()

    def send(handler, code, body, headers=CACHE_NO):
        handler.send(code, json.dumps(body, ensure_ascii=False, separators=(",", ":")), "application/json", headers)

    def song_of(handler, match):
        """(ścieżka w bibliotece, utwór z Navidrome) albo ("", None), gdy token/utwór się nie zgadza."""
        song_id = urllib.parse.unquote(match.group(1))
        song = profile_api.navidrome_get(handler.navidrome_url, "/api/song/" + urllib.parse.quote(song_id, safe=""),
                                         handler.headers.get("X-ND-Authorization", ""))
        if not isinstance(song, dict) or not song.get("path"):
            return "", None
        return profile_api.library_key(song), song

    def duration_of(song):
        try:
            value = float(song.get("duration") or 0)
        except (TypeError, ValueError):
            return None
        return value if value > 0 else None

    def size_of(rel_path):
        try:
            return (Path(music_dir) / rel_path).stat().st_size
        except OSError:
            return None

    def translate_route(handler, match, user):
        rel, song = song_of(handler, match)
        if not rel:
            return send(handler, 404, {"error": "Nie znam tego utworu."})
        params = urllib.parse.parse_qs(urllib.parse.urlsplit(handler.path).query)
        try:
            lang = transcript_translate.clean_lang((params.get("lang") or ["pl"])[0])
        except ValueError as e:
            return send(handler, 400, {"error": str(e)})
        transcript, _ = transcripts.load_transcript(transcript_folder, rel)
        size = size_of(rel)
        if not transcript or size is None:      # bez transkrypcji nie ma czego tłumaczyć — to nie błąd klienta
            return send(handler, 200, {"lang": lang, "status": "unavailable", "lines": []})
        body = translator.answer(rel, size, transcript, lang)
        send(handler, 200, body, CACHE_NO if body["status"] != "ready" else CACHE_SHORT)

    def chapters_route(handler, match, user):
        rel, song = song_of(handler, match)
        if not rel:
            return send(handler, 404, {"error": "Nie znam tego utworu."})
        rows = episode_chapters.chapters_for(music_dir, rel, chapters_folder, duration_of(song),
                                             lambda: transcripts.load_transcript(transcript_folder, rel)[0])
        send(handler, 200, {"chapters": rows}, CACHE_SHORT)

    def skips_route(handler, match, user):
        rel, song = song_of(handler, match)
        if not rel:
            return send(handler, 404, {"error": "Nie znam tego utworu."})
        size = size_of(rel)
        if size is None:
            return send(handler, 404, {"error": "Brak pliku odcinka."})
        with skip_guard:
            lock = skip_locks.setdefault(rel, threading.Lock())
        if not lock.acquire(blocking=False):      # ten sam odcinek jest właśnie liczony przez inne zapytanie
            return send(handler, 200, {"status": "pending", "segments": []})
        try:
            duration = duration_of(song)
            chapters = episode_chapters.chapters_for(music_dir, rel, chapters_folder, duration)
            transcript, _ = transcripts.load_transcript(transcript_folder, rel)
            result = ad_skips.cached_analysis(skips_folder, rel, size, chapters, transcript, duration)
        finally:
            lock.release()
            with skip_guard:
                if len(skip_locks) > 200:
                    skip_locks.clear()
        send(handler, 200, {"status": result["status"], "segments": result["segments"]},
             CACHE_SHORT if result["status"] == "ready" else CACHE_NO)

    profile_api.register("GET", r"/piterfy-api/transcript/([^/]+)/translate", translate_route)
    profile_api.register("GET", r"/piterfy-api/podcast/([^/]+)/chapters", chapters_route)
    profile_api.register("GET", r"/piterfy-api/podcast/([^/]+)/skips", skips_route)
