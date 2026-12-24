"""Evaluation models that differ in the sword intent table only. usage: make_tables.py <saves_dir> <out_dir>
q1-q3: the tables of Sword1-3 as learned (constant step). avg: mean logged return per state and action, the three runs pooled.
open / mech: the same intent in every state. All seven: footwork and everything else from Sword1's last snapshot."""
import collections, glob, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'q-repro'))
import numpy as np
from offline_average import A, load
saves, out = sys.argv[1:3]
snap = [glob.glob(f'{saves}/Sword{i}/practicekit/instrument/model-*-seg12.txt')[0] for i in (1, 2, 3)]
base = open(snap[0]).read().splitlines()
KEY = 'intent-v2:sword '
at = next(i for i, l in enumerate(base) if l.startswith(KEY))
rest = [l for l in base if not l.startswith(KEY)]


def write(name, rows):
    open(f'{out}/eval-table-{name}.txt', 'w').write('\n'.join(rest[:at] + rows + rest[at:]) + '\n')


for i, s in enumerate(snap): write(f'q{i+1}', [l for l in open(s).read().splitlines() if l.startswith(KEY)])
t, c = np.zeros((180, 4)), np.zeros((180, 4))
for i in (1, 2, 3):
    for r in load(f'{saves}/Sword{i}/practicekit/instrument/options-*'): t[r[2], r[3]] += r[4]; c[r[2], r[3]] += 1
rows, picks = [f'{KEY}-1 {int(c.sum())}'], collections.Counter()
for s in range(180):
    q = np.where(c[s] >= 5, t[s] / np.maximum(c[s], 1), -1.0)
    if (q <= -1).all(): q = np.array([0, 0, 0, .01])            # never seen: the coded default
    rows.append(KEY + f'{s} ' + ' '.join('%.5f' % v for v in q)); picks[A[int(q.argmax())]] += int(c[s].sum())
write('avg', rows)
for name, k in (('open', 2), ('mech', 3)): write(name, [f'{KEY}-1 1'] + [KEY + f'{s} ' + ' '.join('1.0' if j == k else '0.0' for j in range(4)) for s in range(180)])
print('avg table, greedy picks by visits', {k: round(v / c.sum(), 3) for k, v in picks.items()})
