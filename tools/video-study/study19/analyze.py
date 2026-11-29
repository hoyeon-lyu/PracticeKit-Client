#!/usr/bin/env python3
"""Measure first-person camera motion in a PvP clip.

usage: analyze.py <video> [fov_deg]  -> one JSON line on stdout

The camera's yaw change between frames shows up as a horizontal shift of the whole picture.
Phase correlation of consecutive grayscale frames (20 fps, 192x108) gives that shift in pixels;
pixels -> degrees uses the horizontal field of view (Minecraft FOV 70 is vertical; 16:9 -> ~102 deg).
Metrics: turn speed percentiles, flicks (>300 deg/s), flick overshoot (sign flip right after a flick),
tremor (frame-to-frame jitter while aiming slowly), direction-change rhythm. HUD-free scenes only roughly.
1.9 adds the vertical axis (pitch, looking up and down): pitch speed percentiles, pitch flicks (>150 deg/s),
the share of motion that is vertical, and how often a pitch move follows a yaw flick within 0.2 s.
"""
import json, math, subprocess, sys
import numpy as np

W, H, FPS = 192, 108, 30
# measure only the open middle of the screen: HUD (hotbar, scoreboard, held item, recorder badge) never moves
X0, X1, Y0, Y1 = 12, 128, 8, 64


def source_fps(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=r_frame_rate",
                          "-of", "csv=p=0", path], capture_output=True, text=True).stdout.strip()
    try:
        a, b = out.split("/")
        return float(a) / float(b)
    except Exception:
        return 30.0


def frames(path):
    # never resample up: duplicated frames would look like the camera stopping
    global FPS
    src = source_fps(path)
    FPS = 30 if src >= 29 else round(src)
    cmd = ["ffmpeg", "-v", "error", "-i", path, "-vf", f"fps={FPS},scale={W}:{H},format=gray", "-f", "rawvideo", "-"]
    raw = subprocess.run(cmd, capture_output=True, check=True).stdout
    n = len(raw) // (W * H)
    return np.frombuffer(raw[: n * W * H], dtype=np.uint8).reshape(n, H, W).astype(np.float32)


def shift(a, b, win):
    fa, fb = np.fft.fft2(a * win), np.fft.fft2(b * win)
    r = fa * np.conj(fb)
    r /= np.abs(r) + 1e-9
    c = np.abs(np.fft.ifft2(r))
    peak = c.max() / (c.mean() + 1e-9)
    if not np.isfinite(peak):
        return 0.0, 0.0, 0.0
    y, x = np.unravel_index(np.argmax(c), c.shape)
    h, w = c.shape
    # sub-pixel peak position from its neighbours (slow aim moves < 1 px per frame)
    l, m, r = c[y, (x - 1) % w], c[y, x], c[y, (x + 1) % w]
    # phase-correlation peaks are sinc-shaped: delta = c(1) / (c(1) + c(0)) toward the larger neighbour (Foroosh 2002)
    u, dn = c[(y - 1) % h, x], c[(y + 1) % h, x]
    with np.errstate(invalid="ignore", divide="ignore"):
        fx = r / (r + m) if r > l else -l / (l + m)
        fy = dn / (dn + m) if dn > u else -u / (u + m)
    if not (np.isfinite(fx) and np.isfinite(fy)):
        fx = fy = 0.0
        peak = 0.0  # identical/blank frames: no measurement
    x, y = x + fx, y + fy
    if x > w // 2:
        x -= w
    if y > h // 2:
        y -= h
    return x, y, peak


def main():
    path = sys.argv[1]
    vfov = float(sys.argv[2]) if len(sys.argv) > 2 else 70.0
    hfov = 2 * math.degrees(math.atan(math.tan(math.radians(vfov / 2)) * W / H))
    deg_per_px = hfov / W
    f = frames(path)
    if len(f) < FPS * 5:
        print(json.dumps({"video": path, "error": "too short"}))
        return
    f = f[:, Y0:Y1, X0:X1]
    win = np.outer(np.hanning(Y1 - Y0), np.hanning(X1 - X0)).astype(np.float32)
    dx, dy, ok = [], [], []
    for i in range(1, len(f)):
        x, y, peak = shift(f[i - 1], f[i], win)
        dx.append(x)
        dy.append(y)
        ok.append(peak > 8 and abs(f[i] - f[i - 1]).mean() < 60)  # reject cuts and featureless frames
    # sign: picture moving left = camera turning right
    yaw = -np.array(dx, dtype=np.float32) * deg_per_px * FPS  # deg/s
    # picture moving up = camera looking down; vertical degrees per pixel from the vertical FOV
    pitch = -np.array(dy, dtype=np.float32) * (vfov / H) * FPS
    ok = np.array(ok)
    v = yaw[ok]
    if len(v) < FPS * 3:
        print(json.dumps({"video": path, "error": "no trackable motion"}))
        return
    a = np.abs(v)
    flicks = overs = 0
    i = 1
    while i < len(yaw) - 3:
        if ok[i] and abs(yaw[i]) > 300 and abs(yaw[i - 1]) <= 300:
            flicks += 1
            s = np.sign(yaw[i])
            nxt = yaw[i + 1:i + 4]
            if np.any((np.sign(nxt) == -s) & (np.abs(nxt) > 20)):
                overs += 1
            i += 4
        else:
            i += 1
    slow = ok & (np.abs(yaw) < 60)
    tremor = float(np.std(np.diff(yaw[slow]))) if slow.sum() > 10 else None
    moving = yaw[ok & (np.abs(yaw) > 15)]
    sgn = np.sign(moving)
    changes = int(np.sum(sgn[1:] != sgn[:-1])) if len(sgn) > 1 else 0
    dur = len(f) / FPS
    pa = np.abs(pitch[ok])
    pflicks = 0
    j = 1
    while j < len(pitch):
        if ok[j] and abs(pitch[j]) > 150 and abs(pitch[j - 1]) <= 150:
            pflicks += 1
            j += 4
        else:
            j += 1
    # after a yaw flick, does the aim also move vertically within 0.2 s (re-acquiring a target above/below)?
    combo = tot = 0
    for k in range(1, len(yaw) - 6):
        if ok[k] and abs(yaw[k]) > 300 and abs(yaw[k - 1]) <= 300:
            tot += 1
            if np.any(np.abs(pitch[k:k + 6]) > 60):
                combo += 1
    out = {
        "video": path, "seconds": round(dur, 1), "tracked": round(float(ok.mean()), 2),
        "yaw_p50": round(float(np.percentile(a, 50)), 1), "yaw_p90": round(float(np.percentile(a, 90)), 1),
        "yaw_p99": round(float(np.percentile(a, 99)), 1),
        "flicks_per_min": round(flicks / dur * 60, 1),
        "overshoot_ratio": round(overs / flicks, 2) if flicks else None,
        "tremor_dps": round(tremor, 1) if tremor is not None else None,
        "dir_changes_per_s": round(changes / dur, 2),
        "pitch_p50": round(float(np.percentile(pa, 50)), 1), "pitch_p90": round(float(np.percentile(pa, 90)), 1),
        "pitch_p99": round(float(np.percentile(pa, 99)), 1),
        "pitch_flicks_per_min": round(pflicks / dur * 60, 1),
        "vertical_share": round(float(pa.sum() / (a.sum() + pa.sum() + 1e-9)), 3),
        "flick_with_pitch": round(combo / tot, 2) if tot else None,
    }
    print(json.dumps(out))


if __name__ == "__main__":
    main()
