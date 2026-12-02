"""Cechy audio dla płynnych przejść (tryb DJ) i kolejki „po energii”: tempo (BPM), tonacja (kod Camelot), energia,
długość wstępu i końcówki oraz położenie pierwszego uderzenia. Liczone w kontenerze beets (tylko tam jest ffmpeg),
obok fal dźwięku (peaks.py), tym samym wzorem: osobny wątek z niskim priorytetem, kolejka próśb od discovera, potem powoli
zaległości całej biblioteki. Discover (djfeatures_api.py) niczego nie dekoduje — czyta gotowe wyniki z FEATURES_DIR.

Układ FEATURES_DIR (jak PEAKS_DIR; ten sam folder `discover/beets` widzą oba kontenery):
  <klucz>.json          wynik (patrz `analyze`); klucz = skrót ścieżki + rozmiar + czas zmiany pliku (`peaks.cache_key`)
  <klucz>.bad           plik, którego nie udało się zdekodować (żeby nie ponawiać)
  queue/<klucz>.req     prośba o policzenie (pisze discover, kasuje worker)
  energy-dist.json      rozkład surowej energii w bibliotece (101 kwantyli) — z niego robi się energię 0–1 „względem biblioteki”

Analiza (numpy; kontener beets już go ma na potrzeby spectrum.py), jeden dekoder ffmpeg: mono 11025 Hz:
  tempo   — obwiednia „uderzeń” (log-widmo, strumień dodatnich zmian), autokorelacja, grzebień po wielokrotnościach okresu,
            rozkład „typowego” tempa jako wstępna preferencja, złożenie do 70–180; pewność z wyrazistości szczytu
  tonacja — chromagram z długich okien (8192) po poprawce strojenia, profile Krumhansla–Kesslera dur/moll → kod Camelot
  energia — głośność, jasność widma i gęstość uderzeń
  wstęp/końcówka — jak długo od początku/do końca poziom jest o ponad 6 dB niższy niż w środku utworu
Czyste funkcje dają się testować na sygnałach syntetycznych (test_dj_features.py); ffmpeg tylko w `decode`.
"""

import json
import math
import os
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import peaks  # noqa: E402  (wspólne: klucz pamięci podręcznej, kolejka próśb, znaczniki błędów, lista rozszerzeń)
import workerstatus  # noqa: E402  (tętno wątku dla karty „Stan serwera”)
from djfeatures_core import (BPM_MAX, BPM_MIN, NOTES, VERSION, camelot, clamp, dist_path, fold_bpm, key_name, load_quantiles,  # noqa: E402,F401
                             load_result, percentile_energy, public, quantiles_of, rebuild_distribution, valid)

SR = 11025
MAX_DECODE_S = 1200               # dłuższe nagrania (audycje) analizujemy po pierwszych 20 minutach
MIN_ANALYSIS_S = 8.0              # krótsze nagrania: tylko energia, bez tempa i tonacji
WINDOW_S = 150.0                  # tempo i tonację liczymy z okna ze środka utworu (najwyżej tyle sekund)
SEARCH_MIN, SEARCH_MAX = 56.0, 220.0
BPM_CONF_MIN = 0.22               # pewność poniżej tej wartości: tempo = null
KEY_CONF_MIN = 0.2
KEY_CONTRAST_MIN = 0.03           # rozrzut chromagramu (odchylenie/średnia): biały szum ~0,005; prawdziwa muzyka 0,06–0,15 (zmierzone na bibliotece)
KEY_CORR_MIN = 0.4                # najlepsza korelacja z profilem poniżej tego: brak tonacji (szum, perkusja, mowa)
DECODE_TIMEOUT_S = 600
BASS_MAX_HZ, BASS_WEIGHT = 260.0, 0.5   # chromagram basu (≤ 260 Hz) dokłada się do pełnego z tą wagą
FIRST_BEAT_OFFSET_S = 0.033        # opóźnienie obwiedni względem uderzenia, wyznaczone na sygnałach syntetycznych (test_dj_features)

# profile Krumhansla–Kesslera (C dur / C moll)
KK_MAJOR = np.array([6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88])
KK_MINOR = np.array([6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17])


# ── drobne funkcje czyste ──

# ── analiza sygnału (numpy) ──

def frame_rms_db(x, hop):
    """Poziom RMS w dB (0 dB = pełna skala) w oknach po 2·hop z krokiem hop. Sumuje kwadraty blokami (bez dużych kopii float64:
    dwudziestominutowa audycja nie zajmuje setek megabajtów)."""
    x = np.asarray(x, dtype=np.float32)
    if len(x) < 2 * hop:
        x = np.pad(x, (0, 2 * hop - len(x)))
    blocks = len(x) // hop
    squares = np.square(x[:blocks * hop], dtype=np.float32)
    per_block = squares.reshape(blocks, hop).sum(axis=1, dtype=np.float64)
    mean = (per_block[:-1] + per_block[1:]) / (2.0 * hop)
    return 10.0 * np.log10(mean + 1e-10)


def intro_outro(db, hop_s, drop_db=6.0, cap_s=60.0):
    """Wstęp i końcówka: czas od początku do pierwszego momentu, gdy poziom dochodzi na ≥ 1 s do (typowy − drop_db),
    oraz od ostatniego takiego momentu do końca. Typowy poziom to mediana środkowych 60% utworu (bez ciszy)."""
    n = len(db)
    if n < 20:
        return 0.0, 0.0
    middle = db[int(n * 0.2):int(n * 0.8)]
    middle = middle[middle > -55.0]
    if len(middle) < 5:
        return 0.0, 0.0
    level = float(np.median(middle)) - drop_db
    need = max(1, int(round(1.0 / hop_s)))
    loud = db >= level
    # pierwszy i ostatni moment, gdy poziom trzyma się ≥ 1 s
    run = np.convolve(loud.astype(np.int32), np.ones(need, dtype=np.int32), mode="valid")
    solid = np.nonzero(run >= need)[0]
    if len(solid) == 0:
        return 0.0, 0.0
    start = solid[0] * hop_s
    end = (solid[-1] + need) * hop_s
    total = n * hop_s
    return round(min(cap_s, max(0.0, start)), 2), round(min(cap_s, max(0.0, total - end)), 2)


def stft_mag(x, n_fft, hop, window=None):
    """Widmo amplitudowe (klatki × biny) w blokach, żeby nie trzymać w pamięci pośrednich kopii całego utworu."""
    window = np.hanning(n_fft).astype(np.float32) if window is None else window
    n = len(x)
    if n < n_fft:
        x = np.pad(x, (0, n_fft - n))
        n = n_fft
    frames = (n - n_fft) // hop + 1
    out = np.empty((frames, n_fft // 2 + 1), dtype=np.float32)
    block = 1024
    view = np.lib.stride_tricks.sliding_window_view(x.astype(np.float32), n_fft)[::hop]
    for a in range(0, frames, block):
        chunk = view[a:a + block] * window
        out[a:a + len(chunk)] = np.abs(np.fft.rfft(chunk, axis=1))
    return out


ONSET_FFT, ONSET_HOP = 512, 128


def onset_envelope(x, sr=SR):
    """(obwiednia uderzeń, klatek/s, jasność widma w Hz na klatkę). Strumień dodatnich zmian log-widma, bez średniej lokalnej.
    Próbowałem wersji wielopasmowej (każde pasmo osobno): te same trafienia na prawdziwych utworach, ale gorzej skalibrowana pewność."""
    mag = stft_mag(x, ONSET_FFT, ONSET_HOP)
    top = int(4500 / (sr / ONSET_FFT))
    logmag = np.log1p(60.0 * mag[:, 1:top])
    flux = np.maximum(0.0, np.diff(logmag, axis=0)).sum(axis=1)
    flux = np.concatenate(([0.0], flux))
    fps = sr / ONSET_HOP
    smooth = max(3, int(round(0.7 * fps)) | 1)          # lokalna średnia ~0,7 s: zostają same wybicia
    kernel = np.ones(smooth) / smooth
    env = np.maximum(0.0, flux - np.convolve(flux, kernel, mode="same"))
    freqs = np.arange(mag.shape[1]) * (sr / ONSET_FFT)
    power = mag.astype(np.float64)
    centroid = (power * freqs).sum(axis=1) / (power.sum(axis=1) + 1e-9)
    return env, fps, centroid


def _gauss(sigma):
    half = int(math.ceil(sigma * 3))
    t = np.arange(-half, half + 1)
    k = np.exp(-0.5 * (t / sigma) ** 2)
    return k / k.sum()


def tempo_scores(env, fps):
    """(tempa, wyniki grzebienia, wyniki z preferencją) po siatce 56–220 BPM co 0,25, albo None, gdy obwiednia jest za słaba."""
    if len(env) < int(fps * 6) or float(env.max()) <= 1e-6:
        return None
    env = env / (env.std() + 1e-9)
    smooth = np.convolve(env, _gauss(1.6), mode="same")
    n = len(smooth)
    size = 1 << int(math.ceil(math.log2(2 * n)))
    spec = np.fft.rfft(smooth - smooth.mean(), n=size)
    ac = np.fft.irfft(spec * np.conj(spec), n=size)[:n]
    if ac[0] <= 1e-9:
        return None
    ac = ac / ac[0]
    # korekta „trójkąta”: im większe przesunięcie, tym mniej próbek się nakłada
    ac = ac * (n / np.maximum(1.0, n - np.arange(n)))
    bpms = np.arange(SEARCH_MIN, SEARCH_MAX + 0.01, 0.25)
    lags = 60.0 * fps / bpms
    grid = np.arange(n)

    def at(lag):
        return np.interp(lag, grid, ac, right=0.0)

    score = at(lags) + 0.5 * at(2 * lags) + 0.25 * at(4 * lags)
    prior = np.exp(-0.5 * (np.log2(bpms / 120.0) / 0.85) ** 2)
    return bpms, score, score * (0.55 + 0.45 * prior)


def tempo_from_envelope(env, fps):
    """(bpm, pewność) z obwiedni uderzeń: autokorelacja po wygładzeniu + grzebień po wielokrotnościach okresu + preferencja
    „typowego” tempa. Zwraca (None, pewność), gdy nie ma wyraźnego tempa."""
    scores = tempo_scores(env, fps)
    if scores is None:
        return None, 0.0
    bpms, score, weighted = scores
    best = int(np.argmax(weighted))
    peak = float(score[best])
    if peak <= 0:
        return None, 0.0
    # pewność z siły okresowości (autokorelacja po grzebieniu): szum daje ~0,03–0,06, wyraźny rytm 0,3–2; skala logarytmiczna
    conf = clamp(math.log10(1.0 + 10.0 * peak) / 1.3)
    return fold_bpm(float(bpms[best])), round(conf, 3)


def refine_beat_grid(env, fps, bpm, span=0.015, steps=61):
    """Dostraja tempo i fazę siatki uderzeń razem: w okolicy wykrytego tempa (±1,5%) szuka pary (tempo, faza) o największej
    sumie obwiedni w punktach siatki. Poprawia dokładność tempa do ~0,1 BPM i zapobiega dryfowi fazy w długim oknie.
    Zwraca (bpm, faza w klatkach) albo (bpm, None), gdy obwiednia jest za krótka."""
    grid = np.arange(len(env))
    best = (-1.0, bpm, None)
    for scale in np.linspace(1.0 - span, 1.0 + span, steps):
        candidate = bpm * scale
        period = 60.0 * fps / candidate
        if period < 2 or len(env) < period * 4:
            return bpm, None
        count = int((len(env) - 1) // period)
        ks = np.arange(count)
        phases = np.arange(0.0, period, 0.5)
        positions = phases[:, None] + ks[None, :] * period
        sums = np.interp(positions.ravel(), grid, env).reshape(positions.shape).sum(axis=1)
        i = int(np.argmax(sums))
        if sums[i] > best[0]:
            best = (float(sums[i]), candidate, float(phases[i]))
    return best[1], best[2]


def first_beat_time(phase, fps, bpm, start_s):
    """Czas (s) pierwszego uderzenia nie wcześniejszego niż `start_s` na siatce o fazie `phase` (w klatkach obwiedni)."""
    first = phase / fps + FIRST_BEAT_OFFSET_S
    spb = 60.0 / bpm
    if first < start_s - 1e-6:
        first += math.ceil((start_s - first) / spb - 1e-9) * spb
    return round(first, 3)


def chroma_vector(x, sr=SR):
    """Uśredniony chromagram (12 klas wysokości, 0 = C) z długich okien po poprawce strojenia."""
    n_fft, hop = 8192, 4096
    mag = stft_mag(x, n_fft, hop)
    freqs = np.arange(mag.shape[1]) * (sr / n_fft)
    sel = np.nonzero((freqs >= 65.0) & (freqs <= 2100.0))[0]
    if len(sel) == 0:
        return None
    spec = mag[:, sel] ** 0.5
    pitch = 69.0 + 12.0 * np.log2(freqs[sel] / 440.0)
    # strojenie: kołowa średnia odchyłek od najbliższego półtonu, ważona energią szczytów widma
    mean_spec = spec.mean(axis=0)
    peaks_mask = np.zeros(len(sel), dtype=bool)
    peaks_mask[1:-1] = (mean_spec[1:-1] > mean_spec[:-2]) & (mean_spec[1:-1] >= mean_spec[2:])
    dev = pitch - np.round(pitch)
    weight = mean_spec * peaks_mask
    angle = 2 * math.pi * dev
    tuning = math.atan2(float((weight * np.sin(angle)).sum()), float((weight * np.cos(angle)).sum())) / (2 * math.pi)
    classes = np.round(pitch - tuning).astype(int) % 12
    onehot = np.zeros((len(sel), 12))
    onehot[np.arange(len(sel)), classes] = 1.0

    def averaged(columns):
        # biny FFT są równo rozłożone w Hz, więc klasy wysokości dostają różną ich liczbę; bez wyrównania chromagram szumu
        # miałby stały, nierówny wzór, który dałby się dopasować do jakiejś tonacji — dzielimy przez liczbę binów klasy
        counts = np.maximum(onehot[columns].sum(axis=0), 1.0)
        part = (spec[:, columns] @ onehot[columns]) / counts
        norm = part.sum(axis=1, keepdims=True)
        part = np.where(norm > 1e-9, part / np.maximum(norm, 1e-9), 0.0)
        return part.mean(axis=0)

    full = averaged(np.arange(len(sel)))
    bass = averaged(np.nonzero(freqs[sel] <= BASS_MAX_HZ)[0])      # same nuty basu wskazują tonikę (odróżniają dur od względnego moll)
    vector = full + BASS_WEIGHT * bass
    return vector if vector.sum() > 1e-9 else None


def key_from_chroma(chroma):
    """(kod Camelot, pewność) z wektora 12 klas wysokości: korelacja z 24 profilami Krumhansla–Kesslera."""
    if chroma is None or float(np.mean(chroma)) < 1e-9 or float(np.std(chroma) / np.mean(chroma)) < KEY_CONTRAST_MIN:
        return None, 0.0        # płaski chromagram (szum, sama perkusja, mowa): nie ma tonacji
    scores = []
    for pc in range(12):
        for minor, profile in ((False, KK_MAJOR), (True, KK_MINOR)):
            scores.append((float(np.corrcoef(chroma, np.roll(profile, pc))[0, 1]), pc, minor))
    scores.sort(reverse=True)
    best, second = scores[0], scores[1]
    gap = best[0] - second[0]
    conf = clamp(gap / 0.12) * clamp((best[0] - 0.25) / 0.4)
    if conf < KEY_CONF_MIN or best[0] < KEY_CORR_MIN:
        return None, round(conf, 3)
    return camelot(best[1], best[2]), round(conf, 3)


def energy_raw(db, centroid, env, fps):
    """Surowa energia 0–1: głośność, jasność widma i gęstość uderzeń (przeliczana na względną przez rozkład biblioteki)."""
    live = db[db > -55.0]
    if len(live) < 5:
        return 0.0
    loudness = clamp((float(live.mean()) + 30.0) / 22.0)
    bright = clamp((float(np.median(centroid[centroid > 0])) - 600.0) / 3000.0) if np.any(centroid > 0) else 0.0
    if len(env) > fps * 3 and float(env.max()) > 1e-6:
        threshold = float(env.mean() + env.std())
        local = (env[1:-1] > env[:-2]) & (env[1:-1] >= env[2:]) & (env[1:-1] > threshold)
        rate = float(local.sum()) / (len(env) / fps)
    else:
        rate = 0.0
    density = clamp((rate - 0.5) / 3.5)
    return round(0.5 * loudness + 0.25 * bright + 0.25 * density, 4)


def middle_window(x, sr, seconds):
    """Fragment środka utworu o długości najwyżej `seconds` (całość, gdy utwór jest krótszy)."""
    want = int(seconds * sr)
    if len(x) <= want:
        return x, 0.0
    start = (len(x) - want) // 2
    return x[start:start + want], start / sr


def analyze(x, sr=SR):
    """Cechy utworu z próbek mono (float −1..1, 11025 Hz): słownik gotowy do zapisu (patrz kontrakt w djfeatures_api.py)."""
    x = np.asarray(x, dtype=np.float32)
    duration = len(x) / sr
    hop_s = 0.05
    db = frame_rms_db(x, int(sr * hop_s))
    intro_s, outro_s = intro_outro(db, hop_s)
    result = {"v": VERSION, "duration": round(duration, 2), "bpm": None, "bpm_conf": 0.0, "key": None, "key_conf": 0.0,
              "energy_raw": 0.0, "intro_s": intro_s, "outro_s": outro_s, "first_beat_s": None}
    if duration < MIN_ANALYSIS_S or float(np.abs(x).max()) < 1e-4:
        result["energy_raw"] = energy_raw(db, np.zeros(1), np.zeros(1), 1.0) if duration >= 1 else 0.0
        return result
    window, offset = middle_window(x, sr, WINDOW_S)
    env, fps, centroid = onset_envelope(window, sr)
    bpm, conf = tempo_from_envelope(env, fps)
    result["bpm_conf"] = conf
    if bpm and conf >= BPM_CONF_MIN:
        bpm, phase = refine_beat_grid(env, fps, bpm)
        result["bpm"] = round(bpm, 1)
        if phase is not None and offset == 0.0:          # faza ma sens tylko dla okna zaczynającego się od początku utworu
            result["first_beat_s"] = first_beat_time(phase, fps, bpm, intro_s)
    key_source, _ = middle_window(x, sr, 120.0)
    code, key_conf = key_from_chroma(chroma_vector(key_source, sr))
    result["key"], result["key_conf"] = code, key_conf
    result["energy_raw"] = energy_raw(db, centroid, env, fps)
    return result


# ── dekodowanie (ffmpeg) i praca w tle ──

def decode(path, timeout=DECODE_TIMEOUT_S, max_seconds=MAX_DECODE_S):
    """Dekoduje plik ffmpegiem do mono 11025 Hz i zwraca tablicę float32 (−1..1); rzuca ValueError/OSError."""
    cmd = ["ffmpeg", "-v", "error", "-nostdin", "-t", str(max_seconds), "-i", str(path), "-map", "0:a:0", "-ac", "1",
           "-ar", str(SR), "-f", "s16le", "-acodec", "pcm_s16le", "-"]
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                            preexec_fn=peaks.nice if os.name == "posix" else None)
    try:
        data, _ = proc.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.communicate()
        raise ValueError("dekodowanie trwa za długo")
    if not data:
        raise ValueError("brak dźwięku w pliku")
    return np.frombuffer(data[:len(data) - len(data) % 2], dtype="<i2").astype(np.float32) / 32768.0


ANALYSIS_TIMEOUT_S = 120          # jedna analiza dłuższa niż to jest przerywana, a plik oznaczany jako zły
STALL_S = 900                     # wątek bez oznaki życia tak długo restartuje proces (patrz `watch`)


def compute_here(path):
    """Analiza w tym procesie (używana przez podproces `--analyze` i w testach)."""
    return analyze(decode(path))


def compute(path, timeout=ANALYSIS_TIMEOUT_S):
    """Analiza w OSOBNYM procesie z limitem czasu, ze zmniejszonym priorytetem. Zapętlona albo zawieszona analiza (29.11 jeden wątek
    kręcił się na 100% rdzenia przez ponad dwie doby i zatrzymał całą kolejkę) nie może zablokować pracy: podproces da się zabić.
    Rzuca ValueError/OSError jak `decode`."""
    cmd = [sys.executable, str(Path(__file__).resolve()), "--analyze", str(path)]
    nice = shutil.which("nice")
    if nice:
        cmd = [nice, "-n", "15", *cmd]
    try:
        done = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
    except subprocess.TimeoutExpired:
        raise ValueError(f"analiza trwa dłużej niż {timeout} s")
    if done.returncode != 0:
        raise ValueError((done.stderr.decode("utf-8", "replace").strip().splitlines() or ["analiza się nie udała"])[-1][:160])
    try:
        return json.loads(done.stdout.decode("utf-8"))
    except ValueError:
        raise ValueError("analiza zwróciła nieczytelny wynik")


class Worker:
    """Wątek w tle kontenera beets: najpierw prośby z kolejki, potem powoli zaległości całej biblioteki (bez podcastów)."""

    def __init__(self, music, directory, log=print, compute_fn=compute):
        self.music, self.directory, self.log, self.compute = Path(music), Path(directory), log, compute_fn
        self.todo, self.scanned_at, self.since_dist = [], 0.0, 0
        self.heartbeat = time.time()          # ostatnia oznaka życia wątku (czyta `watch`)
        self.tracker = workerstatus.Tracker()  # chwila ostatniego postępu (karta „Stan serwera”)

    def key_for(self, rel):
        try:
            st = (self.music / rel).stat()
        except OSError:
            return None
        return peaks.cache_key(rel, st.st_mtime, st.st_size)

    def process(self, key, rel):
        path = self.music / rel
        if not path.is_file():
            return False
        try:
            peaks.save_result(self.directory, key, self.compute(path))
            self.tracker.progress()
        except (ValueError, OSError, MemoryError) as e:
            peaks.mark_bad(self.directory, key)
            self.tracker.progress()          # zły plik odłożony to też posunięcie kolejki, nie przestój
            self.log(f"Cechy audio się nie policzyły ({rel}): {str(e)[:120]}")
            return False
        self.since_dist += 1
        if self.since_dist >= 200:           # rozkład energii odświeżamy co ~200 utworów
            self.since_dist = 0
            rebuild_distribution(self.directory)
        return True

    def status(self):
        """Migawka dla worker-status.json (pisze ją osobny wątek, więc zapętlony worker nie ucisza raportu)."""
        queue = workerstatus.count_files(peaks.queue_dir(self.directory), ".req")
        return self.tracker.snapshot("djfeatures", queue, queue + len(self.todo),
                                     results=workerstatus.count_files(self.directory, ".json", skip=(dist_path(self.directory).name,)),
                                     heartbeat_at=round(self.heartbeat, 1))

    def scan_library(self):
        present, todo = [], []
        for path in self.music.rglob("*"):
            try:
                if path.suffix.lower() not in peaks.AUDIO or not path.is_file():
                    continue
                rel = path.relative_to(self.music).as_posix()
                st = path.stat()
            except OSError:
                continue
            key = peaks.cache_key(rel, st.st_mtime, st.st_size)
            present.append(key)
            if rel.startswith("Podcasty/"):
                continue
            if not peaks.result_path(self.directory, key).exists() and not peaks.is_bad(self.directory, key):
                todo.append((key, rel))
        keep = set(present)
        if keep:   # pusta lista (odmontowany dysk) niczego nie kasuje
            for name in peaks.stale_results(self.directory, present):
                if name != dist_path(self.directory).name:
                    (self.directory / name).unlink(missing_ok=True)
        self.todo, self.scanned_at = todo, time.time()
        if not dist_path(self.directory).exists() or not todo:
            rebuild_distribution(self.directory)

    def step(self, rescan_every=900):
        for key, rel in peaks.read_queue(self.directory):
            if load_result(self.directory, key) is None and not peaks.is_bad(self.directory, key):
                real = self.key_for(rel)
                if real is not None and real != key:
                    peaks.done(self.directory, key)
                    key = real
                self.process(key, rel)
            peaks.done(self.directory, key)
            self.tracker.progress()          # obsłużona prośba (także o zniknięty plik) to postęp
            return True
        if not self.todo and time.time() - self.scanned_at > rescan_every:
            try:
                self.scan_library()
            except OSError as e:
                self.log(f"Przegląd biblioteki dla cech audio się nie udał: {e}")
                self.scanned_at = time.time()
        while self.todo:
            key, rel = self.todo.pop()
            if not peaks.result_path(self.directory, key).exists() and not peaks.is_bad(self.directory, key):
                self.process(key, rel)
                return True
        return False

    def run_forever(self, idle=4.0, busy=0.5):
        self.log("cechy audio (tempo, tonacja, energia): pilnuję kolejki i liczę zaległości")
        while True:
            try:
                self.heartbeat = time.time()
                busy_now = self.step()
                self.heartbeat = time.time()
                time.sleep(busy if busy_now else idle)
            except Exception as e:   # wątek tła nie może paść od jednego złego pliku
                self.log(f"cechy audio: {e}")
                time.sleep(30)


def watch(worker, log=print, stall_s=STALL_S, every=60.0, exit_fn=None, sleep=time.sleep, now=time.time):
    """Strażnik: gdy wątek roboczy nie daje znaku życia przez `stall_s` sekund (zapętlenie poza analizą, której podproces i tak
    przerywa), kończy proces. Kontener beets ma `restart: unless-stopped`, więc wstaje od nowa i kolejka rusza dalej. Zwraca po
    wykonaniu `exit_fn` (w testach); w produkcji `os._exit` nie wraca."""
    exit_fn = exit_fn or (lambda code: os._exit(code))
    while True:
        sleep(every)
        silent = now() - worker.heartbeat
        if silent > stall_s:
            log(f"cechy audio: wątek nie odpowiada od {int(silent)} s, restartuję proces")
            exit_fn(3)
            return


def start_background(music="/music", directory=None, log=print):
    """Uruchamia Worker w wątku demona; wołane z import_loop.py. DJ_FEATURES=0 wyłącza."""
    if str(os.environ.get("DJ_FEATURES", "1")).strip().lower() in ("0", "false", "nie", "no", "off"):
        log("cechy audio: wyłączone (DJ_FEATURES=0)")
        return None
    directory = directory or os.environ.get("FEATURES_DIR") or "/config/features"
    worker = Worker(os.environ.get("MUSIC_DIR", music), directory, log)
    threading.Thread(target=worker.run_forever, name="djfeatures", daemon=True).start()
    threading.Thread(target=watch, args=(worker, log), name="djfeatures-watch", daemon=True).start()
    workerstatus.start_reporter(directory, worker.status, log=log)
    return worker


if __name__ == "__main__":
    # podproces analizy: `python djfeatures.py --analyze <plik>` wypisuje wynik jako JSON (kod 2 i krótki komunikat na stderr przy błędzie)
    if len(sys.argv) == 3 and sys.argv[1] == "--analyze":
        try:
            print(json.dumps(compute_here(Path(sys.argv[2])), default=float))
        except (ValueError, OSError, MemoryError) as e:
            print(str(e)[:200] or e.__class__.__name__, file=sys.stderr)
            sys.exit(2)
