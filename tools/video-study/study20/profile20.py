#!/usr/bin/env python3
"""Turns the per-frame data of analyze20.py (dbg/*.npz) into per-kit profiles for the bot.

The bot measures its own camera at 20 Hz (one sample per game tick, BotStats.turnSummary), so the video camera
is resampled to 20 Hz first: the per-frame turn (deg/s at the video's frame rate) is integrated into an angle,
the angle is sampled every 50 ms inside each stretch of gameplay, and the 50 ms differences are the speeds.
Then the same rules as BotStats: percentiles, flicks (> 300 deg/s, counted at their start), direction changes
(sign flips of samples faster than 15 deg/s), pitch p90 and pitch flicks (> 150 deg/s).

Also per video:
  hotbar switches per minute and the 10th/50th percentile gap between switches (how fast hands are);
  heal start: health (share of the full bar) right before each rise of a full heart or more;
  totem pops from the off-hand slot (totem shown -> gone while in play) and how long until a totem is back.

usage: profile20.py final.tsv results.jsonl dbg/ > profiles.json
"""
import json, sys, os
import numpy as np


def segments(mask):
    """(start, end) of runs of True."""
    m = np.concatenate(([False], mask, [False]))
    d = np.diff(m.astype(int))
    return list(zip(np.where(d == 1)[0], np.where(d == -1)[0]))


def at20(speed, play, fps):
    """deg/s per frame -> deg/s per 50 ms, inside gameplay stretches of 1 s or more."""
    ok = play & np.isfinite(speed)
    out = []
    for a, b in segments(ok):
        if b - a < fps:
            continue
        ang = np.concatenate(([0.0], np.cumsum(speed[a:b] / fps)))
        t = np.arange(len(ang)) / fps
        ts = np.arange(0, t[-1], 0.05)
        v = np.diff(np.interp(ts, t, ang)) * 20.0
        out.append(v)
    return np.concatenate(out) if out else np.array([])


def cam(yaw, pitch):
    a = np.abs(yaw)
    r = {"samples": int(len(a))}
    if len(a) < 400:
        return r
    secs = len(a) / 20.0
    r["yaw_p50"], r["yaw_p90"], r["yaw_p99"] = [float(np.percentile(a, q)) for q in (50, 90, 99)]
    flicks = overs = 0
    i = 1
    while i < len(yaw) - 3:
        if abs(yaw[i]) > 300 and abs(yaw[i - 1]) <= 300:
            flicks += 1
            s = np.sign(yaw[i])
            if any(np.sign(yaw[j]) == -s and abs(yaw[j]) > 20 for j in range(i + 1, i + 4)):
                overs += 1
            i += 3
        i += 1
    r["flicks_min"] = flicks / secs * 60
    r["flick_back"] = overs / flicks if flicks else 0.0
    sg = np.sign(yaw[np.abs(yaw) > 15])
    r["dir_changes_s"] = float((np.diff(sg) != 0).sum()) / secs
    p = np.abs(pitch)
    r["pitch_p90"] = float(np.percentile(p, 90))
    pf, i = 0, 1
    while i < len(p):
        if p[i] > 150 and p[i - 1] <= 150:
            pf += 1
            i += 3
        i += 1
    r["pitch_flicks_min"] = pf / (len(p) / 20.0) * 60
    return r


def hotbar(sel, play, fps):
    n = len(sel)
    secs = play.sum() / fps
    sw = []
    last = np.nan
    for i in range(1, n):
        if np.isfinite(sel[i]) and sel[i] == sel[i - 1]:
            if np.isfinite(last) and sel[i] != last:
                sw.append(i / fps)
            last = sel[i]
        elif not play[i]:
            last = np.nan  # a cut or a menu: don't join switches across it
    r = {"switches_min": len(sw) / (secs / 60) if secs > 0 else 0.0}
    if len(sw) > 5:
        g = np.diff(sw)
        g = g[g < 3.0]  # gaps inside one burst of play
        if len(g) > 3:
            r["switch_gap_p10_ms"] = float(np.percentile(g, 10) * 1000)
            r["switch_gap_p50_ms"] = float(np.percentile(g, 50) * 1000)
    return r


def health(heart, play, fps):
    hp = np.where(play, heart, np.nan).astype(float)
    if not np.isfinite(hp).any():
        return {}
    full = np.nanpercentile(hp, 97)
    if full < 40:
        return {}
    hp[hp < full * 0.08] = np.nan
    k = max(3, int(round(fps * 0.3)) | 1)
    n = len(hp)
    sm = np.full(n, np.nan)
    for i in range(n):
        w = hp[max(0, i - k // 2):i + k // 2 + 1]
        w = w[np.isfinite(w)]
        if len(w) >= k // 2:
            sm[i] = np.median(w)
    step = full / 20.0
    starts = []
    lvl, lo = np.nan, np.nan
    for v in sm:
        if not np.isfinite(v):
            continue
        if not np.isfinite(lvl):
            lvl = lo = v
        elif v > lvl + 2 * step:
            starts.append(lo / full)  # the low point the heal started from
            lvl = lo = v
        elif v < lvl - 2 * step:
            lvl = lo = v
        else:
            lo = min(lo, v)
    r = {}
    if len(starts) >= 3:
        r["heal_from_p50"] = float(np.median(starts))
        r["heal_from_p25"] = float(np.percentile(starts, 25))
        r["heals"] = len(starts)
    f = sm[np.isfinite(sm)] / full
    if len(f):
        r["hp_median"] = float(np.median(f))
    return r


def totems(off, play, fps):
    o = np.where(play, off, np.nan)
    if not np.isfinite(o).any():
        return {}
    have = o > 0.12
    share = float(np.nanmean(have[np.isfinite(o)]))
    r = {"offhand_totem_share": share}
    if share < 0.3:
        return r
    # smooth over 5 frames so a flicker doesn't count
    k = 5
    h = np.convolve(np.where(np.isfinite(o), have, 0.5).astype(float), np.ones(k) / k, mode="same")
    state = h[0] > 0.5
    gone_at = None
    pops, back = 0, []
    for i in range(1, len(h)):
        if not play[i]:
            gone_at = None
            continue
        if state and h[i] < 0.2:
            state = False
            gone_at = i
            pops += 1
        elif not state and h[i] > 0.8:
            state = True
            if gone_at is not None and i - gone_at < fps * 5:
                back.append((i - gone_at) / fps * 1000)
            gone_at = None
    secs = play.sum() / fps
    r["pops_min"] = pops / (secs / 60)
    if len(back) >= 2:
        r["reequip_ms_p50"] = float(np.median(back))
        r["reequip_ms_p25"] = float(np.percentile(back, 25))
        r["reequips"] = len(back)
    return r


def main():
    final = [l.rstrip("\n").split("\t") for l in open(sys.argv[1]) if l.strip()]
    res = {}
    for l in open(sys.argv[2]):
        d = json.loads(l)
        res[os.path.basename(d["video"]).rsplit(".", 1)[0]] = d
    dbg = sys.argv[3]
    videos = {}
    for mode, kind, vid in final:
        f = os.path.join(dbg, vid + ".mp4.npz")
        if not os.path.exists(f):
            continue
        z = np.load(f)
        if "fps" not in z.files or "offhand" not in z.files:
            continue  # left over from an older analyzer run
        fps = float(z["fps"])
        play = z["play"].astype(bool)
        v = {"mode": mode, "kind": kind, "gameplay_s": float(play.sum() / fps)}
        if v["gameplay_s"] < 30:
            v["skipped"] = "under 30 s of gameplay"
            videos[vid] = v
            continue
        y20 = at20(z["yaw"], play, fps)
        p20 = at20(z["pitch"], play, fps)
        n = min(len(y20), len(p20))
        v.update(cam(y20[:n], p20[:n]))
        v.update(hotbar(z["sel"], play, fps))
        v.update(health(z["heart"], play, fps))
        v.update(totems(z["offhand"], play, fps))
        videos[vid] = v
    # per kit: gameplay-time weighted median-ish (weighted mean of the videos, fights count double)
    keys = ["yaw_p50", "yaw_p90", "yaw_p99", "flicks_min", "flick_back", "dir_changes_s", "pitch_p90", "pitch_flicks_min",
            "switches_min", "switch_gap_p10_ms", "switch_gap_p50_ms", "heal_from_p50", "heal_from_p25", "hp_median",
            "pops_min", "reequip_ms_p50", "reequip_ms_p25"]
    kits = {}
    for vid, v in videos.items():
        if "skipped" in v:
            continue
        kits.setdefault(v["mode"], []).append((vid, v))
    prof = {}
    for mode, vs in kits.items():
        p = {"videos": [vid for vid, _ in vs]}
        for k in keys:
            vals = [(v[k], v["gameplay_s"] * (2 if v["kind"] == "fight" else 1)) for _, v in vs if k in v]
            if not vals:
                continue
            a = np.array(vals)
            p[k] = round(float((a[:, 0] * a[:, 1]).sum() / a[:, 1].sum()), 3)
        prof[mode] = p
    print(json.dumps({"videos": videos, "kits": prof}, indent=1))


if __name__ == "__main__":
    main()
