"""net2.json -> one base64 character a weight (6 bit, one scale a layer) + biases, checked against the pictures. usage: quant.py <net.json> <labels> <out.json>"""
import json,sys,os,numpy as np
sys.path.insert(0,'/home/claude/yt');os.chdir('/home/claude/yt');import train as T,jax.numpy as jnp
C='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
N=json.load(open(sys.argv[1]))['layers'];P=[];Q='';M=[];ci=3
for l in N:
    w=np.array(l['w']).reshape(l['k'],l['k'],ci,l['co']);best=None
    for q in(100,99.9,99.7,99.5,99,98.5):                      # clip a few outliers when that lowers the error
        s=np.percentile(np.abs(w),q)/31;v=np.clip(np.round(w/s),-32,31);e=((v*s-w)**2).sum()
        if best is None or e<best[0]: best=(e,s,v)
    s,v=float('%.5g'%best[1]),best[2];Q+=''.join(C[int(z)+32] for z in v.reshape(-1));b=[float('%.4g'%z) for z in l['b']];M.append([s]+b);P.append((jnp.array(v*s),jnp.array(b)));ci=l['co']
F=[]
ci=3
for l in N: F.append((jnp.array(l['w']).reshape(l['k'],l['k'],ci,l['co']),jnp.array(l['b'])));ci=l['co']
X,B=T.load(sys.argv[2]);vid=sorted({b[1] for b in B});te=set(vid[::6]);ev=[i for i,b in enumerate(B) if b[1] in te]
for n,p in(('full',F),('6 bit',P)): print(n,T.evalu(p,[X[i] for i in ev],[B[i] for i in ev],.35))
json.dump({'q':Q,'m':M},open(sys.argv[3],'w'));print(len(Q),'characters')
