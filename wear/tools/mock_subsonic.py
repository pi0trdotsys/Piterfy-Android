#!/usr/bin/env python3
"""Minimalny serwer Subsonic do prób aplikacji Piterfy Wear na emulatorze (bez prawdziwej biblioteki i bez haseł).

Uruchomienie:  python3 wear/tools/mock_subsonic.py [port]     (domyślnie 4533)
Z emulatora Wear OS serwer jest pod http://10.0.2.2:PORT, użytkownik `tester`, hasło `test`.
Udostępnia: ping, getAlbumList2, getArtists, getArtist, getAlbum, getPlaylists, getPlaylist, getStarred2, search3,
getPodcasts, getNewestPodcasts, getInternetRadioStations, getRandomSongs, star/unstar/scrobble (puste), getCoverArt (PNG)
i stream (generowany dźwięk WAV z obsługą Range). Tylko biblioteka standardowa. To narzędzie deweloperskie: nie trafia do APK.
"""
import hashlib, json, math, struct, sys, zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

USER, PASSWORD = "tester", "test"
RATE, SECONDS = 22050, 40

def song(i, album, artist, aid, rid):
    return {"id": f"s{i}", "title": f"Utwór {i}", "artist": artist, "album": album, "albumId": aid, "artistId": rid,
            "coverArt": aid, "duration": SECONDS, "track": i % 3 + 1}

ARTISTS = [{"id": "r1", "name": "Zespół Testowy", "albumCount": 2, "coverArt": "a1"}, {"id": "r2", "name": "Ścieżki Dźwiękowe", "albumCount": 1, "coverArt": "a3"}]
ALBUMS = {
    "a1": ("Pierwszy album", "Zespół Testowy", "r1", [1, 2, 3]),
    "a2": ("Drugi album z bardzo długą nazwą, która się nie mieści", "Zespół Testowy", "r1", [4, 5, 6]),
    "a3": ("Muzyka z filmu", "Ścieżki Dźwiękowe", "r2", [7, 8, 9]),
}

def album_obj(aid):
    name, artist, rid, nums = ALBUMS[aid]
    return {"id": aid, "name": name, "artist": artist, "artistId": rid, "coverArt": aid, "songCount": len(nums), "year": 2020 + len(aid)}

def songs_of(aid):
    name, artist, rid, nums = ALBUMS[aid]
    return [song(n, name, artist, aid, rid) for n in nums]

ALL_SONGS = [s for a in ALBUMS for s in songs_of(a)]
EPISODES = [
    {"id": "e1", "streamId": "s101", "channelId": "p1", "title": "Odcinek pierwszy", "coverArt": "a1", "duration": SECONDS, "status": "completed"},
    {"id": "e2", "streamId": "s102", "channelId": "p1", "title": "Odcinek drugi: dłuższy tytuł", "coverArt": "a1", "duration": SECONDS, "status": "completed"},
]

def body_for(method, q):
    if method == "ping": return {}
    if method == "getAlbumList2": return {"albumList2": {"album": [album_obj(a) for a in ALBUMS]}}
    if method == "getArtists": return {"artists": {"index": [{"name": "Z", "artist": ARTISTS}]}}
    if method == "getArtist": return {"artist": {"id": q.get("id", ""), "album": [album_obj(a) for a in ALBUMS if ALBUMS[a][2] == q.get("id")]}}
    if method == "getAlbum": return {"album": {"id": q["id"], "song": songs_of(q["id"])}}
    if method == "getPlaylists": return {"playlists": {"playlist": [{"id": "pl1", "name": "Na drogę", "songCount": 4, "coverArt": "a1"}]}}
    if method == "getPlaylist": return {"playlist": {"id": "pl1", "entry": ALL_SONGS[:4]}}
    if method == "getStarred2": return {"starred2": {"song": ALL_SONGS[:2], "album": [album_obj("a3")], "artist": []}}
    if method == "search3": return {"searchResult3": {"artist": ARTISTS[:1], "album": [album_obj("a1")], "song": ALL_SONGS[:3]}}
    if method == "getPodcasts": return {"podcasts": {"channel": [{"id": "p1", "title": "Podcast Testowy", "description": "Opis", "coverArt": "a1", "episode": EPISODES}]}}
    if method == "getNewestPodcasts": return {"newestPodcasts": {"episode": EPISODES}}
    if method == "getInternetRadioStations": return {"internetRadioStations": {"internetRadioStation": [{"id": "ir1", "name": "Radio Testowe", "streamUrl": "http://10.0.2.2:%d/radio" % PORT}]}}
    if method == "getRandomSongs": return {"randomSongs": {"song": ALL_SONGS}}
    if method in ("star", "unstar", "scrobble"): return {}
    return None

def wav(freq, seconds=SECONDS):
    frames = bytearray()
    for n in range(RATE * seconds):
        fade = min(1.0, n / 800, (RATE * seconds - n) / 800)
        frames += struct.pack("<h", int(9000 * fade * math.sin(2 * math.pi * freq * n / RATE)))
    header = b"RIFF" + struct.pack("<I", 36 + len(frames)) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, RATE, RATE * 2, 2, 16) + b"data" + struct.pack("<I", len(frames))
    return header + bytes(frames)

def png(color):
    def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    raw = b"".join(b"\x00" + bytes(color) * 64 for _ in range(64))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 64, 64, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")

class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args): sys.stderr.write("%s\n" % (fmt % args))

    def send_bytes(self, data, ctype, status=200, extra=None):
        self.send_response(status)
        self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(data))); self.send_header("Accept-Ranges", "bytes")
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers(); self.wfile.write(data)

    def do_GET(self):
        url = urlparse(self.path)
        if url.path == "/radio":
            return self.send_bytes(wav(330, 600), "audio/wav")
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        method = url.path.rsplit("/", 1)[-1].removesuffix(".view")
        if q.get("u") != USER or q.get("t") != hashlib.md5((PASSWORD + q.get("s", "")).encode()).hexdigest():
            return self.send_bytes(json.dumps({"subsonic-response": {"status": "failed", "version": "1.16.1", "error": {"code": 40, "message": "Wrong username or password"}}}).encode(), "application/json")
        if method == "getCoverArt":
            seed = sum(q.get("id", "").encode()) % 200
            return self.send_bytes(png((40 + seed % 150, 90 + seed % 100, 160 - seed % 100)), "image/png")
        if method == "stream":
            data = wav(220 + (sum(q.get("id", "").encode()) % 12) * 40)
            rng = self.headers.get("Range")
            if rng and rng.startswith("bytes="):
                start, _, end = rng[6:].partition("-")
                start = int(start or 0); end = int(end) if end else len(data) - 1
                return self.send_bytes(data[start:end + 1], "audio/wav", 206, {"Content-Range": f"bytes {start}-{end}/{len(data)}"})
            return self.send_bytes(data, "audio/wav")
        body = body_for(method, q)
        if body is None:
            body = {"status": "failed"}
        reply = {"subsonic-response": {"status": "ok", "version": "1.16.1", **body}}
        self.send_bytes(json.dumps(reply).encode(), "application/json")

PORT = 4533

if __name__ == "__main__":
    PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 4533
    print(f"Mock Subsonic na porcie {PORT}: użytkownik {USER}, hasło {PASSWORD}")
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
