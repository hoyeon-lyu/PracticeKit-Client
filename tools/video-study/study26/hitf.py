"""hitf.py: which of the red flashes are really a hit on the opponent, and what flies around then. For every flash: numbers from the four small pictures (2 pictures before, 1, 4, 7 after)"""
import numpy as np,cv2,glob,os,json
def feat(z,k):
    j,t=z['ht'][k];off=z['off'];a=z['a'][off[j]:off[j+1]];r=a[:,17:41];p=z['hp'][k].astype(np.float32);t=int(t);w=slice(max(0,t-3),t+7);see=(r[w,9]>=50).mean();x,y,ww,h=r[t,10:14]*1.5;zz=min(max(60,h*.72),270);s=144/(2*zz)
    bw,bh=ww*s,h*s;cx=(x-np.clip(x-zz,0,960-2*zz))*s;cy=(y-np.clip(y-zz,0,540-2*zz))*s;x0,x1,y0,y1=[int(np.clip(v,0,144)) for v in (cx-bw*.33,cx+bw*.33,cy-bh*.45,cy+bh*.42)]
    if x1-x0<6 or y1-y0<12: return None
    c=p[:,y0:y1,x0:x1].reshape(4,-1,3);B,G,R=c[...,0],c[...,1],c[...,2];red=((R>90)&(R>1.7*np.maximum(G,B))).mean(1);tint=(R/(G+B+R+1)).mean(1)
    m=np.ones((144,144),bool);m[max(0,int(cy-bh*.55)):int(cy+bh*.55),max(0,int(cx-bw*.75)):int(cx+bw*.75)]=0;m[:12]=0
    q=p[:,m];bg=np.abs(q[1:]-q[:-1]).mean((1,2));jump=np.abs(np.diff(r[w,10])).max()/max(20,r[t,12])
    # dots flying about: small spots that differ from the same picture smoothed, by colour
    o=[]
    for g in range(4):
        im=p[g];sm=cv2.medianBlur(im.astype(np.uint8),9).astype(np.float32);d=im-sm;B_,G_,R_=im[...,0],im[...,1],im[...,2];mm=np.ones((144,144),bool);mm[:20]=0
        cream=(R_>150)&(R_>=G_)&(G_>B_)&(R_-B_<110)&(G_>.72*R_)&(d.sum(2)>110)&mm;dark=(R_>38)&(R_<150)&(G_<.55*R_)&(B_<.5*R_)&(d.sum(2)<-55)&mm;cyan=(B_>120)&(G_>.8*B_)&(R_<.75*B_)&(d.sum(2)>70)&mm;o.append((cream.sum(),dark.sum(),cyan.sum()))
    o=np.array(o,float);return dict(see=see,red0=red[0],red1=red[1],red2=red[2],red3=red[3],t0=tint[0],t1=tint[1],t2=tint[2],bg=float(bg.max()),bg1=float(bg[0]),jump=jump,h=h,cream=o[1:3,0].max()-o[0,0],dark=o[1:,1].max()-o[0,1],cyan=o[1:3,2].max()-o[0,2])
strict=lambda f:f is not None and f['see']>.75 and f['red1']>.3 and f['red2']>.2 and f['t1']-f['t0']>.12 and f['red0']<.45*f['red1'] and f['jump']<1.6 and f['bg1']<48
good=lambda f:f is not None and f['see']>.6 and f['red1']>.18 and f['red2']>.12 and f['t1']-f['t0']>.075 and f['t2']-f['t0']>.04 and f['red0']<.6*f['red1'] and f['jump']<2.2 and f['bg1']<60 and f['h']>40
if __name__=='__main__':
    import random
    L=[];n=0
    for fn in sorted(glob.glob('hqrows/*.npz')):
        z=np.load(fn)
        for k in range(len(z['ht'])):
            f=feat(z,k);n+=1
            if good(f): L.append((str(z['kit']),os.path.basename(fn)[:-4],k,f))
    print(n,'flashes,',len(L),'taken for hits');random.Random(2).shuffle(L);json.dump([(a,b,c,{q:float(v) for q,v in d.items()}) for a,b,c,d in L],open('hitf.json','w'));O=[];N=[x for x in L if not strict(x[3])];print('new ones',len(N));L=N
    for q,(kit,i,k,f) in enumerate(L[:96]):
        im=np.hstack(np.load(f'hqrows/{i}.npz')['hp'][k][[0,1,2]]);cv2.putText(im,f"{q} {kit}",(3,14),0,.45,(0,255,255),1);cv2.putText(im,f"c{f['cream']:.0f} d{f['dark']:.0f} e{f['cyan']:.0f}",(3,138),0,.42,(0,255,255),1);O.append(im)
    for b in range(2): W=O[b*48:b*48+48];W=W[:len(W)//4*4];cv2.imwrite(f'look/m{b}.jpg',np.vstack([np.hstack(W[a:a+4]) for a in range(0,len(W),4)]),[1,85])
