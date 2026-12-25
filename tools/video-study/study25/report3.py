"""report3.py <m.pkl>: the ways of fighting, every kit by itself. [ ] = middle 95% of 300 draws of whole videos."""
import pickle,sys,collections,numpy as np
R=[r for r in pickle.load(open(sys.argv[1],'rb')) if not r['bad']];rng=np.random.default_rng(1);nan=float('nan')
ORD='sword axe uhc smp diamondsmp pot nethpot debuff mace spear crystal cart creeper trident bow'.split()
def ratio(P,m=1,d=0):
    """P: (numerator, denominator) a video"""
    a=np.array(P,float).reshape(-1,2);s=a[:,1].sum()
    if s<=0: return '-'
    i=rng.integers(0,len(a),(300,len(a)));v=m*a[i,0].sum(1)/np.maximum(a[i,1].sum(1),1e-9);return f'{m*a[:,0].sum()/s:.{d}f}[{np.percentile(v,2.5):.{d}f},{np.percentile(v,97.5):.{d}f}]'
q=lambda v,*p:'/'.join(f'{x:.1f}' for x in np.nanpercentile(v,p)) if len(v) and np.isfinite(np.asarray(v,float)).any() else '-'
for kit in ORD:
    L=[r['m'] for r in R if r['kit']==kit]
    if len(L)<3: continue
    al=lambda k:[x for m in L for x in m.get(k,[])];T=np.array(al('time'));mn=T[:,-1].sum()/600
    print(f'\n######## {kit}: videos {len(L)}, minutes {mn:.0f}')
    B=[(1,2),(2,3),(3,4),(4,6),(6,12)]
    def band(a,b,key,f): return [(sum(f(x) for x in m.get(key,[]) if a<=(x[1] if key=='took' else x[0])<b),sum(sum(t[int(a*2):int(b*2)]) for t in m.get('time',[]))/600) for m in L]
    print('A distance: '+' | '.join(f"{a}-{b}: time {100*T[:,int(a*2):int(b*2)].sum()/T[:,-1].sum():.0f}% lost/min {ratio(band(a,b,'took',lambda x:x[0]))} given/min {ratio(band(a,b,'hit',lambda x:1))}" for a,b in B))
    def st(a,b,c,d,key,f):
        x=np.array(band(a,b,key,f));y=np.array(band(c,d,key,f));i=rng.integers(0,len(x),(300,len(x)));g=lambda s:(x[s,0].sum(-1)/x[s,1].sum(-1))/np.maximum(1e-9,y[s,0].sum(-1)/y[s,1].sum(-1));v=g(i);return f'{g(np.arange(len(x))):.2f}[{np.percentile(v,2.5):.2f},{np.percentile(v,97.5):.2f}]'
    print('  1-2 against 3-4 blocks: health lost x'+st(1,2,3,4,'took',lambda x:x[0]),' hits given x'+st(1,2,3,4,'hit',lambda x:1))
    H=al('hit')
    print('B hits given, by distance: '+' | '.join(f"{a}-{b}: {100*np.mean([a<=x[0]<b for x in H]):.0f}% clean(no hit taken within 0.5 s) {ratio([(sum(1-x[4] for x in m.get('hit',[]) if a<=x[0]<b),sum(a<=x[0]<b for x in m.get('hit',[]))) for m in L],100)}% lost around {ratio([(sum(x[5] for x in m.get('hit',[]) if a<=x[0]<b),sum(a<=x[0]<b for x in m.get('hit',[]))) for m in L],1,1)}" for a,b in((0,1.5),(1.5,2),(2,2.5),(2.5,3),(3,4),(4,9))))
    X=al('ex');n=len(X);own=[x for x in X if x[0] and not x[1]];tk=[x for x in X if x[1] and not x[0]];bo=[x for x in X if x[0] and x[1]]
    if n: print(f'C exchanges {n}: only giving {100*len(own)/n:.0f}%, only taking {100*len(tk)/n:.0f}%, both {100*len(bo)/n:.0f}% | median distance of them {q([x[4] for x in own],50)} {q([x[4] for x in tk],50)} {q([x[4] for x in bo],50)}')
    def cl(x): d,p=x[0],x[1];return None if d!=d else 'close falling' if d<2.2 and p==2 else 'close not falling' if d<2.2 else 'far falling' if d>=2.6 and p==2 else 'far not falling' if d>=2.6 else 'between'
    print('D single hits: '+' | '.join(f"{c}: {ratio([(sum(cl(x)==c for x in m.get('hit',[])),sum(cl(x) is not None for x in m.get('hit',[]))) for m in L],100)}% clean {ratio([(sum(1-x[4] for x in m.get('hit',[]) if cl(x)==c),sum(cl(x)==c for x in m.get('hit',[]))) for m in L],100)}% lost {ratio([(sum(x[5] for x in m.get('hit',[]) if cl(x)==c),sum(cl(x)==c for x in m.get('hit',[]))) for m in L],1,1)}" for c in('close falling','close not falling','between','far falling','far not falling')))
    cb=lambda m,lo,hi,k:[x for x in m.get('ex',[]) if x[6]>=k and lo<=x[7]<hi]
    for nm,lo,hi in(('close (<2.2)',0,2.2),('2.2-2.6',2.2,2.6),('far (2.6+)',2.6,9)):
        Y=[x for m in L for x in cb(m,lo,hi,2)]
        if len(Y)>=20: print(f"  rows of 2+ hits given without one taken, {nm}: {100*len(Y)/max(1,sum(len(cb(m,0,9,2)) for m in L)):.0f}% n{len(Y)} length {np.mean([x[6] for x in Y]):.2f}, 3+ {100*np.mean([x[6]>=3 for x in Y]):.0f}%, falling {100*np.nanmean([x[9] for x in Y]):.0f}%, lost in the whole exchange {ratio([(sum(x[2] for x in cb(m,lo,hi,2)),len(cb(m,lo,hi,2))) for m in L],1,1)}, opener was me {100*np.mean([x[5]=='g' for x in Y]):.0f}%")
    A=al('away')
    if A:
        for w,nm in(('g','after a hit given'),('k','after a hit taken'),('-','neither')):
            Y=[x for x in A if x[3]==w]
            if len(Y)>=20: d=[x[0] for x in Y];print(f"E distance grows, {nm}: {len(Y)/mn:.1f}/min, seconds 50/90/99% {q(d,50,90,99)}, 1.5 s+ {100*np.mean(np.array(d)>=1.5):.0f}%, 3 s+ {100*np.mean(np.array(d)>=3):.1f}%, from {q([x[1] for x in Y],50)} to {q([x[2] for x in Y],50)}, closer again within 2 s {100*np.nanmean([x[4] for x in Y]):.0f}%")
        for lo,hi in((.5,1),(1,1.5),(1.5,2.5),(2.5,99)):
            g=lambda m:[x for x in m.get('away',[]) if lo<=x[0]<hi]
            if sum(len(g(m)) for m in L)>=30: print(f"   lasting {lo}-{hi} s: {sum(len(g(m)) for m in L)/mn:.2f}/min, lost {ratio([(sum(x[6] for x in g(m)),len(g(m))) for m in L],1,2)} a run = {ratio([(sum(x[6] for x in g(m)),sum(x[0]+1 for x in g(m))/60) for m in L])}/min, given {ratio([(sum(x[7] for x in g(m)),sum(x[0]+1 for x in g(m))/60) for m in L])}/min")
        S=al('stay');print(f"   time outside 3 blocks at a time {q([x[1] for x in S if x[0]==0],25,50,75,90)} s, inside {q([x[1] for x in S if x[0]==1],25,50,75,90)} s; share of time in growing-distance runs of 2 s+ {100*sum(x[0] for x in A if x[0]>=2)/60/mn:.1f}%")
    E=al('enter')
    if len(E)>=20:
        rg=[x for x in E if x[3]>=.25]
        for nm,Y,f in(('all',E,lambda x:True),('with bow, crossbow or trident before',rg,lambda x:x[3]>=.25)):
            if len(Y)>=20: g=lambda m:[x for x in m.get('enter',[]) if f(x)];print(f"F far to near, {nm}: n{len(Y)} {len(Y)/mn:.2f}/min, far phase {q([x[0] for x in Y],25,50,75)} s, shooting distance {q([x[4] for x in Y],25,50,75)}, last stretch {q([x[1] for x in Y],50)} s, health at entry {q([x[5] for x in Y],25,50,75)}, near for {q([x[2] for x in Y],25,50,75)} s, given near {ratio([(sum(x[9] for x in g(m)),sum(x[2] for x in g(m))/60) for m in L])}/min lost near {ratio([(sum(x[7] for x in g(m)),sum(x[2] for x in g(m))/60) for m in L])}/min | far: lost {ratio([(sum(x[6] for x in g(m)),sum(x[0] for x in g(m))/60) for m in L])}/min given {ratio([(sum(x[8] for x in g(m)),sum(x[0] for x in g(m))/60) for m in L])}/min | in hand at entry {', '.join(f'{k} {100*v/len(Y):.0f}%' for k,v in collections.Counter(x[10] for x in Y).most_common(5))} | hit taken in the 2 s before entry {100*np.mean([x[12] for x in Y]):.0f}%, given {100*np.mean([x[13] for x in Y]):.0f}%")
    for k in('bw','cb','tr','eg','mc','sp','sw','ax','cr','an'):
        a=np.array(al('hd '+k))
        if len(a) and a[:,-1].sum()/600>mn*.02: t=a[:,-1].sum();print(f"G in hand {k} {100*t/600/mn:.0f}% of the time; where: <2 {100*a[:,:2].sum()/t:.0f}% 2-3 {100*a[:,2].sum()/t:.0f}% 3-5 {100*a[:,3:5].sum()/t:.0f}% 5-10 {100*a[:,5:10].sum()/t:.0f}% 10+ {100*a[:,10:16].sum()/t:.0f}% out of sight {100*a[:,16].sum()/t:.0f}%",end=' || ')
    print()
    P=al('pre');by=collections.defaultdict(list);[by[x[3]].append(x) for x in H];N=('wc','pe','el','mc','sp','sw','ax','sh','bw','cb')
    for k,Y in sorted(by.items(),key=lambda z:-len(z[1]))[:6]:
        if len(Y)<max(30,.03*len(H)): continue
        pr=[x[1] for x in P if x[0]==k];print(f"H hits with {k}: {100*len(Y)/len(H):.0f}%, distance {q([x[0] for x in Y],25,50,75)}, fastest closing in the 0.8 s before {q([x[2] for x in Y],50,90)} blocks/s, falling {100*np.mean([x[1]==2 for x in Y]):.0f}%, clean {100*np.mean([1-x[4] for x in Y]):.0f}%, in hand in the 3 s before: "+' '.join(f'{a} {100*np.mean([z[i]=="1" for z in pr]):.0f}%' for i,a in enumerate(N) if pr and np.mean([z[i]=='1' for z in pr])>.08))
    K=al('took')
    if K: z=np.array([x[0] for x in K],float);print(f"I hits taken by size: 1-2 {100*np.mean(z<=2):.0f}%, 3-5 {100*np.mean((z>2)&(z<=5)):.0f}%, 6-9 {100*np.mean((z>5)&(z<10)):.0f}%, 10+ {100*np.mean(z>=10):.0f}%; health lost to them: {100*z[z<=2].sum()/z.sum():.0f}/{100*z[(z>2)&(z<=5)].sum()/z.sum():.0f}/{100*z[(z>5)&(z<10)].sum()/z.sum():.0f}/{100*z[z>=10].sum()/z.sum():.0f}%")
