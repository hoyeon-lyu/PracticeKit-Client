# the reach written on the screen (read by eye every half second; new number = a hit since the look before) against the measured straight distance
import numpy as np
T={0:[1.78,1.38,1.38,2.59,2.59,2.36,2.93,1.8,.99,2.41,2.74,2.74,3,1.48,1.48,2.1,2.1,2.73,2.73,2.73,2.61,2.61,2.61,2.61,2.39,2.39,2.39,.35,.35,2.42,3,3],1:[2.68,1.75,2.51,1.93,1.7,3,3,1.19,1.19,1.47,1.98,2.31,1.47,2.79,2.79,2.83,2.6,2.6,1.23,2.94,2.94,1.83,1.83,1.62,1.62,2.26,2.26,2.26,1.4,1.4,1.74,2.46]}
z=np.load('val/K5WvLJd-k5w.npz');a=z['a'];off=z['off'];E=[]
for j in (0,1):
    b=a[off[j]:off[j+1]];D,V,y=b[:,14],b[:,15],b[:,11];lo=y+V;eye=1.62+y;S=np.hypot(np.maximum(0,D-.3),np.maximum(0,np.maximum(lo-eye,eye-lo-1.8)));S[b[:,8]<20]=np.nan
    for k in range(1,32):
        if T[j][k]!=T[j][k-1]:
            w=S[max(0,k*15-15):k*15+1];w=w[np.isfinite(w)]
            if len(w)>4: E.append((T[j][k],np.min(w),np.median(w),np.max(w)))
E=np.array(E);print(len(E),'hits; truth inside the span of the measured half second: %d'%((E[:,0]>=E[:,1]-.25)&(E[:,0]<=E[:,3]+.25)).sum(),'| median of the half second minus truth: median %.2f, middle half %.2f..%.2f'%(np.median(E[:,2]-E[:,0]),*np.percentile(E[:,2]-E[:,0],[25,75])),'| correlation %.2f'%np.corrcoef(E[:,0],E[:,2])[0,1])
