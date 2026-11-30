#!/usr/bin/env python3
"""1.9 per-kit study: every frame of a PvP video, at its own frame rate (nothing skipped or resampled).

usage: analyze20.py <video.mp4> [--debug dir]   -> one JSON object on stdout

Per frame:
  * camera motion: phase correlation of the open middle of the picture (HUD excluded) -> yaw/pitch deg/s
    (same method as the 1.6/1.9 studies; FOV 70 vertical)
  * hotbar: the selected slot's white outline. Its rows are found once per video (the band where the outline's
    horizontal edges sit in most frames); then every frame gives the outline's centre -> slot switches
  * health: red heart pixels in the strip just above the hotbar (relative, per video) -> damage / heal events
  * totem pops: a burst of the totem's gold in the middle of the screen
  * gameplay: a frame counts as gameplay when the hotbar outline is found (menus, face cams, edits excluded)
Everything is summarised over gameplay frames only.
"""
import json, math, subprocess, sys
import numpy as np

W, H = 640, 360


def probe(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                          "stream=width,height,r_frame_rate,nb_frames", "-of", "json", path], capture_output=True, text=True).stdout
    s = json.loads(out)["streams"][0]
    a, b = s["r_frame_rate"].split("/")
    return int(s["width"]), int(s["height"]), float(a) / float(b)


def frames(path, every=1):
    """Yields every frame (or every n-th, for calibration) as an RGB array (640x360)."""
    vf = f"scale={W}:{H}" if every == 1 else f"select=not(mod(n\\,{every})),scale={W}:{H}"
    cmd = ["ffmpeg", "-v", "error", "-i", path, "-vf", vf, "-vsync", "0", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"]
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE, bufsize=W * H * 3 * 8)
    n = W * H * 3
    while True:
        buf = p.stdout.read(n)
        if len(buf) < n:
            break
        yield np.frombuffer(buf, dtype=np.uint8).reshape(H, W, 3)
    p.wait()


# ---------------------------------------------------------------- camera motion (as in the 1.9 study)
MW, MH = 192, 108
MX0, MX1, MY0, MY1 = 12, 128, 8, 64
WIN = None


def small_gray(rgb):
    g = rgb[::2, ::2].mean(axis=2)  # 320x180
    # area-average down to 192x108
    import cv2
    return cv2.resize(g.astype(np.float32), (MW, MH), interpolation=cv2.INTER_AREA)[MY0:MY1, MX0:MX1]


def shift(a, b):
    global WIN
    if WIN is None:
        WIN = np.outer(np.hanning(a.shape[0]), np.hanning(a.shape[1])).astype(np.float32)
    fa, fb = np.fft.fft2(a * WIN), np.fft.fft2(b * WIN)
    r = fa * np.conj(fb)
    r /= np.abs(r) + 1e-9
    c = np.abs(np.fft.ifft2(r))
    m = c.max()
    peak = m / (c.mean() + 1e-9)
    if not np.isfinite(peak):
        return 0.0, 0.0, 0.0
    y, x = np.unravel_index(np.argmax(c), c.shape)
    h, w = c.shape
    l, rr = c[y, (x - 1) % w], c[y, (x + 1) % w]
    u, dn = c[(y - 1) % h, x], c[(y + 1) % h, x]
    with np.errstate(invalid="ignore", divide="ignore"):
        fx = rr / (rr + m) if rr > l else -l / (l + m)
        fy = dn / (dn + m) if dn > u else -u / (u + m)
    if not (np.isfinite(fx) and np.isfinite(fy)):
        return 0.0, 0.0, 0.0
    x, y = x + fx, y + fy
    if x > w // 2:
        x -= w
    if y > h // 2:
        y -= h
    return x, y, peak


# ---------------------------------------------------------------- HUD
import cv2
BAND0 = int(H * 0.78)  # the hotbar lives in the bottom fifth


def calibrate(path, total):
    """Finds the hotbar in the median of ~240 frames, whatever the resource pack: the slot separators make a
    comb of vertical edges with a fixed spacing (the slot pitch). Rows where that comb is strong are the
    hotbar; the comb's phase gives the slot centres."""
    step = max(1, total // 240)
    stack = [f[BAND0:].astype(np.float32) for f in frames(path, step)]
    if len(stack) < 20:
        return None
    med_rgb = np.median(np.stack(stack), axis=0)
    med = med_rgb.mean(axis=2)
    # The hotbar and the XP bar above it are both 182 GUI px wide and centred; their long horizontal edges give
    # the GUI scale. The hotbar always sits on the bottom 22 GUI px of the screen.
    gy = np.abs(np.diff(med, axis=0))
    T = max(6.0, float(np.percentile(gy, 80)))
    lens = []
    for y in range(gy.shape[0]):
        idx = np.where(gy[y] > T)[0]
        if len(idx) < 40:
            continue
        cuts = np.where(np.diff(idx) > 3)[0]
        st = np.concatenate(([0], cuts + 1))
        en = np.concatenate((cuts, [len(idx) - 1]))
        for s0, e0 in zip(st, en):
            x0, x1 = idx[s0], idx[e0]
            L = x1 - x0 + 1
            if 60 <= L <= W * 0.9 and abs((x0 + x1) / 2.0 - (W - 1) / 2.0) <= 10:
                lens.append((L, x0, x1, y))
    if not lens:
        return None
    Ls = np.array([l[0] for l in lens])
    support = np.array([(np.abs(Ls - L) <= 3).sum() for L in Ls])
    if support.max() >= 2:
        # the length most rows agree on (hotbar and XP bar edges); a tie goes to the longer one
        best = max(range(len(Ls)), key=lambda i: (support[i], Ls[i]))
        L = float(np.median(Ls[np.abs(Ls - Ls[best]) <= 3]))
    else:
        # one clean edge only: take the longest one near the bottom (the hotbar's own edge)
        bottom = [l for l in lens if l[3] >= len(gy) - 25]
        if not bottom:
            return None
        L = float(max(bottom)[0])
    xs0 = [l[1] for l in lens if abs(l[0] - L) <= 3.5]
    if not xs0:
        return None
    a0 = float(np.median(xs0))
    g = L / 182.0
    pitch = 20.0 * g
    Hb = med.shape[0]
    y1 = Hb - 1
    y0 = int(round(Hb - 22 * g))
    centres = [a0 + g * (11 + 20 * j) - 0.5 for j in range(9)]
    cy = Hb - 11 * g
    sc0 = float(support.max())
    matched = True
    return {"pitch": float(pitch), "g": float(g), "y0": int(y0), "y1": int(y1), "cy": float(cy), "centres": centres,
            "score": round(float(sc0), 3), "med": med_rgb, "bottom": matched}


def slot_features(rgb, cal):
    """Mean colour of each slot's outline ring (top, bottom, left, right bands) -> 9 x 12."""
    b = rgb[BAND0:].astype(np.float32)
    p, cy = cal["pitch"], cal["cy"]
    ho, hi = p * 0.62, p * 0.36
    feats = []
    Hb = b.shape[0]
    for cx in cal["centres"]:
        xo0, xo1 = int(round(cx - ho)), int(round(cx + ho))
        yo0, yo1 = int(round(cy - ho)), int(round(cy + ho))
        xi0, xi1 = int(round(cx - hi)), int(round(cx + hi))
        yi0, yi1 = int(round(cy - hi)), int(round(cy + hi))
        xo0, xo1 = max(0, xo0), min(W - 1, xo1)
        yo0, yo1 = max(0, yo0), min(Hb - 1, yo1)
        parts = [b[yo0:max(yo0 + 1, yi0), xo0:xo1 + 1], b[min(yi1 + 1, yo1):yo1 + 1, xo0:xo1 + 1],
                 b[yo0:yo1 + 1, xo0:max(xo0 + 1, xi0)], b[yo0:yo1 + 1, min(xi1 + 1, xo1):xo1 + 1]]
        f = []
        for q in parts:
            f += list(q.reshape(-1, 3).mean(axis=0)) if q.size else [0.0, 0.0, 0.0]
        feats.append(f)
    return np.array(feats)


def selected_slot(rgb, cal):
    """The selected slot is the one whose ring differs most from the others' (works for light, dark or
    coloured outlines). Returns (slot, confident)."""
    f = slot_features(rgb, cal)
    odd = np.zeros(9)
    for k in range(9):
        others = np.delete(f, k, axis=0)
        odd[k] = np.linalg.norm(f[k] - np.median(others, axis=0))
    o = np.argsort(odd)
    k1, k2 = o[-1], o[-2]
    # neighbours of the selected slot share a border with its outline, so compare with the best non-neighbour
    far = [k for k in o[::-1] if abs(k - k1) > 1]
    second = odd[far[0]] if far else odd[k2]
    return int(k1), bool(odd[k1] > 8 and odd[k1] > 1.25 * second)


def grad_img(a):
    return np.abs(np.diff(a, axis=1))[:-1] + np.abs(np.diff(a, axis=0))[:, :-1]


def main():
    path = sys.argv[1]
    debug = sys.argv[3] if len(sys.argv) > 3 and sys.argv[2] == "--debug" else None
    _, _, fps = probe(path)
    vfov = 70.0
    hfov = 2 * math.degrees(math.atan(math.tan(math.radians(vfov / 2)) * MW / MH))
    deg_per_px = hfov / MW

    total = int(float(subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path],
                                     capture_output=True, text=True).stdout.strip() or 0) * fps)
    cal = calibrate(path, max(total, 1))
    if cal is None:
        print(json.dumps({"video": path, "error": "no hotbar"}))
        return
    gs = cal["g"]
    slot_w = cal["pitch"]
    hb_left = cal["centres"][0] - slot_w / 2
    hb_mid = cal["centres"][4]
    Hb = H - BAND0
    hearts_y0 = BAND0 + int(Hb - 39.5 * gs)  # vanilla: the heart row's top is 39 GUI px above the bottom
    hearts_y1 = BAND0 + int(Hb - 29.5 * gs) + 1
    off_cx, off_cy = hb_left - 19 * gs, BAND0 + cal["cy"]
    off_cx2 = hb_left + 182 * gs + 18 * gs  # off hand on the right (main hand set to left)
    # hotbar present? correlation of the frame's edge image over the hotbar with the median's (no HUD in
    # edits, menus, face cams and zoomed replays: near 0; in play: 0.5-0.8)
    hy0 = int(round(Hb - 22 * gs))
    hx0, hx1 = max(0, int(cal["centres"][0] - 11 * gs)), min(W, int(cal["centres"][8] + 11 * gs) + 1)
    Mref = grad_img(cal["med"].mean(axis=2)[hy0:, hx0:hx1])
    Mref = (Mref - Mref.mean()) / (Mref.std() + 1e-6)
    ncc = []
    ofx0, ofx1 = int(off_cx - 7 * gs), int(off_cx + 7 * gs) + 1
    ofy0, ofy1 = int(off_cy - 7 * gs), int(off_cy + 7 * gs) + 1
    # pass 2: every frame
    prev = None
    yaw, pitch, play = [], [], []
    sel = []
    heart = []
    totem = []
    offhand = []
    for i, f in enumerate(frames(path)):
        g = small_gray(f)
        if prev is not None:
            dx, dy, pk = shift(prev, g)
            ok = pk > 6
            yaw.append(dx * deg_per_px * fps if ok else np.nan)
            pitch.append(dy * deg_per_px * fps if ok else np.nan)
        prev = g
        A = grad_img(f[BAND0 + hy0:, hx0:hx1].astype(np.float32).mean(axis=2))
        c = float(((A - A.mean()) / (A.std() + 1e-6) * Mref).mean())
        ncc.append(c)
        present = c >= 0.4
        k, ok = selected_slot(f, cal) if present else (0, False)
        sel.append(float(k) if ok else np.nan)
        play.append(present)
        og = 0.0
        for cxo in (off_cx, off_cx2):
            x0o, x1o = int(cxo - 7 * gs), int(cxo + 7 * gs) + 1
            oh = f[max(0, ofy0):ofy1, max(0, x0o):max(1, min(W, x1o))].astype(np.int16)
            if oh.size:
                og = max(og, float(((oh[..., 0] > 150) & (oh[..., 1] > 110) & (oh[..., 2] < 90)).mean()))
        offhand.append(og)
        hb = f[max(0, hearts_y0):max(1, hearts_y1), int(hb_left):int(hb_left + 82 * gs) + 1].astype(np.int16)
        red = (hb[..., 0] > 170) & (hb[..., 1] < 70) & (hb[..., 2] < 70)
        heart.append(int(red.sum()))
        c = f[int(H * 0.25):int(H * 0.75), int(W * 0.3):int(W * 0.7)].astype(np.int16)
        gold = (c[..., 0] > 190) & (c[..., 1] > 150) & (c[..., 1] < 225) & (c[..., 2] < 90)
        green = (c[..., 1] > 150) & (c[..., 0] < 110) & (c[..., 2] < 110)
        totem.append(float(gold.mean()) + float(green.mean()) * 0.5)
    n = len(sel)
    play = np.array(play)
    yaw = np.array([np.nan] + yaw)
    pitch = np.array([np.nan] + pitch)
    sel = np.array(sel)
    heart = np.array(heart, dtype=float)
    totem = np.array(totem)
    secs_play = play.sum() / fps

    out = {"video": path, "fps": fps, "frames": n, "gameplay_frames": int(play.sum()), "gameplay_s": round(secs_play, 1),
           "pitch": round(cal["pitch"], 2), "grid_score": cal["score"], "hotbar_y": round(BAND0 + cal["cy"]),
           "hotbar_x": [round(c) for c in cal["centres"]]}
    if secs_play < 5:
        out["error"] = "too little gameplay"
        print(json.dumps(out))
        return
    # camera: gameplay frames whose previous frame was gameplay too
    pm = play & np.roll(play, 1)
    pm[0] = False
    ya = np.abs(yaw[pm]); ya = ya[np.isfinite(ya)]
    pa = np.abs(pitch[pm]); pa = pa[np.isfinite(pa)]
    if len(ya) > 50:
        out["yaw_p50"], out["yaw_p90"], out["yaw_p99"] = [round(float(np.percentile(ya, q)), 1) for q in (50, 90, 99)]
        out["pitch_p50"], out["pitch_p90"], out["pitch_p99"] = [round(float(np.percentile(pa, q)), 1) for q in (50, 90, 99)]
        ys = np.where(pm, yaw, np.nan)
        flick = np.abs(ys) > 300
        on = flick & ~np.roll(flick, 1)
        out["flicks_min"] = round(float(on.sum()) / (secs_play / 60), 2)
        # direction changes of the slow aim (sign flips of the smoothed yaw while it moves > 20 deg/s)
        sm = np.convolve(np.nan_to_num(ys), np.ones(3) / 3, mode="same")
        mv = np.abs(sm) > 20
        sg = np.sign(sm) * mv
        nz = sg[sg != 0]
        out["dir_changes_s"] = round(float((np.diff(nz) != 0).sum()) / secs_play, 2)
        # 1.14 movement proxies: how long the camera keeps turning one way (circle-strafe runs) and how often it rests
        runs, cur, last_s = [], 0, 0
        for v in sg:
            if v == 0:
                continue
            if v == last_s:
                cur += 1
            else:
                if cur:
                    runs.append(cur)
                cur, last_s = 1, v
        if cur:
            runs.append(cur)
        if len(runs) >= 5:
            out["yaw_run_ms_p50"] = round(float(np.median(runs)) * 1000 / fps)
            out["yaw_run_ms_p90"] = round(float(np.percentile(runs, 90)) * 1000 / fps)
        out["calm_share"] = round(float((np.abs(np.nan_to_num(sm)) < 8)[pm].mean()), 3)
        pf = np.abs(np.where(pm, pitch, np.nan)) > 150
        out["pitch_flicks_min"] = round(float((pf & ~np.roll(pf, 1)).sum()) / (secs_play / 60), 2)
    # hotbar switches: the selected slot changes and the new slot holds for 2 frames (blur/fades don't count)
    sw_t = []
    slots_used = {}
    last = np.nan
    for i in range(1, n):
        if np.isfinite(sel[i]) and sel[i] == sel[i - 1]:
            if np.isfinite(last) and sel[i] != last:
                sw_t.append(i / fps)
            last = sel[i]
            slots_used[int(sel[i])] = slots_used.get(int(sel[i]), 0) + 1
    sw_t = np.array(sw_t)
    out["switches_min"] = round(len(sw_t) / (secs_play / 60), 2)
    tot = sum(slots_used.values()) or 1
    out["slot_share"] = {str(k + 1): round(v / tot, 3) for k, v in sorted(slots_used.items())}
    if len(sw_t) > 2:
        gaps = np.diff(sw_t)
        out["switch_gap_p10_ms"] = round(float(np.percentile(gaps, 10)) * 1000)
        out["switch_gap_p50_ms"] = round(float(np.percentile(gaps, 50)) * 1000)
        out["switch_bursts_min"] = round(float((gaps < 0.25).sum()) / (secs_play / 60), 2)  # two swaps in a quarter second
    # health: red heart pixels; the damage flash (hearts turn white) reads as ~0 and is dropped; a 0.3 s running
    # median removes the low-health heart shake; events need a full heart (2 half-hearts) of change
    hp = np.where(play, heart, np.nan)
    full = np.nanpercentile(hp, 97) if np.isfinite(hp).any() else 0
    if full > 40:
        hp[hp < full * 0.08] = np.nan
        k = max(3, int(round(fps * 0.3)) | 1)
        sm = np.full(n, np.nan)
        for i in range(n):
            w = hp[max(0, i - k // 2):i + k // 2 + 1]
            w = w[np.isfinite(w)]
            if len(w) >= k // 2:
                sm[i] = np.median(w)
        step = full / 20.0
        dmg = heal = 0
        dmg_sizes = []
        lvl = np.nan
        for v in sm:
            if not np.isfinite(v):
                continue
            if not np.isfinite(lvl):
                lvl = v
            elif v < lvl - 2 * step:
                dmg += 1; dmg_sizes.append((lvl - v) / step); lvl = v
            elif v > lvl + 2 * step:
                heal += 1; lvl = v
            elif abs(v - lvl) < 0.5 * step:
                lvl = 0.8 * lvl + 0.2 * v
        out["hp_drops_min"] = round(dmg / (secs_play / 60), 2)
        out["hp_rises_min"] = round(heal / (secs_play / 60), 2)
        if dmg_sizes:
            out["hp_drop_halfhearts_p50"] = round(float(np.median(dmg_sizes)), 1)
        frac = sm[np.isfinite(sm)] / full
        out["hp_median_frac"] = round(float(np.median(frac)), 2)
        out["hp_p10_frac"] = round(float(np.percentile(frac, 10)), 2)
        out["hp_below_half_share"] = round(float((frac < 0.5).mean()), 3)
    # totem pops: the centre turns gold for a moment (> 4 % of the box, 3+ frames, 1 s apart)
    t = np.where(play, totem, 0)
    hit = t > 0.04
    pops, i = 0, 0
    while i < n - 3:
        if hit[i] and hit[i + 1] and hit[i + 2]:
            pops += 1
            i += int(fps)
        else:
            i += 1
    out["totem_pops_min"] = round(pops / (secs_play / 60), 2)
    if debug:
        np.savez_compressed(f"{debug}/{path.split('/')[-1]}.npz", yaw=yaw, pitch=pitch, sel=sel, heart=heart, totem=totem, play=play, offhand=np.array(offhand), ncc=np.array(ncc), fps=fps,
                            med=cal["med"].astype(np.uint8), centres=np.array(cal["centres"]), g=gs, cy=cal["cy"])
    print(json.dumps(out))


if __name__ == "__main__":
    main()
