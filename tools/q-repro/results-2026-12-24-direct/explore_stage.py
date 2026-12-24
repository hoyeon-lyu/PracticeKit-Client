# exploratory: who sets the final input? sums over all checkpoints. run in the saves folder
import collections,glob,json
for W in('Repro','Direct'):
    T=collections.Counter();N=collections.Counter()
    for f in glob.glob(f'{W}[123]/practicekit/instrument/stats-*'):
        x=json.load(open(f))['styles']['mace']
        for v in x['intents'].values():
            for k in('active','block','kept','by_move','later_after_move','later'): T[k]+=v[k]
        for k in x['engaged_exits']: N[k]+=x['exits'][k]
    b=T['block'];print(W,'intent stage ran in %.1f%% of engaged ticks'%(100*b/T['active']),{k:round(T[k]/b,3) for k in('kept','by_move','later_after_move','later')})
    n=sum(N.values());print('  engaged ticks by controller',{k:round(v/n,3) for k,v in N.most_common(7)})
