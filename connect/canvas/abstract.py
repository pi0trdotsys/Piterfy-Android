"""Abstrakcyjne ujęcia Canvasu liczone wzorem (bez cudzych nagrań): python3 connect/canvas/abstract.py <folder na nagrania>

Ruch ma okres 6 s, tyle co pętla z build.py, więc przenikanie na końcu trafia w identyczną klatkę. Wymaga numpy i ffmpeg.
"""
import subprocess, sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

W, H, FPS, LOOP, SECONDS = 540, 960, 25, 6, 8
Y, X = np.mgrid[0:H, 0:W].astype(np.float32)
X, Y = (X - W / 2) / W, (Y - H / 2) / W
R, A = np.hypot(X, Y), np.arctan2(Y, X)
sin, cos = np.sin, np.cos


def ramp(v, *stops):
    """Kolor z listy (pozycja, (r, g, b)) dla wartości 0–1."""
    at = [s[0] for s in stops]
    return np.stack([np.interp(v, at, [s[1][i] for s in stops]) for i in range(3)], -1)


def warp(x, y, t, seed, depth=4):
    for i in range(1, depth + 1):
        x, y = (x + .55 / i * sin(i * 1.7 * y + t + seed * i + 1.3 * cos(t) / i),
                y + .55 / i * cos(i * 1.9 * x - t + seed * 2 + i))
    return x, y


def neon(t):
    x, y = warp(X * 2.2, Y * 2.2, t, .7)
    v = .5 + .5 * sin(2.2 * x + 1.5 * y)
    glow = np.exp(-40 * (sin(3 * x - y) * .5) ** 2)
    return ramp(v, (0, (6, 4, 26)), (.45, (70, 12, 130)), (.75, (225, 25, 140)), (1, (255, 130, 60))) + glow[..., None] * np.array([20, 70, 120])


def gold(t):
    x, y = warp(X * 1.8, Y * 1.8, t, 2.1, 5)
    h = sin(2.6 * x + cos(2.1 * y))
    gy, gx = np.gradient(h)
    light = np.clip(.35 + 26 * (gx * .6 - gy * .8), 0, 1)
    return ramp(light ** 1.6, (0, (4, 3, 3)), (.4, (52, 30, 8)), (.75, (190, 126, 34)), (1, (255, 236, 170)))


def tunnel(t):
    depth = .55 / (R + .06)
    ring = sin(9 * depth - 3 * t) * .5 + .5
    ray = np.abs(sin(6 * A + 1.4 * depth + t)) ** 14
    v = (ring ** 6 * .9 + ray * .8) * np.clip(R * 2.1, 0, 1)
    tint = ramp(.5 + .5 * sin(A + 1.5 * depth - t), (0, (20, 90, 255)), (.5, (150, 40, 255)), (1, (20, 240, 220)))
    return tint * v[..., None] + np.array([4, 4, 14])


def aurora(t):
    out = ramp((Y + .9) / 1.8, (0, (3, 6, 24)), (1, (4, 20, 34)))
    for k, color in enumerate(((40, 255, 150), (40, 170, 255), (170, 60, 255))):
        line = -.25 + .16 * k + .14 * sin(2.3 * X + t + k * 2) + .06 * sin(6 * X - 2 * t + k)
        up = line - Y
        veil = np.where(up > 0, np.exp(-up * 3.2), np.exp(up * 22)) * (.62 + .38 * sin(26 * X + 5 * sin(3 * X + t) + k * 3))
        out = out + veil[..., None] * np.array(color) * .62
    return out


def ink(t):
    x, y = warp(X * 1.5 + .3, Y * 1.5, t, 4.4, 6)
    v = np.clip(.5 + .62 * sin(1.9 * x) * cos(1.6 * y), 0, 1)
    fold = np.abs(sin(3.1 * x + 2.3 * y)) ** .6
    return ramp(v, (0, (2, 8, 20)), (.4, (6, 62, 92)), (.7, (20, 160, 165)), (1, (244, 120, 84))) * (.45 + .55 * fold)[..., None]


SCENES = {"abstrakcja-neon": neon, "abstrakcja-zloto": gold, "abstrakcja-tunel": tunnel, "abstrakcja-zorza": aurora, "abstrakcja-tusz": ink}


def render(job):
    name, folder = job
    pipe = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-",
                             "-c:v", "libx264", "-threads", "2", "-crf", "14", "-pix_fmt", "yuv420p", str(folder / f"{name}.mp4")], stdin=subprocess.PIPE)
    grain = np.random.default_rng(7).normal(0, 1.6, (H, W, 1)).astype(np.float32)   # stałe ziarno: gradienty bez pasków
    loop = [np.clip(SCENES[name](np.float32(2 * np.pi * i / (LOOP * FPS))) + grain, 0, 255).astype(np.uint8).tobytes() for i in range(LOOP * FPS)]
    for i in range(SECONDS * FPS):
        pipe.stdin.write(loop[i % len(loop)])
    pipe.stdin.close()
    assert pipe.wait() == 0, name
    return name


if __name__ == "__main__":
    target = Path(sys.argv[1]).resolve()
    with ProcessPoolExecutor(3) as pool:
        for done in pool.map(render, [(name, target) for name in SCENES]):
            print(done)
