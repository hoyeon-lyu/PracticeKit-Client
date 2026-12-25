// node test_net.js <video> <start> <seconds> : the recorder on a file, rows as JSON
const {spawn, execFileSync} = require('child_process'), fs = require('fs'); require('./pk.js'); const [,, vid, ss, dur, fps] = process.argv, N = 640 * 360 * 4;
(async () => { const w = JSON.parse(fs.readFileSync(__dirname + '/weights.json')), net = PK.net(w.q, w.m), A = PK.analyzer(net), R = PK.recorder(A);
  const D = +execFileSync('ffprobe', ['-v','error','-show_entries','format=duration','-of','csv=p=0',vid]).toString(), bands = []; for (let k = 0; k < 36; k++) { const b = execFileSync('ffmpeg', ['-v','error','-ss',String(D*(k+.5)/36),'-i',vid,'-frames:v','1','-s','640x360','-f','rawvideo','-pix_fmt','rgba','-'], {maxBuffer: 1e7}); if (b.length === N) bands.push(A.band(b)); } A.calibrate(bands);
  const p = spawn('ffmpeg', ['-v','error','-ss',ss,'-i',vid,'-t',dur,'-s','640x360','-f','rawvideo','-pix_fmt','rgba','-']); let buf = Buffer.alloc(0), rows = [], T = 0;
  p.stdout.on('data', x => { buf = Buffer.concat([buf, x]); while (buf.length >= N) { const t0 = performance.now(); rows.push(Array.from(R.step(buf.subarray(0, N), Math.round(rows.length * 1000 / 30), rows.length % 2 === 0))); T += performance.now() - t0; buf = buf.subarray(N); } });
  p.on('close', () => { console.error(rows.length, 'frames', (T / rows.length).toFixed(1), 'ms'); console.log(JSON.stringify(rows)); }); })();
