// The page side: walks a list of videos in the player, finds the fights, records them frame by frame. Everything stays in the page (IndexedDB).
(function () {
const {W, H, FIELDS} = PK, S = window.PKS = {log: [], done: 0, stop: false, now: '', at: 0}, say = m => { S.now = m; S.at = Date.now(); }, wait = ms => new Promise(r => setTimeout(r, ms));
const db = new Promise((ok, no) => { const q = indexedDB.open('pk_study22', 1); q.onupgradeneeded = () => q.result.createObjectStore('v'); q.onsuccess = () => ok(q.result); q.onerror = no; });
S.put = async (k, v) => { const d = await db; return new Promise((ok, no) => { const t = d.transaction('v', 'readwrite'); t.objectStore('v').put(v, k); t.oncomplete = ok; t.onerror = no; }); };
S.get = async k => { const d = await db; return new Promise((ok, no) => { const q = d.transaction('v').objectStore('v').get(k); q.onsuccess = () => ok(q.result); q.onerror = no; }); };
S.keys = async () => { const d = await db; return new Promise((ok, no) => { const q = d.transaction('v').objectStore('v').getAllKeys(); q.onsuccess = () => ok(q.result); q.onerror = no; }); };
const cv = document.createElement('canvas'); cv.width = W; cv.height = H; const cx = cv.getContext('2d', {willReadFrequently: true}), P = () => document.getElementById('movie_player'), V = () => document.querySelector('#movie_player video');
const grab = v => { cx.drawImage(v, 0, 0, W, H); return cx.getImageData(0, 0, W, H).data; }, ad = () => !!document.querySelector('#movie_player.ad-showing');
const jpg = (w, h, sx, sy, sw, sh) => { const c = document.createElement('canvas'); c.width = w; c.height = h; c.getContext('2d').drawImage(cv, sx, sy, sw, sh, 0, 0, w, h); return c.toDataURL('image/jpeg', .7); };
async function ads() { const t0 = Date.now(); while (ad() && Date.now() - t0 < 120e3) { const v = V(); if (v) v.muted = true; await wait(400); } }
async function seek(v, t) { let ok; const p = new Promise(r => ok = r), h = () => ok(1); v.addEventListener('seeked', h, {once: true}); v.currentTime = t; const r = await Promise.race([p, wait(6000)]); v.removeEventListener('seeked', h); return r; }
async function one(id, kit, budget) {
  say(id + ' load'); const t0 = Date.now(); P().mute(); P().loadVideoById(id); await wait(2500);
  for (let i = 0; i < 60; i++) { const v = V(); if (v) v.muted = true; await ads(); if (v && v.readyState >= 2 && v.duration > 5 && !ad() && P().getVideoData().video_id === id) break; if ([100, 101, 150].includes(S.err)) break; await wait(500); }
  const v = V(); if (!v || P().getVideoData().video_id !== id || !(v.duration > 5)) return {id, kit, bad: 'did not load'}; v.pause(); const dur = v.duration, A = PK.analyzer(S.net), R = PK.recorder(A), bands = [];
  // where the hotbar is
  for (let i = 0; i < 36; i++) { await seek(v, dur * (i + .5) / 36); await ads(); bands.push(A.band(grab(v))); } const cal = A.calibrate(bands); if (!cal) return {id, kit, dur, bad: 'no hotbar'};
  // first look: one picture every 2 s (long videos: 420 pictures)
  say(id + ' look'); const step = Math.max(2, dur / 420), C = []; for (let t = 1; t < dur - 1; t += step) { await seek(v, t); const d = grab(v); R.reset(); const o = R.step(d, 0, true); C.push([t, o[4] >= 40, o[9] >= 35 && o[13] > 22 ? 1 : 0, o[13]]); if (S.stop) return null; }
  const play = C.filter(c => c[1]).length / C.length, len = 16, win = []; for (let i = 0; i < C.length; i++) { const w = C.filter(c => c[0] >= C[i][0] && c[0] < C[i][0] + len); if (w.length < 3 || C[i][0] + len > dur) continue; win.push([C[i][0], w.filter(c => c[1] && c[2]).length / w.length + .3 * w.filter(c => c[1]).length / w.length]); }
  win.sort((a, b) => b[1] - a[1]); const seg = []; for (const w of win) { if (w[1] < .55 || seg.length * len >= budget) break; if (seg.every(s => Math.abs(s - w[0]) >= len)) seg.push(w[0]); } seg.sort((a, b) => a - b);
  const out = {id, kit, title: P().getVideoData().title, by: P().getVideoData().author, dur, play, look: C.length, fight: C.filter(c => c[1] && c[2]).length / C.length, g: cal.g, a0: cal.a0, support: cal.support, seg: [], pics: [], bars: []};
  if (!seg.length) return {...out, bad: 'no fight found'};
  for (const s of seg) { say(id + ' ' + Math.round(s)); await seek(v, Math.max(0, s - .2)); v.muted = true; v.playbackRate = 1; await v.play().catch(() => 0); R.reset(); const rows = []; let n = 0, last = -1, pic = 0;
    await new Promise(res => { const end = Date.now() + (len + 12) * 1000, f = (_, m) => { const t = m.mediaTime; if (ad() || S.stop || t > s + len || Date.now() > end) return res(); if (t - last > .025 || t < last) { const d = grab(v); rows.push(R.step(d, Math.round((t - s) * 1000), n++ % 2 === 0)); last = t; if (t - s > pic * 5 + 1) { pic++; if (out.pics.length < 24) out.pics.push(jpg(192, 108, 0, 0, W, H)); if (out.bars.length < 16) out.bars.push(jpg(232, 44, cal.a0 - 25 * cal.g, H - 44 * cal.g, 232 * cal.g, 44 * cal.g)); } } v.requestVideoFrameCallback(f); }; v.requestVideoFrameCallback(f); setTimeout(res, (len + 14) * 1000); });
    v.pause(); const a = new Int16Array(rows.length * FIELDS); rows.forEach((r, i) => a.set(r, i * FIELDS)); out.seg.push({s, n: rows.length, a}); if (S.stop) break; }
  out.took = (Date.now() - t0) / 1000; return out; }
S.run = async (list, budget) => { S.stop = false; for (const [kit, id] of list) { if (S.stop) break; if (await S.get(id)) continue; let r; try { r = await one(id, kit, budget); } catch (e) { r = {id, kit, bad: 'error ' + String(e).slice(0, 120)}; } if (!r) break; await S.put(id, r); S.done++; S.log.push([id, kit, r.bad || (r.seg.length + ' fights ' + r.seg.reduce((a, s) => a + s.n, 0) + ' frames'), Math.round(r.took || 0)]); await wait(1500 + Math.random() * 2500); } say('finished'); };
})();
