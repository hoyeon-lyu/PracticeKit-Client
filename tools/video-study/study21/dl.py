import json,sys,subprocess,os,hashlib
lst,out,n=sys.argv[1],sys.argv[2],int(sys.argv[3]) if len(sys.argv)>3 else 20
os.makedirs(out,exist_ok=True)
urls=json.load(open(lst)); ok=0
for u in urls:
    if ok>=n: break
    h=hashlib.md5(u.split('?')[0].encode()).hexdigest()[:10]
    dst=os.path.join(out,h+'.mp4')
    if os.path.exists(dst) and os.path.getsize(dst)>10000: ok+=1; continue
    if 'discordapp' in u:
        r=subprocess.run(['curl','-sL','-m','180','--max-filesize','300000000','-o',dst+'.part',u])
        if r.returncode==0 and os.path.getsize(dst+'.part')>10000:
            os.rename(dst+'.part',dst); ok+=1; print('ok',h,u.split('?')[0][-60:],flush=True)
        else: print('fail',u[:80],flush=True)
    else:
        r=subprocess.run(['yt-dlp','-q','-f','b[height<=720]/b','-o',dst,u],capture_output=True,text=True,timeout=300)
        if os.path.exists(dst): ok+=1; print('ok',h,u,flush=True)
        else: print('fail',u,r.stderr[-200:],flush=True)
print('total',ok)
