"""Q-table reproducibility (results-*/PREREG.md). numpy only.
usage: analyse.py <saves_dir> <reference_model> <visitation_options.jsonl,...> [out.json]
Runs are saves_dir/Repro{1,2,3}, tags rp1..rp3 (env WORLD and TAG change these; KIT, default mace;
TARGET = intent updates to compare at, default 8508 - 'last' compares the last checkpoints). Option logs may be .gz. reference '-': none."""
import collections
import glob
import gzip
import itertools
import json
import os
import re
import sys

import numpy as np

KIT, TIE = os.environ.get('KIT', 'mace'), 1e-4
TARGET = float('inf') if os.environ.get('TARGET') == 'last' else int(os.environ.get('TARGET', 8508))
WORLD, TAG = os.environ.get('WORLD', 'Repro'), os.environ.get('TAG', 'rp')
FOOT = ['in', 'out', 'left', 'right', 'in_left', 'in_right', 'out_left', 'out_right', 'still']


def read(f):
    I, F, n = {}, {}, 0
    for l in open(f):
        p = l.split()
        if len(p) > 2 and p[0] == 'intent-v2:' + KIT:
            if p[1] == '-1':
                n = int(p[2])
            else:
                I[int(p[1])] = np.array(p[2:6], float)
        elif len(p) > 3 and p[0] == 'footwork-v3:' + KIT and p[1] == 'q':
            F[int(p[2])] = np.array(p[3:12], float)
    return {'updates': n, 'intent': I, 'foot': F, 'file': f.split('/')[-1]}


def greedy(q):
    return q >= q.max() - TIE


def same(a, b):
    """Chance that two greedy picks agree (ties are broken uniformly, as in Learner.choose)."""
    ga, gb = greedy(a), greedy(b)
    return (ga & gb).sum() / (ga.sum() * gb.sum())


def ranks(q):
    return np.array([(q < v).sum() + ((q == v).sum() - 1) / 2 for v in q])


def compare(A, B, w, rng=None):
    sh = [s for s in w if s in A and s in B]
    W = np.array([w[s] for s in sh], float)
    if not len(sh):
        return None
    cov = W.sum() / sum(w.values())
    W /= W.sum()
    r = {'pair_coverage': round(cov, 4), 'agreement': round(float(W @ [same(A[s], B[s]) for s in sh]), 4)}
    rho = []
    for s in sh:
        a, b = ranks(A[s]), ranks(B[s])
        rho.append(np.corrcoef(a, b)[0, 1] if a.std() and b.std() else 0.0)
    r['rank_corr'] = round(float(W @ rho), 4)
    if rng is not None:  # chance level: B's rows shuffled among the shared states (keeps B's overall action preferences)
        sims = []
        for _ in range(5000):
            q = rng.permutation(len(sh))
            sims.append(float(W @ [same(A[s], B[sh[j]]) for s, j in zip(sh, q)]))
        r['chance_mean'] = round(float(np.mean(sims)), 4)
        r['chance_p95'] = round(float(np.percentile(sims, 95)), 4)
    return r


def main():
    saves, ref, vis = sys.argv[1], sys.argv[2], sys.argv[3].split(',')
    rng = np.random.default_rng(20261224)
    w = {'intent': collections.Counter(), 'foot': collections.Counter()}
    for f in vis:
        for l in (gzip.open(f, 'rt') if f.endswith('.gz') else open(f)):
            j = json.loads(l)
            w['intent' if j['layer'] == 'intent' else 'foot'][j['state']] += 1
    runs, final, curve = [], [], {}
    for i in (1, 2, 3):
        S = [read(f) for f in glob.glob(f'{saves}/{WORLD}{i}/practicekit/instrument/model-*-{TAG}{i}-seg*.txt')]
        S.sort(key=lambda s: int(re.search(r'seg(\d+)', s['file'])[1]))
        if len(S) != 12:
            raise SystemExit(f'run {i}: {len(S)} checkpoints, expected 12')
        runs.append(next((s for s in S if s['updates'] >= TARGET), S[-1]))
        final.append(S[-1])
        curve[i] = [s['updates'] for s in S]
    out = {'visits': {k: [sum(v.values()), len(v)] for k, v in w.items()}, 'updates_by_checkpoint': curve,
           'compared': [(s['file'], s['updates']) for s in runs]}
    R = read(ref) if ref != '-' else None
    for layer in ('intent', 'foot'):
        W = w[layer]
        o = {'coverage_all_three': round(sum(v for s, v in W.items() if all(s in r[layer] for r in runs)) / sum(W.values()), 4)}
        for a, b in itertools.combinations(range(3), 2):
            o[f'run{a+1}-run{b+1}'] = compare(runs[a][layer], runs[b][layer], W, rng)
            o[f'final{a+1}-final{b+1}'] = compare(final[a][layer], final[b][layer], W)
        for a in range(3) if R else ():
            o[f'run{a+1}-trained_c'] = compare(runs[a][layer], R[layer], W)
        out[layer] = o
    o = out['intent']
    ag = [o[f'run{a}-run{b}']['agreement'] for a, b in ((1, 2), (1, 3), (2, 3))]
    out['verdict'] = {'coverage_ok': o['coverage_all_three'] >= .9, 'agreement_ok': min(ag) >= .8}
    out['verdict']['reproducible'] = all(out['verdict'].values())
    print(json.dumps(out, indent=1))
    if len(sys.argv) > 4:
        json.dump(out, open(sys.argv[4], 'w'), indent=1)


if __name__ == '__main__':
    main()
