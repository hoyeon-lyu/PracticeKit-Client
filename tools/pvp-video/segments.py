"""Stage 1b: combat segments = runs of dense hit-class audio candidates.
usage: python3 segments.py ev_dir out.tsv  -> id, start, dur, n_hits"""
import sys, json, glob, os
HIT = {'attack', 'weak', 'sweep', 'hurt', 'mace'}
SIM, K, WIN, PAD, GAP = 0.85, 4, 4.0, 2.0, 3.0
out = open(sys.argv[2], 'w')
tot = 0
for f in sorted(glob.glob(os.path.join(sys.argv[1], '*.jsonl'))):
    vid = os.path.basename(f)[:-6]
    ts = [e['t'] for e in map(json.loads, open(f)) if e['cls'] in HIT and e['sim'] >= SIM]
    dense = [t for i, t in enumerate(ts) if sum(1 for u in ts if abs(u - t) <= WIN / 2) >= K]
    segs = []
    for t in dense:
        if segs and t - PAD <= segs[-1][1] + GAP:
            segs[-1][1] = t + PAD
        else:
            segs.append([max(0, t - PAD), t + PAD])
    for a, b in segs:
        n = sum(1 for t in ts if a <= t <= b)
        out.write(f'{vid}\t{a:.2f}\t{b - a:.2f}\t{n}\n'); tot += b - a
print('combat seconds', round(tot), 'segments', sum(1 for _ in open(sys.argv[2])))
