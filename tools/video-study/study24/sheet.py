import sys,cv2,numpy as np
def slots(b):
    """11 slots 20x20: left offhand, 1..9, right offhand"""
    X=[b[2:22,x:x+20] for x in [3]+[32+20*i for i in range(9)]+[219]];return np.array(X)
def sheet(B,names,out,col=2,s=5):
    T=[]
    for b,n in zip(B,names):
        S=slots(b);r=np.hstack([cv2.copyMakeBorder(cv2.resize(x[:,:,::-1],None,fx=s,fy=s,interpolation=cv2.INTER_CUBIC),2,2,2,2,cv2.BORDER_CONSTANT,value=(255,255,255) if k in(0,10) else (0,0,0)) for k,x in enumerate(S)])
        l=np.zeros((r.shape[0],90,3),np.uint8);[cv2.putText(l,t,(3,30+25*i),0,.6,(255,255,255),1) for i,t in enumerate(n.split(' '))];T.append(np.hstack([l,r]))
    while len(T)%col: T.append(T[0]*0)
    cv2.imwrite(out,np.vstack([np.hstack(T[i:i+col]) for i in range(0,len(T),col)]))
