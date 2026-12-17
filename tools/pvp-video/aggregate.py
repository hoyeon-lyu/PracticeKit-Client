"""Stage 4: behaviour-prior summary from obs.jsonl (+ fr/ for baselines).
usage: python3 aggregate.py obs.jsonl fr_dir segs.tsv out.json
Combat filter (audited): auto_label != cut and (auto_label == dealt or ctx_dealt >= 1).
Reports, overall and per kit, with bootstrap-by-video 95% CIs:
  - inter-hit interval between consecutive auto-dealt events (< 2 s) : attack rhythm
  - radial flow (closing +/ backing -) in 0.1 s bins from -1.0 to +1.0 s around dealt hits,
    minus the same video's combat-segment baseline -> the in/out timing pattern around a landed hit
  - share of dealt hits preceded by closing (pre div > +0.3) and followed by backing (post div < -0.3)"""
import sys, json, os, random, numpy as np
from collections import defaultdict
obs_f, fr_dir, segs_f, out_f = sys.argv[1:5]
O = [json.loads(l) for l in open(obs_f)]
comb = [o for o in O if o['auto_label'] != 'cut' and (o['auto_label'] == 'dealt' or o['ctx_dealt'] >= 1)]
dealt = [o for o in comb if o['auto_label'] == 'dealt']
# per-video radial-flow traces around dealt hits
seg = defaultdict(list)
for line in open(segs_f):
    v, s, d, _ = line.rstrip('\n').split('\t'); seg[v].append((float(s), float(d)))
BINS = np.round(np.arange(-1.0, 1.0001, 0.1), 2)
trace = defaultdict(list); base = {}
cache = {}
def F(v, s):
    k = f'{v}_{s:07.2f}'
    if k not in cache:
        p = os.path.join(fr_dir, k + '.npz'); cache[k] = np.load(p) if os.path.exists(p) else None
    return cache[k]
for v, ss in seg.items():
    vals = []
    for s, d in ss:
        f = F(v, s)
        if f is None: continue
        yaw = np.where(f['presp'] > 0.1, f['pdx'], f['dx']); dv = np.where(np.abs(yaw) < 10, f['div'], np.nan)
        vals.append(dv[np.isfinite(dv)])
    if vals: base[v] = float(np.mean(np.concatenate(vals)))
for o in dealt:
    for s, d in seg[o['vid']]:
        if s <= o['t'] <= s + d:
            f = F(o['vid'], s); break
    else: continue
    if f is None or o['vid'] not in base: continue
    yaw = np.where(f['presp'] > 0.1, f['pdx'], f['dx']); dv = np.where(np.abs(yaw) < 10, f['div'], np.nan)
    row = []
    for b in BINS:
        m = (f['t'] >= o['t'] + b - 0.05) & (f['t'] < o['t'] + b + 0.05) & np.isfinite(dv)
        row.append(float(dv[m].mean()) - base[o['vid']] if m.any() else np.nan)
    trace[o['vid']].append(row)
def by_video_ci(per_video_vals, stat=np.nanmean, B=2000):
    vids = [v for v in per_video_vals if len(per_video_vals[v])]
    if not vids: return None
    allv = lambda vs: np.concatenate([np.asarray(per_video_vals[v], float) for v in vs])
    est = stat(allv(vids), axis=0)
    rng = random.Random(1218); bs = []
    for _ in range(B):
        bs.append(stat(allv([rng.choice(vids) for _ in vids]), axis=0))
    bs = np.array(bs)
    return {'est': np.round(est, 3).tolist(), 'lo': np.round(np.nanpercentile(bs, 2.5, axis=0), 3).tolist(),
            'hi': np.round(np.nanpercentile(bs, 97.5, axis=0), 3).tolist(), 'videos': len(vids)}
def summary(sel):
    iei = defaultdict(list); pre_close = defaultdict(list); post_back = defaultdict(list); yaw = defaultdict(list)
    ds = sorted([o for o in sel if o['auto_label'] == 'dealt'], key=lambda o: (o['vid'], o['t']))
    for a, b in zip(ds, ds[1:]):
        if a['vid'] == b['vid'] and 0.15 < b['t'] - a['t'] < 2.0: iei[a['vid']].append(b['t'] - a['t'])
    for o in ds:
        if o['div_pre'] is not None: pre_close[o['vid']].append(float(o['div_pre'] - base.get(o['vid'], 0) > 0.3))
        if o['div_post'] is not None: post_back[o['vid']].append(float(o['div_post'] - base.get(o['vid'], 0) < -0.3))
        yaw[o['vid']].append(o['yaw_rate_pre'])
    med = lambda a, axis=0: np.nanmedian(a, axis=axis)
    return {'n_combat_events': len(sel), 'n_dealt': len(ds), 'videos': len({o['vid'] for o in sel}),
            'inter_hit_interval_s_median': by_video_ci(iei, med), 'pre_hit_closing_share': by_video_ci(pre_close),
            'post_hit_backing_share': by_video_ci(post_back), 'pre_hit_yaw_rate_deg_s_median': by_video_ci(yaw, med)}
res = {'filter': 'auto_label!=cut and (dealt or ctx_dealt>=1)', 'overall': summary(comb), 'by_kit': {}}
for k in sorted({o['kit'] for o in comb}):
    res['by_kit'][k] = summary([o for o in comb if o['kit'] == k])
res['radial_trace_around_dealt'] = {'bins_s': BINS.tolist(), **(by_video_ci(trace) or {})}
json.dump(res, open(out_f, 'w'), indent=1)
o = res['overall']; print(json.dumps({k: o[k] for k in o}, indent=0)[:1500])
print('trace', res['radial_trace_around_dealt'].get('est'))
