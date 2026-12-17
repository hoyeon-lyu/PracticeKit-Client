"""Stage 1: audio hit-event candidates by onset + Minecraft sound-template shape matching.
usage: python3 detect.py <video> <out.jsonl> [--thr 0.80]
One JSON line per candidate onset: t, onset z-score, best class, similarity per class."""
import sys, json, numpy as np, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from feat import load, bands, shape, HOP, SR
vid, out = sys.argv[1], sys.argv[2]
thr = float(sys.argv[sys.argv.index('--thr') + 1]) if '--thr' in sys.argv else 0.80
T = dict(np.load(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'templates.npz')))
x = load(vid)
recs = []
CH = SR * 120  # 2-minute chunks with 1 s overlap
for c0 in range(0, len(x), CH):
    seg = x[max(0, c0 - SR):c0 + CH]
    off = max(0, c0 - SR)
    b = bands(seg)
    flux = np.clip(np.diff(b, axis=0, prepend=b[:1]), 0, None).sum(1)
    med = np.median(flux); mad = np.median(np.abs(flux - med)) + 1e-9
    z = (flux - med) / (1.4826 * mad)
    for t in range(3, len(z) - 10):
        if z[t] < 6 or z[t] != z[max(0, t - 5):t + 6].max():
            continue
        ts = (off + t * HOP) / SR
        if ts < c0 / SR and c0 > 0:
            continue  # belongs to the previous chunk
        v = shape(b, t)
        sims = {k: float((M @ v).max()) for k, M in T.items()}
        best = max(sims, key=sims.get)
        recs.append({'t': round(ts, 3), 'z': round(float(z[t]), 1), 'cls': best if sims[best] >= thr else None,
                     'sim': round(sims[best], 3), 'sims': {k: round(s, 3) for k, s in sims.items()}})
with open(out, 'w') as f:
    for r in recs:
        f.write(json.dumps(r) + '\n')
n = sum(r['cls'] is not None for r in recs)
from collections import Counter
print(os.path.basename(vid), f'{len(x)/SR:.0f}s', 'onsets', len(recs), 'matched', n, dict(Counter(r['cls'] for r in recs if r['cls'])))
