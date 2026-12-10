import json,urllib.request,urllib.parse,zipfile,sys
H={'User-Agent':'hoyeon/practicekit-setup (personal)'}
def get(u): return json.load(urllib.request.urlopen(urllib.request.Request(u,headers=H),timeout=60))
# same mod set as the 26.2 pack; ModernFix has no 26.3 build, WI-Zoom is not on Modrinth
slugs=['fabric-api','sodium','sodium-extra','lithium','entityculling','modmenu','cloth-config','gamma-utils','bettercommandblockui',
 'flashback','carpet','placeholder-api','worldedit','badoptimizations','immediatelyfast','8auYYPlH','dynamic-fps','ferrite-core','krypton']
q=urllib.parse.urlencode({'loaders':json.dumps(['fabric']),'game_versions':json.dumps(['26.3'])})
files=[]
for s in slugs:
    v=get(f'https://api.modrinth.com/v2/project/{s}/version?{q}')[0]
    f=next((x for x in v['files'] if x['primary']),v['files'][0])
    files.append({'path':'mods/'+f['filename'],'hashes':{'sha1':f['hashes']['sha1'],'sha512':f['hashes']['sha512']},
      'env':{'client':'required','server':'unsupported'},'downloads':[f['url']],'fileSize':f['size']})
    print(s, f['filename'], v['version_type'])
idx={'formatVersion':1,'game':'minecraft','versionId':'1.9.0','name':'PracticeKit 26.3',
 'summary':'Fabric 26.3 + Sodium 최적화, VT_26.2/NoHUD 리소스팩, PracticeKit(조준선 토글·PvP 연습 봇), Screen Recorder(화면·소리 녹화)',
 'files':files,'dependencies':{'minecraft':'26.3','fabric-loader':'0.20.1'}}
json.dump(idx,open('index263.json','w'),ensure_ascii=False,indent=1)
out='PracticeKit-26.3.mrpack'
with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as z:
    z.writestr('modrinth.index.json',json.dumps(idx,ensure_ascii=False,indent=1))
    z.write('/home/claude/modsrc/build263/build/libs/practicekit-2.7.0+26.3.jar','overrides/mods/practicekit-2.7.0+26.3.jar')
    z.write('/home/claude/recmod/build263/build/libs/screenrecorder-1.2.1+26.3.jar','overrides/mods/screenrecorder-1.2.1+26.3.jar')
    z.write('/home/claude/out/VT_26.2.zip','overrides/resourcepacks/VT_26.2.zip')
    z.write('/home/claude/work/NoHUD_by_1qmik_fixed.zip','overrides/resourcepacks/NoHUD_by_1qmik_fixed.zip')
    z.writestr('overrides/options.txt','resourcePacks:["vanilla","fabric","file/VT_26.2.zip","file/NoHUD_by_1qmik_fixed.zip"]\nincompatibleResourcePacks:[]\nlang:ko_kr\n')
print(out)
