"""item net: 24x24 crop around a hotbar slot -> item class. usage: icons.py <seconds> ; reads lab*.txt with L*.npy + bars*.npz"""
import numpy as np,jax,jax.numpy as jnp,optax,time,sys,glob,re,pickle,cv2
C='-- sw ax mc sp tr bw cb ar sh to ga gh pe wc el cr ob an gs pi xp po p2 fo lb wb bb co pl tn mt ra fs eg hd xx fw'.split()
def crops(b):
    """11 x 24x24x3"""
    b=np.pad(b,((0,0),(2,2),(0,0)),'edge');return np.stack([b[:,x+2-2:x+22+2-0] for x in [3]+[32+20*i for i in range(9)]+[218]])
def init(key,n):
    P=[];ci=3
    for ks,co in((3,24),(3,32),(3,48),(3,64)):
        key,k=jax.random.split(key);P.append((jax.random.normal(k,(ks,ks,ci,co))*np.sqrt(2/(ks*ks*ci)),jnp.zeros(co)));ci=co
    key,a,b=jax.random.split(key,3);P.append((jax.random.normal(a,(ci*9,96))*np.sqrt(2/(ci*9)),jnp.zeros(96)));P.append((jax.random.normal(b,(96,n))*.05,jnp.zeros(n)));return P
def f(P,x,key=None):
    x=(x-110.)/60.
    for i,(w,b) in enumerate(P[:4]):
        x=jax.nn.relu(jax.lax.conv_general_dilated(x,w,(1,1),'SAME',dimension_numbers=('NHWC','HWIO','NHWC'))+b)
        if i<3: x=jax.lax.reduce_window(x,-jnp.inf,jax.lax.max,(1,2,2,1),(1,2,2,1),'VALID')
    x=x.reshape(x.shape[0],-1)
    if key is not None: x=x*jax.random.bernoulli(key,.6,x.shape)/.6
    x=jax.nn.relu(x@P[4][0]+P[4][1])
    if key is not None: x=x*jax.random.bernoulli(jax.random.fold_in(key,1),.7,x.shape)/.7
    return x@P[5][0]+P[5][1]
def load():
    X,Y,V=[],[],[]
    for q in sorted(glob.glob('lab*.txt')):
        n=re.search(r'\d+',q)[0];z=np.load(f'set{n}.npz')
        for l in open(q):
            p=l.split()
            if len(p)!=12: continue
            c=crops(z['bar'][int(p[0])]);vid=str(z['id'][int(p[0])]).split('\t')[0]
            for s,t in enumerate(p[1:]):
                if t not in ('??','xx'): X.append(c[s]);Y.append(C.index(t));V.append(vid)
    return np.array(X),np.array(Y),np.array(V)
def aug(X,r):
    o=np.empty(X.shape,np.float32)
    for i,x in enumerate(X):
        s=np.exp(r.uniform(-.13,.13));M=np.float32([[s,0,12*(1-s)+r.uniform(-2.5,2.5)],[0,s,12*(1-s)+r.uniform(-3,3)]]);y=cv2.warpAffine(x,M,(24,24),borderMode=cv2.BORDER_REPLICATE).astype(np.float32)
        if r.random()<.35: y=cv2.GaussianBlur(y,(0,0),r.uniform(.4,1.1))
        if r.random()<.3: a=r.uniform(.35,1);y=y*a+(1-a)*np.array([r.uniform(40,170) for _ in range(3)],np.float32)
        o[i]=np.clip((y-110)*r.uniform(.65,1.35)+110+r.uniform(-25,25)+r.uniform(-14,14,3),0,255)
    return o
def train(X,Y,sec,seed=0,verbose=0):
    r=np.random.default_rng(seed);P=init(jax.random.PRNGKey(seed),len(C));N=np.bincount(Y,minlength=len(C));w=1/np.sqrt(np.maximum(N,1))[Y];w/=w.sum()
    sch=lambda s:0; T=time.time();lr=[2e-3];opt=optax.inject_hyperparams(optax.adamw)(learning_rate=2e-3,weight_decay=2e-3);S=opt.init(P)
    @jax.jit
    def step(P,S,x,y,k):
        l,g=jax.value_and_grad(lambda P:optax.softmax_cross_entropy(f(P,x,k),.95*jax.nn.one_hot(y,len(C))+.05/len(C)).mean())(P);u,S=opt.update(g,S,P);return optax.apply_updates(P,u),S,l
    n=0
    while (t:=(time.time()-T)/sec)<1:
        i=r.choice(len(Y),128,p=w);S.hyperparams['learning_rate']=jnp.float32(2e-3*(.5+.5*np.cos(np.pi*min(1,t))));P,S,l=step(P,S,aug(X[i],r),Y[i],jax.random.PRNGKey(n));n+=1
    if verbose: print(n,'steps',float(l))
    return P
pj=jax.jit(lambda P,x:jax.nn.softmax(f(P,x)))
def prob(Ps,X):
    return np.mean([np.concatenate([np.asarray(pj(P,X[i:i+2048].astype(np.float32))) for i in range(0,len(X),2048)]) for P in Ps],0)
if __name__=='__main__':
    X,Y,V=load();print(len(Y),'slots of',len(set(V)),'videos',{C[i]:int(n) for i,n in enumerate(np.bincount(Y,minlength=len(C)))});sec=float(sys.argv[1])
    u=np.random.default_rng(5).permutation(sorted(set(V)));O=np.zeros(len(Y),int);cf=np.zeros(len(Y))
    for k in range(4):
        te=np.isin(V,u[k::4]);p=prob([train(X[~te],Y[~te],sec,k,1)],X[te]);O[te]=p.argmax(1);cf[te]=p.max(1)
    ok=O==Y;print('left-out videos: right %.3f, items only %.3f; where sure (>.7, %.0f%%) %.3f'%(ok.mean(),ok[Y>0].mean(),100*(cf>.7).mean(),ok[cf>.7].mean()))
    import collections;print(collections.Counter(f'{C[a]}>{C[b]}' for a,b in zip(Y[~ok],O[~ok])).most_common(30))
    pickle.dump([jax.tree.map(np.asarray,train(X,Y,sec,9+k)) for k in range(2)],open('net.pkl','wb'))
