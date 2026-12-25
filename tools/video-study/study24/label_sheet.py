import sys,pickle,re;from icons import *;from sheet import slots
src,n,NR,NU=sys.argv[1],sys.argv[2],int(sys.argv[3]),int(sys.argv[4])
z=np.load(src);B,K,I=z['bar'],z['kit'],z['id'];seen=set()
for q in glob.glob('set*.npz'): seen|={i.split('\t')[0] for i in np.load(q)['id']}
v={}
for a,i in enumerate(I):
    i=i.split('\t')[0]
    if i not in seen: v.setdefault(i,[]).append(a)
r=np.random.default_rng(int(n));one=r.permutation([r.choice(x) for x in v.values()]);Ps=pickle.load(open('net.pkl','rb'))
p=prob(Ps,np.concatenate([crops(b) for b in B[one]])).reshape(-1,11,len(C));cf=p.max(2);un=(cf<.7).sum(1)
R=list(range(NR));rest=[i for i in np.argsort(-un+ r.random(len(un))) if i>=NR and 2<=un[i]<=7][:NU];S=R+rest;L=one[S]
np.savez_compressed(f'set{n}.npz',bar=B[L],id=I[L],kit=K[L]);w=open(f'pre{n}.txt','w')
T=[]
for j,(b,q) in enumerate(zip(B[L],p[S])):
    t=[C[k] if c>=.5 else C[k]+'?' for k,c in zip(q.argmax(1),q.max(1))];w.write(f'{j} '+' '.join(t)+'\n');rr=[]
    for s,(x,u) in enumerate(zip(slots(b),t)):
        x=cv2.copyMakeBorder(cv2.resize(x[:,:,::-1],None,fx=4,fy=4,interpolation=cv2.INTER_CUBIC),1,22,1,1,cv2.BORDER_CONSTANT);cv2.putText(x,u,(22,98),0,.55,(90,255,255) if '?' in u else (255,255,255),1);rr.append(x)
    l=np.zeros((rr[0].shape[0],78,3),np.uint8);cv2.putText(l,str(j),(3,30),0,.7,(255,255,255),2);cv2.putText(l,str(K[L][j])[:8],(3,55),0,.45,(255,255,255),1);T.append(np.hstack([l]+rr))
m=30
for a in range(0,len(T),m):
    U=T[a:a+m]
    while len(U)%2: U.append(U[0]*0)
    cv2.imwrite(f'p{n}_{a//m}.png',np.vstack([np.hstack(U[i:i+2]) for i in range(0,len(U),2)]))
print(len(v),'new videos; mean sure',(cf>.7).mean(),'sheets',(len(T)+m-1)//m)
