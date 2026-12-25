"""more channels: one that has a tier 1-3 video of a kit with few videos, not listed yet"""
import re,glob,collections
HI=re.compile(r'\br?[hl]t[ -]?[123]\+?(?![0-9])|\b(high |low )?tier[ -]?[123]\b(?!\d)',re.I);KW=re.compile(r'\baxe|\bpot\b|dpot|dia ?pot|creeper|debuff|trident|\bbow\b|diamond ?smp|dsmp|\bspear|\bcart',re.I)
have={l.split('\t')[0] for l in open('channels.tsv')};T=collections.Counter();N={}
for f in glob.glob('c_*.tsv'):
    for l in open(f,errors='ignore'):
        p=l.rstrip('\n').split('\t')
        if len(p)>2 and p[0].startswith('UC') and p[0] not in have: 
            if HI.search(p[2]): T[p[0]]+=1
            N[p[0]]=p[1]
print('one tier video, not listed:',len(T));open('channels_b.tsv','w').write('\n'.join(c+'\t'+N[c] for c in T)+'\n')
