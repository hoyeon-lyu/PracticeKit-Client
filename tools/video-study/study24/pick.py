"""queue.tsv from the search results (all.tsv) and the hand-picked list: only players of tier 3 (LT3) or better by the title, or channels that keep posting such videos."""
import re,collections,os
I=re.I; src=os.path.expanduser('~/s/'); ns={}
s=open(src+'sel.py').read(); exec(s[:s.index("R=collections")],ns); KW,PV,NO=ns['KW'],ns['PV'],ns['NO']
HI=re.compile(r'\br?[hl]t[ -]?[123]\+?(?![0-9])|\b(high |low )?tier[ -]?([123]|one|two|three|i{1,3})\b(?!\d)|\bt[123]\b|(rank|number|no\.?|#) ?#?1\b|\btop ?1\b|\bgrandmaster',I)
TOP=re.compile(r'\br?[hl]t[ -]?1\b|\br?[hl]t[ -]?2\b|\btier[ -]?([12]|one|two)\b',I)
BAD=re.compile(r'untested|no[ -]?tier\b|untiered|unranked|noob|beginner|worst|first time|i tried|trying|tried|bad at|learn(ing|ed)?\b|never played|can i |i suck|terrible|awful|trash|newbie|starting|started|new to|\b[hl]t ?[45]\b|tier ?[45]\b|low elo|cracked account|practice map|bot\b|tierlist|tier list|ranked every|dumb|weird|every (gamemode|kit|tier|subtier|mace)|all (gamemodes|kits)|from (lt5|zero)|road to|journey|day \d|how (good|bad)|reacting|reaction|react\b|bangla|ps3|ps4|xbox|1\.1[0-8]\b|1\.9 ',I)
R=collections.OrderedDict()
for l in open(src+'all2.tsv',errors='ignore'):
    p=l.rstrip('\n').split('\t')
    if len(p)<6: continue
    try:d=float(p[2])
    except: continue
    e=R.setdefault(p[1],dict(q=collections.Counter(),d=d,v=int(float(p[3])) if p[3].replace('.','').isdigit() else 0,ch=p[4],t='\t'.join(p[5:]))); e['q'][p[0]]+=1
hi=collections.Counter(e['ch'] for e in R.values() if HI.search(e['t']) and not BAD.search(e['t'])); tp=collections.Counter(e['ch'] for e in R.values() if TOP.search(e['t']) and not BAD.search(e['t']))
first={}
for l in open('first_titles.tsv'):
    k,i,ch,t=l.rstrip('\n').split('\t'); first[i]=(k,ch,t)
out=[];n=collections.Counter();used=set()
def pro(ch): return ch not in('NA','') and hi[ch]>=3 and tp[ch]>=1
for i,(k,ch,t) in first.items():
    if BAD.search(t) and not HI.search(t): continue
    if HI.search(t) or pro(ch) or re.search(r'marlow|swight|theobald|itzrealme|drdonut|manepear|lurrn|guide|montage',t+ch,I): out.append((k,0 if i in R and R[i]['d']<=600 else 2.5,0,i,t)); used.add(i); n[k]+=1
for i,e in R.items():
    if i in used or not 40<=e['d']<=1500: continue
    t=e['t']
    if NO.search(t) or BAD.search(t): continue
    H=bool(HI.search(t)); P=pro(e['ch'])
    if not(H or P): continue
    hit=[k for k in KW if re.search(KW[k],t,I)]
    if 'nethpot' in hit and 'pot' in hit: hit.remove('pot')
    if 'diamondsmp' in hit and 'smp' in hit: hit.remove('smp')
    if 'spear' in hit and 'mace' in hit: hit.remove('mace')
    if len(hit)==1: k=hit[0]
    elif not hit:
        k,c=e['q'].most_common(1)[0]
        if c<4 or not H or not PV.search(t) or c<.6*sum(e['q'].values()): continue
    else: continue
    if not H and not PV.search(t): continue
    s=1+(not H)*3+(not hit)*4+(not TOP.search(t))+(e['d']>480)*1.2+(e['d']>900)*2+(e['d']<70)*.5
    out.append((k,s,-e['v'],i,t)); used.add(i); n[k]+=1
out.sort(key=lambda x:(x[1],x[2])); open('queue.tsv','w').write('\n'.join(f'{k}\t{i}\t{t}' for k,s,v,i,t in out)+'\n')
print(len(out),dict(n)); print('by title',dict(collections.Counter(x[0] for x in out if x[1] in(0,1,2))))
