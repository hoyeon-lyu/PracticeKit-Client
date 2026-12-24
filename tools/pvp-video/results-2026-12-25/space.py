import json,numpy as np
s=np.load('size.npy');H=[x for x in json.load(open('hits.json')) if x[0]>0 and x[1]/30>140]
h=s[:,4].copy();ok=(h>25)&(s[:,2]>53)&(s[:,2]+s[:,4]<328)&(s[:,5]/np.maximum(1,s[:,3]*s[:,4])>.3)&(s[:,3]<1.1*h)
h[~ok]=np.nan
P=[]
for v,a,b in H:
    j=int(round(a/30*15));q=h[max(0,j-2):j+1]
    if np.isfinite(q).any(): P.append((v,1/np.nanmedian(q),a/30))
P=np.array(P)
# robust line reach = k/h + c (Theil-Sen style by iterated trimming); 3.0 values left out (the display stops there)
q=P[(P[:,0]<2.99)&(P[:,0]>1)];m=np.ones(len(q),bool)
for _ in range(20):
    k,c=np.polyfit(q[m,1],q[m,0],1);r=q[:,0]-k*q[:,1]-c;m=np.abs(r)<2.5*1.4826*np.median(np.abs(r))
print('hits with a size',len(P),'fit n',m.sum(),'of',len(q),'k %.0f c %.2f'%(k,c),'corr all %.2f'%np.corrcoef(q[:,0],q[:,1])[0,1],'median |resid| %.2f'%np.median(np.abs(r)))
d=k/h+c; np.save('dist.npy',d)
print('exact-3 hits by size: median %.2f'%np.nanmedian(k*P[P[:,0]==3][:,1]+c), np.percentile(k*P[P[:,0]==3][:,1]+c,[25,75]).round(2))
T=np.array([x[1]/30 for x in H]);V=np.array([x[0] for x in H])
g=np.diff(T);print('gap between hits s pct',np.percentile(g[g<4],[10,25,50,75,90]).round(2),'n',(g<4).sum())
rel=np.arange(-12,25);A=np.full((len(T),len(rel)),np.nan)
for i,t in enumerate(T):
    nx=T[i+1] if i+1<len(T) else 1e9;pv=T[i-1] if i else -1
    for u,x in enumerate(rel):
        tt=t+x/15;j=int(round(t*15))+x
        if pv+.05<tt<nx+.0 and 0<=j<len(d): A[i,u]=d[j]
print('rel s, n, p25 p50 p75 reach (all hits, until the next one)')
for u,x in list(enumerate(rel))[::3]:
    z=A[:,u];z=z[np.isfinite(z)];print('%5.1f'%(x/15),len(z),np.percentile(z,[25,50,75]).round(2))
f=ok&(np.arange(len(d))/15>140);z=d[f];print('all tracked frames',len(z),'pct',np.percentile(z,[5,10,25,50,75,90]).round(2),'share within 3: %.2f'%(z<=3).mean())
