"""usage: analyse.py <instrument_dir> [out.json]   (results-*/PREREG.md) numpy only. Refuses incomplete data."""
import collections, glob, gzip, json, re, sys
import numpy as np
C = ['avg', 'mech', 'open', 'q']; B = 20000
D = collections.defaultdict(list); H = collections.defaultdict(set); chk = collections.Counter()
for f in sorted(glob.glob(sys.argv[1] + '/eval-*-sf*.jsonl*')):
    m = re.search(r'-sf(avg|mech|open|q)(\d?)b(\d)([A-D])\.jsonl', f)
    if not m: continue
    for l in (gzip.open(f, "rt") if f.endswith(".gz") else open(f)):
        r = json.loads(l)
        if r.get('summary') or 'winner' not in r: continue
        assert r['learning_frozen'] and r['direct_intent'] and r['kit'] == 'sword'
        D[m[1], int(m[3])].append((dict(A=1., draw=.5, B=0.)[r['winner']], float(r['hp_diff_end']), r['a_side']))
        H[m[1] + m[2]].add(r['model_sha256'])
        for k in ('timeout', 'stalled_60s', 'no_movement_60s'): chk[k] += bool(r.get(k))
bad = {str(k): len(D[k]) for k in ((c, b) for c in C for b in range(1, 7)) if len(D[k]) != 48}
if bad: raise SystemExit(f'incomplete: {bad}')
assert all(len(v) == 1 for v in H.values()) and len(set.union(*H.values())) == len(H) == 6, H
rng = np.random.default_rng(20261225); out = {'rounds': sum(map(len, D.values())), 'checks': dict(chk)}
for j, name in ((0, 'score'), (1, 'hp_diff_end')):
    Y = np.array([[[r[j] for r in D[c, b]] for c in C] for b in range(1, 7)])       # block x table x round
    ix = rng.integers(0, 48, (B // 20, 20, 6, 4, 48)).reshape(B, 6, 4, 48)
    bs = Y[np.arange(6)[None, :, None, None], np.arange(4)[None, None, :, None], ix].mean((1, 3)); m = Y.mean((0, 2))
    q = lambda e, v: [round(float(e), 4)] + np.percentile(v, [2.5, 97.5]).round(4).tolist()
    o = {c: q(m[i], bs[:, i]) for i, c in enumerate(C)}
    for a, b in (('avg', 'mech'), ('avg', 'q'), ('q', 'mech'), ('open', 'mech'), ('avg', 'open')):
        i, k = C.index(a), C.index(b); o[f'{a}-{b}'] = q(m[i] - m[k], bs[:, i] - bs[:, k])
        o[f'{a}-{b}']+= [f'blocks>0: {int((Y[:, i].mean(1) > Y[:, k].mean(1)).sum())}/6']
    out[name] = o
s = out['score']['avg-mech']; out['verdict'] = {'averaged_table_beats_coded_default': s[1] > 0}
print(json.dumps(out, indent=1))
if len(sys.argv) > 2: json.dump(out, open(sys.argv[2], 'w'), indent=1)
