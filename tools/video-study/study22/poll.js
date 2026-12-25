// Replaces requestVideoFrameCallback: a covered browser pane calls it only about 3 times a second, although the video plays on.
// Looks at a small copy of the picture every 4 ms and calls back when it changed; in a hidden page timers slow down, messages do not.
{ const c = document.createElement('canvas'); c.width = 96; c.height = 54; const x = c.getContext('2d', {willReadFrequently: true}); let last = null, job = null; const ch = new MessageChannel(); ch.port1.onmessage = () => { const j = job; job = null; j && j(); };
  HTMLVideoElement.prototype.requestVideoFrameCallback = function (cb) { const v = this; let n = 0, t0 = performance.now();
    const next = () => { if (document.hidden) { job = look; ch.port2.postMessage(0); } else setTimeout(look, 4); };
    const look = () => { if (document.hidden && performance.now() - t0 < 5) return next(); t0 = performance.now(); x.drawImage(v, 0, 0, 96, 54); const d = x.getImageData(0, 0, 96, 54).data; let s = 1e9; if (last) { s = 0; for (let i = 1; i < d.length; i += 4) s += Math.abs(d[i] - last[i]); }
      if (s > 60 || v.ended || ++n > 40) { last = d; cb(t0, {mediaTime: v.currentTime}); } else next(); }; next(); return 0; }; }
