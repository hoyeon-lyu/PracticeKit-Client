"""ego.py: the player's own movement over the ground, from the picture alone (study 26).
Corner points are followed from picture to picture. Points on the floor move with turn + step / eye height, far points only with the turn.
Camera: x right, y down, z ahead; pitch p down positive; the floor lies h = 1.62 blocks under the eye (more in a jump).
fit() gives for every pair of pictures: turn, tilt (rad), step right / down / ahead (blocks), how many floor points agreed."""
import numpy as np, cv2
H0 = 1.62
import ctypes, os
L = ctypes.CDLL(os.environ.get('EGO', os.path.join(os.path.dirname(os.path.abspath(__file__)), 'egofit.so'))); L.run.restype = ctypes.c_double; Pd, Pi = ctypes.POINTER(ctypes.c_double), ctypes.POINTER(ctypes.c_int)
LK = dict(winSize=(21, 21), maxLevel=4, criteria=(3, 12, .03))
def tracks(gray, masks):
    """gray: list of pictures; masks: list of 0/255 pictures of where to look. -> list of (before, after) in pixels"""
    out = []
    for a, b, m in zip(gray[:-1], gray[1:], masks):
        q = []; h = a.shape[0]
        for y0, y1, n in ((0, .45, 110), (.45, .65, 120), (.65, 1, 200)):   # shares, else the busy far walls take all the points
            y0, y1 = int(y0 * h), int(y1 * h); c = cv2.goodFeaturesToTrack(a[y0:y1], n, .01, 11, mask=m[y0:y1], blockSize=5)
            if c is not None: q.append(c + np.float32([0, y0]))
        q = np.concatenate(q) if q else None
        if q is None or len(q) < 12: out.append(None); continue
        n, st, er = cv2.calcOpticalFlowPyrLK(a, b, q, None, **LK); back, s2, _ = cv2.calcOpticalFlowPyrLK(b, a, n, None, **LK)
        ok = (st[:, 0] == 1) & (s2[:, 0] == 1) & (np.abs(back - q).max(2)[:, 0] < .7); out.append((q[ok, 0], n[ok, 0]) if ok.sum() >= 12 else None)
    return out
def pack(T, W, H):
    n = np.array([0 if t is None else len(t[0]) for t in T], np.int32); r = [np.concatenate([t[0] - (W / 2, H / 2), t[1] - (W / 2, H / 2)], 1) for t in T if t is not None]; return (np.concatenate(r) if r else np.zeros((1, 4))).astype(np.float64).copy(), n
def run(K, f, p0, px=1., ng=4):
    """K: from pack. -> rows of turn, tilt, right, down, ahead, cost, floor points, others, pitch, height over the floor, roll step, roll; mean cost"""
    r, n = K; M = np.zeros((len(n), 12)); c = L.run(r.ctypes.data_as(Pd), n.ctypes.data_as(Pi), len(n), ctypes.c_double(f), ctypes.c_double(p0), ctypes.c_double(px), M.ctypes.data_as(Pd), ng); return M, c
def pitch(K, f, lo=-30, hi=60, step=6, px=1.):
    """the pitch at the start of a stretch: the one that explains the floor best"""
    q = list(np.radians(np.arange(lo, hi + 1, step))); c = [run(K, f, g, px)[1] for g in q]; s = np.radians(step)
    for _ in range(3):
        s /= 2; b = q[int(np.argmin(c))]
        for g in (b - s, b + s): q.append(g); c.append(run(K, f, g, px)[1])
    k = int(np.argmin(c)); return q[k], c[k]
def cut(K, a, b): r, n = K; e = np.r_[0, np.cumsum(n)]; return r[e[a]:e[b]].copy(), n[a:b].copy()
def thin(K, m):
    """at most m points a pair, evenly taken"""
    r, n = K; e = np.r_[0, np.cumsum(n)]; o = [r[a + (np.arange(min(m, c)) * c // min(m, c) if c else np.arange(0))] for a, c in zip(e[:-1], n)]; return (np.concatenate(o) if len(o) else r[:0]).copy(), np.minimum(n, m).astype(np.int32)
