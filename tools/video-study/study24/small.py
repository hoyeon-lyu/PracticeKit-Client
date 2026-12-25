import subprocess,itertools,os,sys,time,concurrent.futures as F
T0=time.time();os.makedirs('sm',exist_ok=True)
N={'axe':['axe pvp','axe kit','axe shield pvp'],'pot':['diamond pot','dpot','diapot pvp','pot pvp 1.21'],'creeper':['creeper pvp','creeper kit pvp'],'debuff':['debuff pvp','debuff kit subtiers','debuff pot 1.21'],'trident':['trident pvp','trident kit subtiers'],'bow':['bow pvp 1.21','bow kit subtiers'],'diamondsmp':['diamond smp','dsmp kit','dia smp pvp'],'spear':['spear mace pvp','spear pvp','spear elytra'],'cart':['cart pvp','minecart pvp']}
S=['HT1','HT2','HT3','LT1','LT2','LT3','tier 1','tier 2','tier 3','ht3 test','lt3 test','lt2 test','montage tier 2','montage tier 3','montage ht3','ft10 ht3','ft5 lt2','subtiers ht3','mctiers lt3','pvptiers ht3','rank 1']
J=[(k,f'{a} {s} minecraft') for k in N for a in N[k] for s in S]
def go(x):
    n,(k,q)=x;o=f'sm/{n}.tsv'
    if os.path.exists(o) or time.time()-T0>float(sys.argv[1]): return
    try:r=subprocess.run(['yt-dlp','-q','--flat-playlist','--no-warnings','--print','%(id)s\t%(duration)s\t%(view_count)s\t%(channel)s\t%(title)s','ytsearch100:'+q],capture_output=True,text=True,timeout=40)
    except subprocess.TimeoutExpired: return
    if 'not a bot' in r.stderr or '429' in r.stderr: print('STOP',r.stderr[:200]);os._exit(1)
    open(o+'.t','w').write(''.join(f'{k}\t{l}\n' for l in r.stdout.splitlines()));os.replace(o+'.t',o)
with F.ThreadPoolExecutor(6) as e:list(e.map(go,enumerate(J)))
print('searches',len(os.listdir('sm')),'of',len(J))
