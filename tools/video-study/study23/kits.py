"""Which kit a title is about, and what is no PvP video. Used by pick.py (everything before R=); run alone it was the first selection."""
import re,collections
I=re.I
KW={'sword':r'\bsword','axe':r'\baxe|shield (pvp|stun|guide)','mace':r'\bmace','spear':r'\bspear|\blunge','crystal':r'crystal|cpvp|\banchor|vanilla (pvp|tier)','cart':r'\bcart|minecart|\bkart','uhc':r'\buhc',
'pot':r'\b(dia(mond)?[ -]?)?pots?\b|potpvp','nethpot':r'neth(erite)?[ -]?(pot|op)|\bnpot|nethop','smp':r'\bsmp\b.*(kit|tier|pvp|ht\d|lt\d|ft|duel|fight|montage|guide)|(kit|tier|ht\d|lt\d|ft|neth).*\bsmp\b','diamondsmp':r'dia(mond)?[ -]?smp|\bdsmp','bow':r'\bbow\b','creeper':r'creeper','debuff':r'(?<!no )(?<!no)\bdebuff','trident':r'\btrident|riptide'}
PV=re.compile(r'pvp|\bh?l?t[1-5]\b|\btier|\bft ?\d|\bduel|\bvs\b|montage|1v1|ranked|mctiers|subtiers|combo|kit|fight',I)
NO=re.compile(r'1\.8|1\.7|bed ?wars|sky ?wars|hypixel|bedrock|mcpe|pocket|\bpe\b|mobile|zeqa|hive|animation|roblox|blox|fortnite|texture ?pack|resource ?pack|\bmod\b|mods\b|client|hack|cheat|macro|autoclick|farm|build|craft(ing)? a|datapack|data pack|plugin|command|speedrun|survival series|cosplay|irl|real life|lego|mutant|titan|noob vs|1000 |10,?000|zombie|dragon|enchantment|enchanting|best enchant|map download|world download|server ip|trailer|song|music video|gta|valorant|terraria|\bbuhc\b|badlion|lunar|minemen|sumo|boxing|combo fly|1\.5\.2|kohi|potpvp|no ?debuff|pixel gun|among us|addon|add-on|seed|mob battle|vs warden|vs wither|vs every mob|vs all mobs|ender ?dragon|animals?\b|statue|house|base tour|trap|secret|glitch|dupe',I)
R=collections.OrderedDict()
for l in open('all.tsv',errors='ignore'):
    p=l.rstrip('\n').split('\t')
    if len(p)<6: continue
    k,i,d,v,ch,t=p[0],p[1],p[2],p[3],p[4],'\t'.join(p[5:])
    try:d=float(d)
    except: continue
    e=R.setdefault(i,dict(q=collections.Counter(),d=d,v=int(float(v)) if v.replace('.','').isdigit() else 0,ch=ch,t=t)); e['q'][k]+=1
done=set(open('done.txt').read().split()) if __import__('os').path.exists('done.txt') else set()
out=collections.defaultdict(list)
for i,e in R.items():
    if not 45<=e['d']<=1500 or i in done: continue
    t=e['t']
    if NO.search(t): continue
    hit=[k for k in KW if re.search(KW[k],t,I)]
    if 'nethpot' in hit and 'pot' in hit: hit.remove('pot')
    if 'diamondsmp' in hit and 'smp' in hit: hit.remove('smp')
    if 'spear' in hit and 'mace' in hit: hit.remove('mace')
    if len(hit)==1: k=hit[0]; s=3
    elif len(hit)==0:
        k,c=e['q'].most_common(1)[0]; s=0
        if c<3: continue
    else: continue
    s+=2*bool(PV.search(t))+min(3,e['q'][k])
    out[k].append((-s,-e['v'],i,e['d'],e['ch'],t))
w=open('sel.tsv','w')
for k in KW:
    out[k].sort()
    good=[x for x in out[k] if x[0]<=-5]
    print(k,len(out[k]),'good',len(good),'min',round(sum(x[3] for x in good[:120])/60/max(1,len(good[:120])),1))
    for s,v,i,d,ch,t in out[k]: w.write(f'{k}\t{-s}\t{i}\t{int(d)}\t{-v}\t{ch}\t{t}\n')
