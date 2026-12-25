"""modes.py <out.pkl>: ways of fighting, kit by kit. Runs behave.py's joining and keeps single hits, exchanges, runs of growing distance and changes from far to near. Ticks of 0.1 s.
distance = from the size of the opponent in the picture, so a straight line (not the horizontal part)."""
import sys,pickle,collections,json,glob,os,numpy as np
from concurrent.futures import ProcessPoolExecutor
src=open('behave.py').read();mark="        # ---- things in the hotbar, twice a second";assert src.count(mark)==1
src=src.replace(mark,"        HOOK(out,h['kit'],locals())\n"+mark).split("def safe(a):")[0]
def HOOK(out,kit,v):
    T,D,clo,J,held,live,cs,H,big,st,hp,tot,see=(v[k] for k in 'T D clo J held live cs H big st hp tot see'.split());M=out.setdefault('m',collections.defaultdict(list));same=lambda a,b:0<=a and b<T and cs[a]==cs[b]
    # phase of the own jump: 1 up, 2 down
    ph=np.zeros(T,int);e=np.flatnonzero(np.diff(np.r_[0,J.astype(int),0]))
    for a,b in zip(e[::2],e[1::2]): ph[a:b]=1;ph[a+max(1,(b-a)//2):b]=2
    Dz=[(x[0],x[1]) for x in big];Hh=sorted(t for t in H if 3<t<T and live[t])
    M['time'].append([float(((D>=a/2)&(D<a/2+.5)&live).sum()) for a in range(24)]+[float(live.sum())])
    # single hits given
    for t in Hh:
        d=D[t-1] if D[t-1]==D[t-1] else np.nan;w=clo[max(0,t-9):t-1];w=w[~np.isnan(w)];tr=[x for x in Dz if abs(x[0]-t)<=5]
        if same(t-5,t+13): M['hit'].append((d,ph[max(0,t-1)],np.max(w) if len(w)>3 else np.nan,held[t-1],int(bool(tr)),sum(x[1] for x in Dz if t-5<=x[0]<=t+13),hp[t]))
        # what was in the hand in the 3 s before
        if same(t-30,t): M['pre'].append((held[t-1],''.join('1' if (held[t-30:t]==k).sum()>=2 else '0' for k in('wc','pe','el','mc','sp','sw','ax','sh','bw','cb')),d))
    # exchanges: hits given (g) and taken (k) less than 1.5 s apart
    ev=sorted([(t,'g',0) for t in Hh]+[(t,'k',s) for t,s in Dz if live[t-1]]);x=[]
    def close(x):
        a,b=x[0][0],x[-1][0]
        if not same(max(0,a-5),min(T-1,b+5)): return
        g=[y[0] for y in x if y[1]=='g'];k=[y for y in x if y[1]=='k'];w=D[a:b+1];w=w[~np.isnan(w)];best=run=0;cb=[];cur=[]
        for y in x:
            if y[1]=='g': cur.append(y[0])
            else:
                if len(cur)>len(cb): cb=cur
                cur=[]
        if len(cur)>len(cb): cb=cur
        cd=[D[t-1] for t in cb if D[t-1]==D[t-1]];gd=[D[t-1] for t in g if D[t-1]==D[t-1]]
        M['ex'].append((len(g),len(k),sum(y[2] for y in k),(b-a)/10,np.median(w) if len(w) else np.nan,x[0][1],len(cb),np.median(cd) if cd else np.nan,np.median(gd) if gd else np.nan,np.mean([ph[t-1]==2 for t in g]) if g else np.nan,D[a-3] if a>=3 else np.nan))
    for y in ev:
        if x and y[0]-x[-1][0]>15: close(x);x=[]
        x.append(y)
    if x: close(x)
    # runs of growing distance (faster than 0.5 blocks/s, short stops of 0.3 s allowed) between 1.5 and 8 blocks
    o=(clo<-.5)&(D>1.2)&(D<8)&live;t=0
    while t<T:
        if not o[t]: t+=1;continue
        a=t;b=t;t+=1
        while t<T and t-b<=3 and cs[t]==cs[a]:
            if o[t]: b=t
            t+=1
        if b-a>=4:
            why='g' if any(a-5<=y<=a+3 for y in Hh) else 'k' if any(a-5<=y[0]<=a+3 for y in Dz) else '-'
            f=D[b:b+20] if same(b,b+20) else np.array([]);back=float(np.nanmin(f)<=D[b]-.7) if len(f) and (~np.isnan(f)).any() else np.nan
            M['away'].append(((b-a)/10,D[a],D[b],why,back,hp[a],sum(y[1] for y in Dz if a<=y[0]<=b+10),sum(a<=y<=b+10 for y in Hh)))
    # in and out: how long outside 3 blocks until in again, how long inside
    Z=D.copy();ins=None
    side=np.where(np.isnan(Z),-1,np.where(Z<2.8,1,np.where(Z>3.3,0,-1)));last=-1;t0=0
    for t in range(T):
        s=side[t]
        if t and cs[t]!=cs[t-1]: last=-1;t0=t;ok2=False
        if s>=0 and s!=last:
            if last>=0 and ok2: M['stay'].append((last,(t-t0)/10))
            ok2=last>=0;last=s;t0=t
    # far and near: far = beyond 5 blocks (or out of sight) for a second and more, near = within 3.5
    far=np.where(np.isnan(D),1,np.where(D>5,1,0));near=(D<3.5)&~np.isnan(D);t=0
    while t<T-1:
        if near[t] and t and not near[t-1]:
            a=t-1
            while a>0 and not near[a-1] and cs[a-1]==cs[t]: a-=1
            if far[a:t].sum()>=10 and cs[a]==cs[t]:
                b=t
                while b+1<T and cs[b+1]==cs[t] and (near[b+1:b+16].any()): b+=1
                fr=far[a:t].astype(bool);fh=held[a:t];u=np.flatnonzero(~np.isnan(D[a:t])&(D[a:t]>5));u=a+u[-1] if len(u) else a
                r=np.isin(fh,('bw','cb','ar','tr'));dd=D[a:t][r];big1=[y for y in Dz if a<=y[0]<t];big2=[y for y in Dz if t<=y[0]<=b]
                M['enter'].append(((t-a)/10,(t-u)/10,(b-t+1)/10,r.mean(),np.nanmedian(dd) if (~np.isnan(dd)).any() else np.nan,hp[t],sum(y[1] for y in big1),sum(y[1] for y in big2),sum(a<=y<t for y in Hh),sum(t<=y<=b for y in Hh),held[min(T-1,t+3)],held[max(a,t-15)],int(big1[-1][0]>=t-20) if big1 else 0,int(any(t-20<=y<t for y in Hh))))
                t=b
        t+=1
    for k in('bw','cb','tr','eg','mc','sp','sw','ax','cr','an'):
        q=(held==k)&live
        if q.any(): M['hd '+k].append([float((q&(D>=a)&(D<a+1)).sum()) for a in range(16)]+[float((q&np.isnan(D)).sum()),float(q.sum())])
    for t,s in Dz:
        if live[t-1]: M['took'].append((s,D[t-1],held[t-1],ph[t-1]))
exec(compile(src,'behave','exec'))
def safe(a):
    try:
        o=video(a);return dict(id=o['id'],kit=o['kit'],bad=o.get('bad'),m=dict(o.get('m',{})))
    except Exception as x: return dict(id=a[0],kit='?',bad=repr(x)[:90],m={})
if __name__=='__main__':
    M=json.load(open('marks.json'));I=[os.path.basename(f)[:-4] for f in sorted(glob.glob('hudnum/*.npz')) if '.t.' not in f];I=[i for i in I if i in M]
    with ProcessPoolExecutor(4) as e: R=list(e.map(safe,[(i,'rows','hudnum',M[i]) for i in I],chunksize=8))
    pickle.dump(R,open(sys.argv[1],'wb'));print(len(R),collections.Counter(str(r['bad']) for r in R).most_common(5))
