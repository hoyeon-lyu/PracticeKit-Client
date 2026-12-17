"""Stage 3: per-event observations from audio candidates (ev/) + per-segment frame features (fr/).
usage: python3 events.py segs.tsv ev_dir fr_dir kit_tsv out.jsonl
Each hit-class candidate (sim>=0.85) inside a combat segment becomes one observation:
  pre window  [-1.0, -0.1) s, post window (+0.05, +0.6] s relative to the sound onset.
Fields: yaw_rate_pre (deg/s, |dx|), yaw_rate_post, div_pre/div_post (+ = forward / closing),
curl_peak_post (camera roll spike -> self hurt tilt), red_rise (centre red fraction post-pre -> opponent hurt tint),
cut_max (edit/scene-cut guard), iei (s since previous hit candidate in the segment), auto_label."""
import sys, json, os, numpy as np
segs_f, ev_dir, fr_dir, kit_f, out_f = sys.argv[1:6]
HIT = {'attack', 'weak', 'sweep', 'hurt', 'mace'}
HFOV = 102.0  # horizontal FOV (deg) for 70 deg vertical at 16:9; yaw estimate is a scale proxy
kit = {}
for line in open(kit_f):
    p = line.rstrip('\n').split('\t')
    if len(p) >= 3: kit[p[2]] = (p[0], p[1])
ev_cache = {}
def events(vid):
    if vid not in ev_cache:
        ev_cache[vid] = [e for e in map(json.loads, open(os.path.join(ev_dir, vid + '.jsonl'))) if e['cls'] in HIT and e['sim'] >= 0.85]
    return ev_cache[vid]
def nr(x):
    return None if not np.isfinite(x) else round(float(x), 3)
import warnings; warnings.filterwarnings('ignore')
rows = []; n = 0
for line in open(segs_f):
    vid, s, d, _ = line.rstrip('\n').split('\t'); s, d = float(s), float(d)
    key = f'{vid}_{s:07.2f}'
    fp = os.path.join(fr_dir, key + '.npz')
    if not os.path.exists(fp): continue
    F = np.load(fp); t = F['t']; W = float(F['W']); fps = float(F['fps'])
    # big-shift frames: phase correlation catches flicks beyond Farneback's range
    # global shift from phase correlation (handles flicks up to half a frame); Farneback median as fallback
    yaw = np.where(F['presp'] > 0.1, F['pdx'], F['dx'])
    divv = np.where(np.abs(yaw) < 10, F['div'], np.nan)  # radial flow is unreliable during fast turns
    yawdeg = np.abs(yaw) / W * HFOV * fps
    ev = [e for e in events(vid) if s <= e['t'] <= s + d]
    prev = None
    for e in ev:
        te = e['t']
        pre = (t >= te - 1.0) & (t < te - 0.1); post = (t > te + 0.05) & (t <= te + 0.6)
        if pre.sum() < 8 or post.sum() < 5: prev = te; continue
        r = {
            'vid': vid, 'kit': kit.get(vid, ('?', '?'))[0], 't': te, 'cls': e['cls'], 'sim': e['sim'],
            'yaw_rate_pre': round(float(np.median(yawdeg[pre])), 1), 'yaw_rate_post': round(float(np.median(yawdeg[post])), 1),
            'div_pre': nr(np.nanmean(divv[pre])), 'div_post': nr(np.nanmean(divv[post])),
            'yaw_signed_pre': round(float(np.median(yaw[pre]) / W * HFOV * fps), 1),
            'curl_peak_post': round(float(np.abs(F['curl'][post]).max()), 3), 'curl_base': round(float(np.abs(F['curl'][pre]).mean()), 3),
            'red_pre': round(float(F['red_c'][pre].mean()), 4), 'red_post': round(float(F['red_c'][post].max()), 4),
            'cut_max': round(float(F['cut'][pre | post].max()), 1), 'iei': None if prev is None else round(te - prev, 3)}
        r['red_rise'] = round(r['red_post'] - r['red_pre'], 4)
        if r['cut_max'] > 45: lab = 'cut'
        elif r['red_rise'] > 0.004: lab = 'dealt'
        elif r['curl_peak_post'] > max(0.6, 3 * r['curl_base']): lab = 'taken'
        else: lab = 'unclear'
        r['auto_label'] = lab
        rows.append(r); n += 1
        prev = te
# context: auto-dealt events within +-3 s in the same video (combat-with-visible-opponent proxy)
from collections import defaultdict
dealt = defaultdict(list)
for r in rows:
    if r['auto_label'] == 'dealt': dealt[r['vid']].append(r['t'])
with open(out_f, 'w') as out:
    for r in rows:
        r['ctx_dealt'] = sum(1 for u in dealt[r['vid']] if abs(u - r['t']) <= 3.0 and u != r['t'])
        out.write(json.dumps(r) + '\n')
print('events', n)
