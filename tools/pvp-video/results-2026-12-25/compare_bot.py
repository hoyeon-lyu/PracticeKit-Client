"""Hit distance and spacing: players (human.json) against bots (a tactics-*.txt log). usage: compare_bot.py <human.json> <log> [out.json]"""
import collections, json, sys
import numpy as np
h = json.load(open(sys.argv[1])); H, D = collections.defaultdict(list), collections.defaultdict(dict)
for l in open(sys.argv[2]):
    p = l.split()
    if p[0] == 'H': H[p[2]].append((int(p[1]), float(p[3])))
    elif p[0] == 'D': D[p[2]][int(p[1])] = float(p[3])
bot = [r for v in H.values() for _, r in v]; allD = np.array([x for d in D.values() for x in d.values()])
pc = lambda v, q=(10, 25, 50, 75, 90): np.percentile(v, q).round(2).tolist()
gap = np.concatenate([np.diff([t for t, _ in v]) for v in H.values() if len(v) > 1]) / 20
out = {'hits': [len(h['hit_reach']), len(bot)], 'hit_reach_p10_25_50_75_90': [pc(h['hit_reach']), pc(bot)], 'hits_below_1.5': [round(float(np.mean(np.array(v) < 1.5)), 3) for v in (h['hit_reach'], bot)],
       'gap_between_hits_s': [h['gap'], pc(gap[gap < 4])], 'time_share_<1.5_1.5-3_3-4.5_>4.5': [h['time_share'], (np.histogram(allD, [-1, 1.5, 3, 4.5, 99])[0] / len(allD)).round(3).tolist()], 'around_a_hit_median': {}}
for s in (-.6, -.4, -.2, 0, .2, .4, .6, .8, 1.0, 1.4):
    z = []
    for b, v in H.items():
        T = [t for t, _ in v]
        for i, t in enumerate(T):
            x = t + round(s * 20)
            if (i and x <= T[i - 1]) or (i + 1 < len(T) and x >= T[i + 1]): continue
            r = D[b].get(x, D[b].get(x + 1))
            if r is not None: z.append(r)
    out['around_a_hit_median'][s] = [round(float(np.interp(s, h['rel'], [q[1] for q in h['pct']])), 2), round(float(np.median(z)), 2)]
print(json.dumps(out, indent=1))
if len(sys.argv) > 3: json.dump(out, open(sys.argv[3], 'w'), indent=1)
