"""Exploratory: would the three runs agree if the same logged options were averaged instead of learned with the constant step .15?
usage: offline_average.py <saves_dir> <world prefix> <tag> <kit> <visitation logs,...> [out.json]
Per run: (a) the plain mean of the option returns per state and action, (b) fitted Q on the run's own options, Q(s,a) = mean of
R + gamma^(k/10) max Q(s'), iterated until it stands still. Split halves of one run show how much is left to noise."""
import collections, glob, gzip, itertools, json, os, sys
import numpy as np
from analyse import compare, read, same
A = ['CLOSE', 'HOLD_EDGE', 'OPEN', 'MECH']


def op(f): return gzip.open(f, 'rt') if f.endswith('.gz') else open(f)


def load(pat):
    out = []
    for f in sorted(glob.glob(pat)):
        for l in op(f):
            if '"layer":"intent"' not in l: continue
            j = json.loads(l)
            if j['action'] in A and j.get('q_update_eligible'): out.append((j['bot'], j['start_tick'], j['state'], A.index(j['action']), j['reward_executed_discounted'], j['executed_ticks']))
    out.sort(key=lambda r: (r[0], r[1]))
    return out


def arrays(rows):
    s = np.array([r[2] for r in rows]); a = np.array([r[3] for r in rows]); g = np.array([r[4] for r in rows]); k = np.array([r[5] for r in rows])
    nx = np.array([rows[i + 1][2] if i + 1 < len(rows) and rows[i + 1][0] == rows[i][0] else -1 for i in range(len(rows))])
    return s, a, g, k, nx


def fit(D, boot):
    s, a, g, k, nx = D; n = 180; c = np.zeros((n, 4)); np.add.at(c, (s, a), 1)
    Q = np.zeros((n, 4))
    for _ in range(200 if boot else 1):
        v = np.where(c.sum(1) > 0, np.where(c > 0, Q, -9).max(1), 0)
        y = g + (np.where(nx >= 0, .7 ** (k / 10) * v[nx], 0) if boot else 0)
        t = np.zeros((n, 4)); np.add.at(t, (s, a), y); N = np.where(c > 0, t / np.maximum(c, 1), -9)
        if np.abs(N - Q).max() < 1e-7: break
        Q = N
    return {i: Q[i] for i in range(n) if c[i].sum()}, c


def main():
    saves, W, tag, kit, vis = sys.argv[1:6]
    w = collections.Counter()
    for f in vis.split(','):
        for l in op(f):
            j = json.loads(l)
            if j['layer'] == 'intent': w[j['state']] += 1
    D = [arrays(load(f'{saves}/{W}{i}/practicekit/instrument/options-*')) for i in (1, 2, 3)]
    rng = np.random.default_rng(1); out = {'options': [len(d[0]) for d in D]}
    for name, boot in (('mean_return', False), ('fitted_q', True)):
        F = [fit(d, boot) for d in D]; o = {}
        for a, b in itertools.combinations(range(3), 2):
            r = compare(F[a][0], F[b][0], w, rng); o[f'run{a+1}-run{b+1}'] = [r['agreement'], r['chance_mean'], r['chance_p95'], r['rank_corr']]
        # greedy pick, weighted by visits
        for i in range(3):
            t = np.zeros(4)
            for s, n in w.items():
                if s in F[i][0]: t[int(F[i][0][s].argmax())] += n
            o[f'greedy_share_run{i+1}'] = dict(zip(A, (t / t.sum()).round(3).tolist()))
        # value given up when one run's pick is judged by the other two runs' averages
        for i in range(3):
            oth = [F[j] for j in range(3) if j != i]; loss = tot = 0
            for s, n in w.items():
                if not all(s in q[0] for q in oth) or s not in F[i][0]: continue
                m = sum(q[0][s] * q[1][s] for q in oth) / np.maximum(sum(q[1][s] for q in oth), 1)
                loss += n * (m.max() - m[int(F[i][0][s].argmax())]); tot += n
            o[f'loss_run{i+1}_by_others'] = round(loss / tot, 4)
        out[name] = o
    print(json.dumps(out, indent=1))
    if len(sys.argv) > 6: json.dump(out, open(sys.argv[6], 'w'), indent=1)


if __name__ == '__main__': main()
