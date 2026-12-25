"""usage: analyse.py <instrument dir> [out.json] [dn|dm]   (results-*/PREREG.md; dm: the second version) numpy only. Refuses incomplete data."""
import collections, glob, gzip, json, re, sys
import numpy as np
TAG = sys.argv[3] if len(sys.argv) > 3 else 'dn'; C = ['new', 'cur', 'newS', 'curS']; B = 20000; d = sys.argv[1]
op = lambda f: gzip.open(f, 'rt') if f.endswith('.gz') else open(f)
D = collections.defaultdict(list); chk = collections.Counter(); held = collections.defaultdict(lambda: np.zeros(3)); delay = collections.defaultdict(list)
for f in sorted(glob.glob(d + f'/eval-*-{TAG}*.jsonl*')):
    m = re.search(rf'-{TAG}(newS|curS|new|cur)b(\d)[A-D]\.jsonl', f)
    if not m: continue
    for l in op(f):
        r = json.loads(l)
        if r.get('summary') or 'winner' not in r: continue
        assert r['learning_frozen'] and r['direct_intent'] and r['kit'] == 'sword' and ('adaptive' in r['dive_a']) == m[1].startswith('new') and ('delay 3' in r['dive_b']) == m[1].endswith('S'), f
        D[m[1], int(m[2])].append((dict(A=1., draw=.5, B=0.)[r['winner']], float(r['hp_diff_end'])))
        if 'dive_holds_a' in r: held[m[1]] += [1, r['dive_holds_a'], r['dive_holds_hit_a']]; delay[m[1]].append(r['dive_their_delay_a'])
        for k in ('timeout', 'stalled_60s', 'no_movement_60s'): chk[k] += bool(r.get(k))
bad = {str(k): len(D[k]) for k in ((c, b) for c in C for b in range(1, 5)) if len(D[k]) != 48}
if bad: raise SystemExit(f'incomplete: {bad}')
# spacing lines: D tick bot reach horizontal yawOff onBody pitch; H tick bot reach
dist = collections.defaultdict(list); hit = collections.defaultdict(list)
for f in glob.glob(d + f'/tactics-{TAG}sp.txt*'):
    for l in op(f):
        p = l.split()
        if p[0] == 'D' and len(p) == 8: dist[p[2]].append((int(p[1]), float(p[3]), float(p[5]), int(p[6])))
        elif p[0] == 'H' and len(p) == 4: hit[p[2]].append((int(p[1]), float(p[3])))
G = collections.defaultdict(list)
for k in dist:
    m = re.match(rf'{TAG}(newS|curS|new|cur)b(\d)[A-D]/\d+/([AB])$', k)
    if m: G[m[1], int(m[2]), m[3]].append(k)
def space(ks):
    A = np.concatenate([np.array(dist[k]) for k in ks]); near = A[A[:, 1] < 4.5]; aft = collections.defaultdict(list); gap = []
    for k in ks:
        a = np.array(dist[k]); t = [x[0] for x in hit[k]]; gap += [y - x for x, y in zip(t, t[1:]) if y - x < 80]
        for j, x in enumerate(t):
            for o in (4, 8, 12, 20):
                i = np.searchsorted(a[:, 0], x + o)
                if x + o < (t[j + 1] if j + 1 < len(t) else 1e18) and i < len(a) and a[i, 0] - x - o < 3: aft[o].append(a[i, 1])
    H = np.array([x[1] for k in ks for x in hit[k]])
    return {'hits': len(H), 'hit_reach_25_50_75': np.percentile(H, [25, 50, 75]).round(2).tolist(), 'time_1.5_3_4.5': (np.histogram(A[:, 1], [-1, 1.5, 3, 4.5, 1e9])[0] / len(A)).round(3).tolist(),
            'within_3': round(float((A[:, 1] < 3).mean()), 4), 'after_hit_0.2_0.4_0.6_1s': [round(float(np.median(aft[o])), 2) for o in (4, 8, 12, 20)], 'gap_s': float(np.median(gap)) / 20,
            'aim_off_deg': round(float(np.median(abs(near[:, 2]))), 2), 'crosshair_on_body': round(float(near[:, 3].mean()), 3)}
rng = np.random.default_rng(20261225); out = {'rounds': sum(map(len, D.values())), 'checks': dict(chk)}
for j, name in ((0, 'score'), (1, 'hp_diff_end')):
    Y = np.array([[[r[j] for r in D[c, b]] for c in C] for b in range(1, 5)]); ix = rng.integers(0, 48, (B, 4, 4, 48))
    bs = np.concatenate([Y[np.arange(4)[None, :, None, None], np.arange(4)[None, None, :, None], ix[i:i + 1000]].mean((1, 3)) for i in range(0, B, 1000)]); m = Y.mean((0, 2)); q = lambda e, v: [round(float(e), 4)] + np.percentile(v, [2.5, 97.5]).round(4).tolist()
    out[name] = {c: q(m[i], bs[:, i]) for i, c in enumerate(C)} | {'new-cur': q(m[0] - m[1], bs[:, 0] - bs[:, 1]), 'newS-curS': q(m[2] - m[3], bs[:, 2] - bs[:, 3]), 'by_block': {c: Y[:, i].mean(1).round(3).tolist() for i, c in enumerate(C)}}
out['spacing'] = {f'{c} {s}': space([k for b in range(1, 5) for k in G[c, b, s]]) for c in C for s in 'AB'}
b3 = [[space(G[c, b, 'A']) for c in ('newS', 'curS')] for b in range(1, 5)]
w = [x['within_3'] - y['within_3'] for x, y in b3]; q25 = [x['hit_reach_25_50_75'][0] - y['hit_reach_25_50_75'][0] for x, y in b3]
out['holds'] = {k: {'a_round': round(v[1] / v[0], 2), 'hit_in': round(v[2] / max(1, v[1]), 3), 'their_delay_median': round(float(np.median(delay[k])), 2)} for k, v in held.items()}
out['verdict'] = {'1_not_weaker (lower end > -.10)': out['score']['new-cur'][1] > -.10, '2_deeper': {'within_3 new-cur by block': np.round(w, 3).tolist(), 'hit reach 25% new-cur by block': np.round(q25, 2).tolist(),
    'holds': bool(np.mean(w) >= .05 and min(w) > 0 and max(q25) < 0 and out['score']['newS'][0] >= .9)}}
print(json.dumps(out, indent=1, default=str))
if len(sys.argv) > 2: json.dump(out, open(sys.argv[2], 'w'), indent=1, default=str)
