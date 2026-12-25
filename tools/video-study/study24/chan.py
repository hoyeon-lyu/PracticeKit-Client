import subprocess,sys,os,re,time,concurrent.futures as F
T=time.time();os.makedirs('ch',exist_ok=True)
C=[l.rstrip('\n').split('\t') for l in open('channels.tsv') if re.match(r'UC[\w-]{22}\t',l)]
def go(c):
    i,n=c[0],c[1];o=f'ch/{i}.tsv'
    if os.path.exists(o) or time.time()-T>140: return
    try: r=subprocess.run(['yt-dlp','-q','--flat-playlist','--no-warnings','--playlist-end','400','--print','%(id)s\t%(duration)s\t%(view_count)s\t%(title)s',f'https://www.youtube.com/channel/{i}/videos'],capture_output=True,text=True,timeout=30)
    except subprocess.TimeoutExpired: return
    if 'not a bot' in r.stderr or '429' in r.stderr: print('STOP',r.stderr[:200]); os._exit(1)
    if r.returncode==0 or 'does not have' in r.stderr:
        with open(o+'.t','w') as w:
            for l in r.stdout.splitlines():
                p=l.split('\t',3)
                if len(p)==4: w.write('\t'.join(['chan',p[0],p[1],p[2],n,p[3].replace('\t',' ')])+'\n')
        os.replace(o+'.t',o)
with F.ThreadPoolExecutor(20) as x: list(x.map(go,C))
print(len(C),'channels; listed',len([f for f in os.listdir('ch') if f.endswith('.tsv')]))
