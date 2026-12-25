"""legs.py: does the swing of the opponent's legs agree with his speed over the ground (found without looking at the legs)? One value each half second."""
import numpy as np,glob,collections,warnings
from hqan import sm,med
warnings.filterwarnings('ignore')
P=[];per=[]
for fn in glob.glob('hqrows/*.npz'):
    z=np.load(fn);A=z['a'];off=z['off'];g=float(z['f'])/1.5;Q=[]
    if str(z['kit'])=='creeper': continue
    for s,e in zip(off[:-1],off[1:]):
        a=A[s:e];n=len(a);ok=(a[:,8]>=20)&(a[:,7]<4)&(np.hypot(a[:,4],a[:,6])<.75);R=sm(med(np.where(ok,a[:,4]*30,np.nan),5),5);F=sm(med(np.where(ok,a[:,6]*30,np.nan),5),5);w=sm(np.where(ok,a[:,2]*30,np.nan),5)
        r=a[:,17:41];see=(r[:,9]>=40)&(r[:,13]>=20);b=np.where(see,np.arctan((r[:,10]-320)/g),np.nan);D=sm(med(np.where(see&ok,a[:,14],np.nan),9),7);X,Z=sm(D*np.sin(b),5),sm(D*np.cos(b),5);dX=np.full(n,np.nan);dZ=dX.copy();dX[5:-5]=(X[10:]-X[:-10])/(1/3);dZ[5:-5]=(Z[10:]-Z[:-10])/(1/3)
        v=np.hypot(dX+w*Z+R,dZ-w*X+F);l=np.where(a[:,41]<25,a[:,41],np.nan);air=np.abs(a[:,15]+a[:,11])>.35
        for t in range(0,n-15,15):
            k=slice(t,t+15);L=l[k];V=v[k]
            if np.isfinite(L).sum()>=8 and np.isfinite(V).sum()>=10 and np.nanmedian(D[k])<6: Q.append((np.nanmedian(V),np.nanmedian(L),np.nanmean(air[k])<.3))
    if len(Q)>=15: q=np.array(Q,float);x=q[:,0].argsort().argsort();y=q[:,1].argsort().argsort();per.append(np.corrcoef(x,y)[0,1])
    P+=Q
P=np.array(P,float);print(len(P),'half seconds,',len(per),'videos; rank correlation inside a video: median %.2f, middle half %.2f..%.2f, over zero in %d'%(np.median(per),*np.percentile(per,[25,75]),(np.array(per)>0).sum()))
for a,b in ((0,1.5),(1.5,3),(3,4.5),(4.5,6),(6,9)): m=(P[:,0]>=a)&(P[:,0]<b);print(f'  opponent {a}-{b} blocks/s: n {m.sum()} legs {np.median(P[m,1]):.2f} box heights/s')
