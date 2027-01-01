"""Buduje klipy Canvasu: pionowe, nieme pętle 6 s (720x1280, H.264) i plakaty, według clips.txt.

python3 connect/canvas/build.py <folder z nagraniami nazwa.mp4> [nazwy…]
Wynik: connect/canvas/out/<nazwa>.<skrót>.mp4 i .jpg (poza repozytorium) oraz pola „f” w connect/web/canvas-clips.json.
Koniec pętli przenika w początek, więc nie widać szwu. Skrót treści w nazwie pozwala trzymać plik w pamięci przeglądarki bez terminu.
"""
import hashlib, json, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT, DATA = HERE / "out", HERE.parent / "web/canvas-clips.json"


def ffmpeg(*args):
    subprocess.run(["ffmpeg", "-v", "error", "-y", *map(str, args)], stdin=subprocess.DEVNULL, check=True)


def build(row, raw):
    name, start, center, zoom, slow, _ = row
    zoom, slow = float(zoom), float(slow)
    size = f"trunc(min(iw\\,ih*9/16)*{zoom}/2)*2:trunc(min(iw*16/9\\,ih)*{zoom}/2)*2"
    graph = (f"[0:v]crop={size}:min(max(iw*{center}-ow/2\\,0)\\,iw-ow):(ih-oh)/2,scale=720:1280:flags=lanczos,setpts={slow}*(PTS-STARTPTS),"
             "fps=25,format=yuv420p,setsar=1,split[a][b];[a]trim=1:7,setpts=PTS-STARTPTS[A];[b]trim=0:1,setpts=PTS-STARTPTS[B];"
             "[A][B]xfade=transition=fade:duration=1:offset=5,format=yuv420p[v]")
    with tempfile.TemporaryDirectory() as tmp:
        clip, poster = Path(tmp) / "c.mp4", Path(tmp) / "p.jpg"
        ffmpeg("-threads", 2, "-ss", start, "-t", 7.2 / slow, "-i", raw / f"{name}.mp4", "-an", "-map_metadata", -1, "-filter_complex", graph, "-map", "[v]",
               "-c:v", "libx264", "-threads", 2, "-preset", "medium", "-profile:v", "high", "-crf", 25, "-maxrate", "1600k", "-bufsize", "3200k",
               "-movflags", "+faststart", clip)
        ffmpeg("-i", clip, "-frames:v", 1, "-vf", "scale=360:-2", "-q:v", 5, poster)
        stem = f"{name}.{hashlib.sha256(clip.read_bytes()).hexdigest()[:8]}"
        for old in OUT.glob(f"{name}.*"):
            old.unlink()
        (OUT / f"{stem}.mp4").write_bytes(clip.read_bytes())
        (OUT / f"{stem}.jpg").write_bytes(poster.read_bytes())
    return name, stem


def main(raw, only):
    OUT.mkdir(exist_ok=True)
    rows = [line.split() for line in (HERE / "clips.txt").read_text(encoding="utf-8").splitlines() if line.strip() and line[0] != "#"]
    data = json.loads(DATA.read_text(encoding="utf-8"))
    assert {r[0] for r in rows} == set(data["clips"]), "clips.txt i canvas-clips.json mają różne ujęcia"
    with ThreadPoolExecutor(4) as pool:
        for name, stem in pool.map(lambda r: build(r, raw), [r for r in rows if not only or r[0] in only]):
            data["clips"][name]["f"] = stem
    DATA.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    files = list(OUT.glob("*.mp4"))
    print(len(files), "klipów,", round(sum(f.stat().st_size for f in OUT.iterdir()) / 1e6, 1), "MB")


if __name__ == "__main__":
    main(Path(sys.argv[1]).resolve(), set(sys.argv[2:]))
