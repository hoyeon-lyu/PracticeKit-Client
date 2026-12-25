"""items_np.py <net.npz> <out.tsv>: names the items in the hotbar pictures of rows/*.gz (numpy only). id, kit, fight, pictures, then 11 x item:sureness (left offhand, 1..9, right offhand)"""
import glob,gzip,json,sys,numpy as np
from concurrent.futures import ThreadPoolExecutor
C='-- sw ax mc sp tr bw cb ar sh to ga gh pe wc el cr ob an gs pi xp po p2 fo lb wb bb co pl tn mt ra fs eg hd xx fw'.split()
Z=np.load(sys.argv[1]);NETS=[[(Z[f'{k}_{i}_w'],Z[f'{k}_{i}_b']) for i in range(6)] for k in range(int(Z['n']))]
def crops(b):
    b=np.pad(b,((0,0),(2,2),(0,0)),'edge');return np.stack([b[:,x:x+24] for x in [3]+[32+20*i for i in range(9)]+[218]])
def f(P,x):
    x=(x-110.)/60.
    for i,(w,b) in enumerate(P[:4]):
        p=np.pad(x,((0,0),(1,1),(1,1),(0,0)));v=np.lib.stride_tricks.sliding_window_view(p,(3,3),(1,2));n,h,W,c=v.shape[:4]
        x=np.maximum(v.transpose(0,1,2,4,5,3).reshape(-1,9*c)@w.reshape(9*c,-1)+b,0).reshape(n,h,W,-1)
        if i<3: x=x.reshape(n,h//2,2,W//2,2,-1).max((2,4))
    x=x.reshape(len(x),-1);x=np.maximum(x@P[4][0]+P[4][1],0);x=x@P[5][0]+P[5][1];x-=x.max(1,keepdims=True);e=np.exp(x);return e/e.sum(1,keepdims=True)
def prob(X): return np.mean([f(P,X.astype(np.float32)) for P in NETS],0)
def one(fn):
    b=gzip.open(fn).read();i=b.index(b'\n');h=json.loads(b[:i])
    if 'bar' not in h or not h['seg']: return []
    n=sum(x[1] for x in h['seg']);q=np.frombuffer(b[i+1+n*48:],np.uint8).reshape(-1,24,242,3);p=prob(np.concatenate([crops(x) for x in q])).reshape(len(q),11,-1)
    return ['\t'.join([h['id'],h['kit'],str(s),str(c),str(int(q[s,-6:].max()<12))]+[f'{C[k]}:{v:.2f}' for k,v in zip(p[s].argmax(1),p[s].max(1))]) for s,c in enumerate(h['bar'])]
if __name__=='__main__':
    F=sorted(glob.glob('rows/*.gz'))
    with ThreadPoolExecutor(4) as e: R=[l for r in e.map(one,F) for l in r]
    open(sys.argv[2],'w').write('\n'.join(R)+'\n');print(len(R),'fights',len({r.split(chr(9))[0] for r in R}),'videos')
