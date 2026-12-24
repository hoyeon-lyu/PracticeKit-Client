import numpy as np,cv2,json
a=np.fromfile('t_reach.raw',np.uint8).reshape(-1,12,44).astype(np.float32)
hp=a-np.stack([cv2.blur(f,(9,9)) for f in a])
# presence: correlation with the " blocks" template (x 19..36) for the three-digit layout; two-digit layout is shifted
ref=np.mean([hp[int(t*30)] for t in (330.1,345,400,470,500,690,790,930,1110,1140)],0)[:, 18:37]
r2=hp[18000][:,16:35]
def cc(x,y):
    x=x.reshape(len(x),-1);y=y.ravel();x=x-x.mean(1,keepdims=True);y=y-y.mean();return (x@y)/(np.linalg.norm(x,axis=1)*np.linalg.norm(y)+1e-6)
c=[]
for w in (18,17,16,15,19): c.append(cc(hp[:,:,w:w+19],ref))
c=np.array(c);p=c.max(0);lay=np.array([18,17,16,15,19])[c.argmax(0)]
print('present',(p>.6).mean(),np.bincount(lay[p>.6]))
np.save('pres.npy',p);np.save('lay.npy',lay)
# segments
D=hp[:,2:10,:19]
seg=[];s=None
def corr(x,y):
    x=x.ravel()-x.mean();y=y.ravel()-y.mean();return x@y/(np.linalg.norm(x)*np.linalg.norm(y)+1e-6)
i=0;N=len(a)
while i<N:
    if p[i]<=.6: i+=1;continue
    j=i;m=D[i].copy();n=1;bad=0;k=i+1
    while k<N:
        if p[k]<=.6:
            bad+=1
            if bad>6: break
            k+=1;continue
        q=corr(D[k],m/n if n<8 else m/n)
        if q<.72:
            bad+=1
            if bad>=3: break
            k+=1;continue
        bad=0;m+=D[k];n+=1;j=k;k+=1
    seg.append((i,j,n));i=j+1
seg=[x for x in seg if x[2]>=4];print(len(seg))
json.dump(seg,open('seg.json','w'))
