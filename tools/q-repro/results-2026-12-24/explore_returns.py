# exploratory: how much signal is there per state in the options' returns?
import sys,collections,json,glob,itertools,numpy as np
sys.path.insert(0,'/home/claude/PrismSrc/tools/q-repro'); from analyse import *
A=['CLOSE','HOLD_EDGE','OPEN','MECH']; rng=np.random.default_rng(1)
w=collections.Counter()
for f in glob.glob('PvPTest/practicekit/instrument/options-*p289-block*.jsonl'):
    for l in open(f):
        j=json.loads(l)
        if j['layer']=='intent': w[j['state']]+=1
D=[]
for i in(1,2,3):
    for f in glob.glob(f'Repro{i}/practicekit/instrument/options-*'):
        for l in open(f):
            j=json.loads(l)
            if j['layer']=='intent' and j.get('q_update_eligible') and j['action'] in A: D.append((i,j['state'],A.index(j['action']),j['reward_executed_discounted']))
D=np.array(D); print('options',len(D),'per run',[int((D[:,0]==i).sum()) for i in(1,2,3)],'return mean/sd',D[:,3].mean().round(3),D[:,3].std().round(3))
def table(R):
    T=np.full((200,4),np.nan);N=np.zeros((200,4))
    for s in w:
        for a in range(4):
            x=R[(R[:,1]==s)&(R[:,2]==a),3];N[s,a]=len(x)
            if len(x): T[s,a]=x.mean()
    return T,N
Ts=[table(D[D[:,0]==i]) for i in(1,2,3)]
W=sum(w.values())
print('visits per state-action per run, weighted median',np.median(np.repeat([np.median(Ts[0][1][s]) for s in w],[w[s] for s in w])))
for a,b in((0,1),(0,2),(1,2)):
    ok=[s for s in w if not np.isnan(Ts[a][0][s]).any() and not np.isnan(Ts[b][0][s]).any()]
    v=np.array([w[s] for s in ok],float);v/=v.sum()
    print('greedy on plain averages, run',a+1,b+1,round(float(v@[Ts[a][0][s].argmax()==Ts[b][0][s].argmax() for s in ok]),3),'cover',round(sum(w[s] for s in ok)/W,2))
# does the action explain any return variance within states? permutation inside run x state
def ss(d):
    t=0
    for s in w:
        for i in(1,2,3): pass
    return t
key=(D[:,0]*1000+D[:,1]).astype(int);order=np.argsort(key,kind='stable');K=key[order];S=D[order,1].astype(int);Ac=D[order,2].astype(int);y=D[order,3].copy()
for s in np.unique(S): y[S==s]-=y[S==s].mean()
def stat(ac):
    g=S*4+ac;n=np.bincount(g,minlength=800);t=np.bincount(g,y,minlength=800);return (t**2/np.maximum(n,1)).sum()
def stat_overall(ac): n=np.bincount(ac,minlength=4);t=np.bincount(ac,y,minlength=4);return (t**2/n).sum()
obs,ob2=stat(Ac),stat_overall(Ac);b=np.split(np.arange(len(K)),np.flatnonzero(np.diff(K))+1);sim=[];s2=[]
for _ in range(1000):
    p=Ac.copy()
    for q in b: p[q]=rng.permutation(Ac[q])
    sim.append(stat(p));s2.append(stat_overall(p))
tot=(y**2).sum()
print('return variance explained by state x action %.4f, by chance %.4f, p %.3f'%(obs/tot,np.mean(sim)/tot,(np.sum(np.array(sim)>=obs)+1)/1001))
print('by action alone %.5f, chance %.5f, p %.3f'%(ob2/tot,np.mean(s2)/tot,(np.sum(np.array(s2)>=ob2)+1)/1001))
for a in range(4): x=y[Ac==a];print(A[a],len(x),'return vs state mean %.3f +- %.3f'%(x.mean(),x.std()/len(x)**.5))
