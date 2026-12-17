"""Shared audio features for the PvP video pipeline (numpy only)."""
import numpy as np, subprocess
SR, WIN, HOP, NB = 16000, 512, 160, 40
_fr = np.fft.rfftfreq(WIN, 1 / SR)
_edges = np.geomspace(150, 7500, NB + 2)
FB = np.zeros((NB, len(_fr)))
for i in range(NB):
    lo, c, hi = _edges[i], _edges[i + 1], _edges[i + 2]
    FB[i] = np.clip(np.minimum((_fr - lo) / (c - lo), (hi - _fr) / (hi - c)), 0, None)
WINDOW = np.hanning(WIN)

def load(path, start=None, dur=None):
    cmd = ["ffmpeg", "-v", "error"] + (["-ss", str(start)] if start is not None else []) + ["-i", path] + (["-t", str(dur)] if dur else []) + ["-vn", "-ac", "1", "-ar", str(SR), "-f", "s16le", "-"]
    raw = subprocess.run(cmd, capture_output=True).stdout
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0

def bands(x):
    """log band energies, frames x NB (10 ms hop)"""
    if len(x) < WIN: x = np.pad(x, (0, WIN - len(x)))
    n = 1 + (len(x) - WIN) // HOP
    idx = np.arange(WIN)[None, :] + HOP * np.arange(n)[:, None]
    spec = np.abs(np.fft.rfft(x[idx] * WINDOW, axis=1)) ** 2
    return np.log(spec @ FB.T + 1e-9)

def shape(b, t, k=8):
    """spectral shape right after frame t: mean of k frames, mean-removed, unit norm"""
    v = b[t:t + k].mean(axis=0)
    v = v - v.mean()
    return v / (np.linalg.norm(v) + 1e-9)
