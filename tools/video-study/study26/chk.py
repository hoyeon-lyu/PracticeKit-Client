import numpy as np,glob,sys
from hq import *
T={0:([2001,2001,2001,2003,2004,2004,2002,2001,2001,2003,2003,2001,1999,1996,1996,1997,1996,1995,1993,1990],[1,2,2,1,1,1,2,2,2,2,2,2,3,3,3,3,3,3,5,7]),1:([30989,30990,30987,30986,30987,30986,30983,30981,30982,30982,30982,30977,30978,30979,30978,30978],[-4,-4,-4,-4,-4,-4,-5,-5,-5,-5,-5,-6,-5,-5,-6,-6])}
for fn in sys.argv[1:]:
    z=np.load(f'hqrows/{fn}.npz');a=z['a'];ok=a[:,8]>=20;V=a[ok,15];print(fn,'f',z['f'],np.round(z['calib'][:,0],2).tolist(),'pitch',np.nanpercentile(np.degrees(a[:,10]),[5,50,95]).round(),'dV pct',np.nanpercentile(V,[5,25,50,75,95]).round(2),'hist',np.histogram(V,np.arange(-1.5,2.6,.25))[0].tolist(),'Dh',np.nanpercentile(a[ok,14],[5,25,50,75,95]).round(2));sp=np.hypot(a[ok,4],a[ok,6])*30;print('  own speed hist .5',(np.histogram(sp,np.arange(0,12,.5))[0]*100//ok.sum()).tolist())
    if fn=='K5WvLJd-k5w':
        for si,(s,r) in enumerate(load(fn)[1][:2]):
            m=a[abs(a[:,0]-s)<.01]
            if not len(m): print('stretch not used');continue
            bad=(m[:,8]<20)|~np.isfinite(m[:,6])|(np.hypot(m[:,4],m[:,6])>.6);v=m.copy();v[bad]=np.nan
            for c in (2,4,6): x=v[:,c];x[np.isnan(x)]=np.interp(np.flatnonzero(np.isnan(x)),np.flatnonzero(~np.isnan(x)),x[~np.isnan(x)])
            psi=np.r_[0,np.cumsum(v[:,2])][:-1];P=np.stack([np.cumsum(np.cos(psi)*v[:,4]+np.sin(psi)*v[:,6]),np.cumsum(-np.sin(psi)*v[:,4]+np.cos(psi)*v[:,6])],1)
            Q=np.array(T[si],float).T;P=P[np.minimum(np.arange(len(Q))*15,len(P)-1)];Pc,Qc=P-P.mean(0),Q-Q.mean(0)
            b=min(((np.sqrt(((Pc*[1,-1]@R-Qc)**2).sum(1).mean()),Pc*[1,-1]@R) for q in np.radians(np.arange(0,360,3)) for R in [np.array([[np.cos(q),-np.sin(q)],[np.sin(q),np.cos(q)]])]),key=lambda x:x[0]);st=lambda X:np.hypot(*(X[2:]-X[:-2]).T)
            print('  stretch',si,'path error %.2f blocks of spread %.2f'%(b[0],np.sqrt((Qc**2).sum(1).mean())),'moved in a second, truth',st(Q).round(1).tolist(),'measured',st(b[1]).round(1).tolist())
