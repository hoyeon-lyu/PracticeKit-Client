#!/usr/bin/env python3
"""Find frames that show the survival inventory screen.
usage: detect.py <video> [fps]  -> JSON lines {t, score, x, y, s} for frames scoring >= 0.30 (best per second)
The template is the vanilla inventory panel (176x166, gui/container/inventory.png). Both template and frame are
reduced to blurred Canny edges so recoloured GUI packs still match; the armour column + 2x2 crafting + 9x4 grid
make it differ from chests, ender chests and the creative screen. Frames are 640x360; GUI sizes 0.55-1.7x."""
import json, subprocess, sys
import cv2, numpy as np
W, H = 640, 360
def edges(g):
    e = cv2.Canny(g, 40, 120)
    return cv2.GaussianBlur(e, (3, 3), 0)
panel = cv2.imread(__file__.rsplit('/', 1)[0] + '/inventory.png', cv2.IMREAD_UNCHANGED)[0:166, 0:176]
pg = cv2.cvtColor(panel[:, :, :3], cv2.COLOR_BGR2GRAY)
TEMPL = []  # (scale, top half: armour column + player box + 2x2 crafting, bottom: 9x4 slot grid, offset of bottom)
for s in np.arange(0.55, 1.75, 0.05):
    t = cv2.resize(pg, (int(176 * s), int(166 * s)), interpolation=cv2.INTER_NEAREST)
    cut = int(80 * s)
    TEMPL.append((round(float(s), 2), edges(t[:cut]), edges(t[cut:]), cut))
def scan(path, fps):
    cmd = ['ffmpeg', '-v', 'error', '-i', path, '-vf', f'fps={fps},scale={W}:{H},format=gray', '-f', 'rawvideo', '-']
    raw = subprocess.run(cmd, capture_output=True).stdout
    n = len(raw) // (W * H)
    fr = np.frombuffer(raw[:n * W * H], np.uint8).reshape(n, H, W)
    for i in range(n):
        e = edges(fr[i]); best = (0, 0, 0, 0)
        for s, top, grid, cut in TEMPL:
            if cut + grid.shape[0] > H or top.shape[1] > W: continue
            rt = cv2.matchTemplate(e, top, cv2.TM_CCOEFF_NORMED)    # top half at (x, y)
            rg = cv2.matchTemplate(e, grid, cv2.TM_CCOEFF_NORMED)   # slot grid at (x, y)
            h = min(rt.shape[0], rg.shape[0] - cut)                 # grid must sit `cut` rows below the top half
            if h <= 0: continue
            both = np.minimum(rt[:h], rg[cut:cut + h])
            _, mx, _, loc = cv2.minMaxLoc(both)
            if mx > best[0]: best = (mx, loc[0], loc[1], s)
        if best[0] >= 0.30:
            print(json.dumps({'t': round(i / fps, 1), 'score': round(best[0], 3), 'x': best[1], 'y': best[2], 's': best[3]}))
if __name__ == '__main__':
    try:
        scan(sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 1.0)
    except BrokenPipeError:
        pass
