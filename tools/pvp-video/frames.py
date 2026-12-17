"""Stage 2: per-frame motion/tint features for a whole video at 15 fps, 320x180.
usage: python3 frames.py <video.mp4> <out.npz> [start_s dur_s]
Arrays (one row per frame, t in seconds):
  t, dx, dy   : mean optical flow (px/frame at 320 wide) over the world region -> camera yaw/pitch rate
  div         : mean radial flow component about frame centre after removing (dx,dy) -> + = moving forward/approach
  curl        : mean tangential component -> camera roll (hurt tilt) or orbiting
  red_c       : fraction of strongly red pixels in the central box (opponent hurt tint / particles)
  cut         : mean abs grey difference to previous frame (scene cuts, edits)
  flowmag     : median flow magnitude (sanity)
  pdx,pdy,presp: phase-correlation global shift (px/frame, sign matched to flow) and its peak response (large flicks)"""
import sys, subprocess, numpy as np, cv2
vid, out = sys.argv[1], sys.argv[2]
ss = sys.argv[3:5]
W, H, FPS = 320, 180, 15
cmd = ['ffmpeg', '-v', 'error'] + (['-ss', ss[0]] if ss else []) + ['-i', vid] + (['-t', ss[1]] if ss else []) + \
      ['-an', '-vf', f'fps={FPS},scale={W}:{H}', '-f', 'rawvideo', '-pix_fmt', 'bgr24', '-']
p = subprocess.Popen(cmd, stdout=subprocess.PIPE, bufsize=W * H * 3 * 8)
# world region: drop bottom 22% (hotbar/health HUD) and top 8% (scoreboards/titles)
y0, y1 = int(H * 0.08), int(H * 0.78)
yy, xx = np.mgrid[y0:y1, 0:W].astype(np.float32)
rx, ry = xx - W / 2, yy - H / 2
rn = np.sqrt(rx ** 2 + ry ** 2) + 1e-6
ux, uy = rx / rn, ry / rn
mask = rn > 25  # ignore crosshair area for radial terms
cx0, cx1, cy0, cy1 = int(W * 0.3), int(W * 0.7), int(H * 0.2), int(H * 0.7)
rows = []
HAN = cv2.createHanningWindow((W, y1 - y0), cv2.CV_32F)
prev = None
i = 0
t0 = float(ss[0]) if ss else 0.0
while True:
    buf = p.stdout.read(W * H * 3)
    if len(buf) < W * H * 3:
        break
    f = np.frombuffer(buf, np.uint8).reshape(H, W, 3)
    g = cv2.cvtColor(f, cv2.COLOR_BGR2GRAY)
    c = f[cy0:cy1, cx0:cx1].astype(np.int16)
    b_, g_, r_ = c[..., 0], c[..., 1], c[..., 2]
    red = float(((r_ > 100) & (r_ > 1.6 * g_) & (r_ > 1.6 * b_)).mean())
    if prev is None:
        rows.append([t0, 0, 0, 0, 0, red, 0, 0, 0, 0, 0])
    else:
        fl = cv2.calcOpticalFlowFarneback(prev[y0:y1], g[y0:y1], None, 0.5, 3, 15, 3, 5, 1.2, 0)
        fx, fy = fl[..., 0], fl[..., 1]
        dx, dy = float(np.median(fx)), float(np.median(fy))
        rxf, ryf = fx - dx, fy - dy
        div = float((rxf * ux + ryf * uy)[mask].mean())
        curl = float((-rxf * uy + ryf * ux)[mask].mean())
        cut = float(cv2.absdiff(prev, g).mean())
        mag = float(np.median(np.hypot(fx, fy)))
        (px, py), resp = cv2.phaseCorrelate(prev[y0:y1].astype(np.float32), g[y0:y1].astype(np.float32), HAN)
        rows.append([t0 + i / FPS, dx, dy, div, curl, red, cut, mag, px, py, resp])
    prev = g
    i += 1
p.wait()
a = np.array(rows, np.float32)
np.savez_compressed(out, t=a[:, 0], dx=a[:, 1], dy=a[:, 2], div=a[:, 3], curl=a[:, 4], red_c=a[:, 5], cut=a[:, 6], flowmag=a[:, 7], pdx=a[:, 8], pdy=a[:, 9], presp=a[:, 10], fps=FPS, W=W, H=H)
print(vid, len(a), 'frames')
