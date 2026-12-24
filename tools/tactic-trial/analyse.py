"""Is there anything to learn in the choice of the mace opener? (results-*/PREREG.md) numpy only.
usage: analyse.py <tactics-*.txt,...> [out.json]   lines: see TacticTrial.java"""
import collections, itertools, json, sys
import numpy as np

A = ['GROUND', 'LAUNCH', 'PEARL', 'ELYTRA']
W = 100          # ticks after the decision
MIN = 20         # decisions a state needs per action before its own mean is used
SEED = 20261225


def load(files):
    """-> rows (fight, mask, action, state, return, return with a kill counted as +-10, ticks until cut)"""
    rows, info = [], collections.Counter()
    for r, f in enumerate(files):
        P, R, X, last = collections.defaultdict(list), collections.defaultdict(list), {}, 0
        for l in open(f):
            p = l.split()
            t = int(p[1]); last = max(last, t)
            if p[0] == 'P': P[p[2]].append((t, int(p[3]), int(p[4]), int(p[5]), [float(v) for v in p[6:]]))
            elif p[0] == 'R': R[p[2]].append((t, float(p[3]) - float(p[4])))
            elif p[0] == 'X':
                for me in (p[2], p[3]): X.setdefault(me, (t, p[4], me))  # a replaced pair also logs its bots as gone
        for bot, D in P.items():
            fight = (r, bot[:3] + bot[4:])                      # TrAa12 and TrAb12 are one fight
            end, why, _ = X.get(bot, (last, 'open', bot))
            rt = np.array([x[0] for x in R[bot]]); rv = np.array([x[1] for x in R[bot]])
            for t, mask, a, ok, s in D:
                info['decisions'] += 1
                if not ok: info['failed_start'] += 1            # kept: the pick is what was randomised
                if end - t < W and not why.startswith('down'):
                    info['dropped_cut'] += 1; continue          # cut by the end of the run or a replacement, not by a kill
                g = float(rv[(rt > t) & (rt <= t + W)].sum()) if len(rt) else 0.0
                kill = 0
                if end - t <= W and why.startswith('down'):
                    lost, won = bot[3] in why[5:], ('b' if bot[3] == 'a' else 'a') in why[5:]
                    kill = 10 * (int(won) - int(lost)); info['window_with_kill'] += 1
                horiz, dy, own, tgt, block, ground = s[:6]
                st = (0 if horiz < 3 else 1 if horiz < 5.5 else 2) * 8 + (own < 14) * 4 + (tgt < 14) * 2 + (ground < 1)
                rows.append((fight, mask, a, int(st), g, g + kill, min(W, end - t)))
    return rows, info


def main():
    rows, info = load(sys.argv[1].split(','))
    F = {f: i for i, f in enumerate(sorted({r[0] for r in rows}))}
    fight = np.array([F[r[0]] for r in rows]); mask = np.array([r[1] for r in rows]); a = np.array([r[2] for r in rows])
    st = np.array([r[3] for r in rows]); n = len(rows); nf = len(F)
    prop = np.array([bin(m).count('1') for m in mask], float)
    rng = np.random.default_rng(SEED)
    out = {'counts': dict(info), 'used': n, 'fights': nf, 'picked': {A[k]: int((a == k).sum()) for k in range(4)},
           'possible': {''.join(A[k][0] for k in range(4) if m >> k & 1): int((mask == m).sum()) for m in np.unique(mask)},
           'states': np.bincount(st, minlength=24).tolist()}
    orders = [o for o in itertools.permutations(range(4))]
    # the action each priority order takes in each mask
    take = np.array([[next(k for k in o if m >> k & 1) for m in range(16) if m & 1] for o in orders])
    take = {m: take[:, i] for i, m in enumerate([m for m in range(16) if m & 1])}
    T = np.stack([take[m] for m in mask])                      # n x 24
    fold = rng.permutation(nf) % 5
    BS = rng.integers(0, nf, (4000, nf))
    BW = np.stack([np.bincount(b, minlength=nf) for b in BS]).astype(float)

    def ratio(num, den):
        """sum(num)/sum(den) with a bootstrap over fights"""
        x, y = np.bincount(fight, num, nf), np.bincount(fight, den, nf)
        b = (BW @ x) / (BW @ y)
        return x.sum() / y.sum(), b

    for name, col in (('return', 4), ('return_kill10', 5)):
        y = np.array([r[col] for r in rows]); o = {'sd': round(float(y.std()), 2), 'mean': round(float(y.mean()), 3)}
        # 1. main effect: action means within a mask, against picks shuffled within the mask
        z = y.copy()
        G = [np.flatnonzero(mask == m) for m in np.unique(mask)]
        for g in G: z[g] -= z[g].mean()
        def stat(p):
            c = np.bincount(mask * 4 + p, minlength=64); s = np.bincount(mask * 4 + p, z, 64)
            return float((s ** 2 / np.maximum(c, 1)).sum())
        s0, sim = stat(a), []
        for _ in range(2000):
            p = a.copy()
            for g in G: p[g] = rng.permutation(a[g])
            sim.append(stat(p))
        o['main_effect_p'] = round((sum(s >= s0 for s in sim) + 1) / 2001, 5)
        # each opener against staying on the ground, over the decisions where it was possible
        for k in (1, 2, 3):
            can = (mask >> k & 1) == 1
            if not can.any(): continue
            m1, b1 = ratio((prop * y) * (can & (a == k)), prop * (can & (a == k))); m0, b0 = ratio((prop * y) * (can & (a == 0)), prop * (can & (a == 0)))
            o[f'{A[k]}-GROUND'] = [round(float(m1 - m0), 3)] + np.percentile(b1 - b0, [2.5, 97.5]).round(3).tolist()
        # 2. value of the state-dependent choice over the best fixed order, both chosen on the other four folds
        wS, wO, chosen = np.zeros(n), np.zeros(n), []
        for f in range(5):
            tr, te = fold[fight] != f, fold[fight] == f
            hit = T[tr] == a[tr][:, None]
            v = ((prop[tr] * y[tr])[:, None] * hit).sum(0) / np.maximum((prop[tr][:, None] * hit).sum(0), 1)
            best = int(v.argmax()); chosen.append(''.join(A[k][0] for k in orders[best]))
            Q, C = np.full((24, 4), np.nan), np.zeros((24, 4))
            for s in range(24):
                for k in range(4):
                    q = tr & (st == s) & (a == k); C[s, k] = q.sum()
                    if C[s, k] >= MIN: Q[s, k] = y[q].mean()
            for i in np.flatnonzero(te):
                fix = T[i, best]; wO[i] = prop[i] * (a[i] == fix)
                av = [k for k in range(4) if mask[i] >> k & 1]
                q = Q[st[i], av]
                pick = fix if np.isnan(q).any() else av[int(q.argmax())]
                wS[i] = prop[i] * (a[i] == pick)
        vs, bs = ratio(wS * y, wS); vo, bo = ratio(wO * y, wO); vu, bu = ratio(y, np.ones(n))
        o['fixed_order_per_fold'] = chosen
        q = lambda m, b: [round(float(m), 3)] + np.percentile(b, [2.5, 97.5]).round(3).tolist()
        o['value_fixed_order-uniform'] = q(vo - vu, bo - bu)
        o['value_by_state-fixed_order'] = q(vs - vo, bs - bo)
        out[name] = o
    r = out['return']
    out['verdict'] = {'opener_matters': r['main_effect_p'] < .01, 'learner_worth_building': r['value_by_state-fixed_order'][1] > 0}
    print(json.dumps(out, indent=1))
    if len(sys.argv) > 2: json.dump(out, open(sys.argv[2], 'w'), indent=1)


if __name__ == '__main__':
    main()
