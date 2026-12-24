import subprocess,numpy as np,cv2
W,H=640,360
p=subprocess.Popen(['ffmpeg','-v','error','-i','sword.mp4','-vf','fps=15','-f','rawvideo','-pix_fmt','bgr24','-'],stdout=subprocess.PIPE)
out=[];i=0
while True:
    b=p.stdout.read(W*H*3)
    if len(b)<W*H*3: break
    f=np.frombuffer(b,np.uint8).reshape(H,W,3);h=cv2.cvtColor(f,cv2.COLOR_BGR2HSV)
    m=cv2.inRange(h,(78,95,75),(96,255,255))
    m[270:,:]=0 if False else m[270:,:]
    m[285:335,375:425]=0; m[330:]=0; m[250:,:170]=0; m[:,:60]=0; m[:,560:]=0; m[:52]=0
    m=cv2.morphologyEx(m,cv2.MORPH_CLOSE,np.ones((9,5),np.uint8))
    n,l,s,c=cv2.connectedComponentsWithStats(m)
    if n>1:
        k=1+np.argmax(s[1:,4]);x,y,w,hh,a=s[k];out.append((i/15,x,y,w,hh,a,n-1))
    else: out.append((i/15,0,0,0,0,0,0))
    i+=1
np.save('size.npy',np.array(out,float));print(len(out))
