// node test_hud.js <video> <start> <seconds> : camera and slot against study20's numbers
const {spawn, execFileSync} = require('child_process'); require('./pk.js'); const {analyzer} = PK; const [,, vid, ss, dur] = process.argv;
const N = 640 * 360 * 4; const A = analyzer(null);
const D = +execFileSync('ffprobe', ['-v','error','-show_entries','format=duration','-of','csv=p=0',vid]).toString();
const bands = []; for (let k = 0; k < 40; k++) { const b = execFileSync('ffmpeg', ['-v','error','-ss',String(D*(k+.5)/40),'-i',vid,'-frames:v','1','-s','640x360','-f','rawvideo','-pix_fmt','rgba','-'], {maxBuffer: 1e7}); if (b.length === N) bands.push(A.band(b)); }
const c = A.calibrate(bands); console.error('hotbar', c && {g: c.g.toFixed(3), a0: c.a0, support: c.support});
const p = spawn('ffmpeg', ['-v','error','-ss',ss,'-i',vid,'-t',dur,'-s','640x360','-f','rawvideo','-pix_fmt','rgba','-']); let buf = Buffer.alloc(0), rows = [], t = 0;
p.stdout.on('data', x => { buf = Buffer.concat([buf, x]); while (buf.length >= N) { const t0 = performance.now(), r = A.step(buf.subarray(0, N), false); t += performance.now() - t0; rows.push(r); buf = buf.subarray(N); } });
p.on('close', () => { console.error(rows.length, 'frames', (t / rows.length).toFixed(1), 'ms each'); console.log(JSON.stringify(rows.map(r => [r.cam ? +r.cam[0].toFixed(3) : null, r.cam ? +r.cam[1].toFixed(3) : null, r.cam ? +r.cam[2].toFixed(1) : 0, r.hud ? +r.hud.ncc.toFixed(2) : 0, r.hud ? r.hud.slot : -1, r.hud ? r.hud.hearts : 0]))); });
