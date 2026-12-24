import shutil,os,sys
S='/home/claude/mctest/inst2/saves/';src=S+'PvPTest/';dst=S+sys.argv[1]+'/';K=sys.argv[2] if len(sys.argv)>2 else 'mace'
assert not os.path.exists(dst)
os.makedirs(dst+'practicekit/instrument')
for d in('data','players','datapacks'):
    if os.path.exists(src+d): shutil.copytree(src+d,dst+d)
shutil.copy2(src+'level.dat',dst)
shutil.copytree(src+'practicekit/kits',dst+'practicekit/kits')
for f in('kit_layouts.dat','permissions.json','skins.json'): shutil.copy2(src+'practicekit/'+f,dst+'practicekit/')
snap=open(src+'practicekit/learning.txt').read().splitlines(); n=0; out=[]
for l in snap:
    if l.startswith(f'intent-v2:{K} '): n+=1; continue
    out.append(l)
open(dst+'practicekit/learning.txt','w').write('\n'.join(out)+'\n')
out=[];q=0
for l in open(src+'practicekit/movement.txt').read().splitlines():
    p=l.split()
    if p and p[0]==f'footwork-v3:{K}':
        if p[1]=='q': q+=1; continue
        if p[1]=='n': l=f'{p[0]} n {p[2]} 0'
    out.append(l)
open(dst+'practicekit/movement.txt','w').write('\n'.join(out)+'\n')
print(sys.argv[1],'removed intent rows',n,'footwork q rows',q)
