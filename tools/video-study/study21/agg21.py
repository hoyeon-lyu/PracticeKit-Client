import json,glob,statistics as st
K=["yaw_p90","yaw_p99","flicks_min","dir_changes_s","pitch_p90","switch_gap_p10_ms","hp_median_frac","yaw_run_ms_p50","yaw_run_ms_p90","calm_share","switches_min","hp_drops_min","hp_rises_min"]
out={}
for d in ["vanilla","krtiers","mace","crystal"]:
    rows=[]
    for f in sorted(glob.glob(f"res/{d}/*.json")):
        try: r=json.loads(open(f).read().strip().splitlines()[-1])
        except Exception: continue
        if r.get("error") or r.get("yaw_p90") is None: continue
        if r["yaw_p90"]<20 or r.get("dir_changes_s",0)<0.3: continue   # spectating / menus / static edits
        rows.append(r)
    w=lambda r:min(r["gameplay_s"],60)
    agg={"videos":len(rows),"gameplay_s":round(sum(r["gameplay_s"] for r in rows),1)}
    for k in K:
        vals=[(r[k],w(r)) for r in rows if r.get(k) is not None]
        if not vals: continue
        # weighted median (robust against edits)
        vals.sort(); tot=sum(x[1] for x in vals); acc=0
        for v,ww in vals:
            acc+=ww
            if acc>=tot/2: agg[k]=v; break
        agg[k+"_n"]=len(vals)
    out[d]=agg
json.dump(out,open("study21.json","w"),indent=1)
for d,a in out.items(): print(d,a)
