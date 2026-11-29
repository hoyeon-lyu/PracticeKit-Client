#!/usr/bin/env python3
"""Contact sheets per kit from ~/frames/<kit>/{G,L}_<id>_<pct>.jpg
G: bottom-center hotbar strip (x 300-980, y 560-720 of 1280x720), 2 x 7 per sheet, labelled by number.
L: only frames that show an open inventory (>12% of the centre is the GUI grey #C6C6C6), 2 x 3 per sheet at 640x360.
Writes sheets/<kit>_G<n>.jpg, sheets/<kit>_L<n>.jpg and sheets/index.tsv (sheet, cell, video id)."""
import os, subprocess, sys
import numpy as np
H = os.path.expanduser('~/frames'); OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
def load(p, w, h, vf):
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', p, '-vf', vf + f',scale={w}:{h}', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-'],
                         capture_output=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(h, w, 3) if len(raw) == w * h * 3 else None
def save(arr, path):
    p = subprocess.Popen(['ffmpeg', '-v', 'error', '-y', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-s', f'{arr.shape[1]}x{arr.shape[0]}',
                          '-i', '-', '-q:v', '3', path], stdin=subprocess.PIPE)
    p.communicate(arr.tobytes())
idx = open(os.path.join(OUT, 'index.tsv'), 'w')
def sheet(tiles, cols, rows, name):
    th, tw = tiles[0][1].shape[:2]
    for s in range(0, len(tiles), cols * rows):
        chunk = tiles[s:s + cols * rows]
        img = np.full((rows * (th + 6), cols * (tw + 6), 3), 255, np.uint8)
        for j, (vid, t) in enumerate(chunk):
            r, c = divmod(j, cols)
            img[r * (th + 6):r * (th + 6) + th, c * (tw + 6):c * (tw + 6) + tw] = t
            idx.write(f'{name}{s // (cols * rows) + 1}\t{j + 1}\t{vid}\n')
        save(img, os.path.join(OUT, f'{name}{s // (cols * rows) + 1}.jpg'))
for kit in sorted(os.listdir(H)):
    d = os.path.join(H, kit)
    if not os.path.isdir(d): continue
    G, L = [], []
    for f in sorted(os.listdir(d)):
        p = os.path.join(d, f); typ, vid = f.split('_')[0], '_'.join(f.split('_')[1:-1])
        if typ == 'G':
            t = load(p, 680, 160, 'crop=680:160:300:560')
            if t is not None: G.append((vid, t))
        else:
            t = load(p, 640, 360, 'null')
            if t is None: continue
            c = t[60:300, 120:520].astype(int)
            grey = (np.abs(c - 198).max(axis=2) < 14).mean()
            if grey > 0.12: L.append((vid + ':' + f.split('_')[-1][:-4], t))
    if G: sheet(G, 2, 7, f'{kit}_G')
    if L: sheet(L, 2, 3, f'{kit}_L')
    print(kit, len(G), len(L))
