#!/usr/bin/env python3
"""hq.py (study 26): what 720p shows beyond the size of the opponent: the player's own steps over the ground (ego.py), so that both players' real
movement is known; horizontal, vertical and straight distance apart; how high the player is and whether he falls when he hits.
measure(id) reads hq/<id>.mp4 and the stretches of rows/<id>.gz (where the opponent is, 30 a second) and writes hqrows/<id>.npz"""
import ego,cv2,numpy as np,gzip,json,subprocess,sys,time,os
cv2.setNumThreads(1);W,H=960,540;FS=(215,245,280,325);NSEG=3
def load(i):
    b=gzip.open(f'rows/{i}.gz').read();k=b.index(b'\n');h=json.loads(b[:k]);R=np.frombuffer(b[k+1:],np.int16).reshape(-1,24).astype(float);o=0;L=[]
    for s,q in h['seg']: L.append((s,R[o:o+q]));o+=q
    return h,L
def overlay(G,n=40):
    """0 where something is painted over the picture (titles, score boards): the same edges all the time while the rest moves"""
    S=[cv2.GaussianBlur(g,(0,0),.7).astype(np.float32) for g in G[::max(1,len(G)//n)]];gx=np.stack([cv2.Sobel(s,cv2.CV_32F,1,0) for s in S]);gy=np.stack([cv2.Sobel(s,cv2.CV_32F,0,1) for s in S]);m=np.hypot(gx,gy)
    a=np.hypot(np.median(gx,0),np.median(gy,0));b=np.median(m,0);o=((a>25)&(a>.6*b)).astype(np.uint8);o[int(.44*H):int(.56*H),int(.46*W):int(.54*W)]=0
    o=cv2.morphologyEx(o,cv2.MORPH_CLOSE,np.ones((9,15),np.uint8));o=cv2.dilate(o,np.ones((9,9),np.uint8));return 255-255*o
def frames(i,s,fmt='gray',vf=''):
    p=subprocess.run(['ffmpeg','-v','error','-threads','1','-ss','%.3f'%s,'-i',f'hq/{i}.mp4','-t','16','-vf',f'fps=30,scale={W}:{H},format={fmt}'+vf,'-f','rawvideo','-'],capture_output=True).stdout
    return np.frombuffer(p,np.uint8).reshape(-1,H,W,*((3,) if fmt!='gray' else ()))
IC={}
for k in ('strength','speed'): IC[k]=cv2.imread(k+'.png',cv2.IMREAD_UNCHANGED)
def icons(B,g):
    """best match of the effect icons in their places at the top right (18 of 24 interface dots, 25 apart); g: picture dots a dot at 640 wide"""
    q=g*1.5;z=int(round(18*q));o=[]
    if z<14: return [0,0]
    for k in IC:
        t=cv2.resize(IC[k],(z,z),interpolation=cv2.INTER_AREA);m=t[:,:,3]>128;a=t[:,:,:3][m].astype(np.float32);a-=a.mean(0);best=0
        for b in B:
            for j in range(1,6):
                for dx in (-2,-1,0,1,2):
                    for dy in (-1,0,1,2):
                        x=int(round(W-25*j*q+3*q))+dx;y=int(round(4*q))+dy;p=b[y:y+z,x:x+z]
                        if x<0 or p.shape[:2]!=(z,z): continue
                        p=p[m].astype(np.float32);p-=p.mean(0);best=max(best,float((p*a).sum()/np.sqrt((p*p).sum()*(a*a).sum()+1e-6)))
        o.append(best)
    return o
def stream(i,s,r):
    """one picture after another (memory): the grey ones, every 120th in colour, small pictures of the hits, dark red and pale dots around the opponent"""
    p=subprocess.Popen(['ffmpeg','-v','quiet','-threads','1','-ss','%.3f'%s,'-i',f'hq/{i}.mp4','-t','16','-vf',f'fps=30,scale={W}:{H},format=bgr24','-f','rawvideo','-'],stdout=subprocess.PIPE,bufsize=W*H*3*2);G=[];B=[];CR=[];Q={};D=np.full((len(r),2),np.nan,np.float32);red=r[:,19];last=-99
    for t in range(len(r)):
        b=p.stdout.read(W*H*3)
        if len(b)<W*H*3: break
        b=np.frombuffer(b,np.uint8).reshape(H,W,3);G.append(cv2.cvtColor(b,cv2.COLOR_BGR2GRAY));Q[t]=b;Q.pop(t-10,None)
        if t%120==60: B.append(b.copy())
        x,y,w,h=r[t,10:14]*1.5
        if r[t,9]>=40 and h>=45:
            y0,y1=int(max(0,y-h/2)),int(min(H,y+h/2));a0,a1,b0,b1=int(max(0,x-w*1.3)),int(min(W,x+w*1.3)),int(max(0,y-h*.6)),int(min(H*.82,y+h*.65))
            if b1-b0>20 and a1-a0>20:
                c=b[b0:b1,a0:a1].astype(np.int16);u=np.ones(c.shape[:2],bool);u[max(0,y0-b0):y1-b0,max(0,int(x-w*.62)-a0):max(0,int(x+w*.62)-a0)]=0;R_,G_,B_=c[:,:,2],c[:,:,1],c[:,:,0];k=1e4/(h*h)
                D[t,0]=((R_>45)&(R_<145)&(G_<R_*.5)&(B_<R_*.45)&u).sum()*k;D[t,1]=((np.minimum(np.minimum(R_,G_),B_)>200)&u).sum()*k
        q=t-7
        if q>=3 and red[q]>=250 and red[q-2]<120 and r[q,9]>=40 and r[q,13]>=30 and q-last>9:
            last=q;x,y,w,h=r[q,10:14]*1.5;z=min(max(60,h*.72),H/2);x0,y0=int(np.clip(x-z,0,W-2*z)),int(np.clip(y-z,0,H-2*z));e=int(2*z);CR.append((q,np.stack([cv2.resize(Q[q+j][y0:y0+e,x0:x0+e],(144,144),interpolation=cv2.INTER_AREA) for j in (-2,1,4,7)])))
    p.stdout.close();p.kill();p.wait();return G,B,CR,D[:len(G)]
def extras(i,s,B,G,r,g,HT,DOT):
    """a row a picture: legs (how fast the points in the lower third of the opponent run past those of his chest, box heights a second), arms (the same beside
    the chest), dark red dots and pale dots around him; and small pictures of every hit"""
    n=len(G);X=np.c_[np.full((n,2),np.nan,np.float32),DOT]
    for t in range(n):
        x,y,w,h=r[t,10:14]*1.5
        if r[t,9]<40 or h<45: continue
        x0,x1,y0,y1=int(max(0,x-w*.75)),int(min(W,x+w*.75)),int(max(0,y-h/2)),int(min(H,y+h/2))
        if t+1<n and r[t+1,9]>=40 and x1-x0>14 and y1-y0>40:
            m=np.zeros((y1-y0,x1-x0),np.uint8);m[:]=255;q=cv2.goodFeaturesToTrack(G[t][y0:y1,x0:x1],60,.03,3,mask=m)
            if q is not None and len(q)>=10:
                q=q+np.float32([x0,y0]);p,st,_=cv2.calcOpticalFlowPyrLK(G[t],G[t+1],q,None,winSize=(11,11),maxLevel=2);st=st[:,0]==1;d=(p-q)[st,0];q=q[st,0];ry=(q[:,1]-(y-h/2))/h;rx=abs(q[:,0]-x)/w
                c=(ry>.22)&(ry<.5)&(rx<.28);l=ry>.66;a=(ry>.2)&(ry<.6)&(rx>.34)
                if c.sum()>=3:
                    v=np.median(d[c],0)
                    if l.sum()>=3: X[t,0]=np.percentile(np.hypot(*(d[l]-v).T),75)/h*30
                    if a.sum()>=3: X[t,1]=np.percentile(np.hypot(*(d[a]-v).T),75)/h*30
    EX.append((s,X,icons(B,g),HT));return X
EX=[]
def seg(i,s,r,g):
    G,B,CR,DOT=stream(i,s,r);n=len(G)
    if n<60: return None
    X=extras(i,s,B,G,r,g,CR,DOT);base=np.full((H,W),255,np.uint8);base[int(.84*H):,int(.25*W):int(.75*W)]=0;base[int(.45*H):,int(.66*W):]=0;base[int(.6*H):,:int(.1*W)]=0;base[int(.47*H):int(.56*H),int(.48*W):int(.52*W)]=0
    base=np.minimum(base,overlay(G));cl=cv2.createCLAHE(3,(12,8));ms=[]
    for t in range(n):
        m=base.copy();x,y,w,hh=r[t,10:14]*1.5
        if r[t,9]>25: cv2.rectangle(m,(int(x-w*.8),int(y-hh*.65)),(int(x+w*.8),int(y+hh*.6)),0,-1)
        ms.append(m);G[t]=cl.apply(G[t])
    return ego.pack(ego.tracks(G,ms),W,H)
def feet(r,f):
    g=f/1.5;see=(r[:,9]>=40)&(r[:,13]>=20)&(r[:,11]+r[:,13]/2<290)&(r[:,11]-r[:,13]/2>4);return g,see,(r[:,11]-r[:,13]/2-180)/g,(r[:,11]+r[:,13]/2-180)/g,(r[:,10]-320)/g
GR=np.arange(-28,61,4.)
def track(K,r,f,px=1.5,win=24,fine=True):
    """the pitch: every 0.8 s all start pitches are tried; the chain of them that explains the floor best and goes on where the one before ended
    (the tilt is followed from picture to picture) wins. The opponent's feet give a weak hint: they are on the floor or over it"""
    n=len(K[1]);g,see,top,bot,_=feet(r[:n],f);D=1.8*g/np.maximum(r[:n,13],1);th=np.degrees(np.arctan(1.62/np.maximum(D,.8))-np.arctan(bot));A=list(range(0,n,win));CU=[ego.cut(K,a,min(n,a+win)) for a in A];TH=[ego.thin(c,90) for c in CU];C=np.full((len(A),len(GR)),9.);E=np.zeros_like(C)
    for k,(a,c) in enumerate(zip(A,TH)):
        w=slice(max(0,a-20),a+win+20);z=th[w][see[w]];hint=np.percentile(z,40) if len(z)>=8 else None
        for j,p in enumerate(GR):
            M,co=ego.run(c,f,np.radians(p),px,2);C[k,j]=co;q=np.isfinite(M[-1,1]);E[k,j]=np.degrees(M[-1,8]+(M[-1,1] if q else 0))
            if hint is not None: d=p-hint;C[k,j]+=.02*max(0,d-6)+.01*max(0,-d-18)
    P=C[0].copy();B=[]
    for k in range(1,len(A)): T=P[:,None]+np.minimum(.06*np.maximum(0,abs(GR[None]-E[k-1][:,None])-2),1.);B.append(T.argmin(0));P=T.min(0)+C[k]
    j=int(P.argmin());J=[j]
    for x in B[::-1]: j=int(x[j]);J.append(j)
    if not fine: return None,float(np.mean(C[np.arange(len(A)),J[::-1]]))
    J=J[::-1];O=np.full((n,12),np.nan);C0=[]
    for k,(a,c) in enumerate(zip(A,CU)):
        q=GR[J[k]]+np.array([-3,-2,-1,0,1,2,3.])
        if k: q=np.r_[q,np.clip(end,GR[J[k]]-4,GR[J[k]]+4)]
        R=[(ego.run(TH[k],f,np.radians(p),px,2)) for p in q];m=int(np.argmin([x[1]+(.03*abs(p-end) if k else 0) for x,p in zip(R,q)]));M,co=ego.run(c,f,np.radians(q[m]),px);O[a:a+win]=M;C0.append(co);end=np.degrees(M[-1,8]+np.nan_to_num(M[-1,1]))
    return O,float(np.median(C0))
def place(M,r,f):
    """-> horizontal distance to the opponent's middle, how much higher his feet are than ours, horizontal distance from where his feet touch the floor"""
    n=len(M);r=r[:n];g,see,top,bot,sx=feet(r,f);p=M[:,8];ay=np.arctan(top)+p;by=np.arctan(bot)+p;d=np.tan(np.clip(by,-1.4,1.4))-np.tan(np.clip(ay,-1.4,1.4));Dh=np.where(see&(d>.05),1.8/np.maximum(d,.05),np.nan)
    V=1.62-Dh*np.tan(by)+0*M[:,9];F=np.where(see&(by>.08),(1.62+M[:,9])/np.tan(np.maximum(by,.08)),np.nan);return Dh,V,F
def measure(i):
    h,L=load(i);L=L[:int(os.environ.get('HQSEG',99))];L=sorted(L,key=lambda x:-np.mean((x[1][:,9]>=40)&(x[1][:,13]>=20)))[:NSEG];L.sort(key=lambda x:x[0]);EX.clear();KK=[(s,r,seg(i,s,r,h['g'])) for s,r in L];KK=[x for x in KK if x[2] is not None and np.median(x[2][1])>40]
    if not KK: return 'no points'
    T=[]
    for f in FS:
        c=[];q=[]
        for s,r,K in KK[:2]:
            K2=ego.cut(K,120,264);r=r[120:];c.append(track(K2,r,f,fine=False)[1])
        T.append((np.mean(c),0))
    T=np.array(T);score=T[:,0]/T[:,0].min()+.12*(np.log(np.array(FS)/250)/.25)**2;f=FS[int(np.argmin(score))];S=[];off=[0]
    XX={e[0]:e for e in EX}
    for s,r,K in KK:
        M,co=track(K,r,f);n=len(M);Dh,V,F=place(M,r,f);S.append(np.c_[np.full(n,s),np.arange(n)/30,M,Dh,V,F,r[:n],XX[s][1][:n]]);off.append(off[-1]+n)
    A=np.concatenate(S).astype(np.float32);np.savez_compressed(f'hqrows/{i}.npz',a=A,off=off,f=f,calib=T,kit=h['kit'],icon=np.array([XX[s][2] for s,_,_ in KK]),ht=np.array([(j,t) for j,(s,_,_) in enumerate(KK) for t,_ in XX[s][3]]).reshape(-1,2),hp=np.array([p for s,_,_ in KK for _,p in XX[s][3]],np.uint8).reshape(-1,4,144,144,3));return 'ok f %d good %.2f cost %.2f'%(f,np.mean(A[:,8]>=20),np.nanmedian(A[:,7]))
# columns of a: 0 stretch start, 1 time, 2 turn, 3 tilt, 4 right, 5 down, 6 ahead, 7 cost, 8 floor points, 9 others, 10 pitch, 11 height, 12 roll step, 13 roll, 14 Dh, 15 dV, 16 Dfeet, 17.. rows
if __name__=='__main__':
    from concurrent.futures import ProcessPoolExecutor
    t=time.time()
    with ProcessPoolExecutor(4) as ex:
        for i,r in zip(sys.argv[1:],ex.map(measure,sys.argv[1:])): print(i,r,'%.0fs'%(time.time()-t),flush=True)
