#!/usr/bin/env python3
# usage: analyse.py <instrument dir> <prefix>   the fights of ways-eval/run.sh, setting by setting (never pooled over kits)
import sys,re,glob,json,collections,math,random,gzip
d,p=sys.argv[1:3]
W=collections.defaultdict(list)
for f in sorted(glob.glob(f'{d}/eval-*-{p}*b*.jsonl')):
    k,b=re.search('-'+p+r'(\w+?)b(\d+)[A-D]\.jsonl$',f).groups()
    for l in open(f):
        r=json.loads(l)
        if not r.get('summary') and 'winner' in r: W[k].append((int(b),r))
S=collections.defaultdict(lambda:collections.defaultdict(list)) # setting -> 'arena/run/side' -> lines
fs=glob.glob(f'{d}/tactics-{p}*.txt*')
for f in fs:
    for l in (gzip.open(f,'rt') if f.endswith('gz') else open(f)):
        q=l.split()
        if len(q)<4 or q[0] not in 'DBR' or q[2].count('/')!=2: continue
        m=re.match(p+r'(\w+?)b(\d+)([A-D])$',q[2].split('/')[0])
        if m: S[m[1]][q[2]].append(q)
def med(v): v=sorted(v); return v[len(v)//2] if v else float('nan')
def ci(v,n=2000):
    r=random.Random(1); g=collections.defaultdict(list)
    for b,x in v: g[b].append(x)
    ks=list(g); a=[x for b,x in v]
    out=sorted(sum(r.choice(a) for _ in a)/len(a) for _ in range(n)) if a else [0]
    return out[int(.025*len(out))],out[int(.975*len(out))]
for k in sorted(W):
    v=[(b,{'A':1,'B':0}.get(r['winner'],.5)) for b,r in W[k]]
    lo,hi=ci(v)
    print(f"\n== {k}  fights {len(v)}  win score {sum(x for _,x in v)/len(v):.3f} [{lo:.3f}, {hi:.3f}]  timeouts {sum(r['timeout'] for _,r in W[k])}  length {med([r['length_ticks'] for _,r in W[k]])/20:.0f} s  hp diff {sum(r['hp_diff_end'] for _,r in W[k])/len(v):+.1f}")
    for side in 'AB':
        B=[];dealt=taken=0;reach=[];hd=[];minutes=0;runs=[];net=[];out=0;un=0;hh=0;rowc=collections.Counter()
        for key,ls in S[k].items():
            if key[-1]!=side: continue
            other=S[k].get(key[:-1]+('B' if side=='A' else 'A'),[])
            ob=[int(q[1]) for q in other if q[0]=='B']
            back=0;run=0;last=None;bl=0
            for q in ls:
                t=int(q[1])
                if q[0]=='B':
                    B.append((float(q[3]),int(q[4]),int(q[5]),int(q[6]))); hh+=1
                    if not any(0<x-t<=10 for x in ob): un+=1
                elif q[0]=='R': dealt+=float(q[3]);taken+=float(q[4])
                elif len(q)>=14:
                    minutes+=2/1200; r=float(q[3])
                    if r<8: reach.append(r)
                    x,z,tx,tz=map(float,q[8:12]);hurt=int(q[12])
                    if last and t-last[0]==2 and hurt==0 and r<8:
                        ax,az=last[1]-tx,last[2]-tz; L=math.hypot(ax,az) or 1
                        s=((x-last[1])*ax+(z-last[2])*az)/L   # own steps away from where they stand
                        if s>.05: run+=s;bl+=2
                        elif s<-.05 or True:
                            if s<=0.0:
                                if run>.5: runs.append((run,bl))
                                run=0;bl=0
                    last=(t,x,z)
        n=len(B) or 1; m=minutes or 1
        q=lambda f:100*sum(map(f,B))/n
        print(f"  {side}: hits/min {len(B)/m:.1f}  dealt/min {dealt/m:.1f}  taken/min {taken/m:.1f}  crit {q(lambda b:b[1]):.0f}%  sprint {q(lambda b:b[2]):.0f}%  unanswered(0.5 s) {100*un/n:.0f}%  hit reach {med([b[0] for b in B]):.2f} (<2.2 {q(lambda b:b[0]<2.2):.0f}%, >=2.6 {q(lambda b:b[0]>=2.6):.0f}%)  spacing med {med(reach):.2f} (<2 {100*sum(r<2 for r in reach)/max(1,len(reach)):.0f}%)")
        if any(b[3]>=0 for b in B): print(f"     way of the hit: crit way {q(lambda b:b[3]==1):.0f}%, combo way {q(lambda b:b[3]==0):.0f}%; crits in crit way {100*sum(b[1] for b in B if b[3]==1)/max(1,sum(b[3]==1 for b in B)):.0f}%")
        R=sorted(r for r,_ in runs)
        if R: print(f"     own retreats {len(R)/m:.1f}/min, median {med(R):.1f} blocks, 95% {R[int(.95*len(R))]:.1f}, max {R[-1]:.1f}; longer than 3 blocks {sum(r>3 for r in R)/m:.2f}/min, longer than 6 {sum(r>6 for r in R)/m:.2f}/min")
