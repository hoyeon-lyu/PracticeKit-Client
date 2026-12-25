"""critfit.py <b.pkl>: share of crits among the melee hits a player takes, from the sizes of the drops of his health bar (whole half hearts).
What a hit takes off is known from the kit (weapon, armour, Protection, with and without Strength II; equal to the game's own numbers to 0.01).
A loss of 1.67 shows as 2 in 67% of the cases and as 1 in 33%, so the counts of drops of 1, 2, 3, 4 give the crit share q and the share s hit with Strength."""
import numpy as np,pickle,sys,collections
def loss(base,sharp,armor,tough,epf,strength,crit):
    d=(base+(6 if strength else 0))*(1.5 if crit else 1)+sharp;a=min(20,max(armor/5,armor-4*d/(tough+8)));return d*(1-a/25)*(1-min(20,epf)/25)
KIT={'sword':(7,0,20,8,12),'pot':(7,3,20,8,16),'nethpot':(8,3,20,12,16)}   # sword damage, Sharpness, armour, toughness, protection points
def shown(x,n=5): p=np.zeros(n);k=int(x);f=x-k;p[k-1]+=1-f if k>0 else 0;p[k]+=f;return p if k>0 else p/p.sum()*1.0
def model(kit,q,s):
    P=[shown(loss(*KIT[kit],st,cr)) for st in (0,1) for cr in (0,1)];return (1-s)*((1-q)*P[0]+q*P[1])+s*((1-q)*P[2]+q*P[3])
Q=np.linspace(0,1,101)
def fit(kit,c,strength=True):
    """c: how many drops of 1..4; other things (falls, arrows, two at once) spread evenly with share e"""
    c=np.asarray(c[:4],float);best=None
    for e in (0,.05,.1,.15,.2,.3):
        for s in (np.linspace(0,1,21) if strength else [0]):
            for q in Q[:81:2]:
                m=model(kit,q,s)[:4];p=(1-e)*m/m.sum()+e/4;l=(c*np.log(p+1e-9)).sum()-8*e
                if best is None or l>best[0]: best=(l,q,s,e)
    return best[1:]
if __name__=='__main__':
    for k in KIT: print(k,{('Strength ' if st else '')+('crit' if cr else 'plain'):round(loss(*KIT[k],st,cr),2) for st in (0,1) for cr in (0,1)})
    B=[v for v in pickle.load(open(sys.argv[1],'rb')) if 'bad' not in v];rng=np.random.default_rng(1)
    for k in KIT:
        V=[np.bincount(np.clip(np.array(v['L']['dsize'],int),0,9),minlength=10)[1:] for v in B if v['kit']==k and len(v['L'].get('dsize',[]))];V=np.array(V);c=V.sum(0);f=fit(k,c,k!='sword');S=[fit(k,V[rng.integers(0,len(V),len(V))].sum(0),k!='sword')[0] for _ in range(60)]
        print(f'{k:8} videos {len(V)} drops 1..9 {c.tolist()} | crits {100*f[0]:.0f}% ({100*np.percentile(S,2.5):.0f}-{100*np.percentile(S,97.5):.0f}), hit with Strength {100*f[1]:.0f}%, other {100*f[2]:.0f}%')
