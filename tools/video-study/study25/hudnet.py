"""Nets that read hearts, golden hearts, food and item counts from the 242x58 strips. Taught on pictures drawn from the game's own textures.
usage: hudnet.py <seconds> -> hud.npz"""
import numpy as np,cv2,glob,sys,time,jax,jax.numpy as jnp,optax,subprocess
rd=lambda n,d='tx':(lambda a:cv2.cvtColor(a,cv2.COLOR_BGRA2RGBA) if a.ndim==3 and a.shape[2]==4 else np.dstack([cv2.cvtColor(a if a.ndim==3 else cv2.cvtColor(a,cv2.COLOR_GRAY2BGR),cv2.COLOR_BGR2RGB),np.full(a.shape[:2],255,np.uint8)]))(cv2.imread(f'{d}/{n}.png',cv2.IMREAD_UNCHANGED))
def put(im,s,x,y):
    h,w=s.shape[:2]
    if x<0 or y<0 or x+w>im.shape[1] or y+h>im.shape[0]: return
    a=s[:,:,3:]/255.;im[y:y+h,x:x+w]=im[y:y+h,x:x+w]*(1-a)+s[:,:,:3]*a
HE={k:rd(k)[:9,:9].astype(np.float32) for k in ['container','container_blinking']+[f'{a}{b}{c}' for a in('','absorbing_','poisoned_','withered_','frozen_','hardcore_','absorbing_hardcore_') for b in('full','half') for c in('','_blinking')]}
FO={k:rd('food_'+k)[:9,:9].astype(np.float32) for k in('empty','full','half','empty_hunger','full_hunger','half_hunger')}
AR={k:rd('armor_'+k)[:9,:9].astype(np.float32) for k in('empty','half','full')}
FT=rd('ascii');G=[(FT[24:32,8*d:8*d+5,3]>127) for d in range(10)]
IT=[rd(f.split('/')[-1][:-4],'txi')[:16,:16].astype(np.float32) for f in glob.glob('txi/*.png')]
STR=[]
def strips():
    """pictures of real videos: what is behind the hearts, and slots without a count"""
    for f in glob.glob('s/hud/*.mkv')+glob.glob('loc/*.mkv'):
        b=subprocess.run(['ffmpeg','-v','error','-i',f,'-vf',"select='not(mod(n,80))'",'-vsync','0','-f','rawvideo','-pix_fmt','rgb24','-'],capture_output=True).stdout;S=np.frombuffer(b,np.uint8).reshape(-1,58,242,3);len(S) and STR.append(S)
def hue(s,r):
    a=cv2.cvtColor(s[:,:,:3].astype(np.uint8)[None].reshape(1,-1,3),cv2.COLOR_RGB2HSV).astype(int);a[...,0]=(a[...,0]+r)%180;o=s.copy();o[:,:,:3]=cv2.cvtColor(a.astype(np.uint8),cv2.COLOR_HSV2RGB).reshape(*s.shape[:2],3);return o
def bg(r,h,w):
    if STR and r.random()<.75:
        S=STR[r.integers(len(STR))];S=S[r.integers(len(S))];c=int(r.integers(30,90));x=r.integers(0,242-c);z=S[0:8,x:x+c];return cv2.resize(z,(w,h),interpolation=cv2.INTER_LINEAR).astype(np.float32)[:,::r.choice([-1,1])].copy()
    a=np.array([r.uniform(20,220) for _ in range(3)]);im=np.ones((h,w,3),np.float32)*a;return cv2.GaussianBlur((im+r.normal(0,r.uniform(0,40),im.shape)).astype(np.float32),(0,0),r.uniform(.5,3))
def worse(im,r):
    """what the video does to it: other size and back, blur, compression, colours"""
    h,w=im.shape[:2];im=np.clip(im,0,255).astype(np.float32);up=int(r.choice([2,3,4]));b=cv2.resize(im,None,fx=up,fy=up,interpolation=cv2.INTER_NEAREST);g=r.choice([.66,.75,1,1,1,1.3]);dx,dy=r.uniform(-.5,.5,2)
    b=cv2.warpAffine(b,np.float32([[1,0,dx*up],[0,1,dy*up]]),(w*up,h*up),borderMode=cv2.BORDER_REPLICATE);b=cv2.resize(b,(max(4,round(w*g)),max(4,round(h*g))),interpolation=cv2.INTER_AREA)
    b=np.clip((b-128)*r.uniform(.6,1.15)+128+r.uniform(-45,25)+r.uniform(-8,8,3),0,255).astype(np.uint8);b=cv2.imdecode(cv2.imencode('.jpg',b,[1,int(r.integers(35,95))])[1],1);b=cv2.resize(b,(w,h),interpolation=cv2.INTER_LINEAR).astype(np.float32)
    if r.random()<.3: b=cv2.GaussianBlur(b,(0,0),r.uniform(.3,.8))
    return b
HC,FC=['none','empty','half','full','ghalf','gfull'],['none','empty','half','full']
def hearts(r):
    """a row of ten; 13x13 cuts. state of heart k, golden rows as well"""
    im=bg(r,17,98);y0=4;gold=r.random()<.3;col=r.choice(['','','','','','poisoned_','withered_','frozen_','hardcore_']);sh=int(r.integers(0,180)) if r.random()<.25 else 0;lab=[]
    if gold:
        ab=int(r.integers(0,21)) if r.random()<.5 else int(r.integers(0,9));bl=r.random()<.2;A='absorbing_'
        for k in range(10):
            v=ab-2*k
            if v<=0: lab.append(0);continue
            put(im,HE['container'+('_blinking' if bl else '')],4+8*k,y0);put(im,HE[A+('full' if v>=2 else 'half')],4+8*k,y0);lab.append(5 if v>=2 else 4)
    elif r.random()<.2:
        lab=[0]*10
        if r.random()<.75:   # the armour stands in the row of the golden hearts when there are none
            n=int(r.integers(0,21));t=np.array([r.uniform(.7,1.1) for _ in range(3)])
            for k in range(10): z=AR['full' if n-2*k>=2 else 'half' if n-2*k==1 else 'empty'].copy();z[:,:,:3]*=t;put(im,np.clip(z,0,255),4+8*k,y0)
    else:
        hp=int(r.integers(0,21));bl=r.random()<.35;old=min(20,hp+int(r.integers(0,9))) if bl else hp;jit=hp<=4;lift=int(r.integers(0,10)) if r.random()<.2 else -1
        P={k:(hue(HE[k],sh) if sh else HE[k]) for k in(col+'full',col+'half',col+'full_blinking',col+'half_blinking')};dark=r.uniform(.5,1.3)
        for k in range(10):
            y=y0+(int(r.integers(0,2)) if jit else 0)-(2 if k==lift else 0);c=HE['container'+('_blinking' if bl else '')].copy();c[:,:,:3]=np.clip(c[:,:,:3]*dark,0,255);put(im,c,4+8*k,y);v,o=hp-2*k,old-2*k
            if bl and o>0: put(im,P[col+('full' if o>=2 else 'half')+'_blinking'],4+8*k,y)
            if v>0: put(im,P[col+('full' if v>=2 else 'half')],4+8*k,y)
            lab.append(1 if v<=0 else 3 if v>=2 else 2)
    b=worse(im,r);return np.stack([b[2:15,2+8*k:15+8*k] for k in range(10)]),np.array(lab)
def foods(r):
    im=bg(r,17,98);lab=[]
    if r.random()<.06: lab=[0]*10
    else:
        f=int(r.integers(0,21));h='_hunger' if r.random()<.15 else ''
        for k in range(10):
            x=4+8*k;y=4+(int(r.integers(-1,2)) if r.random()<.1 else 0);v=f-2*(9-k);put(im,FO['empty'+h],x,y)
            if v>0: put(im,FO[('full' if v>=2 else 'half')+h],x,y)
            lab.append(1 if v<=0 else 3 if v>=2 else 2)
    b=worse(im,r);return np.stack([b[2:15,2+8*k:15+8*k] for k in range(10)]),np.array(lab)
SL=[]
def slots():
    Z=[]
    for n in '1234':
        z=np.load(f'../study24/labels/set{n}.npz')['bar']
        for l in open(f'../study24/labels/lab{n}.txt'):
            p=l.split()
            for s,t in enumerate(p[1:]):
                if t in('--','sw','ax','mc','sp','bw','cb','sh','to','el','po','p2','wb','lb','bb','mt','hd','pi','tr'): Z.append(np.pad(z[int(p[0])],((2,2),(2,2),(0,0)),'edge')[2:26,[3,*[32+20*i for i in range(9)],218][s]+2-2:][:,:24])
    return [x for x in Z if x.shape==(24,24,3)]
def counts(r):
    """24x24 around a slot (as items_np.crops): the item at 5,... ; number class = 0 (none) .. 99"""
    if r.random()<.55: im=SL[r.integers(len(SL))].astype(np.float32).copy()
    else:
        im=np.ones((24,24,3),np.float32)*r.uniform(20,140)+r.uniform(-20,20,3);im=im.astype(np.float32);t=IT[r.integers(len(IT))]
        if r.random()<.5: t=t.copy();t[:,:,:3]*=r.uniform(.4,1)
        put(im,t,3,5)
    n=0 if r.random()<.25 else int(r.integers(2,65)) if r.random()<.8 else int(r.integers(1,100))
    if n:
        s=str(n)
        for i,c in enumerate(s):
            g=G[int(c)];x=3+17-6*(len(s)-i);y=14
            for q,o in((62.,1),(252.,0)): m=im[y+o:y+o+8,x+o:x+o+5];g2=g[:m.shape[0],:m.shape[1]];m[g2]=q
    return worse(im,r),n
def init(key,cs,din,n):
    P=[];ci=3;h=din
    for ks,co in cs: key,k=jax.random.split(key);P.append((jax.random.normal(k,(3,3,ci,co))*np.sqrt(2/(9*ci)),jnp.zeros(co)));ci=co
    for i in range(len(cs)-1): h=(h[0]//2,h[1]//2)
    m=h[0]*h[1]*ci;key,a,b=jax.random.split(key,3);P.append((jax.random.normal(a,(m,64))*np.sqrt(2/m),jnp.zeros(64)));P.append((jax.random.normal(b,(64,n))*.05,jnp.zeros(n)));return P
def f(P,x):
    x=(x-110.)/60.;L=len(P)-2
    for i,(w,b) in enumerate(P[:L]):
        x=jax.nn.relu(jax.lax.conv_general_dilated(x,w,(1,1),'SAME',dimension_numbers=('NHWC','HWIO','NHWC'))+b)
        if i<L-1: x=x[:,:x.shape[1]//2*2,:x.shape[2]//2*2];x=jax.lax.reduce_window(x,-jnp.inf,jax.lax.max,(1,2,2,1),(1,2,2,1),'VALID')
    x=x.reshape(x.shape[0],-1);x=jax.nn.relu(x@P[L][0]+P[L][1]);return x@P[L+1][0]+P[L+1][1]
def train(gen,cs,din,n,loss,sec,seed):
    r=np.random.default_rng(seed);P=init(jax.random.PRNGKey(seed),cs,din,n);opt=optax.inject_hyperparams(optax.adam)(learning_rate=2e-3);S=opt.init(P)
    @jax.jit
    def step(P,S,x,y): l,g=jax.value_and_grad(lambda P:loss(f(P,x),y))(P);u,S=opt.update(g,S,P);return optax.apply_updates(P,u),S,l
    X,Y=gen(r,6000);t0=time.time();k=0;m=0
    while (t:=(time.time()-t0)/sec)<1:
        i=r.integers(0,len(X),256);S.hyperparams['learning_rate']=jnp.float32(2e-3*(.5+.5*np.cos(np.pi*min(1,t))));P,S,l=step(P,S,X[i],Y[i]);k+=1;m=.98*m+.02*float(l)
        if k%6==0: a,b=gen(r,300);j=r.integers(0,len(X),len(a));X[j]=a;Y[j]=b
    a,b=gen(np.random.default_rng(999),4000);p=np.asarray(f(P,a));print(k,'steps, loss',round(m,3),'fresh drawn ones right',acc(p,b));return [(np.asarray(w),np.asarray(c)) for w,c in P]
def acc(p,b): return round(float((p.argmax(1)==b).mean()),4) if b.ndim==1 else round(float(((p[:,:10].argmax(1)==b[:,0])&(p[:,10:].argmax(1)==b[:,1])).mean()),4)
def rows(g):
    def gen(r,n): a=[g(r) for _ in range(max(1,n//10))];return np.concatenate([x for x,_ in a]).astype(np.float32),np.concatenate([y for _,y in a])
    return gen
def cgen(r,n): a=[counts(r) for _ in range(n)];return np.stack([x[12:24,4:22] for x,_ in a]).astype(np.float32),np.array([[v//10,(v%10)+1 if v else 0] for _,v in a])
ce=lambda o,y:optax.softmax_cross_entropy_with_integer_labels(o,y).mean()
if __name__=='__main__':
    sec=float(sys.argv[1]);strips();SL.extend(slots());print(len(STR),'videos,',len(SL),'slots')
    H=train(rows(hearts),[(3,16),(3,24),(3,32)],(13,13),6,ce,sec*1.8,1);F=train(rows(foods),[(3,16),(3,24)],(13,13),4,ce,sec*.4,2)
    N=train(cgen,[(3,24),(3,32),(3,48)],(12,18),21,lambda o,y:ce(o[:,:10],y[:,0])+ce(o[:,10:],y[:,1]),sec*1.6,3)
    np.savez('hud.npz',**{f'{n}{i}{a}':v.astype(np.float32) for n,P in(('H',H),('F',F),('N',N)) for i,q in enumerate(P) for a,v in zip('wb',q)})
