import sys, subprocess, numpy as np
from PIL import Image, ImageDraw
vid = sys.argv[1]
V = '/mnt/user-data/uploads/Movies/pvp-research/study20/vids/'
d = np.load(f'dbg/{vid}.mp4.npz')
sel, play, fps = d['sel'], d['play'], float(d['fps'])
cen, g, cy = d['centres'], float(d['g']), float(d['cy'])
rng = np.random.default_rng(1)
idx = np.where(play)[0]
pick = sorted(rng.choice(idx, 6, replace=False)) if len(idx) > 6 else idx
nd = np.where(~play)[0]
pick2 = sorted(rng.choice(nd, 2, replace=False)) if len(nd) > 2 else []
tiles = []
for i in list(pick) + list(pick2):
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-ss', str(i / fps), '-i', V + vid + '.mp4', '-frames:v', '1', '-vf', 'scale=640:360', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-'], capture_output=True).stdout
    im = Image.frombytes('RGB', (640, 360), raw[:640 * 360 * 3]).crop((150, 290, 490, 360)).resize((680, 140), Image.NEAREST)
    dr = ImageDraw.Draw(im)
    if np.isfinite(sel[i]):
        cx = cen[int(sel[i])]
        y = 288 + cy - 290 + 0  # band coords -> frame
        Y = (360 - 80 + cy - 290) * 2
        dr.rectangle([(cx - 150 - 12 * g) * 2, Y - 12 * g * 2, (cx - 150 + 12 * g) * 2, Y + 12 * g * 2], outline=(255, 0, 255), width=2)
    dr.text((4, 4), f'{i} {"play" if play[i] else "--"} slot {sel[i]+1 if np.isfinite(sel[i]) else "-"}', fill=(255, 255, 0))
    tiles.append(im)
s = Image.new('RGB', (1360, 140 * ((len(tiles) + 1) // 2)))
for k, t in enumerate(tiles):
    s.paste(t, ((k % 2) * 680, (k // 2) * 140))
s.save(f'chk_{vid}.png')
