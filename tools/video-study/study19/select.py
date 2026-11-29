import re, collections, random
rows=[l.rstrip('\n').split('\t') for l in open('all_raw.tsv', encoding='utf-8') if l.count('\t')>=4]
hangul=re.compile('[가-힣]')
kw=re.compile(r'pvp|피빕|피브이피|크리스탈|crystal|메이스|mace|대결|duel|tier|티어|sword|칼|uhc|smp|combat|fight|싸움|몽타주|montage|pot|팟|spear|창|cart|카트|1v1|vs', re.I)
seen=set(); byq={'en':collections.OrderedDict(), 'ko':collections.OrderedDict()}
for vid,title,dur,chan,q in rows:
    if vid in seen: continue
    try: d=float(dur)
    except: continue
    if d<=60 or d>7200 or not kw.search(title): continue
    grp='ko' if hangul.search(title) else 'en'
    if hangul.search(q) and grp=='en': continue   # a Korean query that returned a foreign title: keep the sets clean
    seen.add(vid)
    byq[grp].setdefault(q,[]).append((vid,title,int(d),chan,q))
for grp in ('en','ko'):
    pick=[]; lists=list(byq[grp].values()); i=0
    while len(pick)<100 and any(i<len(l) for l in lists):
        for l in lists:
            if i<len(l) and len(pick)<100: pick.append(l[i])
        i+=1
    with open(f'pick_{grp}.tsv','w',encoding='utf-8') as f:
        for p in pick: f.write('\t'.join(map(str,p))+'\n')
    print(grp, len(pick), 'from', sum(len(l) for l in lists), 'candidates;', {q:len(l) for q,l in byq[grp].items()})
