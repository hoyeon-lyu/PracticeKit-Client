"""Claude's independent recomputation of the 2x2 contrasts (numpy; different method from layer2x2.py on purpose).
usage: python3 xcheck2x2.py zq=f1,f2 zqi=... zqf=... lr=...
- cell means of score (A win 1 / draw .5 / loss 0) and hp_diff_end
- contrasts as in TASK.md
- CI: stratified bootstrap (resample within cell AND within arena file), 20k
- p: (a) raw label permutation restricted to the two cells being compared within each stratum of the other factor
       (exact null for a main effect when the other factor's effect is preserved by stratification);
     (b) for the interaction, sign-flip/permutation of the 2x2 via Freedman-Lane with numpy lstsq (independent implementation)"""
import sys, json, numpy as np
rng = np.random.default_rng(1218)
C = {}
for a in sys.argv[1:]:
    k, v = a.split('=', 1)
    rows = []
    for fi, f in enumerate(v.split(',')):
        for l in open(f):
            r = json.loads(l)
            if r.get('summary'): continue
            rows.append((1.0 if r['winner'] == 'A' else 0.5 if r['winner'] == 'draw' else 0.0, float(r['hp_diff_end']), fi, r['model_sha256']))
    assert len({x[3] for x in rows}) == 1, k
    C[k] = rows
F = {'zq': (0, 0), 'zqi': (0, 1), 'zqf': (1, 0), 'lr': (1, 1)}
def con(m, c):
    if c == 'intent': return (m['lr'] + m['zqf']) / 2 - (m['zqi'] + m['zq']) / 2
    if c == 'foot': return (m['lr'] + m['zqi']) / 2 - (m['zqf'] + m['zq']) / 2
    return (m['lr'] - m['zqf']) - (m['zqi'] - m['zq'])
out = {}
for j, name in ((0, 'score'), (1, 'hp_diff_end')):
    Y = {k: np.array([x[j] for x in C[k]]) for k in C}
    G = {k: np.array([x[2] for x in C[k]]) for k in C}
    m = {k: Y[k].mean() for k in C}
    res = {'cell_means': {k: round(float(m[k]), 4) for k in m}, 'n': {k: len(Y[k]) for k in C}}
    B = 20000
    boots = {k: np.empty(B) for k in C}
    for k in C:  # stratified by arena file
        parts = [Y[k][G[k] == g] for g in np.unique(G[k])]
        tot = sum(len(p) for p in parts)
        acc = np.zeros(B)
        for p in parts:
            idx = rng.integers(0, len(p), (B, len(p)))
            acc += p[idx].sum(1)
        boots[k] = acc / tot
    for c in ('intent', 'foot', 'inter'):
        est = con(m, c)
        bc = con(boots, c)
        # permutation
        P = 20000
        if c in ('intent', 'foot'):
            # within each level of the other factor, permute the factor label between its two cells
            pairs = [('zqf', 'zq'), ('lr', 'zqi')] if c == 'intent' else [('zqi', 'zq'), ('lr', 'zqf')]
            sims = np.zeros(P)
            for hi, lo in pairs:
                pool = np.concatenate([Y[hi], Y[lo]]); nh = len(Y[hi])
                perm = np.argsort(rng.random((P, len(pool))), axis=1)
                s = pool[perm]
                sims += (s[:, :nh].mean(1) - s[:, nh:].mean(1)) / 2
        else:
            cells = np.concatenate([[F[k]] * len(Y[k]) for k in C]).reshape(-1, 2).astype(float)
            y = np.concatenate([Y[k] for k in C])
            X0 = np.column_stack([np.ones(len(y)), cells])
            beta, *_ = np.linalg.lstsq(X0, y, rcond=None)
            fit = X0 @ beta; resid = y - fit
            lab = np.concatenate([[k] * len(Y[k]) for k in C])
            sims = np.empty(P)
            for i in range(P):
                ys = fit + rng.permutation(resid)
                sims[i] = con({k: ys[lab == k].mean() for k in C}, 'inter')
        p = (np.sum(np.abs(sims) >= abs(est) - 1e-12) + 1) / (P + 1)
        res[c] = {'est': round(float(est), 4), 'ci95': [round(float(np.percentile(bc, 2.5)), 4), round(float(np.percentile(bc, 97.5)), 4)], 'p': round(float(p), 5)}
    out[name] = res
print(json.dumps(out, indent=1))
