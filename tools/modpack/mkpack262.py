import json,hashlib,os,urllib.request,zipfile,glob
H={'User-Agent':'hoyeon/practicekit-setup (personal)','Content-Type':'application/json'}
jars=sorted(glob.glob('mods/*.jar')+glob.glob('extra/*.jar'))
info={}
for p in jars:
    b=open(p,'rb').read(); info[p]=(hashlib.sha1(b).hexdigest(),hashlib.sha512(b).hexdigest(),len(b))
req=urllib.request.Request('https://api.modrinth.com/v2/version_files',data=json.dumps({'hashes':[v[0] for v in info.values()],'algorithm':'sha1'}).encode(),headers=H)
res=json.load(urllib.request.urlopen(req,timeout=60))
files=[]
for p,(s1,s5,n) in info.items():
    fn=os.path.basename(p)
    if s1 in res:
        url=next(f['url'] for f in res[s1]['files'] if f['hashes']['sha1']==s1)
    elif fn.startswith('WI-Zoom'):
        url='https://github.com/Wurst-Imperium-MCX/WI-Zoom/releases/download/v1.7/WI-Zoom-1.7-MC26.2.jar'
    else: raise SystemExit('no url '+fn)
    files.append({'path':'mods/'+fn,'hashes':{'sha1':s1,'sha512':s5},'env':{'client':'required','server':'unsupported'},'downloads':[url],'fileSize':n})
idx={'formatVersion':1,'game':'minecraft','versionId':'1.9.0','name':'PracticeKit 26.2',
 'summary':'Fabric 26.2 + Sodium 최적화, VT_26.2/NoHUD 리소스팩, PracticeKit(조준선 토글·PvP 연습 봇), Screen Recorder(화면·소리 녹화)',
 'files':files,'dependencies':{'minecraft':'26.2','fabric-loader':'0.19.3'}}
out='build/PracticeKit-26.2.mrpack'
with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as z:
    z.writestr('modrinth.index.json',json.dumps(idx,ensure_ascii=False,indent=1))
    z.write('/home/claude/modsrc/build/libs/practicekit-2.5.1.jar','overrides/mods/practicekit-2.5.1.jar')
    z.write('/home/claude/recmod/build/libs/screenrecorder-1.2.1.jar','overrides/mods/screenrecorder-1.2.1.jar')
    z.write('/home/claude/out/VT_26.2.zip','overrides/resourcepacks/VT_26.2.zip')
    z.write('/home/claude/work/NoHUD_by_1qmik_fixed.zip','overrides/resourcepacks/NoHUD_by_1qmik_fixed.zip')
    z.writestr('overrides/options.txt','resourcePacks:["vanilla","fabric","file/VT_26.2.zip","file/NoHUD_by_1qmik_fixed.zip"]\nincompatibleResourcePacks:[]\nlang:ko_kr\n')
for f in files: print(f['path'], f['downloads'][0].split('/')[2])
print(out, os.path.getsize(out))
