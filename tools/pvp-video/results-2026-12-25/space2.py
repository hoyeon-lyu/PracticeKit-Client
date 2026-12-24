import json,numpy as np
src=open('space.py').read().split("P=[]")[0]; exec(src)
L=-2
a=np.array([(v,h[int(round(s0/2))+L],s0/30) for v,s0,b in H if np.isfinite(h[int(round(s0/2))+L])])
for lo,hi in((.5,1.25),(1.25,1.75),(1.75,2.25),(2.25,2.75),(2.75,2.99),(3,3.1)):
    q=a[(a[:,0]>=lo)&(a[:,0]<hi)];print(lo,len(q),np.percentile(q[:,1],[25,50,75]),'K=h*(reach+.3) %.0f'%np.median(q[:,1]*(q[:,0]+.3)))
K=np.median((a[:,1]*(a[:,0]+.3))[(a[:,0]>1.75)]);d=K/h-.3;print('K %.0f -> vertical FOV %.0f deg for a 1.95 block tall figure'%(K,2*np.degrees(np.arctan(180/(K/1.95)))))
e=K/a[:,1]-.3-a[:,0];print('single-hit error: median %.2f, middle half %s, middle 80%% %s'%(np.median(e),np.percentile(e,[25,75]).round(2),np.percentile(e,[10,90]).round(2)))
T=np.array([x[1]/30+L/15 for x in H]);V=np.array([x[0] for x in H]);rel=np.arange(-15,31)
A=np.full((len(T),len(rel)),np.nan)
for i,t in enumerate(T):
    nx=T[i+1] if i+1<len(T) else 1e9;pv=T[i-1] if i else -1
    for u,x in enumerate(rel):
        j=int(round(t*15))+x
        if pv+.05<t+x/15<nx and 0<=j<len(d): A[i,u]=d[j]
out={'rel':(rel/15).round(3).tolist()}
rng=np.random.default_rng(1)
print('rel s | n | p25 p50 p75')
for u,x in list(enumerate(rel))[::3]:
    z=A[:,u];z=z[np.isfinite(z)];print('%5.1f'%(x/15),len(z),np.percentile(z,[25,50,75]).round(2))
out['pct']=[np.nanpercentile(A[:,u],[25,50,75]).round(3).tolist() for u in range(len(rel))]
g=np.diff(T);out['gap']=np.percentile(g[g<4],[10,25,50,75,90]).round(2).tolist()
f=np.isfinite(d)&(np.arange(len(d))/15>140);z=d[f];print('all tracked frames',len(z),np.percentile(z,[5,10,25,50,75,90,95]).round(2),'<1.5 %.2f 1.5-3 %.2f 3-4.5 %.2f >4.5 %.2f'%tuple(np.histogram(z,[-9,1.5,3,4.5,99])[0]/len(z)))
out['time_share']=(np.histogram(z,[-9,1.5,3,4.5,99])[0]/len(z)).round(3).tolist();out['K']=float(K);out['hit_reach']=sorted(x[0] for x in json.load(open('hits.json')) if x[0]>0)
json.dump(out,open('human.json','w'))
