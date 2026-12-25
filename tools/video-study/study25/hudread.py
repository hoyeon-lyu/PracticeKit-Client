"""hudread.py <folder with hud/ and net files> ... : hud/<id>.mkv -> hudnum/<id>.npz, ten times a second:
hp (0-20, -1 unreadable), gold (0-20), food, sureness of hp, slot in use; twice a second item and count of the 11 slots. numpy only."""
import warnings;warnings.filterwarnings('ignore')
import glob,json,os,subprocess,sys,time,numpy as np
from concurrent.futures import ProcessPoolExecutor
os.environ.setdefault('OPENBLAS_NUM_THREADS','1')
def load(f,names):
    Z=np.load(f);return [[(Z[f'{n}{i}w'],Z[f'{n}{i}b']) for i in range(sum(k.startswith(n) for k in Z.files)//2)] for n in names]
import ctypes as T_
LIB=T_.CDLL(os.path.abspath('fwd.so'));FP=T_.POINTER(T_.c_float)
def fwd(P,x):
    """the nets in C (fwd.c); x: bytes"""
    x=np.ascontiguousarray(x,np.uint8);L=len(P)-2;ws=[np.ascontiguousarray(w,np.float32) for w,_ in P];bs=[np.ascontiguousarray(b,np.float32) for _,b in P];o=np.empty((len(x),len(bs[-1])),np.float32)
    LIB.fwd(x.ctypes.data_as(T_.POINTER(T_.c_ubyte)),len(x),x.shape[1],x.shape[2],L,(T_.c_int*L)(*[len(b) for b in bs[:L]]),(FP*len(P))(*[w.ctypes.data_as(FP) for w in ws]),(FP*len(P))(*[b.ctypes.data_as(FP) for b in bs]),len(bs[-2]),len(bs[-1]),o.ctypes.data_as(FP));return o
def lsm(o): o=o-o.max(-1,keepdims=True);return o-np.log(np.exp(o).sum(-1,keepdims=True))
def big(P,X,n=3000): return np.concatenate([fwd(P,X[i:i+n]) for i in range(0,len(X),n)])
# which state every one of ten hearts has at a health of 0..20 (none 0, empty 1, half 2, full 3, golden half 4, golden 5)
def table(empty,half,full,rev=False): t=np.array([[full if h-2*k>=2 else half if h-2*k==1 else empty for k in range(10)] for h in range(21)]);return t[:,::-1] if rev else t
TH,TG,TF=table(1,2,3),table(0,4,5),table(1,2,3,True);K10=np.arange(10)
def decode(lp,T,none=True):
    """lp n x 10 x classes -> best level, its mean probability (geometric), and that of an empty row"""
    s=np.stack([lp[:,K10,t] for t in T],1);m=np.maximum(s,-4).mean(2);b=m.argmax(1);return b,np.exp(m.max(1)),np.exp(np.maximum(lp[:,:,0],-4).mean(1))
def path(lp,T,seg):
    """the most likely course of a level: one picture that says something else is not believed unless it is very clear. a change costs 4.5 (natural log), any size alike; 21 = nothing there"""
    e=np.stack([np.maximum(lp[:,K10,t],-3).sum(1) for t in T]+[np.maximum(lp[:,:,0],-3).sum(1)],1);e=.6*e;n=len(e);out=np.empty(n,int);q=np.empty(n);o=0
    for k in seg:
        k=min(int(k),n-o)
        if k<=0: break
        E=e[o:o+k];S=E[0].copy();B=np.empty((k,E.shape[1]),np.int8)
        for t in range(1,k):
            j=S.argmax();stay=S>=S[j]-4.5;B[t]=np.where(stay,np.arange(len(S)),j);S=np.where(stay,S,S[j]-4.5)+E[t]
        z=S.argmax()
        for t in range(k-1,-1,-1): out[o+t]=z;q[o+t]=np.exp(E[t,z]/6);z=B[t,z] if t else z
        o+=k
    out[o:]=21;q[o:]=0;return np.where(out==21,-1,out),q
def cut(A,y,x0,h=13,w=13,step=8): return np.stack([A[:,y:y+h,x0+step*k:x0+step*k+w] for k in range(10)],1).reshape(-1,h,w,3)
def items(A):
    b=np.pad(A[:,34:],((0,0),(0,0),(2,2),(0,0)),'edge');return np.stack([b[:,:,x:x+24] for x in [3]+[32+20*i for i in range(9)]+[218]],1).reshape(-1,24,24,3)
def slot(A):
    """the slot in use: its frame differs from the other eight"""
    B=A[:,35:58].astype(np.float32);F=[]
    for k in range(9):
        x=30+20*k;F.append(np.concatenate([B[:,0:3,x+1:x+21].mean((1,2)),B[:,20:23,x+1:x+21].mean((1,2)),B[:,2:21,x-1+0:x+3].mean((1,2)),B[:,2:21,x+19:x+23].mean((1,2))],1))
    F=np.stack(F,1);d=np.stack([np.sqrt(((F[:,k]-np.median(np.delete(F,k,1),1))**2).sum(1)) for k in range(9)],1);k=d.argmax(1);far=np.where(abs(np.arange(9)[None]-k[:,None])>1,d,0).max(1);m=d.max(1);return np.where((m>8)&(m>1.25*far),k,-1)
def read(f,nets):
    H,F,N,I=nets;j=json.load(open(f[:-4]+'.json'));b=subprocess.run(['ffmpeg','-nostdin','-v','error','-threads','1','-i',f,'-f','rawvideo','-pix_fmt','rgb24','-'],capture_output=True).stdout;A=np.frombuffer(b,np.uint8).reshape(-1,58,242,3);n=len(A)
    # packs and odd sizes sit a pixel or two off: the shift at which the hearts read best, over 40 pictures
    z=A[np.linspace(0,n-1,min(n,40)).astype(int)];best=(-1,0,0)
    for dy in(0,-1,1,-2,2,-3,3):
        for dx in((0,) if abs(dy)>1 else (0,-1,1)):
            _,c,no=decode(lsm(big(H,cut(z,17+dy,28+dx)).reshape(len(z),10,-1)),TH);v=np.where(c>no,c,0).mean()-.01*(abs(dy)+abs(dx))
            if v>best[0]+.01: best=(v,dy,dx)
    if best[1] or best[2]: A=np.roll(A,(-best[1],-best[2]),(1,2))
    lh=lsm(big(H,cut(A,17,28)).reshape(n,10,-1));SG=[k for _,k in j['seg']];hp,c=path(lh,TH,SG);no=np.zeros(n);half=np.arange(0,n,2);A2=A[half];up=np.arange(n)//2;lg=lsm(big(H,cut(A2,7,28)).reshape(len(half),10,-1))[up];gd,cg=path(lg,TG,SG);gd=np.maximum(gd,0);lf=lsm(big(F,cut(A2,17,129)).reshape(len(half),10,-1))[up];fo,cf=path(lf,TF,SG);nf=np.zeros(n)   # golden hearts and food five times a second
    q=np.arange(0,n,5);X=items(A[q]);Y=X.reshape(len(q),11,24,24,3).astype(np.int16);new=np.ones((len(q),11),bool);ref=Y[0].copy()
    for t in range(1,len(q)):
        same=np.abs(Y[t]-ref).mean((1,2,3))<1.5;new[t]=~same;ref[~same]=Y[t][~same]
    src=np.maximum.accumulate(np.where(new,np.arange(len(q))[:,None],0),0);U=X[new.ravel()];pos=np.cumsum(new.ravel())-1;ix=pos[(src*11+np.arange(11)).ravel()]
    p=np.exp(lsm(np.mean([big(P,U) for P in I],0)))[ix];o=big(N,U[:,12:24,4:22])[ix];a,b2=np.exp(lsm(o[:,:10])),np.exp(lsm(o[:,10:]));t,u=a.argmax(1),b2.argmax(1);cn=np.where(u==0,0,t*10+u-1)
    return dict(seg=np.array([[s,k] for s,k in j['seg']],np.float64),hp=np.where(no>c,-1,hp).astype(np.int8),hpc=c.astype(np.float16),gold=gd.astype(np.int8),goldc=cg.astype(np.float16),food=np.where(nf>cf,-1,fo).astype(np.int8),foodc=cf.astype(np.float16),slot=slot(A).astype(np.int8),item=p.argmax(1).reshape(-1,11).astype(np.int8),itemc=p.max(1).reshape(-1,11).astype(np.float16),count=cn.reshape(-1,11).astype(np.int8),countc=(a.max(1)*b2.max(1)).reshape(-1,11).astype(np.float16),g=np.array([j['g'],j['snap'],j['support'],best[1],best[2],best[0]])),A
NETS=None
def nets():
    Z=np.load('net.npz');I=[[(Z[f'{k}_{i}_w'],Z[f'{k}_{i}_b']) for i in range(6)] for k in range(int(Z['n']))];return load('hud.npz','HFN')+[I]
def one(f):
    global NETS
    if NETS is None: NETS=nets()
    i=os.path.basename(f)[:-4]
    try: d,_=read(f,NETS);np.savez_compressed(f'hudnum/{i}.t.npz',**d);os.replace(f'hudnum/{i}.t.npz',f'hudnum/{i}.npz');return 1
    except Exception as x: return f'{i} {x!r}'[:150]
if __name__=='__main__':
    T0=time.time();L=float(sys.argv[1]) if len(sys.argv)>1 else 160;os.makedirs('hudnum',exist_ok=True);F=[f for f in sorted(glob.glob('hud/*.mkv')) if os.path.exists(f[:-4]+'.json') and not os.path.exists('hudnum/'+os.path.basename(f)[:-4]+'.npz')];ok=0;bad=[]
    with ProcessPoolExecutor(4) as e:
        for a in range(0,len(F),16):
            if time.time()-T0>L: break
            for r in e.map(one,F[a:a+16]): ok+=r==1;r!=1 and bad.append(r)
    print(ok,'read of',len(F),'waiting;',len(glob.glob('hudnum/*.npz')),'in all;',bad[:5],round(time.time()-T0),'s')
