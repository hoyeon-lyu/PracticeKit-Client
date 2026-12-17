"""Cuts a GPT 'seated at the desk' picture into layers for the LangCore desk pose.

Layers (all in the picture's pixel frame, RGBA):
  arm_R.png / arm_L.png  sleeve + hand of each arm (R = viewer's left)
  mouse.png              the mouse
  desk.png               desk, pad, keyboard (hands and mouse painted out)
  chair.png              chair back (filled behind the body)
and meta.json with the eye centres, desk edge, key and grip points.
"""
import json
import sys

import cv2
import numpy as np

cfg = json.load(open(sys.argv[1]))
img = cv2.imread(cfg['image'], cv2.IMREAD_COLOR)
H, W = img.shape[:2]
rgb = img[:, :, ::-1].astype(np.int32)
hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV).astype(np.int32)
v = hsv[:, :, 2]
sat = hsv[:, :, 1]
R, G, B = rgb[:, :, 0], rgb[:, :, 1], rgb[:, :, 2]
out = cfg['out']
deskY = cfg['deskY']


def poly(points):
    m = np.zeros((H, W), np.uint8)
    cv2.fillPoly(m, [np.array(points, np.int32)], 255)
    return m > 0


whiteish = (np.minimum(np.minimum(R, G), B) > 226) & (sat < 40)
# background white: the white connected to the picture's border (highlights on skin stay)
n, lab = cv2.connectedComponents(whiteish.astype(np.uint8))
border = set(np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))) - {0}
white = np.isin(lab, list(border))
# chair: dark grey, low saturation, in big blobs (thin outlines drop out with the opening)
greyish = (sat < 45) & (v > 40) & (v < 150)
chair = cv2.morphologyEx(greyish.astype(np.uint8), cv2.MORPH_OPEN, np.ones((7, 7), np.uint8)) > 0
chair &= poly(cfg['chairBox'])
# narrow chair gaps (between an arm and the body) and fringe pixels next to the chair
thin = cv2.morphologyEx(greyish.astype(np.uint8), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8)) > 0
chair_any = (thin & poly(cfg['chairBox'])) | (greyish & (cv2.dilate(chair.astype(np.uint8), np.ones((5, 5), np.uint8)) > 0))
# below the desk edge
wood = (R - B > 55) & (v > 120) & (sat > 50) & (sat < 150)
dark = v < 120  # pad, mouse, keyboard, cable
skin = (R - B < 70) & (v > 170) & (R >= G) & (sat < 72) & ~white
cuffgrey = (sat < 40) & (v >= 120) & (v < 230) & (np.arange(H)[:, None] < deskY + 4)


def save_rgba(mask, name, src=None, feather=0):
    a = mask.astype(np.uint8) * 255
    if feather:
        a = cv2.GaussianBlur(a, (0, 0), feather)
    im = (src if src is not None else img).copy()
    o = np.dstack([im, a])
    cv2.imwrite(f'{out}/{name}', o)


meta = {'size': [W, H], 'eyes': cfg['eyes'], 'deskY': deskY}
upper_all = np.zeros((H, W), bool)
ups = []
hand_all = np.zeros((H, W), bool)
for side in ('R', 'L'):
    c = cfg[side]
    region = poly(c['arm'])
    if 'shoulder' in c:
        region |= poly(c['shoulder'])
    above = region & (np.arange(H)[:, None] < deskY)
    hue0 = hsv[:, :, 0]
    rows = np.arange(H)[:, None]
    rim = (hue0 >= 8) & (hue0 <= 26) & (sat > 16) & (v > 150) & (rows > deskY - 7)
    m_up = above & ~white & ~chair_any & ~rim & ~((hue0 >= 8) & (hue0 <= 24) & (sat >= 55) & (v > 120) & (rows > deskY - 12))
    below = poly(c['hand'])
    hue = hsv[:, :, 0]
    woodh = (hue >= 8) & (hue <= 24) & (sat >= 55) & (v > 120)
    kbz = poly(cfg['kbBox'])
    # over the keyboard anything not grey is the hand; over wood and pad: not wood, not dark
    m_hand = below & ~white & ~woodh & (v > 165)
    m = m_up | m_hand
    # keep the big pieces only, close small holes (finger lines), then the outline back where it was cut
    m = cv2.morphologyEx(m.astype(np.uint8), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8)) > 0
    n, lab, stats, _ = cv2.connectedComponentsWithStats(m.astype(np.uint8))
    keep = np.zeros_like(m)
    for i in range(1, n):
        if stats[i, cv2.CC_STAT_AREA] > 400:
            keep |= lab == i
    m = keep
    # the desk's back edge between the fingers: keep it in the arm piece (it is what shows between them), or the
    # rows just above the desk would be empty there
    hb = (np.arange(H)[:, None] >= deskY - 9) & (np.arange(H)[:, None] <= deskY + 2)
    closed = cv2.morphologyEx(m.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((3, 31), np.uint8)) > 0
    m = m | (closed & hb & ~white)
    # soft edge only where the cut runs through the body (the inner line); hard elsewhere
    inner = poly(c['innerSoft']) if 'innerSoft' in c else np.zeros_like(m)
    a = m.astype(np.uint8) * 255
    soft = cv2.GaussianBlur(a, (0, 0), 2.5)
    a = np.where(inner, np.minimum(a, soft), a)
    if 'fadeTop' in c:
        y0, y1 = c['fadeTop']
        ramp = np.clip((np.arange(H, dtype=np.float32) - y0) / max(1, y1 - y0), 0, 1)[:, None]
        a = (a.astype(np.float32) * ramp).astype(np.uint8)
    if 'shoulderSoft' in c:
        # the shoulder lies over the body: fade it out wide toward the middle and the neck
        wide = cv2.GaussianBlur(a, (0, 0), 7)
        a = np.where(poly(c['shoulderSoft']), np.minimum(a, wide), a)
    # outline where the piece meets the background (white, chair): a thin dark rim
    edge = (cv2.dilate(m.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0) & ~m & (white | chair_any)
    rim = (cv2.dilate(edge.astype(np.uint8), np.ones((3, 3), np.uint8)) > 0) & m & ~inner
    im = img.copy()
    im[rim] = (im[rim] * 0.35 + np.array([70, 60, 80]) * 0.65).astype(np.uint8)
    cv2.imwrite(f'{out}/arm_{side}.png', np.dstack([im, a]))
    # split: shoulder + upper arm (drawn just above the body, under hair) / forearm + hand (above the desk)
    sp = c['split']
    yy = np.arange(H)[:, None]
    au = np.where(yy < sp + 8, a, 0).astype(np.uint8)
    al = np.where(yy >= sp, a, 0).astype(np.uint8)
    cv2.imwrite(f'{out}/arm_{side}_up.png', np.dstack([im, au]))
    ups.append((im, au))
    cv2.imwrite(f'{out}/arm_{side}_lo.png', np.dstack([im, al]))
    ys, xs = np.where(m)
    meta[f'arm_{side}'] = {'bbox': [int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1]}
    upper_all |= m
    hand_all |= m & (np.arange(H)[:, None] >= deskY - 6)

# torso: the drawn body between the shoulders (under the hood, down to the desk) joined with both upper arms into
# one picture, so arms and body come from the same drawing (no seam at the shoulders)
if 'torso' in cfg:
    t = cfg['torso']
    # a little past the desk's back edge (the desk covers it): no gap opens there when the body moves
    tm = poly(t['poly']) & ~white & ~chair_any & (np.arange(H)[:, None] < deskY + 14)
    if 'under' in t:
        # the strip just above and under the desk edge across the arms too (hidden by the desk and the hands)
        tm |= poly(t['under']) & ~white & (np.arange(H)[:, None] >= deskY - 10) & (np.arange(H)[:, None] < deskY + 14)
    tm = cv2.morphologyEx(tm.astype(np.uint8), cv2.MORPH_OPEN, np.ones((3, 3), np.uint8)) > 0
    ta = tm.astype(np.uint8) * 255
    if 'soft' in t:
        wide = cv2.GaussianBlur(ta, (0, 0), t.get('sigma', 6))
        ta = np.where(poly(t['soft']), np.minimum(ta, wide), ta)
    tim = img.copy()
    for im_s, a_s in ups:
        sel = a_s > ta
        tim[sel] = im_s[sel]
        ta = np.maximum(ta, a_s)
    cv2.imwrite(f'{out}/torso.png', np.dstack([tim, ta]))

# mouse: the dark blob in the grip box
mb = poly(cfg['mouseBox'])
mouse = mb & (v < 75)
mouse = cv2.morphologyEx(mouse.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8)) > 0
n, lab, stats, _ = cv2.connectedComponentsWithStats(mouse.astype(np.uint8))
if n > 1:
    big = 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))
    mouse = lab == big
# fill the mouse body under the fingers (convex hull of the blob)
cnts, _ = cv2.findContours(mouse.astype(np.uint8), cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
hull = np.zeros((H, W), np.uint8)
cv2.fillPoly(hull, [cv2.convexHull(np.vstack(cnts))], 255)
mouse_full = hull > 0
mimg = img.copy()
# under the fingers the mouse is unseen: paint it in the mouse's own colour
fill = mouse_full & ~mouse
mc = np.median(img[mouse], axis=0)
mimg[fill] = mc.astype(np.uint8)
cv2.imwrite(f'{out}/mouse.png', np.dstack([mimg, (mouse_full.astype(np.uint8) * 255)]))
ys, xs = np.where(mouse_full)
meta['mouse'] = {'bbox': [int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1]}

# desk layer: everything from the desk edge down, hands and mouse painted out
desk = np.zeros((H, W), bool)
desk[deskY:, :] = True
desk &= ~white | (np.arange(H)[:, None] > deskY + 4)
hole = (hand_all | mouse_full)
# whole hand silhouettes (the gaps between fingers too), a little wider
hole = cv2.morphologyEx(hole.astype(np.uint8), cv2.MORPH_CLOSE, np.ones((25, 25), np.uint8))
hole = cv2.dilate(hole, np.ones((7, 7), np.uint8))
hole = ((hole > 0) & desk).astype(np.uint8)
# fill what the hands and mouse hid: the keyboard and the wood repeat sideways, so copy the nearest
# unhidden pixel a whole number of key widths away on the same row; what is left is inpainted
dimg = img.copy()
pitch = float(cfg.get('keyW', 36))
holeb = hole > 0
left = holeb.copy()
kb = poly(cfg['kbBox'])
# keyboard: whole key widths sideways
ys, xs = np.where(holeb & kb)
for y, x in zip(ys, xs):
    for k in (1, -1, 2, -2, 3, -3, 4, -4, 5, -5):
        sx = int(round(x + k * pitch))
        if 0 <= sx < W and not holeb[y, sx] and kb[y, sx]:
            dimg[y, x] = img[y, sx]
            left[y, x] = False
            break
# wood strip and pad: the nearest unhidden pixel of the same zone on the same row (both are even sideways)
for zone in cfg.get('fillZones', []):
    z = poly(zone) & ~kb
    for y in np.unique(np.where(left & z)[0]):
        row = np.where(z[y] & ~holeb[y])[0]
        if len(row) == 0:
            continue
        for x in np.where(left[y] & z[y])[0]:
            # mirror around the hole edge so the texture continues instead of repeating one column
            i = np.searchsorted(row, x)
            cand = []
            if i > 0:
                cand.append(row[i - 1])
            if i < len(row):
                cand.append(row[i])
            src = min(cand, key=lambda c: abs(c - x))
            d = abs(src - x)
            mx = src - d if src < x else src + d
            sx = mx if 0 <= mx < W and z[y, mx] and not holeb[y, mx] else src
            dimg[y, x] = img[y, sx]
            left[y, x] = False
dimg = cv2.inpaint(dimg, left.astype(np.uint8) * 255, 12, cv2.INPAINT_NS)
dalpha = np.zeros((H, W), np.uint8)
edgeY = H - cfg.get('frontInset', 34)
dalpha[deskY:edgeY + 16, :] = 255
# a front edge for the desk (the picture just runs off the bottom), and no rounded frame corners
wood_rows = dimg[edgeY - 40:edgeY - 10, W // 4: 3 * W // 4].reshape(-1, 3)
wc = np.median(wood_rows, axis=0)
for i in range(16):
    t = i / 15
    col = wc * (0.78 - 0.12 * t)
    dimg[edgeY + i, :] = col.astype(np.uint8)
dimg[edgeY, :] = (wc * 1.08).clip(0, 255).astype(np.uint8)
dimg[edgeY + 15, :] = (wc * 0.45).astype(np.uint8)
# the desk's back edge: a soft shadow line instead of the picture's light rim against the body
for i, f in enumerate((0.55, 0.7, 0.85)):
    dimg[deskY + i, :] = (dimg[deskY + 4, :].astype(np.float32) * f).astype(np.uint8)
dalpha[:, :6] = 0
dalpha[:, W - 6:] = 0
# the picture's frame corners are rounded: keep the desk opaque to the edge
cv2.imwrite(f'{out}/desk.png', np.dstack([dimg, dalpha]))

# chair: its outline, filled solid behind the body
ch = chair.copy()
n, lab, stats, _ = cv2.connectedComponentsWithStats(ch.astype(np.uint8))
pts = np.vstack([np.column_stack(np.where(lab == i)[::-1]) for i in range(1, n) if stats[i, cv2.CC_STAT_AREA] > 300])
pts = pts[pts[:, 1] < cfg['chairUpper']]
hullm = np.zeros((H, W), np.uint8)
cv2.fillPoly(hullm, [cv2.convexHull(pts.astype(np.int32))], 255)
filled = hullm > 0
rows = np.where(filled.any(1))[0]
last = rows.max()
xs = np.where(filled.any(0))[0]
inset = int((xs.max() - xs.min()) * 0.04)
filled[last - 1:deskY + 2, xs.min() + inset:xs.max() - inset + 1] = True
filled &= np.arange(H)[:, None] < deskY + 2
filled = cv2.morphologyEx(filled.astype(np.uint8), cv2.MORPH_OPEN, np.ones((9, 9), np.uint8)) > 0
cimg = img.copy()
gap = filled & ~chair
cc = np.median(img[chair], axis=0)
cimg[gap] = cc.astype(np.uint8)
cv2.imwrite(f'{out}/chair.png', np.dstack([cimg, cv2.GaussianBlur(filled.astype(np.uint8) * 255, (0, 0), 0.8)]))
ys, xs = np.where(filled)
meta['chair'] = {'bbox': [int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1]}
meta['deskBottom'] = int(edgeY + 16)
meta['keys'] = cfg['keys']
meta['fingers'] = cfg['fingers']
meta['rowPitch'] = cfg['rowPitch']
meta['keyW'] = cfg['keyW']
meta['grip'] = cfg['grip']
json.dump(meta, open(f'{out}/meta.json', 'w'), indent=1)

# export: each layer cropped to what it covers
import os
os.makedirs(f'{out}/desk', exist_ok=True)
# the torso and the forearms share one box: the engine bends parts by where they sit in their own box, so pieces
# of one drawing in one box bend alike and stay joined
shared = None
if 'torso' in cfg:
    acc = np.zeros((H, W), bool)
    for name in ('torso.png', 'arm_R_lo.png', 'arm_L_lo.png'):
        acc |= cv2.imread(f'{out}/{name}', cv2.IMREAD_UNCHANGED)[:, :, 3] > 0
    ys, xs = np.where(acc)
    shared = (max(0, xs.min() - 2), max(0, ys.min() - 2), min(W, xs.max() + 3), min(H, ys.max() + 3))
    meta['torso'] = True
layers = [('arm_R_up.png', 'arm_R_up'), ('arm_R_lo.png', 'arm_R_lo'), ('arm_L_up.png', 'arm_L_up'), ('arm_L_lo.png', 'arm_L_lo'),
          ('mouse.png', 'mouse'), ('chair.png', 'chair'), ('desk.png', 'desk')]
if shared:
    layers = [('torso.png', 'torso')] + layers
for name, key in layers:
    L = cv2.imread(f'{out}/{name}', cv2.IMREAD_UNCHANGED)
    ys, xs = np.where(L[:, :, 3] > 0)
    x0, y0, x1, y1 = max(0, xs.min() - 2), max(0, ys.min() - 2), min(W, xs.max() + 3), min(H, ys.max() + 3)
    if shared and key in ('torso', 'arm_R_lo', 'arm_L_lo'):
        x0, y0, x1, y1 = shared
    cv2.imwrite(f'{out}/desk/{name}', L[y0:y1, x0:x1])
    meta[key] = {'bbox': [int(x0), int(y0), int(x1), int(y1)]}
json.dump(meta, open(f'{out}/desk/meta.json', 'w'), indent=1)

# preview: the layers composed on grey
prev = np.full((H, W, 3), 128, np.uint8)
for name in (('chair.png', 'torso.png') if 'torso' in cfg else ('chair.png', 'arm_R_up.png', 'arm_L_up.png')) + ('desk.png', 'mouse.png', 'arm_R_lo.png', 'arm_L_lo.png'):
    L = cv2.imread(f'{out}/{name}', cv2.IMREAD_UNCHANGED).astype(np.float32)
    al = L[:, :, 3:4] / 255
    prev = (prev * (1 - al) + L[:, :, :3] * al).astype(np.uint8)
cv2.imwrite(f'{out}/preview.png', prev)
print('ok', json.dumps(meta))
