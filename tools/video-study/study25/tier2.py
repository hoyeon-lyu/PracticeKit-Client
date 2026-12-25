import pickle,re,collections,numpy as np
T={l.split('\t')[1]:l.rstrip('\n').split('\t')[2] for l in open('queue.tsv')};R=[r for r in pickle.load(open('b.pkl','rb')) if not r.get('bad')];M='sword axe uhc pot nethpot smp diamondsmp'.split()
def tier(t): n={int(x) for x in re.findall(r'\b(?:r?[hl]t|(?:high |low )?tier)[ -]?([123])\b',t or '',re.I)};return n.pop() if len(n)==1 else 0
rng=np.random.default_rng(0)
def c(L,a,b,m=60):
    x=np.array([float(r['S'].get(a,0)) for r in L]);y=np.array([float(r['S'].get(b,0)) for r in L]);i=rng.integers(0,len(L),(400,len(L)));v=m*x[i].sum(1)/np.maximum(y[i].sum(1),1e-9);return f"{m*x.sum()/max(y.sum(),1e-9):.2f}[{np.percentile(v,2.5):.2f},{np.percentile(v,97.5):.2f}]"
for g,ks in (('7 kits',M),*[(k,[k]) for k in M]):
    for t in(1,2,3):
        L=[r for r in R if r['kit'] in ks and tier(T.get(r['id']))==t]
        if len(L)<12: continue
        for r in L: S=r['S'];S['near']=sum(S.get(f'd{x}',0) for x in range(6));S['nin']=S.get('d0',0)+S.get('d1',0)+S.get('d2',0);S['low']=S.get('hb0',0)+S.get('hb1',0);S['rout']=S.get('r_out',0);S['rall']=sum(S.get('r_'+x,0) for x in('in','out','stay','heal','use','bow','away'))
        print(g,'tier',t,'n',len(L),'hits taken/min',c(L,'dn','sec'),'hp lost/min',c(L,'dhp','sec'),'marks/min',c(L,'mk','sec'),'marks per hp lost',c(L,'mk','dhp',1),'time<=12hp',c(L,'low','sec',1),'<1.5 of <3 blocks',c(L,'nin','near',1),'retreat after a hit',c(L,'rout','rall',1),'also hit',c(L,'trade','tradeN',1))
