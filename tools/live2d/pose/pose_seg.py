"""Cuts the arms out of a GPT pose picture for the LangCore HUD poses (character-pack/poses/<pose>/).

  python3 pose_seg.py <config.json> <out dir>

config: image, eyes [[x,y],[x,y]], pieces [{name, poly, innerSoft?, z: "front"|"body", anim?}], keepRigArms [..].
Writes <name>.png (cropped) and meta.json (eyes, piece boxes, z, animation points, rig arms kept).
"""
import json
import os
import sys

import cv2
import numpy as np

cfg = json.load(open(sys.argv[1]))
out = sys.argv[2]
os.makedirs(out, exist_ok=True)
img = cv2.imread(cfg['image'], cv2.IMREAD_COLOR)
H, W = img.shape[:2]
# colorShift: nudge the picture's clothing colour (hue range) onto the rig's by a Lab offset
if 'colorShift' in cfg:
    cs = cfg['colorShift']
    hv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV)
    w = ((hv[:, :, 0] >= cs['hue'][0]) & (hv[:, :, 0] <= cs['hue'][1]) & (hv[:, :, 1] >= cs.get('minSat', 50))).astype(np.float32)
    w = cv2.GaussianBlur(w, (0, 0), 1.5)[:, :, None]
    lab = cv2.cvtColor(img, cv2.COLOR_BGR2LAB).astype(np.float32) + np.array(cs['lab'], np.float32) * w
    img = cv2.cvtColor(np.clip(lab, 0, 255).astype(np.uint8), cv2.COLOR_LAB2BGR)
hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV).astype(np.int32)
sat, v = hsv[:, :, 1], hsv[:, :, 2]
rgb = img[:, :, ::-1].astype(np.int32)
whiteish = (np.minimum(np.minimum(rgb[:, :, 0], rgb[:, :, 1]), rgb[:, :, 2]) > 228) & (sat < 30)
n, lab = cv2.connectedComponents(whiteish.astype(np.uint8))
border = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
white = np.isin(lab, list(border))
# enclosed background holes (between an arm and the body) count as background too
if cfg.get('holes', 0):
    pure = (np.minimum(np.minimum(rgb[:, :, 0], rgb[:, :, 1]), rgb[:, :, 2]) > 242) & (sat < 10)
    hn, hl, st, _ = cv2.connectedComponentsWithStats(pure.astype(np.uint8))
    big = [i for i in range(1, hn) if st[i, cv2.CC_STAT_AREA] >= cfg['holes']]
    white |= cv2.dilate(np.isin(hl, big).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0


def poly(points):
    m = np.zeros((H, W), np.uint8)
    polys = points if isinstance(points[0][0], list) else [points]
    cv2.fillPoly(m, [np.array(q, np.int32) for q in polys], 255)
    return m > 0


alphas = {}
meta = {'size': [W, H], 'eyes': cfg['eyes'], 'pieces': [], 'keepRigArms': cfg.get('keepRigArms', []), 'hideRig': cfg.get('hideRig', [])}
for p in cfg['pieces']:
    m = poly(p['poly']) & ~white
    m = cv2.morphologyEx(m.astype(np.uint8), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8)) > 0
    n, lab, stats, _ = cv2.connectedComponentsWithStats(m.astype(np.uint8))
    keep = np.zeros_like(m)
    for i in range(1, n):
        if stats[i, cv2.CC_STAT_AREA] > 300:
            keep |= lab == i
    m = keep
    a = m.astype(np.uint8) * 255
    # the white fringe around the line art: a touch softer against the background
    a = np.where(m & (cv2.dilate((white).astype(np.uint8), np.ones((3, 3), np.uint8)) > 0), (a * 0.8).astype(np.uint8), a)
    if 'innerSoft' in p:
        soft = cv2.GaussianBlur(a, (0, 0), p.get('soft', 4))
        a = np.where(poly(p['innerSoft']), np.minimum(a, soft), a)
    alphas[p['name']] = a
metaPieces = []
# sameBox: every piece is saved in one shared box - the engine bends a part by where a point sits in the part's own
# box, so pieces of one drawing that share a box bend alike and never come apart
shared = None
if cfg.get('sameBox'):
    acc = np.zeros((H, W), bool)
    for a in alphas.values():
        acc |= a > 0
    ys, xs = np.where(acc)
    shared = (max(0, xs.min() - 2), max(0, ys.min() - 2), min(W, xs.max() + 3), min(H, ys.max() + 3))
for p in cfg['pieces']:
    a = alphas[p['name']]
    ys, xs = np.where(a > 0)
    x0, y0, x1, y1 = shared or (max(0, xs.min() - 2), max(0, ys.min() - 2), min(W, xs.max() + 3), min(H, ys.max() + 3))
    cv2.imwrite(f"{out}/{p['name']}.png", np.dstack([img, a])[y0:y1, x0:x1])
    entry = {'name': p['name'], 'bbox': [int(x0), int(y0), int(x1), int(y1)], 'z': p.get('z', 'front'),
             'side': p.get('side', p['name'][4] if p['name'].startswith('arm_') else ''), 'pivot': p.get('pivot')}
    if p.get('part'):
        entry['part'] = p['part']
    if 'anim' in p:
        entry['anim'] = p['anim']
    meta['pieces'].append(entry)
json.dump(meta, open(f'{out}/meta.json', 'w'), indent=1)

# preview
prev = np.full((H, W, 3), 128, np.uint8)
for p in meta['pieces']:
    L = cv2.imread(f"{out}/{p['name']}.png", cv2.IMREAD_UNCHANGED).astype(np.float32)
    x0, y0, x1, y1 = p['bbox']
    al = L[:, :, 3:4] / 255
    prev[y0:y1, x0:x1] = (prev[y0:y1, x0:x1] * (1 - al) + L[:, :, :3] * al).astype(np.uint8)
cv2.imwrite(f'{out}/preview.png', prev)
print('ok', json.dumps(meta)[:200])
