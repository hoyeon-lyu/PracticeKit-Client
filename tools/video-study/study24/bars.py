"""bars.py <out.npz> : the hotbar pictures (24x242x3 a fight) of all rows that have them"""
import glob,gzip,json,sys,numpy as np
I,B,K=[],[],[]
for f in sorted(glob.glob('rows/*.gz')):
    b=gzip.open(f).read();i=b.index(b'\n');h=json.loads(b[:i])
    if 'bar' not in h: continue
    n=sum(x[1] for x in h['seg']);q=np.frombuffer(b[i+1+n*48:],np.uint8).reshape(-1,24,242,3)
    for s,(c,p) in enumerate(zip(h['bar'],q)):
        if c>=3: I.append(f'{h["id"]}\t{s}\t{c}');K.append(h['kit']);B.append(p)
np.savez_compressed(sys.argv[1],id=np.array(I),kit=np.array(K),bar=np.array(B));print(len(B),'bars of',len({x.split(chr(9))[0] for x in I}),'videos')
