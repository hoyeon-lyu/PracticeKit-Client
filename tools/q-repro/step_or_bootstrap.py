"""Exploratory: constant step or bootstrapping? The logged options replayed in time order, 2 x 2. args as offline_average.py"""
import itertools, json, sys, collections
import numpy as np
from analyse import compare
from offline_average import load, arrays, fit, op
saves, W, tag, kit, vis = sys.argv[1:6]
w = collections.Counter(j['state'] for f in vis.split(',') for j in map(json.loads, op(f)) if j['layer'] == 'intent')
R = []
for i in (1, 2, 3):
    r = load(f'{saves}/{W}{i}/practicekit/instrument/options-*'); D = arrays(r); R.append((D, np.argsort([x[1] + x[5] for x in r], kind='stable')))
def constant(D, order, boot):
    s, a, g, k, nx = D; Q = np.zeros((180, 4))
    for i in order: Q[s[i], a[i]] += .15 * (g[i] + (.7 ** (k[i] / 10) * Q[nx[i]].max() if boot and nx[i] >= 0 else 0) - Q[s[i], a[i]])
    return {x: Q[x] for x in range(180) if (s == x).any()}
for step, boot in itertools.product(('constant', 'average'), (True, False)):
    F = [constant(D, o, boot) if step == 'constant' else fit(D, boot)[0] for D, o in R]
    print(step, 'step,', 'bootstrap' if boot else 'no bootstrap', [compare(F[a], F[b], w)['agreement'] for a, b in ((0, 1), (0, 2), (1, 2))])
