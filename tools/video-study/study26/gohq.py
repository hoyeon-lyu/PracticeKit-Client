#!/usr/bin/env python3
"""gohq.py <seconds> <videos a kit>: whole videos in 720p, measured by hq.measure, deleted at once. statehq.tsv: kit, id, what came of it. Goes on where it stopped; stops when YouTube asks for a sign-in."""
import sys,os,time,glob,threading,collections,shutil,re
from concurrent.futures import ProcessPoolExecutor
LIMIT,WANT=float(sys.argv[1]),int(sys.argv[2]);T0=time.time();left=lambda:LIMIT-(time.time()-T0);NEED=42
import hq
S=[l.rstrip('\n').split('\t') for l in open('statehq.tsv')] if os.path.exists('statehq.tsv') else [];done={x[1] for x in S};ok=collections.Counter(x[0] for x in S if x[2].startswith('ok'))
Q=collections.OrderedDict()
for l in open('queuehq.tsv'):
    k,i=l.split()[:2]
    if i not in done: Q.setdefault(k,collections.deque()).append(i)
lock=threading.Lock();busy=collections.Counter();ready=collections.deque();stop=[];now=set()
for f in glob.glob('hq/*'):
    i=os.path.basename(f)[:-4];k=[k for k in Q if i in Q[k]]
    if f.endswith('.mp4') and k: Q[k[0]].remove(i);ready.append((k[0],i));busy[k[0]]+=1
    else: os.remove(f)
for f in glob.glob('tmp/h_*'): shutil.rmtree(f,ignore_errors=True)
def note(k,i,r):
    with lock:
        open('statehq.tsv','a').write(f'{k}\t{i}\t{r}\n');busy[k]-=1;ok[k]+=r.startswith('ok')
FM=['bv*[height=720][vcodec^=avc1][protocol=https]','bv*[height=720][protocol=https][vcodec!^=avc1]','bv*[height=720][protocol^=m3u8]']
class Quiet:
    def debug(self,m): pass
    warning=error=info=debug
def loader():
    import yt_dlp
    def hook(d):
        if left()<2: raise RuntimeError('late')
    Y=[yt_dlp.YoutubeDL({'quiet':True,'no_warnings':True,'logger':Quiet(),'noprogress':True,'nopart':True,'noplaylist':True,'socket_timeout':12,'retries':1,'js_runtimes':{'node':{}},'format':f,'outtmpl':'tmp/h_%(id)s/v.%(ext)s','progress_hooks':[hook],'max_filesize':900*2**20}) for f in FM]
    while left()>12 and not stop:
        with lock:
            c=[k for k in Q if Q[k] and ok[k]+busy[k]<WANT]
            j=None
            if c and len(ready)<9: k=min(c,key=lambda k:ok[k]+busy[k]);busy[k]+=1;j=(k,Q[k].popleft())
        if j is None:
            if not c: return
            time.sleep(.3);continue
        k,i=j;e='';d=f'tmp/h_{i}'
        for y in Y:
            shutil.rmtree(d,ignore_errors=True)
            try: y.download(['https://www.youtube.com/watch?v='+i]);e=''
            except Exception as x:
                e=str(x)
                if 'not a bot' in e or '429' in e or 'Too Many' in e: stop.append(e[:200]);break
                if '403' in e or 'format is not available' in e: continue
            break
        v=glob.glob(d+'/v.*')
        if v and not e: os.replace(v[0],f'hq/{i}.mp4');ready.append((k,i))
        elif stop or 'late' in e:
            with lock: busy[k]-=1
        else: note(k,i,'download: '+(e.strip()[-90:].replace('\n',' ').replace('\t',' ') or 'too big'))
        shutil.rmtree(d,ignore_errors=True)
def work(i):
    try: return hq.measure(i)
    except Exception as x: return 'error '+repr(x)[:80]
if __name__=='__main__':
    os.makedirs('hq',exist_ok=True);os.makedirs('hqrows',exist_ok=True);LD=[threading.Thread(target=loader,daemon=True) for _ in range(4)]
    with ProcessPoolExecutor(4) as ex:
        for t in LD: t.start()
        run={};n=0
        while left()>3:
            while len(run)<4 and ready and left()>NEED: k,i=ready.popleft();run[ex.submit(work,i)]=(k,i,time.time())
            for f in [f for f in run if f.done()]:
                k,i,t=run.pop(f);note(k,i,f.result());n+=1
                if os.path.exists(f'hq/{i}.mp4'): os.remove(f'hq/{i}.mp4')
            if not run and (left()<=NEED or not ready and not any(t.is_alive() for t in LD)): break
            time.sleep(.2)
        print(f'{time.time()-T0:.0f}s measured {n} | '+' '.join(f'{k}:{ok[k]}' for k in Q),'| waiting',len(ready),'cut off',len(run),stop[:1]);sys.stdout.flush()
        for p in ex._processes.values(): p.kill()
        os._exit(0)
