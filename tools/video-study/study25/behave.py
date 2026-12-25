"""behave.py <out.pkl> [rows hudnum marks.json]: joins what the player does (rows, 30 a second), what the hotbar shows and the health (hudnum, 10 a second).
Every video gives sums; kits.py-like tables come from report2.py. Times in ticks of 0.1 s."""
import glob,gzip,json,os,pickle,sys,warnings,collections,numpy as np
from concurrent.futures import ProcessPoolExecutor
warnings.filterwarnings('ignore')
C='-- sw ax mc sp tr bw cb ar sh to ga gh pe wc el cr ob an gs pi xp po p2 fo lb wb bb co pl tn mt ra fs eg hd xx fw'.split();IX={c:i for i,c in enumerate(C)}
UTIL={'pl','co','wb','lb','bb','ob','cr','an','gs','mt','ra','tn','eg','fs','wc','pe','xp','el','fw','pi'};RANGED={'bw','cb','ar'};WEAP={'sw','ax','mc','sp','tr'};EAT={'ga','gh','fo'}
ST=['in <1.5','close 1.5-3 in','close 1.5-3 stay','close 1.5-3 out','edge 3-4.5 in','edge 3-4.5 stay','edge 3-4.5 out','far >4.5 in','far >4.5 stay','far >4.5 out','not in view','eating','potion','block/web/water/pearl..','bow']
BAND=lambda h:0 if h<=6 else 1 if h<=12 else 2 if h<20 else 3
def smooth(v,k=1):
    o=np.full(len(v),np.nan);w=np.lib.stride_tricks.sliding_window_view(np.pad(v,k,constant_values=np.nan),2*k+1);return np.nanmedian(w,1)
def video(a):
    i,RD,HD,M=a;d=np.load(f'{HD}/{i}.npz');b=gzip.open(f'{RD}/{i}.gz').read();k=b.index(b'\n');h=json.loads(b[:k]);n=[x[1] for x in h['seg']];R=np.frombuffer(b[k+1:k+1+sum(n)*48],np.int16).reshape(-1,24).astype(float)
    S=collections.Counter();L=collections.defaultdict(list);out=dict(id=i,kit=h['kit'],S=S,L=L);hp0=d['hp'].astype(int);hc=d['hpc'].astype(float);good=(hp0>=0)&(hc>.35);out['read']=float(good.mean())
    if good.mean()<.5 or len(d['g'])>5 and d['g'][5]<.5: out['bad']='health not readable';return out
    o=p=0
    for si,((s0,m),q) in enumerate(zip(d['seg'],n)):
        m=int(m);T=min(m,q//3);r=R[o:o+q];o+=q;sl=slice(p,p+T);ts=np.arange(T);p5=p;p+=m
        if T<60: continue
        hp=hp0[sl].copy();gd=d['gold'][sl].astype(int).copy();ok=good[sl];gd[d['goldc'][sl]<.3]=0;c=r[np.minimum(ts*3,q-1)]
        see=(c[:,9]>=40)&(c[:,13]>=14);D=np.where(see,328/np.maximum(c[:,13],1)-.3,np.nan);D=smooth(D)
        # the detector loses the opponent for a moment, mostly at a hit: the last sight counts for half a second
        idx=np.where(np.isnan(D),-1,ts);idx=np.maximum.accumulate(idx);fill=np.isnan(D)&(idx>=0)&(ts-idx<=5);D=np.where(fill,D[np.maximum(idx,0)],D);br=np.degrees(np.arctan((c[:,10]-320)/175));aim=np.where(see,abs(br),np.nan);on=see&(abs(c[:,10]-320)<=c[:,12]/2)&(abs(c[:,11]-180)<=c[:,13]/2);on=np.where(fill,on[np.maximum(idx,0)],on)
        clo=np.full(T,np.nan);clo[2:-2]=-(D[4:]-D[:-4])/.4
        yaw=np.add.reduceat(np.where(r[:,3]>=6,r[:,1]/100,0),np.arange(0,q,3))[:T];W=np.cumsum(yaw)+br;side=np.full(T,np.nan);side[2:-2]=np.radians(abs(W[4:]-W[:-4]))/.4*np.maximum(.5,D[2:-2]+.3);side[~(np.roll(see,2)&np.roll(see,-2))]=np.nan
        fr=np.minimum((p5+ts)//5,len(d['item'])-1);it=d['item'][fr];ic=d['itemc'][fr];sn=d['slot'][sl].astype(int).copy();old=c[:,5].astype(int);sn=np.where(sn>=0,sn,old)
        for t in range(1,T):
            if sn[t]<0: sn[t]=sn[t-1]
        held=np.array(['?' if x<0 or ic[t,x+1]<.55 else C[it[t,x+1]] for t,x in enumerate(sn)])
        # ---- cuts in the film: one picture where the middle and the upper part both change far more than in the pictures around it
        pt=np.sqrt(np.maximum(r[:,7],0)*np.maximum(r[:,8],0));pp=np.pad(pt,2,'edge');nbh=np.maximum.reduce([pp[:-4],pp[1:-3],pp[3:-1],pp[4:]]);cf=(pt>=220)&(pt>=1.8*np.maximum(nbh,20));cf[:3]=0;ct=np.zeros(T,bool);ct[np.minimum(np.flatnonzero(cf)//3,T-1)]=1
        # and a hotbar that is another one from one look to the next (three slots or more)
        for w2 in range(p5//5+2,min((p5+T)//5,len(d['item']))-1):
            g2=(d['itemc'][w2-1]>.75)&(d['itemc'][w2]>.75)&(d['countc'][w2-1]>.8)&(d['countc'][w2]>.8);df=((d['item'][w2-1]!=d['item'][w2])|((d['count'][w2-1]!=d['count'][w2])&(abs(d['count'][w2-1].astype(int)-d['count'][w2])>3)))&g2
            if df.sum()>=3 and ((d['item'][w2]==d['item'][w2+1])|~g2).all(): ct[np.clip(w2*5-p5-3,0,T-1):np.clip(w2*5-p5+1,0,T)]=1
        S['cuts']+=int((np.diff(ct.astype(int))>0).sum());cs=np.cumsum(np.r_[0,np.diff(ct.astype(int))>0]);near=np.convolve(ct,np.ones(5),'same')>0
        # ---- health events
        ok=ok&~near;tot=np.where(ok,hp+gd,-99);dmg=[];rise=[];gap=[];pop=[];res=[]
        t=1
        while t<T:
            if tot[t]<-9 or tot[t-1]<-9: t+=1;continue
            if tot[t]<tot[t-1]:
                a0=tot[t-1];h0=hp[t-1];e=t
                while e+1<T and e-t<2 and -9<tot[e+1]<tot[e]: e+=1
                if not(hp[e]==h0 and gd[e]==0 and gd[t-1]<=1): dmg.append((t,a0-tot[e],h0+gd[t-1],tot[e]))
                t=e+1;continue
            if hp[t]>hp[t-1]:
                h0=hp[t-1];g0=gd[t-1];e=t
                while e+1<T and e-t<2 and ok[e+1] and hp[e+1]>hp[e]: e+=1
                up=hp[e]-h0
                if up>=3: rise.append((t,up,h0,g0,int(gd[min(T-1,e+5)])))
                t=e+1;continue
            t+=1
        for t in range(2,T-3):   # golden hearts appear: an apple eaten, or a totem
            if ok[t] and gd[t]-gd[t-1]>=2 and (gd[t:t+3]>=gd[t]-1).all() and gd[t]>=3:
                (pop if gd[t]>=6 and gd[t]<12 and hp[t-3:t+2][hp[t-3:t+2]>=0].min(initial=99)<=6 else gap).append((t,int(gd[t]),int(hp[max(0,t-16)]),int(hp[t])))
        dead=np.zeros(T,bool)
        for t,u,h0,g0,g1 in list(rise):
            if h0<=0 or u>=12 and hp[min(T-1,t+2)]==20 and not any(abs(t-x[0])<8 for x in gap+pop): res.append(t);dead[max(0,t-3):t+4]=1   # from nothing to full: a new round
        rise=[x for x in rise if x[0] not in res]
        # ---- state of every tick
        E=np.zeros(T,bool);Pt=np.zeros(T,bool)
        for t,g,_,_ in gap: E[max(0,t-16):t+1]=1
        run=0
        for t in range(T):
            run=run+1 if held[t] in EAT else 0
            if run>=7: E[t-6:t+1]=1
        potk=h['kit'] in('pot','nethpot','debuff')
        for t,u,h0,g0,g1 in rise:
            if potk and not any(abs(t-x[0])<4 for x in pop): Pt[max(0,t-6):t+2]=1
        seen=~np.isnan(D)
        z=np.where(clo>1.5,0,np.where(clo<-1.5,2,1));z=np.where(np.isnan(clo),1,z);base=np.select([D<1.5,D<3,D<4.5,D>=4.5],[0,1+z,4+z,7+z],-1);st=np.where(~np.isnan(D),base,10)
        st[[x in UTIL for x in held]]=13;st[[x in RANGED for x in held]]=14;st[[x=='po' or x=='p2' for x in held]]=12;st[Pt]=12;st[E]=11
        live=ok&~dead&(hp>0)
        J=np.zeros(T,bool)
        for a1,l in M['own']:
            u=int(round((a1-s0)*10))
            if 0<=u<T: J[u:u+max(1,int(round(l*10)))]=1
        H=[int(round(t*10)) for t in (M['h'][si] if si<len(M['h']) else [])]
        lag=lambda v,t,k=2:v[max(0,t-k)]
        big=[x for x in dmg if live[x[0]-1]];S['sec']+=live.sum()/10;S['fights']+=1
        for x in range(15): S[f'st{x}']+=((st==x)&live).sum()/10
        hb=np.array([BAND(x) for x in np.maximum(hp,0)])
        for x in range(4): S[f'hb{x}']+=((hb==x)&live).sum()/10
        for x in range(4):
            for y in range(15): S[f'hs{x}_{y}']+=((hb==x)&(st==y)&live).sum()/10
            v=D[(hb==x)&live&see];L[f'hd{x}'].append((np.nanmedian(v) if len(v)>15 else np.nan))
        dist=np.where(np.isnan(D),-1,np.minimum((np.nan_to_num(D)/.5).astype(int),13));cond={'on':on,'off':seen&~on,'air':J&seen,'ground':~J&seen,'in':clo>1.5,'still':abs(clo)<=1.5,'out':clo<-1.5,'sideslow':side<1,'sidefast':side>2.5}
        for x in range(14): S[f'd{x}']+=((dist==x)&live).sum()/10
        for k2,v in cond.items(): S['c_'+k2]+=(v&live&(D<4)).sum()/10
        for hh in H:
            if not 0<=hh<T or not live[hh]: continue
            S['mk']+=1;S[f'mst{lag(st,hh)}']+=1;S[f'md{lag(dist,hh,1)}']+=1;S[f'mhb{hb[hh]}']+=1
            for k2,v in cond.items(): S['m_'+k2]+=lag(v&(D<4),hh,1)
            S['trade']+=any(abs(x[0]-hh)<=3 for x in big);S['tradeN']+=1
        DT=[x[0] for x in big];Hs=np.array(H)
        S['tradeE']+=len([1 for hh in H if 0<=hh<T and live[hh]])*(1-np.exp(-len(big)/max(1,live.sum())*7))
        for w,(t,sz,h0,h1) in enumerate(big):
            S['dn']+=1;S['dhp']+=sz;S[f'dst{lag(st,t)}']+=sz;S[f'dstn{lag(st,t)}']+=1;S[f'dd{lag(dist,t)}']+=sz;S[f'dhb{hb[t-1]}']+=sz;L['dsize'].append(sz)
            for k2,v in cond.items(): S['x_'+k2]+=sz*lag(v&(D<4),t)
            if w and cs[t]==cs[DT[w-1]]: L['dgap'].append((t-DT[w-1])/10)
            # what follows: the reaction over 0.2-0.8 s, then 3 s
            if sz>=2 and t+38<T and cs[t]==cs[t+38] and live[t:t+38].mean()>.8:
                f=st[t+2:t+9];v=clo[t+2:t+9];re='heal' if np.isin(f,(11,12)).mean()>.4 else 'use' if (f==13).mean()>.4 else 'bow' if (f==14).mean()>.4 else 'away' if (f==10).mean()>.5 else 'none' if np.isnan(v).mean()>.6 else 'in' if np.nanmean(v)>1.2 else 'out' if np.nanmean(v)<-1.2 else 'stay'
                b2=0 if h1<=6 else 1 if h1<=12 else 2;nx=[x for x in big if t+8<x[0]<=t+38]
                for key in(re,f'{re}_{b2}'): S['r_'+key]+=1;S['rd_'+key]+=sum(x[1] for x in nx);S['rn_'+key]+=any(x[0]<=t+15 for x in nx) or any(t<x[0]<=t+15 for x in big);S['rm_'+key]+=int(((Hs>t+8)&(Hs<=t+38)).sum()) if len(Hs) else 0;S['rh_'+key]+=hp[t+38-1]+gd[t+38-1]-h1
                S[f'rb_{b2}']+=1
        # rows of hits taken: next one within 1.2 s
        w=0
        while w<len(big):
            e=w
            while e+1<len(big) and big[e+1][0]-big[e][0]<=12 and cs[big[e+1][0]]==cs[big[e][0]]: e+=1
            l=min(5,e-w+1);S[f'run{l}']+=1;S[f'runhp{l}']+=sum(x[1] for x in big[w:e+1]);w=e+1
        # apples
        for t,g,hs,he in gap:
            a1=t-16
            if a1<0 or cs[a1]!=cs[t] or not live[a1:t].mean()>.8: continue
            S['gap']+=1;S['gap_ench']+=g>=14;L['gaphp'].append(hp[a1]);L['gapd'].append(D[a1:a1+4][~np.isnan(D[a1:a1+4])].mean() if (~np.isnan(D[a1:a1+4])).any() else np.nan);S['gapdmg']+=sum(x[1] for x in big if a1<=x[0]<=t);S['gaphit']+=any(a1<=x[0]<=t for x in big);S['gapoff']+=not any(x in EAT for x in held[max(0,t-10):t])
            if t+50<T and ok[t+50] and cs[t]==cs[t+50]: S['gap5']+=1;S['gap5hp']+=hp[t+50]-hp[a1];S['gap5tot']+=hp[t+50]+gd[t+50]-hp[a1]-gd[a1]
            nx=[x for x in H if t<x<T and cs[x]==cs[t]];L['gapback'].append((nx[0]-t)/10 if nx else np.nan)
        for t,g,hs,he in pop:
            S['pop']+=1;nx=[x for x in big if t<x[0]<=t+30];S['popdmg']+=sum(x[1] for x in nx);S['popst']+=int(st[min(T-1,t+8)] in(3,6,9,10));S['popheal']+=int(np.isin(st[t:t+30],(11,)).any())
        for t,u,h0,g0,g1 in rise:
            if any(abs(t-x[0])<4 for x in pop): continue
            S['rise']+=1;S['risehp']+=u;L['risehp0'].append(h0);L['riseup'].append(u)
            if potk:
                a1=max(0,t-6);S['potdmg']+=sum(x[1] for x in big if t<x[0]<=t+15);L['potd'].append(D[a1]);S['potN']+=1;S['potout']+=int(clo[a1]<-1.5) if clo[a1]==clo[a1] else 0;S['potblind']+=int(not seen[a1])
        S['death']+=len([t for t in res if not near[max(0,t-3):t+4].any()])
        def curve(nm,t):
            if t<30 or t+50>=T or cs[t-30]!=cs[t+50] or not live[t]: return
            v=tot[[t-30,t-20,t-10,t,t+5,t+10,t+20,t+30,t+50]]
            if (v<-9).any(): return
            S['cn '+nm]+=1;h2=hp[t]
            for z2,x in enumerate(v): S[f'cv{z2} '+nm]+=x
            S['cm '+nm]+=int(((Hs>t)&(Hs<=t+20)).sum()) if len(Hs) else 0;S['cd '+nm]+=sum(x[1] for x in big if t<x[0]<=t+20);S['cb '+nm]+=int(((Hs>t-20)&(Hs<=t)).sum()) if len(Hs) else 0;S['ce '+nm]+=sum(x[1] for x in big if t-20<x[0]<=t)
        for hh in H: 0<=hh<T and curve('준 타격',hh)
        for x in big: curve('맞음 1-2' if x[1]<=2 else '맞음 3-5' if x[1]<=5 else '맞음 6+',x[0])
        for t,g,_,_ in gap: curve('사과 먹기 시작',max(0,t-16))
        for t,g,_,_ in pop: curve('토템 발동',t)
        for t,u,h0,g0,g1 in rise:
            if potk and not any(abs(t-x[0])<4 for x in pop): curve('회복물약',t-1)
        Z=np.nan_to_num(D,nan=9.)
        for t in range(4,T-1):
            if Z[t]<=3<Z[t-1] and (Z[t-4:t]>3).all() and Z[t-4]<8: curve('3칸 안으로 들어감',t)
            if Z[t]>=3>Z[t-1] and (Z[t-4:t]<3).all(): curve('3칸 밖으로 나감',t)
        for a1 in np.flatnonzero(J[1:]&~J[:-1])+1: curve('점프',a1)
        for x,nm in(('sh','방패 듦'),('pe','진주 듦'),('wc','바람충전 듦'),('co','거미줄 듦'),('wb','물 듦'),('lb','용암 듦'),('mc','메이스 듦'),('ax','도끼 듦'),('sp','창 듦'),('cr','크리스털 듦'),('an','정박기 듦'),('mt','TNT카트 듦'),('bw','활 듦'),('cb','쇠뇌 듦'),('to','토템 듦'),('el','겉날개 듦')):
            k5=held==x
            for t in np.flatnonzero(k5[1:]&~k5[:-1])+1: curve(nm,t)
        # ---- things in the hotbar, twice a second
        q5=np.arange(p5//5+(p5%5>0),min((p5+T)//5,len(d['item'])));I=d['item'][q5];IC=d['itemc'][q5].astype(float);N=d['count'][q5].astype(int);NC=d['countc'][q5].astype(float);S['q']+=len(q5)/2
        qs=cs[np.clip(q5*5-p5,0,T-1)]
        def levels(v,okk):
            o=[]
            for w2 in np.flatnonzero(okk):
                if o and o[-1][0]==v[w2] and o[-1][3]==qs[w2] and w2-o[-1][2]<=4: o[-1][2]=w2;o[-1][1]+=1
                else: o.append([v[w2],1,w2,qs[w2]])
            return [x for x in o if x[1]>=3]
        for k2 in range(11):
            side2=k2 in(0,10);a2=[C[x] if y>.7 else '?' for x,y in zip(I[:,k2],IC[:,k2])];y=levels(a2,IC[:,k2]>.7)
            for u,v in zip(y[:-1],y[1:]):
                if u[3]==v[3] and u[0]!=v[0]: S[('off ' if side2 else 'slot ')+u[0]+'>'+v[0]]+=1
            y=levels(list(zip(a2,N[:,k2])),(IC[:,k2]>.7)&(NC[:,k2]>.75)&(N[:,k2]>0))
            for u,v in zip(y[:-1],y[1:]):
                if u[3]==v[3] and u[0][0]==v[0][0] and u[0][1]!=v[0][1]:
                    e2=u[0][1]-v[0][1];x=u[0][0]
                    if 0<e2<=16: S['use '+x]+=e2;S['usen '+x]+=1
                    elif e2<0: S['refill '+x]+=1;S['refilln '+x]-=e2
            if side2:
                for x in a2: S['offt '+x]+=.5
        for x in set(held): S['held '+x]+=((held==x)&live).sum()/10
        for b2 in range(4):
            for x in set(held[(hb==b2)&live]): S[f'heldhb{b2} '+x]+=((held==x)&(hb==b2)&live).sum()/10
        # one thing in the hand after the other, with what the health does until 2 s after
        ch=np.flatnonzero(held[1:]!=held[:-1])+1;ch=np.r_[0,ch,T]
        for a1,e1 in zip(ch[:-1],ch[1:]):
            x=held[a1]
            if x=='?' or e1-a1<2 or e1+20>=T or cs[a1]!=cs[e1+19] or not(live[a1:e1+20].mean()>.8): continue
            S['ep '+x]+=1;S['epd '+x]+=sum(v[1] for v in big if a1<=v[0]<e1+20);S['epm '+x]+=int(((Hs>=a1)&(Hs<e1+20)).sum()) if len(Hs) else 0;S['ept '+x]+=(e1+20-a1)/10
        # ---- one state after the other (runs of 0.3 s and more)
        z=[];w=0
        while w<T:
            e=w
            while e+1<T and st[e+1]==st[w] and cs[e+1]==cs[w]: e+=1
            if e-w>=2 and st[w]>=0 and live[w]: z.append((st[w],w,e))
            w=e+1
        G=[0,1,1,1,2,2,2,3,3,3,4,5,6,7,8];y=[]
        for x in z:
            if not y or G[x[0]]!=y[-1][0]: y.append([G[x[0]],x[1],x[2]])
            else: y[-1][2]=x[2]
        for u in range(len(y)-2):
            if cs[y[u][1]]!=cs[y[u+2][2]]: continue
            k3='seq '+'>'.join(str(v[0]) for v in y[u:u+3]);S[k3]+=1;S['h'+k3]+=tot[y[u+2][2]]-tot[y[u][1]] if min(tot[y[u+2][2]],tot[y[u][1]])>-9 else 0;S['m'+k3]+=int(((Hs>=y[u][1])&(Hs<=y[u+2][2])).sum()) if len(Hs) else 0;S['t'+k3]+=(y[u+2][2]-y[u][1])/10
    return out
def safe(a):
    try: return video(a)
    except Exception as x: return dict(id=a[0],kit='?',bad=repr(x)[:80],S={},L={},read=0)
if __name__=='__main__':
    RD,HD,MF=(sys.argv[2:5]+['rows','hudnum','marks.json'][len(sys.argv[2:5]):]);M=json.load(open(MF));I=[os.path.basename(f)[:-4] for f in sorted(glob.glob(HD+'/*.npz')) if '.t.' not in f];I=[i for i in I if i in M]
    with ProcessPoolExecutor(4) as e: R=list(e.map(safe,[(i,RD,HD,M[i]) for i in I],chunksize=8))
    pickle.dump(R,open(sys.argv[1],'wb'));print(len(R),'videos;',collections.Counter(r.get('bad','ok') for r in R).most_common(8))
