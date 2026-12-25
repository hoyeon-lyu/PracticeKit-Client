# the bot fights as health a player would read (whole half hearts, rounded up): drops with the truth whether the blow was a crit
import sys,glob,gzip,collections,json,math
d=sys.argv[1];O=collections.defaultdict(lambda:[collections.Counter(),collections.Counter()])
for f in glob.glob(d+'/tactics-w[efg]sp.txt*'):
    for l in (gzip.open(f,'rt') if f.endswith('gz') else open(f)):
        q=l.split()
        if len(q)<4: continue
        if q[0]=='B': last=(q[1],q[2],q[4])
        elif q[0]=='R' and float(q[4])>0:
            # taken by this bot at tick t: find the blow of the other one
            other=q[2][:-1]+('B' if q[2][-1]=='A' else 'A')
            if last[1]==other and int(q[1])-int(last[0])<=1: k='sword' if q[2].split('/')[0][2]=='S' else 'nethpot' if q[2][2]=='N' else 'pot';O[k][int(last[2])][round(float(q[4]),2)]+=1
for k,(a,b) in O.items(): print(k,'plain',a.most_common(6),'crit',b.most_common(6),'crit share %.3f'%(sum(b.values())/max(1,sum(a.values())+sum(b.values()))))
