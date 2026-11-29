"""Re-measures only the off-hand totem (both sides) for videos analysed before that was added; updates the npz."""
import sys, subprocess, numpy as np
sys.argv = [sys.argv[0]] + sys.argv[1:]
src = open('/home/claude/study20/analyze20.py').read().split('def main():')[0]
exec(src)
V = '/mnt/user-data/uploads/Movies/pvp-research/study20/vids/'
for vid in sys.argv[1:]:
    f = f'/home/claude/study20/dbg/{vid}.mp4.npz'
    z = dict(np.load(f))
    gs, cy, cen = float(z['g']), float(z['cy']), z['centres']
    hb_left = cen[0] - 10 * gs
    ys = BAND0 + cy
    y0, y1 = int(ys - 7 * gs), int(ys + 7 * gs) + 1
    out = []
    for fr in frames(V + vid + '.mp4'):
        og = 0.0
        for cx in (hb_left - 19 * gs, hb_left + 200 * gs):
            a = fr[max(0, y0):y1, max(0, int(cx - 7 * gs)):max(1, min(W, int(cx + 7 * gs) + 1))].astype(np.int16)
            if a.size:
                og = max(og, float(((a[..., 0] > 150) & (a[..., 1] > 110) & (a[..., 2] < 90)).mean()))
        out.append(og)
    out = np.array(out)
    n = len(z['sel'])
    z['offhand'] = out[:n] if len(out) >= n else np.concatenate([out, np.zeros(n - len(out))])
    np.savez_compressed(f, **z)
    print(vid, round(float((out > 0.12).mean()), 3), flush=True)
