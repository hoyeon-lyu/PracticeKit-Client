#!/usr/bin/env python3
# usage: export.py <instrument dir> <out.csv> <prefix> [prefix ...]   one line a fight: who won, and what both bots did in it
import sys,re,glob,json,collections,math,csv,gzip
d,o=sys.argv[1:3];H='trial setting kit block arena round winner timeout seconds hp_a hp_b'.split();M='hits crits sprint_hits hits_under_2.2 hits_from_2.6 dealt unanswered_hits crit_way_hits retreats retreats_over_3 retreats_over_6 longest_retreat near_seconds'.split()
rows=[]
for p in sys.argv[3:]:
    F=collections.defaultdict(list)
    for f in glob.glob(f'{d}/tactics-{p}*.txt*'):
        for l in (gzip.open(f,'rt') if f.endswith('gz') else open(f)):
            q=l.split()
            if len(q)>3 and q[0] in 'DBR' and q[2].count('/')==2: F[q[2]].append(q)
    for f in sorted(glob.glob(f'{d}/eval-*-{p}*b*.jsonl')):
        k,b,ar=re.search('-'+p+r'(\w+?)b(\d+)([A-D])\.jsonl$',f).groups()
        for l in open(f):
            r=json.loads(l)
            if r.get('summary') or 'winner' not in r: continue
            row=[p,k,r['kit'],b,ar,r['round'],r['winner'],int(r['timeout']),r['length_ticks']/20,round(r['hp_a_end'],1),round(r['hp_b_end'],1)]
            for s in 'AB':
                L=F.get(f"{p}{k}b{b}{ar}/{r['round']-1}/{s}",[]);O=[int(q[1]) for q in F.get(f"{p}{k}b{b}{ar}/{r['round']-1}/{'B' if s=='A' else 'A'}",[]) if q[0]=='B'];B=[q for q in L if q[0]=='B'];R=[];run=0;last=None;near=0
                for q in L:
                    if q[0]!='D' or len(q)<14: continue
                    t=int(q[1]);g=float(q[3]);x,z,tx,tz=map(float,q[8:12]);near+=(g<8)*.1
                    if last and t-last[0]==2 and int(q[12])==0 and g<8:
                        ax,az=last[1]-tx,last[2]-tz;c=((x-last[1])*ax+(z-last[2])*az)/(math.hypot(ax,az) or 1)
                        if c>.05: run+=c
                        elif c<=0:
                            if run>.5: R.append(run)
                            run=0
                    last=(t,x,z)
                row+=[len(B),sum(q[4]=='1' for q in B),sum(q[5]=='1' for q in B),sum(float(q[3])<2.2 for q in B),sum(float(q[3])>=2.6 for q in B),round(sum(float(q[3]) for q in L if q[0]=='R'),1),sum(not any(0<x-int(q[1])<=10 for x in O) for q in B),sum(q[6]=='1' for q in B),len(R),sum(x>3 for x in R),sum(x>6 for x in R),round(max(R or [0]),1),round(near,1)]
            rows.append(row)
with open(o,'w',newline='') as f: w=csv.writer(f);w.writerow(H+[f'{m}_{s}' for s in 'AB' for m in M]);w.writerows(rows)
print(len(rows),'fights')
