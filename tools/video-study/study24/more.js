// what else the rows say: around each marked hit the camera, the aim, slot changes and jumps; how fast a lost opponent is found again; flicks
const fs=require('fs'),zlib=require('zlib');let src=fs.readFileSync('analyse.js','utf8');const a0="hits += H.length;";if(src.split(a0).length!==2)throw 1;src=src.replace(a0,a0+" (o.H = o.H || []).push(H.map(q => q.t));");fs.writeFileSync('_a.js',src);require('./_a.js');
const F=24,D=180/Math.PI,B=[-.8,-.6,-.4,-.3,-.2,-.1,0,.1,.2,.3,.4,.6,.8],med=PKA.Q,K={};
for(const f of fs.readdirSync('rows').filter(x=>x.endsWith('.gz'))){const b=zlib.gunzipSync(fs.readFileSync('rows/'+f)),i=b.indexOf(10),h=JSON.parse(b.subarray(0,i));let o=i+1;const seg=h.seg.map(([s,n])=>{const a=new Int16Array(n*F);Buffer.from(a.buffer).set(b.subarray(o,o+n*48));o+=n*48;return{s,n,a}});const v=PKA.video({id:h.id,kit:h.kit,g:h.g,seg});
 const g=K[h.kit]=K[h.kit]||{yaw:B.map(()=>[]),off:B.map(()=>[]),on:B.map(()=>[0,0]),sw:B.map(()=>[0,0]),swAll:[0,0],jump:[0,0],jumpAll:[0,0],air:B.map(()=>[0,0]),find:[],flick:0,back:0,sec:0,swapBack:[0,0],runs:[],pitch:[]};let gi=0;
 seg.forEach(s=>{if(s.n<60)return;const H=(v.H||[])[gi++]||[],a=s.a,n=s.n,T=i=>a[i*F]/1000,sp=new Float32Array(n),slot=new Int8Array(n).fill(-1);let last=-1;const ch=[];g.sec+=T(n-1);
  for(let i=1;i<n;i++){const ok=a[i*F+3]>=6;sp[i]=ok?a[i*F+1]/100*30:NaN;const q=a[i*F+5];if(a[i*F+4]>=40&&q>=0){if(last>=0&&q!==last)ch.push([T(i),last,q]);last=q;g.swAll[1]++}}g.swAll[0]+=ch.length;
  // flicks: over 400 deg/s; turned back at over 60 deg/s within 0.2 s
  for(let i=2;i<n-7;i++)if(Math.abs(sp[i])>400&&!(Math.abs(sp[i-1])>400)){g.flick++;let bk=0;for(let j=i+1;j<i+7;j++)if(sp[j]*sp[i]<0&&Math.abs(sp[j])>60)bk=1;g.back+=bk}
  // direction runs: how long the camera keeps turning one way (over 25 deg/s)
  let st=-1,sg=0;for(let i=1;i<n;i++){const z=Math.abs(sp[i])>25?Math.sign(sp[i]):0;if(z!==sg){if(sg&&i-st>1)g.runs.push((i-st)/30);sg=z;st=i}}
  const off=i=>a[i*F+9]>=40&&a[i*F+13]>14?Math.abs(Math.atan((a[i*F+10]-320)/175)*D):NaN,dist=i=>328/a[i*F+13]-.3;
  // lost: over 20 degrees off within 6 blocks, until within 6 degrees
  let lost=-1;for(let i=0;i<n;i++){const e=off(i);if(e!==e)continue;if(lost<0&&e>20&&dist(i)<6)lost=T(i);else if(lost>=0&&e<6){const d=T(i)-lost;if(d<2)g.find.push(d);lost=-1}else if(lost>=0&&T(i)-lost>2)lost=-1}
  const J=v.jumps[1].filter(j=>j[0]>=s.s&&j[0]<s.s+16).map(j=>[j[0]-s.s,j[0]-s.s+j[1]]);
  for(const t of H)B.forEach((u,k)=>{const i=Math.round((t+u)*30);if(i<1||i>=n)return;if(sp[i]===sp[i])g.yaw[k].push(Math.abs(sp[i]));const e=off(i);if(e===e){g.off[k].push(e);const w=a[i*F+12],hh=a[i*F+13];g.on[k][0]+=Math.abs(a[i*F+10]-320)<=w/2&&Math.abs(a[i*F+11]-180)<=hh/2;g.on[k][1]++}g.sw[k][0]+=ch.some(c=>c[0]>t+u-.05&&c[0]<=t+u+.05);g.sw[k][1]++;g.air[k][0]+=J.some(j=>t+u>=j[0]-.03&&t+u<=j[1]+.03);g.air[k][1]++});
  for(const t of H){const p=ch.filter(c=>c[0]>t-.35&&c[0]<=t+.05).pop();if(p){g.swapBack[1]++;g.swapBack[0]+=ch.some(c=>c[0]>t&&c[0]<t+.6&&c[2]===p[1])}}
  for(const j of J){g.jumpAll[0]+=j[1]-j[0]}g.jumpAll[1]+=T(n-1);});}
const r=(x,d=0)=>x.toFixed(d),P=(p)=>p[1]?p[0]/p[1]:NaN;
for(const k of Object.keys(K).sort()){const g=K[k];console.log('##',k,'min',r(g.sec/60),'| flicks/min',r(g.flick/g.sec*60,1),'turned back',r(100*g.back/g.flick)+'%','| one-way turn s',r(med(g.runs,.5),2),r(med(g.runs,.9),2),'| find again s',r(med(g.find,.25),2),r(med(g.find,.5),2),r(med(g.find,.75),2),'n',g.find.length,'| slot change per 0.1 s anywhere',r(100*g.swAll[0]/g.swAll[1]*3,1)+'%','| swap before hit',r(100*g.swapBack[1]/g.sw[6][1])+'%','of them back',r(100*P(g.swapBack))+'%','| own jump share anywhere',r(100*P(g.jumpAll),1)+'%');
 console.log(' yaw ',g.yaw.map(x=>r(med(x,.5))).join(' '),'\n off ',g.off.map(x=>r(med(x,.5),1)).join(' '),'\n on% ',g.on.map(x=>r(100*P(x))).join(' '),'\n sw% ',g.sw.map(x=>r(100*P(x),1)).join(' '),'\n air% ',g.air.map(x=>r(100*P(x),1)).join(' '))}
console.log('bins',B.join(' '));fs.unlinkSync('_a.js');
