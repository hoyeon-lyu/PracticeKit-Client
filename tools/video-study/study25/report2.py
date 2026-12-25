"""report2.py <b.pkl> : tables a kit from the sums of behave.py. Sums over videos; ranges are the middle 95% of 300 draws of whole videos."""
import pickle,sys,collections,numpy as np
R=[r for r in pickle.load(open(sys.argv[1],'rb')) if not r.get('bad')];ORD='sword axe uhc pot nethpot debuff smp diamondsmp mace spear crystal cart creeper trident bow'.split()
NAME={'--':'빈손','sw':'검','ax':'도끼','mc':'메이스','sp':'창','tr':'삼지창','bw':'활','cb':'쇠뇌','ar':'화살','sh':'방패','to':'토템','ga':'황금사과','gh':'금머리','pe':'진주','wc':'바람충전','el':'겉날개','cr':'크리스털','ob':'흑요석','an':'정박기','gs':'발광석','pi':'곡괭이','xp':'경험치병','po':'회복물약','p2':'다른물약','fo':'음식','lb':'용암','wb':'물','bb':'빈양동이','co':'거미줄','pl':'블록','tn':'TNT','mt':'TNT카트','ra':'레일','fs':'라이터','eg':'크리퍼알','hd':'갑옷','fw':'폭죽','?':'?'}
ST=['1.5칸 안','1.5-3칸 접근','1.5-3칸 유지','1.5-3칸 이탈','3-4.5칸 접근','3-4.5칸 유지','3-4.5칸 이탈','4.5칸 밖 접근','4.5칸 밖 유지','4.5칸 밖 이탈','상대 안 보임','먹기','물약','블록·거미줄·진주 등','활·쇠뇌'];G3=['1.5칸 안','근접(1.5-3)','경계(3-4.5)','멀리(4.5+)','안 보임','먹기','물약','도구','활']
Q=lambda v,p:float(np.nanpercentile(v,p)) if len(v) and np.isfinite(v).any() else float('nan')
class K:
    def __init__(s,L): s.L=L;s.S=collections.Counter();[s.S.update(r['S']) for r in L];s.rng=np.random.default_rng(0).integers(0,len(L),(300,len(L)))
    def __getitem__(s,k): return float(s.S.get(k,0))
    def ls(s,k): return np.array([x for r in s.L for x in r['L'].get(k,[])],float)
    def ci(s,a,b,m=1): x=np.array([sum(float(r['S'].get(k,0)) for k in a) for r in s.L]);y=np.array([sum(float(r['S'].get(k,0)) for k in b) for r in s.L]);v=m*x[s.rng].sum(1)/np.maximum(y[s.rng].sum(1),1e-9);return m*x.sum()/max(y.sum(),1e-9),*np.percentile(v,[2.5,97.5])
f=lambda x,d=1:'-' if x!=x else f'{x:.{d}f}';c3=lambda t,d=1:f'{t[0]:.{d}f}[{t[1]:.{d}f},{t[2]:.{d}f}]'
def show(nm,L):
    k=K(L);M=k['sec']/60;print(f"\n######## {nm}  영상 {len(L)}  체력 읽힌 시간 {M:.0f}분  받은 타격 {k['dn']:.0f}  준 타격 표시 {k['mk']:.0f}")
    ds=k.ls('dsize');dg=k.ls('dgap');print('받는 피해: 분당 타격',c3(k.ci(['dn'],['sec'],60)),'분당 체력',c3(k.ci(['dhp'],['sec'],60)),'한 번에 중앙',Q(ds,50),'90%',Q(ds,90),'| 다음 타격까지 s 25/50/75',f(Q(dg,25)),f(Q(dg,50)),f(Q(dg,75)),'| 체력 0에서 다시 시작',int(k['death']),'| 장면 전환/분',f(k['cuts']/M))
    print('체력대 시간 1-6/7-12/13-19/20:',' '.join(f"{100*k[f'hb{i}']/k['sec']:.0f}%" for i in range(4)),'| 거리 중앙',' '.join(f(np.nanmedian(k.ls(f'hd{i}')),2) for i in range(4)),'| 준 타격 표시/분',' '.join(f(k[f'mhb{i}']/max(1e-9,k[f'hb{i}'])*60) for i in range(4)),'| 잃는 체력/분',' '.join(f(k[f'dhb{i}']/max(1e-9,k[f'hb{i}'])*60,0) for i in range(4)))
    print('상태: 시간%  잃는체력/분  받은타격/분  준타격표시/분');
    for i in range(15):
        t=k[f'st{i}']
        if t>20: print(f"   {ST[i]:<18}{100*t/k['sec']:5.1f}%  {c3(k.ci([f'dst{i}'],[f'st{i}'],60),0):>16}  {k[f'dstn{i}']/t*60:5.1f}  {k[f'mst{i}']/t*60:5.1f}   | 체력대별 비중 "+' '.join(f"{100*k[f'hs{b}_{i}']/max(1e-9,k[f'hb{b}']):.0f}%" for b in range(4)))
    print('거리별 0.5칸: 시간% / 잃는체력분 / 준타격분:',' '.join(f"{i/2:.1f}:{100*k[f'd{i}']/k['sec']:.0f}%/{k[f'dd{i}']/max(1e-9,k[f'd{i}'])*60:.0f}/{k[f'md{i}']/max(1e-9,k[f'd{i}'])*60:.0f}" for i in range(2,12)))
    print('4칸 안에서 (잃는체력/분, 준타격/분):',' '.join(f"{n} {k['x_'+c]/max(1e-9,k['c_'+c])*60:.0f}/{k['m_'+c]/max(1e-9,k['c_'+c])*60:.1f}" for n,c in(('조준됨','on'),('조준벗어남','off'),('공중','air'),('땅','ground'),('다가감','in'),('거리유지','still'),('멀어짐','out'),('옆으로느림','sideslow'),('옆으로빠름','sidefast'))),'| 준 타격 중 0.3초 안에 나도 맞음',f(100*k['trade']/max(1,k['tradeN']),0)+'% (우연이면 '+f(100*k['tradeE']/max(1,k['tradeN']),0)+'%)')
    n=sum(k['r_'+r] for r in('heal','use','bow','away','none','in','out','stay'))
    print('맞은 뒤 0.2-0.8초 반응 (피해 2 이상, n=%d): 비율 | 1.5초 안 또 맞음 | 3초 동안 잃은 체력 | 준 타격 | 3초 뒤 체력 변화  (체력 6이하 비율)'%n)
    for r,l in(('in','다가감'),('stay','거리 유지'),('out','물러남'),('away','시야에서 놓침/등 돌림'),('heal','먹기·물약'),('use','도구'),('bow','활')):
        x=k['r_'+r]
        if x>=30: print(f"   {l:<12}{100*x/n:4.0f}%  {100*k['rn_'+r]/x:4.0f}%  {c3(k.ci(['rd_'+r],['r_'+r]))}  {k['rm_'+r]/x:.2f}  {k['rh_'+r]/x:+.1f}   | 체력대별 비율 {' '.join(f(100*k[f'r_{r}_{b}']/max(1,k[f'rb_{b}']),0)+'%' for b in range(3))} | 대별 3초 잃은 체력 {' '.join(f(k[f'rd_{r}_{b}']/max(1,k[f'r_{r}_{b}'])) for b in range(3))}")
    cu=sorted(((a[3:],v) for a,v in k.S.items() if a.startswith('cn ') and v>=25),key=lambda z:-z[1])
    if cu: print('행동 전후 체력(추가 체력 포함), 행동한 순간 대비: -3s -2s -1s | +0.5 +1 +2 +3 +5s   [순간 체력]  앞뒤 2초 잃은 체력, 앞뒤 2초 준 타격')
    for a,v in cu:
        m=[k[f'cv{z} '+a]/v for z in range(9)];print(f"   {a:<14} n{v:<6.0f}"+' '.join(f'{x-m[3]:+.1f}' for x in m[:3])+' | '+' '.join(f'{x-m[3]:+.1f}' for x in m[4:])+f"  [{m[3]:.1f}]  {k['ce '+a]/v:.1f}→{k['cd '+a]/v:.1f}  {k['cb '+a]/v:.2f}→{k['cm '+a]/v:.2f}")
    n=sum(k[f'run{i}'] for i in range(1,6));tot=sum(k[f'runhp{i}'] for i in range(1,6))
    if n: print('연속으로 맞은 횟수(1.2초 간격):',' '.join(f"{i}{'+' if i==5 else ''}번 {100*k[f'run{i}']/n:.0f}% (잃은 체력의 {100*k[f'runhp{i}']/tot:.0f}%)" for i in range(1,6)))
    if k['gap']>=15: h=k.ls('gaphp');b=k.ls('gapback');print(f"황금사과 {k['gap']:.0f}개 (분당 {k['gap']/M:.2f}): 먹기 시작 체력 25/50/75 {Q(h,25):.0f}/{Q(h,50):.0f}/{Q(h,75):.0f}, 거리 {Q(k.ls('gapd'),50):.1f}, 먹는 동안 맞음 {100*k['gaphit']/k['gap']:.0f}% (평균 {k['gapdmg']/k['gap']:.1f}), 5초 뒤 체력 {k['gap5hp']/max(1,k['gap5']):+.1f}, 보조손으로 {100*k['gapoff']/k['gap']:.0f}%, 다시 때리기까지 {Q(b,50):.1f}s")
    if k['pop']>=10: print(f"토템 발동 {k['pop']:.0f}번 (분당 {k['pop']/M:.2f}): 3초 안 잃은 체력 {k['popdmg']/k['pop']:.1f}, 0.8초 뒤 물러남/등 돌림 {100*k['popst']/k['pop']:.0f}%, 3초 안에 먹기 {100*k['popheal']/k['pop']:.0f}%")
    if k['potN']>=20: h=k.ls('risehp0');u=k.ls('riseup');print(f"물약 회복 {k['potN']:.0f}번 (분당 {k['potN']/M:.1f}): 던질 때 체력 25/50/75 {Q(h,25):.0f}/{Q(h,50):.0f}/{Q(h,75):.0f}, 회복 {Q(u,50):.0f}, 거리 {Q(k.ls('potd'),50):.1f}, 멀어지며 {100*k['potout']/k['potN']:.0f}%, 상대 안 보며 {100*k['potblind']/k['potN']:.0f}%, 뒤 1.5초 잃은 체력 {k['potdmg']/k['potN']:.1f}")
    top=lambda p,n,g:', '.join(g(a[len(p):],v) for a,v in sorted(((a,v) for a,v in k.S.items() if a.startswith(p)),key=lambda z:-z[1])[:n]);qm=max(1e-9,k['q']/60)
    print('쓴 개수/분:',top('use ',9,lambda a,v:f'{NAME[a]} {v/qm:.1f}'),'| 다시 채움/분:',top('refill ',5,lambda a,v:f'{NAME[a]} {v/qm:.2f}'))
    print('칸의 변화/분:',top('slot ',12,lambda a,v:'→'.join(NAME[z] for z in a.split('>'))+f' {v/qm:.2f}'));print('보조손 변화/분:',top('off ',7,lambda a,v:'→'.join(NAME[z] for z in a.split('>'))+f' {v/qm:.2f}'))
    hh=[]
    for a in sorted((a for a in k.S if a.startswith('held ')),key=lambda a:-k[a])[:9]:
        a=a[5:];hh.append(f"{NAME[a]} "+'/'.join(f"{100*k[f'heldhb{b} '+a]/max(1e-9,k[f'hb{b}']):.0f}" for b in range(4)))
    print('든 물건 %, 체력대별(1-6/7-12/13-19/20):',', '.join(hh))
    print('든 물건마다 (들고 있는 동안+2초) 잃는 체력/분, 준 타격/분:',', '.join(f"{NAME[a[3:]]} {k['epd '+a[3:]]/k['ept '+a[3:]]*60:.0f}/{k['epm '+a[3:]]/k['ept '+a[3:]]*60:.0f} n{v:.0f}" for a,v in sorted(((a,v) for a,v in k.S.items() if a.startswith('ep ') and v>40),key=lambda z:-z[1])[:10]))
    sq=sorted(((a[4:],v) for a,v in k.S.items() if a.startswith('seq ')),key=lambda z:-z[1]);n=sum(v for _,v in sq)
    if n>200:
        print('이어지는 행동 (비율, 초, 체력 변화/번, 준 타격/번):',' | '.join(f"{'→'.join(G3[int(z)] for z in a.split('>'))} {100*v/n:.0f}% {k['tseq '+a]/v:.1f}s {k['hseq '+a]/v:+.1f} {k['mseq '+a]/v:.1f}" for a,v in sq[:8]))
        rs=[(k['hseq '+a]/v,a,v) for a,v in sq if v>=max(30,.004*n)];print('   체력이 가장 준 행동:',' | '.join(f"{'→'.join(G3[int(z)] for z in a.split('>'))} {x:+.1f} n{v:.0f}" for x,a,v in sorted(rs)[:4]),'\n   가장 는 행동:',' | '.join(f"{'→'.join(G3[int(z)] for z in a.split('>'))} {x:+.1f} n{v:.0f}" for x,a,v in sorted(rs)[::-1][:4]))
by=collections.defaultdict(list);[by[r['kit']].append(r) for r in R];print(len(R),'videos')
for k in ORD:
    if len(by[k])>=3: show(k,by[k])
show('검·도끼 7키트',[r for k in('sword','axe','uhc','pot','nethpot','smp','diamondsmp') for r in by[k]])
