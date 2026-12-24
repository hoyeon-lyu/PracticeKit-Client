# exploratory: do the four intents move the bot differently? run in the saves folder
import json,glob,numpy as np
A=['CLOSE','HOLD_EDGE','OPEN','MECH'];R=[]
for i in(1,2,3):
    for f in glob.glob(f'Repro{i}/practicekit/instrument/options-*'):
        for l in open(f):
            j=json.loads(l)
            if j['layer']=='intent' and j.get('q_update_eligible') and j.get('reach_change') is not None:
                R.append((i*1000+j['state'],A.index(j['action']),j['reach_change'],j['executed_ticks'],j['hp_diff_change']))
R=np.array(R);rng=np.random.default_rng(1);k=R[:,0];a=R[:,1].astype(int)
o=np.argsort(k,kind='stable');R=R[o];k=k[o];a=a[o];B=np.split(np.arange(len(k)),np.flatnonzero(np.diff(k))+1)
print('n',len(R),'mean executed ticks',R[:,3].mean().round(1))
for c,n in((2,'reach change (blocks)'),(3,'executed ticks'),(4,'hp difference change')):
    y=R[:,c].copy()
    for b in B: y[b]-=y[b].mean()
    f=lambda a:sum(y[a==v].sum()**2/(a==v).sum() for v in range(4))
    ob=f(a);s=[]
    for _ in range(1000):
        p=a.copy()
        for b in B:p[b]=rng.permutation(a[b])
        s.append(f(p))
    print(n,'sd %.2f'%y.std(),{A[v]:round(y[a==v].mean(),3) for v in range(4)},'explained %.4f chance %.4f p %.3f'%(ob/(y**2).sum(),np.mean(s)/(y**2).sum(),(sum(x>=ob for x in s)+1)/1001))
