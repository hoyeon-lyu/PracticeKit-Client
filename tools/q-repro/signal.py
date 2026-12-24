"""Do the intents differ in movement and return? usage: signal.py <saves_dir> <world prefix> [out.json]
Intent options of runs 1-3, values taken within run x state; p by permuting the actions within run x state."""
import glob, gzip, json, sys
import numpy as np
A = ['CLOSE', 'HOLD_EDGE', 'OPEN', 'MECH']
R = []
for i in (1, 2, 3):
    for f in glob.glob(f'{sys.argv[1]}/{sys.argv[2]}{i}/practicekit/instrument/options-*'):
        for l in (gzip.open(f, 'rt') if f.endswith('.gz') else open(f)):
            j = json.loads(l)
            if j['layer'] == 'intent' and j.get('q_update_eligible') and j['action'] in A and j.get('reach_change') is not None:
                R.append((i * 1000 + j['state'], j['state'], A.index(j['action']), j['reach_change'], j['reward_executed_discounted'], j['executed_ticks']))
R = np.array(R)
R = R[np.argsort(R[:, 0], kind='stable')]
key, st, a = R[:, 0], R[:, 1].astype(int), R[:, 2].astype(int)
B = np.split(np.arange(len(R)), np.flatnonzero(np.diff(key)) + 1)
rng = np.random.default_rng(20261224)
perms = []
out = {'n': len(R), 'share': {A[v]: round(float((a == v).mean()), 3) for v in range(4)}, 'mean_executed_ticks': round(float(R[:, 5].mean()), 2)}
def ss(y, g, m):
    n = np.bincount(g, minlength=m); t = np.bincount(g, y, minlength=m)
    return float((t ** 2 / np.maximum(n, 1)).sum())
Y = {}
for c, n in ((3, 'reach_change'), (4, 'return')):
    y = R[:, c].copy()
    for b in B: y[b] -= y[b].mean()
    Y[n] = y
obs = {(n, k): ss(y, a if k == 'action' else st * 4 + a, 4 if k == 'action' else 800) for n, y in Y.items() for k in ('action', 'state_action')}
sim = {k: [] for k in obs}
for _ in range(2000):
    p = a.copy()
    for b in B: p[b] = rng.permutation(a[b])
    for (n, k) in obs: sim[(n, k)].append(ss(Y[n], p if k == 'action' else st * 4 + p, 4 if k == 'action' else 800))
for n, y in Y.items():
    m = [float(y[a == v].mean()) for v in range(4)]
    o = {'sd': round(float(y.std()), 3), 'by_action': {A[v]: [round(m[v], 3), round(float(y[a == v].std() / (a == v).sum() ** .5), 3)] for v in range(4)}, 'range': round(max(m) - min(m), 3)}
    for k in ('action', 'state_action'):
        s = np.array(sim[(n, k)]); T = float((y ** 2).sum())
        o[k] = {'explained': round(obs[(n, k)] / T, 5), 'chance': round(float(s.mean()) / T, 5), 'p': round(float(((s >= obs[(n, k)]).sum() + 1) / 2001), 5)}
    out[n] = o
print(json.dumps(out, indent=1))
if len(sys.argv) > 3: json.dump(out, open(sys.argv[3], 'w'), indent=1)
