"""synth.py: a rendered floor and walls with known movement, to see what ego.py finds back"""
import numpy as np, cv2, sys, ego, time
W, H = 960, 540
def scene(f, S, fw, seed=0, size=9):
    """S: rows of (x, height, z, yaw, pitch); floor of 16 pixel blocks, square of walls `size` blocks away"""
    r = np.random.default_rng(seed); tile = [cv2.GaussianBlur(r.integers(60, 200, (16, 16), np.uint8), (0, 0), .6) for _ in range(4)]; kind = r.integers(0, 4, (64, 64)); wall = r.integers(40, 220, (16 * 8, 16 * 64), np.uint8)
    u, v = np.meshgrid((np.arange(W) + .5 - W / 2) / f, (np.arange(H) + .5 - H / 2) / f); T = np.stack(tile); out = []
    for x, y, z, ya, p, ro in S:
        c, s = np.cos(p), np.sin(p); U, Vv = u * np.cos(ro) - v * np.sin(ro), v * np.cos(ro) + u * np.sin(ro); dy = Vv * c + s; dz = c - Vv * s; dx = U; cy, sy = np.cos(ya), np.sin(ya); X, Z = cy * dx + sy * dz, -sy * dx + cy * dz
        tf = np.where(dy > 1e-4, (1.62 + y) / np.maximum(dy, 1e-4), 1e9); tx = np.where(X > 0, (size - x) / np.maximum(X, 1e-9), (-size - x) / np.minimum(X, -1e-9)); tz = np.where(Z > 0, (size - z) / np.maximum(Z, 1e-9), (-size - z) / np.minimum(Z, -1e-9)); tw = np.minimum(tx, tz)
        gx, gz = x + X * tf, z + Z * tf; fl = tf < tw; i = np.floor(np.clip(gx, -30, 30) * 16).astype(int) + 512; j = np.floor(np.clip(gz, -30, 30) * 16).astype(int) + 512; im = T[kind[i // 16 % 64, j // 16 % 64], i % 16, j % 16]
        hy = (1.62 + y) - tw * dy; al = np.where(tx < tz, z + Z * tw, x + X * tw); wi = (np.floor(al * 16).astype(int)) % 1024; wj = np.clip(np.floor(hy * 16).astype(int), 0, 127); im = np.where(fl, im, np.where(hy < 7.9, wall[wj, wi], 235)); out.append(cv2.GaussianBlur(im.astype(np.uint8), (0, 0), .8))
    return out
if __name__ == '__main__':
    f = 260 * 1.0; n = 90; t = np.arange(n) / 30; vf = np.where(t < 1, 5.6, np.where(t < 2, -4.3, 0)); vs = np.where(t < 2, 0, 4.3); ya = .5 * np.sin(2 * t); x = z = 0; S = []; y = np.zeros(n)
    k0 = 40; vy = .42; yy = 0; tick = 0
    for i in range(n):   # a jump at picture 40 (0.42 a tick, gravity .08, drag .98)
        S.append((x, y[i], z, ya[i], np.radians(18) + .1 * np.sin(3 * t[i]), .22 * max(0, np.sin((t[i] - 1.7) * 9)) if 1.7 < t[i] < 2.05 else 0));
        z += (vf[i] * np.cos(ya[i]) - vs[i] * np.sin(ya[i])) / 30; x += (vf[i] * np.sin(ya[i]) + vs[i] * np.cos(ya[i])) / 30
        tk = (i + 1 - k0) / 1.5
        if i + 1 < n and 0 <= tk: 
            yv = 0; v = .42
            for q in range(int(tk)): yv += v; v = (v - .08) * .98
            yv += v * (tk - int(tk)); y[i + 1] = max(0, yv) if tk < 14 else 0
    G = scene(f, S, None); g = np.full((H, W), 255, np.uint8); T = ego.tracks(G, [g] * n); t0 = time.time(); K = ego.pack(T, W, H); p, c = ego.pitch(ego.cut(K, 0, 30), f); print('pitch', np.degrees(p), 'true 18, cost', c, time.time() - t0)
    t0 = time.time(); M = ego.run(K, f, p)[0]; print('run', time.time() - t0); a = M[:, 4] * 30; b = M[:, 2] * 30; d = -M[:, 3] * 30
    for q in range(0, 88, 8): print(f'{q / 30:.2f}s ahead {np.median(a[q:q + 8]):6.2f} true {vf[q:q + 8].mean():6.2f} | right {np.median(b[q:q + 8]):6.2f} true {vs[q:q + 8].mean():6.2f} | up {np.median(d[q:q + 8]):6.2f} true {(y[min(q + 8, n - 1)] - y[q]) * 30 / 8:6.2f} | turn {np.degrees(np.nansum(M[q:q + 8, 0])):6.2f} true {np.degrees(ya[min(q + 8, n - 1)] - ya[q]):6.2f} floor {M[q, 6]:.0f} far {M[q, 7]:.0f}')
    cv2.imwrite('/tmp/syn.png', G[0])
