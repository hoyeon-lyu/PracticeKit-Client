import json,numpy as np,collections,hitf,warnings
warnings.filterwarnings('ignore')
import hqan
V=json.load(open('hqan.json'));K=collections.defaultdict(list)
for v in V: K[v['kit']].append(v)
rng=np.random.default_rng(1)
def bs(v,fn,n=600):
    s=[fn([v[i] for i in rng.integers(0,len(v),len(v))]) for _ in range(n)];return fn(v),np.nanpercentile(s,2.5),np.nanpercentile(s,97.5)
f=lambda t,d=1:f'{t[0]:.{d}f} ({t[1]:.{d}f}-{t[2]:.{d}f})'
rate=lambda key,c:lambda v:sum(sum(c(y) for y in x[key]) for x in v)/max(.1,sum(x['seen'] for x in v)/60)
sh=lambda key,c:lambda v:100*sum(x[key][c] for x in v)/max(1,sum(x[key]['n'] for x in v))
print('1. who steps away, own steps over the ground (videos 20 a kit; 95% over videos)')
print(f"{'kit':10} {'own away %':18}{'own toward %':18}{'opp. away %':18}{'opp. toward %':18}{'own retreats/min':18}{'median':7}{'>3 blocks/min':18}{'>6/min':16}{'he follows %':12}")
for k,v in sorted(K.items()):
    r=[y for x in v for y in x['ret']];print(f"{k:10} {f(bs(v,sh('move','out')),0):18}{f(bs(v,sh('move','in')),0):18}{f(bs(v,sh('opp','out')),0):18}{f(bs(v,sh('opp','in')),0):18}{f(bs(v,rate('ret',lambda y:1))):18}{np.median([y[0] for y in r]):<7.1f}{f(bs(v,rate('ret',lambda y:y[0]>3)),2):18}{f(bs(v,rate('ret',lambda y:y[0]>6)),2):16}{100*np.mean([y[2]>1.2 for y in r]):<12.0f}")
json.dump({k:[y for x in v for y in x['ret']] for k,v in K.items()},open('ret.json','w'))
# hits: real ones only
import os
R=[]
for v in V:
    z=np.load(f"hqrows/{v['id']}.npz");ht=z['ht'];off=z['off'];a=z['a']
    for q in range(len(ht)):
        fe=hitf.feat(z,q)
        if not hitf.good(fe) or v['kit']=='creeper': continue
        j,t=ht[q];b=a[off[j]:off[j+1]];t=int(t);ok=(b[:,8]>=20)&(b[:,7]<4);vy=hqan.sm(np.where(ok,-b[:,5]*30,np.nan),3);w=slice(max(0,t-3),t+1);D=np.nanmedian(b[max(0,t-4):t+1,14]);dV=np.nanmedian(b[max(0,t-4):t+1,15]);y=np.nanmedian(b[w,11]);sp=np.nanmedian(np.hypot(b[max(0,t-5):t+1,4],b[max(0,t-5):t+1,6]))*30
        lo,hi=y+dV,y+dV+1.8;eye=1.62+y;gap=max(0,D-.3);vg=max(0,lo-eye,eye-hi);R.append((v['kit'],v['id'],fe['cream'],fe['dark'],y,np.nanmean(vy[w]),D,dV,np.hypot(gap,vg),sp,v['strength'],fe['cyan']))
print('\n2. hits that are really hits:',len(R),'in',len({r[1] for r in R}),'videos')
X=np.array([[x if np.isfinite(x) else np.nan for x in r[2:]] for r in R],float);kit=np.array([r[0] for r in R]);vid=np.array([r[1] for r in R])
crit=X[:,0]>=140;shows=np.isin(vid,vid[crit]);fall=(X[:,2]>.1)&(X[:,3]<-.4);print('videos that show crit crosses at least once:',len(set(vid[crit])));print('in those: crosses at falling hits %d of %d, at others %d of %d'%((crit&fall&shows).sum(),(fall&shows).sum(),(crit&~fall&shows).sum(),(~fall&shows).sum()))
for nm,m in (('falling',fall),('not falling',~fall)): print(f'  {nm:12} n {m.sum():3}  dark hearts median {np.nanmedian(X[m,1]):.0f} mean {np.nanmean(np.clip(X[m,1],0,400)):.0f}')
print(f"{'kit':10} hits  horizontal med (25-75)   his feet over ours med   straight med   falling%  crosses%")
for k in sorted(set(kit)):
    m=kit==k
    if m.sum()>=5: p=np.nanpercentile(X[m,4],[50,25,75]);print(f'{k:10} {m.sum():4}  {p[0]:.2f} ({p[1]:.2f}-{p[2]:.2f})        {np.nanmedian(X[m,5]):+.2f}                    {np.nanmedian(X[m,6]):.2f}          {100*fall[m].mean():.0f}       {100*crit[m].mean():.0f}')
print('\n3. health lost when he hits and is within 3.8 blocks: he falls / he stands (drops of 2 to 12)')
for k,v in sorted(K.items()):
    t=np.array([[np.nan if u is None else u for u in y] for x in v for y in x['taken']],float);t=t[np.isfinite(t).all(1)&(t[:,1]<3.8)&(t[:,0]>=2)&(t[:,0]<=12)] if len(t) else t
    if len(t)<20: print(k,len(t));continue
    fa=(t[:,2]>.25)&(t[:,3]<-1);gr=(t[:,2]<.3)&(abs(t[:,3])<1.2);print(f"{k:10} falls n {fa.sum():3} mean {t[fa,0].mean():.2f} | stands n {gr.sum():3} mean {t[gr,0].mean():.2f} | share falling {100*fa.sum()/max(1,fa.sum()+gr.sum()):.0f}% | strength seen {100*np.mean([x['strength']>.8 for x in v]):.0f}%")
