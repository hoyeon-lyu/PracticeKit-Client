# exploratory: movement by state distance band and by run; footwork share; own-visitation agreement. run in the saves folder
import collections,glob,itertools,json,os,sys,numpy as np
os.environ['WORLD']='Direct';sys.path.insert(0,'/home/claude/PrismSrc/tools/q-repro');from analyse import *
A=['CLOSE','HOLD_EDGE','OPEN','MECH']
for W,T in(('Repro','rp'),('Direct','dp')):
    R=[];vis=collections.Counter()
    for i in(1,2,3):
        for f in glob.glob(f'{W}{i}/practicekit/instrument/options-*'):
            for l in open(f):
                j=json.loads(l)
                if j['layer']=='intent' and j.get('q_update_eligible') and j.get('reach_change') is not None:
                    R.append((i,j['state']//36,A.index(j['action']),j['reach_change'],j['reward_executed_discounted'],j['reach_end'],j['state']));vis[j['state']]+=1
    R=np.array(R);print(W,len(R))
    for b in range(5):
        q=R[R[:,1]==b]; print('  distance band',b,{A[v]:(int((q[:,2]==v).sum()),round(q[q[:,2]==v,3].mean(),2),round(q[q[:,2]==v,4].mean(),2)) for v in range(4)})
    for i in(1,2,3): q=R[R[:,0]==i]; print('  run',i,'return',{A[v]:round(q[q[:,2]==v,4].mean(),3) for v in range(4)})
    M=[]
    for i in(1,2,3):
        X=[read(f) for f in glob.glob(f'{W}{i}/practicekit/instrument/model-*-{T}{i}-seg*.txt')];X.sort(key=lambda s:s['updates']);M.append(next(s for s in X if s['updates']>=TARGET))
    rng=np.random.default_rng(1)
    for a,b in itertools.combinations(range(3),2): print('  own visitation',a+1,b+1,compare(M[a]['intent'],M[b]['intent'],vis,rng))
    # half-split check: do mean returns per state x action repeat between runs?
    def tab(i):
        t={}
        for s in vis:
            q=R[(R[:,0]==i)&(R[:,6]==s)]; m=[q[q[:,2]==v,4].mean() if (q[:,2]==v).sum()>=20 else np.nan for v in range(4)]
            if not np.isnan(m).any(): t[s]=np.array(m)-np.mean(m)
        return t
    Tt=[tab(i) for i in(1,2,3)]
    for a,b in itertools.combinations(range(3),2):
        k=[s for s in Tt[a] if s in Tt[b]];print('  mean-return corr',a+1,b+1,len(k),round(float(np.corrcoef(np.concatenate([Tt[a][s] for s in k]),np.concatenate([Tt[b][s] for s in k]))[0,1]),3))
