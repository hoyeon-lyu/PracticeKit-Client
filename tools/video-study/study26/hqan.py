"""hqan.py: hqrows + hudnum -> per kit: who backs off and how far (both players' own steps), crits, the three distances. Prints tables; hqan.json holds the sums a video."""
import numpy as np,glob,json,os,sys,collections,warnings
warnings.filterwarnings('ignore')
def sm(v,k):
    w=np.lib.stride_tricks.sliding_window_view(np.pad(v,k//2,constant_values=np.nan),k);return np.nanmean(w,1)
def med(v,k):
    w=np.lib.stride_tricks.sliding_window_view(np.pad(v,k//2,constant_values=np.nan),k);return np.nanmedian(w,1)
def runs(m,gap):
    """stretches where m holds, small gaps closed"""
    i=np.flatnonzero(m);o=[]
    if not len(i): return o
    s=p=i[0]
    for x in i[1:]:
        if x-p>gap+1: o.append((s,p+1));s=x
        p=x
    o.append((s,p+1));return o
def video(i):
    z=np.load(f'hqrows/{i}.npz');A=z['a'];off=z['off'];kit=str(z['kit']);H=np.load(f'hudnum/{i}.npz') if os.path.exists(f'hudnum/{i}.npz') else None
    V=dict(id=i,kit=kit,f=float(z['f']),strength=float(np.median(z['icon'][:,0])),speed=float(np.median(z['icon'][:,1])),sec=0.,seen=0.,move=collections.Counter(),opp=collections.Counter(),ret=[],oret=[],hits=[],taken=[],band=collections.Counter())
    for j,(a,b) in enumerate(zip(off[:-1],off[1:])):
        a=A[a:b];n=len(a);t=np.arange(n)/30;ok=(a[:,8]>=20)&(a[:,7]<4)&(np.hypot(a[:,4],a[:,6])<.75);R=np.where(ok,a[:,4]*30,np.nan);F=np.where(ok,a[:,6]*30,np.nan);R,F=sm(med(R,5),5),sm(med(F,5),5);vy=sm(np.where(ok,-a[:,5]*30,np.nan),3);y=a[:,11]
        r=a[:,17:41];g=V['f']/1.5;see=(r[:,9]>=40)&(r[:,13]>=20);be=np.where(see,np.arctan((r[:,10]-320)/g),np.nan);be=sm(be,3);D=med(np.where(see&ok,a[:,14],np.nan),7);D[(D>12)|(D<.4)]=np.nan;D=sm(D,5);dV=med(np.where(see&ok,a[:,15],np.nan),5)
        us=R*np.sin(be)+F*np.cos(be);ut=R*np.cos(be)-F*np.sin(be);dD=np.full(n,np.nan);dD[4:-4]=(D[8:]-D[:-8])/(8/30);dD=sm(dD,5);uo=-dD-us;L=np.linspace(0,1,2)
        # own health
        dm=[]
        if H is not None:
            k=np.flatnonzero(abs(H['seg'][:,0]-a[0,0])<.05)
            if len(k):
                o=int(H['seg'][:k[0],1].sum());m=int(H['seg'][k[0],1]);hp=H['hp'][o:o+m].astype(int);gd=np.where(H['goldc'][o:o+m]>.3,H['gold'][o:o+m],0).astype(int);good=(hp>=0)&(H['hpc'][o:o+m]>.35);tot=np.where(good,hp+gd,-99);q=1
                while q<m-1:
                    if tot[q]>=0 and tot[q-1]>=0 and tot[q]<tot[q-1]:
                        e=q
                        while e+1<m and e-q<2 and 0<=tot[e+1]<tot[e]: e+=1
                        if tot[e]>=0: dm.append((q*3,tot[q-1]-tot[e]))
                        q=e+1
                    else: q+=1
        kb=np.zeros(n,bool)
        for q,_ in dm: kb[max(0,q-4):q+12]=1       # pushed by a hit: not his own step
        near=np.isfinite(us)&np.isfinite(D)&(D<8);V['sec']+=n/30;V['seen']+=near.sum()/30
        for c,(u,w,m) in (('move',(us,ut,near&~kb)),('opp',(uo,None,near&np.isfinite(uo)))):
            V[c]['n']+=int(m.sum());V[c]['in']+=int((u[m]>1.5).sum());V[c]['out']+=int((u[m]<-1.5).sum())
        for d0,d1 in ((0,2),(2,3),(3,4.5),(4.5,8)): V['band'][str(d0)]+=int((near&(D>=d0)&(D<d1)).sum())
        for u,key,m in ((us,'ret',near&~kb),(uo,'oret',near)):
            for s,e in runs(m&(u<-1.2),6):
                if e-s<6: continue
                w=np.where(u[s:e]<0,u[s:e],0);L_=float(-np.nansum(w)/30);o2=(uo if key=='ret' else us)[s:e];V[key].append((round(L_,2),round((e-s)/30,2),round(float(np.nanmean(o2)),2)))
        # what a hit looks like: ours (he turns red) and theirs (health drops)
        dot=a[:,43]
        for jj,q in z['ht']:
            if jj!=j: continue
            q=int(q);w=slice(max(0,q-3),q+1);fy=np.nanmean(vy[w]);yy=float(np.nanmedian(y[w]));d=np.nanmedian(D[max(0,q-5):q+1]);v=np.nanmedian(dV[max(0,q-4):q+1]);sp=np.nanmedian(np.hypot(R,F)[max(0,q-6):q+1])
            if not np.isfinite(fy) or not np.isfinite(d): continue
            hearts=np.nanmean(dot[q+1:q+8])-np.nanmean(dot[max(0,q-6):q]);gap=max(0,d-.3);up=1.62+yy;lo,hi=yy+v,yy+v+1.8;vg=max(0,lo-up,up-hi);V['hits'].append([round(float(x),2) for x in (d,v,np.hypot(gap,vg),yy,fy,sp,hearts,np.nanmean(us[max(0,q-5):q+1]))])
        ho=y+dV;vo=np.full(n,np.nan);vo[2:-2]=(ho[4:]-ho[:-4])/(4/30)
        for q,x in dm:
            w=slice(max(0,q-5),q+1);d=np.nanmedian(D[w]);h=np.nanmedian(ho[w]);v=np.nanmedian(vo[w])
            V['taken'].append([int(x)]+[None if not np.isfinite(u) else round(float(u),2) for u in (d,h,v)])
    return V
if __name__=='__main__':
    from concurrent.futures import ProcessPoolExecutor
    I=[os.path.basename(f)[:-4] for f in glob.glob('hqrows/*.npz')]
    with ProcessPoolExecutor(4) as ex: VV=list(ex.map(video,I))
    json.dump(VV,open('hqan.json','w'));K=collections.defaultdict(list)
    for v in VV: K[v['kit']].append(v)
    pc=lambda v,q:np.nan if not len(v) else np.percentile(v,q)
    print('kit        vids  min | own away% toward% | opp away% toward% | own retreats/min  median  p95  >3/min >6/min  he follows% | time <2 2-3 3-4.5 4.5-8 | strength% ')
    for k,v in sorted(K.items()):
        mi=sum(x['seen'] for x in v)/60;mv=sum((x['move'] for x in v),collections.Counter());op=sum((x['opp'] for x in v),collections.Counter());r=np.array([y for x in v for y in x['ret']] or np.zeros((0,3)));bd=sum((x['band'] for x in v),collections.Counter());T=sum(bd.values()) or 1
        print(f"{k:10} {len(v):4} {mi:5.1f} | {100*mv['out']/max(1,mv['n']):5.0f} {100*mv['in']/max(1,mv['n']):5.0f} | {100*op['out']/max(1,op['n']):5.0f} {100*op['in']/max(1,op['n']):5.0f} | {len(r)/mi:6.1f} {pc(r[:,0],50):6.1f} {pc(r[:,0],95):5.1f} {(r[:,0]>3).sum()/mi:6.2f} {(r[:,0]>6).sum()/mi:6.2f} {100*np.mean(r[:,2]>1.2):6.0f} | "+' '.join(f"{100*bd[q]/T:3.0f}" for q in ('0','2','3','4.5'))+f" | {100*np.mean([x['strength']>.8 for x in v]):3.0f}")
    h=np.array([y for v in VV for y in v['hits']]);print('own hits',len(h));fall=(h[:,3]>.12)&(h[:,4]<-.5);rise=(h[:,3]>.05)&(h[:,4]>.8);gr=~fall&~rise;sp=h[:,5]
    for nm,m in (('falling slow',fall&(sp<5.2)),('falling fast',fall&(sp>=5.2)),('rising',rise),('ground',gr)): print(f'  {nm:13} n {m.sum():4} hearts median {np.nanmedian(h[m,6]):.2f} mean(clipped) {np.nanmean(np.clip(h[m,6],-5,30)):.2f} | Dh {np.nanmedian(h[m,0]):.2f} straight {np.nanmedian(h[m,2]):.2f} dV {np.nanmedian(h[m,1]):.2f}')
    t=np.array([[np.nan if u is None else u for u in y] for v in VV for y in v['taken']],float);c=np.isfinite(t).all(1)&(t[:,1]<4.2);t=t[c];f=(t[:,2]>.25)&(t[:,3]<-.8);u=(t[:,2]>.15)&(t[:,3]>.8);print('hits taken with him near',len(t));
    for nm,m in (('he falls',f),('he rises',u),('he is on the ground',~f&~u&(t[:,2]<.4))): print(f'  {nm:20} n {m.sum():4} health lost mean {t[m,0].mean():.2f} median {np.median(t[m,0]):.0f} share>=4 {100*np.mean(t[m,0]>=4):.0f}%  Dh {np.median(t[m,1]):.2f}')
