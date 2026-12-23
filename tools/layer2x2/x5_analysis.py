"""Pre-registered X5 analysis (results-2026-12-24/PREREG.md). numpy only.
usage: python3 x5_analysis.py <instrument_dir> [out.json]
Refuses to run unless every condition x block x arena stratum holds exactly 24 rounds."""
import glob
import json
import os
import re
import sys

import numpy as np

SCORE = {'A': 1.0, 'draw': 0.5, 'B': 0.0}
CELLS = ['zq', 'zqi', 'zqf', 'lr']  # (Intent, Footwork): 00, 01, 10, 11
CONTRASTS = {
    'intent': np.array([-.5, -.5, .5, .5]),
    'footwork': np.array([-.5, .5, -.5, .5]),
    'interaction': np.array([1., -1., -1., 1.]),
    'lr_minus_zq': np.array([-1., 0., 0., 1.]),
}
B = 20000


def load(d):
    data, hashes = {}, {c: set() for c in CELLS}
    for f in glob.glob(os.path.join(d, 'eval-*-x5*.jsonl')):
        m = re.search(r'-x5(zqi|zqf|zq|lr)b([123])([AB])\.jsonl$', f)
        if not m:
            continue
        rows = [r for r in map(json.loads, open(f)) if not r.get('summary')]
        key = (m[1], m[2] + m[3])
        if key in data:
            raise SystemExit(f'duplicate stratum {key}')
        if any(r.get('learning_frozen') is not True for r in rows):
            raise SystemExit(f'learning not frozen: {f}')
        data[key] = rows
        hashes[m[1]] |= {r['model_sha256'] for r in rows}
    strata = [b + a for b in '123' for a in 'AB']
    bad = {(c, s): len(data.get((c, s), [])) for c in CELLS for s in strata if len(data.get((c, s), [])) != 24}
    if bad:
        raise SystemExit(f'incomplete: {bad}')
    if any(len(h) != 1 for h in hashes.values()) or len(set.union(*hashes.values())) != 4:
        raise SystemExit(f'model hashes: {hashes}')
    return data, strata


def analyse(Y, rng):
    """Y: strata x cells x rounds. Equal strata, so stratified estimates are plain means over strata."""
    S, C, N = Y.shape
    cells = Y.mean(axis=(0, 2))
    idx = rng.integers(0, N, (B, S, C, N))
    boot = Y[np.arange(S)[None, :, None, None], np.arange(C)[None, None, :, None], idx].mean(axis=(1, 3))
    out = {'cells': {c: [round(float(v), 4)] + [round(float(q), 4) for q in np.percentile(boot[:, i], [2.5, 97.5])]
                     for i, (c, v) in enumerate(zip(CELLS, cells))}}
    # Freedman-Lane inside strata. Reduced models keep the other effects; lr - zq permutes only those two cells.
    X = np.array([[1, 0, 0], [1, 0, 1], [1, 1, 0], [1, 1, 1]], float)  # 1, intent, footwork per cell
    sm = Y.mean(axis=(1, 2), keepdims=True)
    keep = {'intent': [0, 2], 'footwork': [0, 1], 'interaction': [0, 1, 2]}
    for name, w in CONTRASTS.items():
        est = float(cells @ w)
        if name == 'lr_minus_zq':
            P = Y[:, [0, 3], :].reshape(S, 2 * N)
            sims = np.empty(B)
            for i in range(B):
                q = rng.permuted(P, axis=1)
                sims[i] = q[:, N:].mean() - q[:, :N].mean()
        else:
            Z = X[:, keep[name]]
            cm = (Y - sm).mean(axis=(0, 2))
            fit = Z @ np.linalg.lstsq(Z, cm, rcond=None)[0]
            res = (Y - sm - fit[None, :, None]).reshape(S, C * N)
            sims = np.empty(B)
            for i in range(B):
                q = rng.permuted(res, axis=1).reshape(S, C, N)
                sims[i] = (q.mean(axis=(0, 2)) + fit) @ w
        p = (np.sum(np.abs(sims) >= abs(est) - 1e-12) + 1) / (B + 1)
        out[name] = {'est': round(est, 4), 'ci95': [round(float(v), 4) for v in np.percentile(boot @ w, [2.5, 97.5])],
                     'p': round(float(p), 5)}
    ps = sorted((out[n]['p'], n) for n in CONTRASTS)
    run = 0.0
    for k, (p, n) in enumerate(ps):
        run = max(run, min(1.0, p * (len(ps) - k)))
        out[n]['p_holm'] = round(run, 5)
        lo, hi = out[n]['ci95']
        out[n]['verdict'] = 'inconclusive' if run >= .05 or lo <= 0 <= hi else ('positive' if out[n]['est'] > 0 else 'negative')
    return out


def main():
    data, strata = load(sys.argv[1])
    rng = np.random.default_rng(20261224)
    res = {}
    for name, fn in (('score', lambda r: SCORE[r['winner']]), ('hp_diff_end', lambda r: float(r['hp_diff_end']))):
        Y = np.array([[[fn(r) for r in data[(c, s)]] for c in CELLS] for s in strata])
        res[name] = analyse(Y, rng)
        res[name]['by_arena'] = {a: dict(zip(CELLS, np.round(Y[[i for i, s in enumerate(strata) if s[1] == a]].mean(axis=(0, 2)), 4).tolist())) for a in 'AB'}
        res[name]['by_block'] = {b: dict(zip(CELLS, np.round(Y[[i for i, s in enumerate(strata) if s[0] == b]].mean(axis=(0, 2)), 4).tolist())) for b in '123'}
    res['wdl'] = {c: [sum(r['winner'] == w for s in strata for r in data[(c, s)]) for w in ('A', 'draw', 'B')] for c in CELLS}
    print(json.dumps(res, indent=1))
    if len(sys.argv) > 2:
        json.dump(res, open(sys.argv[2], 'w'), indent=1)


if __name__ == '__main__':
    main()
