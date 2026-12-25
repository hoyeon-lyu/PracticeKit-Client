// what is held, when, and what for: rows/*.gz (slot in use on every frame) + items.tsv (items in the slots, a fight).  node items.js > items.txt
const fs=require('fs'),zlib=require('zlib');let src=fs.readFileSync('analyse.js','utf8');const a0="hits += H.length;";if(src.split(a0).length!==2)throw 1;src=src.replace(a0,a0+" (o.H = o.H || []).push(H.map(q => q.t));");fs.writeFileSync('_b.js',src);require('./_b.js');fs.unlinkSync('_b.js');
const F=24,med=PKA.Q,NAME={'--':'빈손','sw':'검','ax':'도끼','mc':'메이스','sp':'창','tr':'삼지창','bw':'활','cb':'쇠뇌','ar':'화살','sh':'방패','to':'토템','ga':'황금사과','gh':'금머리','pe':'진주','wc':'바람충전','el':'겉날개','cr':'크리스털','ob':'흑요석','an':'정박기','gs':'발광석','pi':'곡괭이','xp':'경험치병','po':'회복물약','p2':'다른물약','fo':'음식','lb':'용암','wb':'물','bb':'빈양동이','co':'거미줄','pl':'블록','tn':'TNT','mt':'TNT카트','ra':'레일','fs':'라이터','eg':'크리퍼알','hd':'갑옷','fw':'폭죽','?':'?'};
const I={};let nb=0,cut=0,low=0,good=0;for(const l of fs.readFileSync('items.tsv','utf8').trim().split('\n')){const p=l.split('\t');nb++;if(p[4]==='1'){cut++;continue}if(+p[3]<3){low++;continue}const s=p.slice(5).map(x=>{const j=x.lastIndexOf(':');return[x.slice(0,j),+x.slice(j+1)]});if(s.slice(1,10).reduce((a,b)=>a+b[1],0)/9<.6){low++;continue}good++;(I[p[0]]=I[p[0]]||{})[p[2]]=s}
console.log('fights',nb,'cut off',cut,'not clear',low,'used',good,'of',Object.keys(I).length,'videos');
const K={};const add=(m,k,v=1)=>m[k]=(m[k]||0)+v;
for(const id in I){const b=zlib.gunzipSync(fs.readFileSync('rows/'+id+'.gz')),z=b.indexOf(10),h=JSON.parse(b.subarray(0,z));let o=z+1;const seg=h.seg.map(([s,n])=>{const a=new Int16Array(n*F);Buffer.from(a.buffer).set(b.subarray(o,o+n*48));o+=n*48;return{s,n,a}});const v=PKA.video({id,kit:h.kit,g:h.g,seg});let gi=0;
 const g=K[h.kit]=K[h.kit]||{v:0,has:{},off:{},cnt:{},held:{},sec:0,hit:{},hits:0,seq:{},seqN:0,tr:{},dw:{},vh:{}};g.v++;const has={},off={},cnt={},vh={};let vs=0;
 seg.forEach((s,j)=>{const H=s.n<60?[]:(v.H||[])[gi++]||[],L=I[id][j];if(!L)return;const it=k=>L[k+1][1]>=.55?L[k+1][0]:'?',c={};
  for(let k=0;k<9;k++){const x=it(k);if(L[k+1][1]>=.7&&x!=='--'){has[x]=1;add(c,x)}}for(const x in c)(cnt[x]=cnt[x]||[]).push(c[x]);
  // the offhand is on one side; on the other there is nothing or a piece of armour drawn by a mod
  for(const k of[0,10])if(L[k][1]>=.8&&!['--','hd','sw'].includes(L[k][0]))off[L[k][0]]=1;
  const n=s.n,a=s.a,T=i=>a[i*F]/1000,q=new Int8Array(n).fill(-1);let last=-1;for(let i=0;i<n;i++){if(a[i*F+4]>=40&&a[i*F+5]>=0)last=a[i*F+5];q[i]=last}
  // changes that last only one frame are reading errors
  for(let i=1;i<n-1;i++)if(q[i]!==q[i-1]&&q[i+1]===q[i-1])q[i]=q[i-1];
  let st=0;for(let i=1;i<n;i++){const dt=Math.min(.1,T(i)-T(i-1));if(q[i]<0)continue;const x=it(q[i]);add(g.held,x,dt);add(vh,x,dt);vs+=dt;g.sec+=dt;if(q[i]!==q[i-1]){if(q[i-1]>=0){const y=it(q[i-1]);if(x!=='?'&&y!=='?')add(g.tr,NAME[y]+'→'+NAME[x]);if(st>0)(g.dw[y]=g.dw[y]||[]).push(T(i)-T(st))}st=i}}
  const at=t=>{const i=Math.max(0,Math.min(n-1,Math.round(t*30)));return q[i]<0?'?':it(q[i])};
  for(const t of H){const u=t-.07,h0=at(u);if(h0==='?')continue;g.hits++;add(g.hit,h0);const p=at(u-.35),e=at(u+.45);if(p==='?'||e==='?')continue;g.seqN++;if(p!==h0||e!==h0)add(g.seq,NAME[p]+'→['+NAME[h0]+']→'+NAME[e])}});
 for(const x in has)add(g.has,x);for(const x in off)add(g.off,x);for(const x in cnt)(g.cnt[x]=g.cnt[x]||[]).push(med(cnt[x],.5));if(vs>10)for(const x in NAME)(g.vh[x]=g.vh[x]||[]).push((vh[x]||0)/vs)}
const top=(m,n,f)=>Object.entries(m).sort((a,b)=>b[1]-a[1]).slice(0,n).map(f).join(', '),pc=(x,d=0)=>(100*x).toFixed(d)+'%';
for(const k of Object.keys(K).sort()){const g=K[k];console.log('\n## '+k,'videos',g.v,'min',(g.sec/60).toFixed(0),'hits',g.hits);
 console.log('hotbar (videos with it, slots):',top(g.has,16,([x,n])=>NAME[x]+' '+pc(n/g.v)+(med(g.cnt[x],.5)>1?' x'+med(g.cnt[x],.5):'')));console.log('offhand:',top(g.off,5,([x,n])=>NAME[x]+' '+pc(n/g.v)));
 console.log('held, share of time:',top(g.held,9,([x,n])=>NAME[x]+' '+pc(n/g.sec)));console.log('held at a marked hit:',top(g.hit,6,([x,n])=>NAME[x]+' '+pc(n/g.hits)));
 console.log('changed around the hit',pc(Object.values(g.seq).reduce((a,b)=>a+b,0)/g.seqN)+':',top(g.seq,7,([x,n])=>x+' '+pc(n/g.seqN,1)));
 console.log('changes a minute:',top(g.tr,9,([x,n])=>x+' '+(n/g.sec*60).toFixed(1)));
 console.log('seconds held at a time (25/50/75%):',Object.entries(g.dw).filter(([x,v])=>x!=='?'&&x!=='--'&&v.length>40).sort((a,b)=>b[1].length-a[1].length).slice(0,9).map(([x,v])=>NAME[x]+' '+[.25,.5,.75].map(p=>med(v,p).toFixed(2)).join('/')+' n'+v.length).join(', '))}
