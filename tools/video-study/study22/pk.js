// Per-frame measurements of a Minecraft PvP video. The same code runs in node (tests, videos on disk) and inside the page
// that plays the video. Input: 640x360 RGBA frames. No frame leaves the page, only numbers.
(function (G) {
const W = 640, H = 360, B0 = 280, SW = 192, SH = 108;

// ---- FFT (radix 2, in place) for the camera shift
function fftInit(n) { const c = new Float64Array(n / 2), s = new Float64Array(n / 2); for (let i = 0; i < n / 2; i++) { c[i] = Math.cos(2 * Math.PI * i / n); s[i] = -Math.sin(2 * Math.PI * i / n); }
  const r = new Uint16Array(n), b = Math.log2(n); for (let i = 0; i < n; i++) { let v = 0; for (let k = 0; k < b; k++) v |= (i >> k & 1) << (b - 1 - k); r[i] = v; } return {n, c, s, r}; }
function fft(T, re, im, o, st, inv) { const {n, c, s, r} = T;
  for (let i = 0; i < n; i++) { const j = r[i]; if (j > i) { const a = o + i * st, b = o + j * st; let t = re[a]; re[a] = re[b]; re[b] = t; t = im[a]; im[a] = im[b]; im[b] = t; } }
  for (let len = 2; len <= n; len <<= 1) { const h = len >> 1, k = n / len; for (let i = 0; i < n; i += len) for (let j = 0; j < h; j++) { const wr = c[j * k], wi = inv ? -s[j * k] : s[j * k], a = o + (i + j) * st, b = a + h * st;
    const xr = re[b] * wr - im[b] * wi, xi = re[b] * wi + im[b] * wr; re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; } } }
const FW = 128, FH = 64, TX = fftInit(FW), TY = fftInit(FH), HAN = new Float64Array(FW * FH);
for (let y = 0; y < FH; y++) for (let x = 0; x < FW; x++) HAN[y * FW + x] = (.5 - .5 * Math.cos(2 * Math.PI * x / (FW - 1))) * (.5 - .5 * Math.cos(2 * Math.PI * y / (FH - 1)));
function fft2(re, im, inv) { for (let y = 0; y < FH; y++) fft(TX, re, im, y * FW, 1, inv); for (let x = 0; x < FW; x++) fft(TY, re, im, x, FW, inv); }

// ---- small colour picture (area average): the detector's input and the camera's grey patch
const X0 = new Uint16Array(SW + 1), Y0 = new Uint16Array(SH + 1); for (let i = 0; i <= SW; i++) X0[i] = Math.floor(i * W / SW); for (let i = 0; i <= SH; i++) Y0[i] = Math.floor(i * H / SH);
function shrink(d, out) { for (let y = 0; y < SH; y++) for (let x = 0; x < SW; x++) { let r = 0, g = 0, b = 0, n = 0; for (let v = Y0[y]; v < Y0[y + 1]; v++) for (let u = X0[x], p = (v * W + u) * 4; u < X0[x + 1]; u++, p += 4) { r += d[p]; g += d[p + 1]; b += d[p + 2]; n++; }
  const o = (y * SW + x) * 3; out[o] = r / n; out[o + 1] = g / n; out[o + 2] = b / n; } return out; }

function analyzer(net) {
  const A = {cal: null}, small = new Float32Array(SW * SH * 3); let pre = null, pim = null;
  const f = 175; // px at 640x360: vertical FOV 92, fitted with a reach display
  const dps = Math.atan(1 / (f * SH / H)) * 180 / Math.PI; // degrees per small-picture pixel at the centre

  A.shift = function () { // camera turn since the last frame, degrees (right, down positive)
    const re = new Float64Array(FW * FH), im = new Float64Array(FW * FH); let m = 0;
    for (let y = 0; y < FH; y++) for (let x = 0; x < FW; x++) { const p = ((y + 4) * SW + x + 6) * 3, g = small[p] + small[p + 1] + small[p + 2]; re[y * FW + x] = g; m += g; } m /= FW * FH;
    for (let i = 0; i < FW * FH; i++) re[i] = (re[i] - m) * HAN[i];
    fft2(re, im, false); let out = null;
    if (pre) { const a = new Float64Array(FW * FH), b = new Float64Array(FW * FH); for (let i = 0; i < a.length; i++) { const r = pre[i] * re[i] + pim[i] * im[i], q = pim[i] * re[i] - pre[i] * im[i], n = Math.hypot(r, q) + 1e-6; a[i] = r / n; b[i] = q / n; }
      fft2(a, b, true); let k = 0, s = 0; for (let i = 0; i < a.length; i++) { a[i] = Math.hypot(a[i], b[i]); s += a[i]; if (a[i] > a[k]) k = i; }
      const pk = a[k] / (s / a.length); let x = k % FW, y = (k - x) / FW; const v = a[k], l = a[y * FW + (x + FW - 1) % FW], r = a[y * FW + (x + 1) % FW], u = a[(y + FH - 1) % FH * FW + x], d = a[(y + 1) % FH * FW + x];
      let fx = r > l ? r / (r + v) : -l / (l + v), fy = d > u ? d / (d + v) : -u / (u + v); x += fx; y += fy; if (x > FW / 2) x -= FW; if (y > FH / 2) y -= FH; out = [x * dps, y * dps, pk]; }
    pre = re; pim = im; return out; };

  // ---- HUD: hotbar place and scale from the median of sampled frames (port of study20/analyze20.py calibrate)
  A.calibrate = function (bands) { const n = bands.length, hh = H - B0, med = new Float32Array(hh * W * 3), t = new Uint8Array(n);
    for (let i = 0; i < med.length; i++) { for (let k = 0; k < n; k++) t[k] = bands[k][i]; t.sort(); med[i] = t[n >> 1]; }
    const g = new Float32Array(hh * W); for (let i = 0; i < g.length; i++) g[i] = (med[i * 3] + med[i * 3 + 1] + med[i * 3 + 2]) / 3;
    const gy = new Float32Array((hh - 1) * W); for (let i = 0; i < gy.length; i++) gy[i] = Math.abs(g[i + W] - g[i]); const T = Math.max(6, Float32Array.from(gy).sort()[Math.floor(gy.length * .8)]);
    const L = []; for (let y = 0; y < hh - 1; y++) { let s = -1, last = -9; const end = () => { if (s >= 0) { const l = last - s + 1; if (l >= 60 && l <= W * .9 && Math.abs((s + last) / 2 - (W - 1) / 2) <= 10) L.push([l, s, y]); } }; for (let x = 0; x < W; x++) if (gy[y * W + x] > T) { if (x - last > 3) { end(); s = x; } last = x; } end(); }
    if (!L.length) return A.cal = null; let best = null, bs = -1; for (const a of L) { const s = L.filter(b => Math.abs(b[0] - a[0]) <= 3).length; if (s > bs || s === bs && a[0] > best) { bs = s; best = a[0]; } }
    const mid = v => v.sort((a, b) => a - b)[v.length >> 1]; const len = mid(L.filter(b => Math.abs(b[0] - best) <= 3).map(b => b[0])), a0 = mid(L.filter(b => Math.abs(b[0] - len) <= 3.5).map(b => b[1])), q = len / 182;
    const c = {g: q, a0, support: bs, cy: hh - 11 * q, cx: Array.from({length: 9}, (_, j) => a0 + q * (11 + 20 * j) - .5), med}; c.y0 = Math.max(0, Math.round(hh - 22 * q)); c.x0 = Math.max(0, Math.floor(a0)); c.x1 = Math.min(W, Math.ceil(a0 + 182 * q));
    A.cal = c; c.ref = edge(g, c, W); return c; };
  function edge(g, c) { const h = H - B0 - c.y0 - 1, w = c.x1 - c.x0 - 1, o = new Float32Array(h * w); let m = 0, v = 0; for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) { const p = (y + c.y0) * W + x + c.x0, e = Math.abs(g[p + 1] - g[p]) + Math.abs(g[p + W] - g[p]); o[y * w + x] = e; m += e; } m /= o.length; for (const e of o) v += (e - m) * (e - m); v = Math.sqrt(v / o.length) + 1e-6; for (let i = 0; i < o.length; i++) o[i] = (o[i] - m) / v; return o; }
  A.band = d => { const o = new Uint8Array((H - B0) * W * 3); for (let i = 0, p = B0 * W * 4, k = 0; i < (H - B0) * W; i++, p += 4) { o[k++] = d[p]; o[k++] = d[p + 1]; o[k++] = d[p + 2]; } return o; };
  A.hud = function (d) { const c = A.cal; if (!c) return null; const g = new Float32Array((H - B0) * W); for (let i = 0, p = B0 * W * 4; i < g.length; i++, p += 4) g[i] = (d[p] + d[p + 1] + d[p + 2]) / 3;
    const e = edge(g, c); let ncc = 0; for (let i = 0; i < e.length; i++) ncc += e[i] * c.ref[i]; ncc /= e.length; const r = {ncc, slot: -1, hearts: 0, icon: null}; if (ncc < .4) return r;
    // selected slot: the ring that differs most from the others
    const ho = 12.4 * c.g, hi = 7.2 * c.g, F = [], hh = H - B0; const mean = (y0, y1, x0, x1, o) => { let a = 0, b = 0, q = 0, n = 0; for (let y = Math.max(0, y0); y <= Math.min(hh - 1, y1); y++) for (let x = Math.max(0, x0); x <= Math.min(W - 1, x1); x++) { const p = ((y + B0) * W + x) * 4; a += d[p]; b += d[p + 1]; q += d[p + 2]; n++; } o.push(n ? a / n : 0, n ? b / n : 0, n ? q / n : 0); };
    for (const x of c.cx) { const xo0 = Math.round(x - ho), xo1 = Math.round(x + ho), yo0 = Math.max(0, Math.round(c.cy - ho)), yo1 = Math.min(hh - 1, Math.round(c.cy + ho)), xi0 = Math.round(x - hi), xi1 = Math.round(x + hi), yi0 = Math.round(c.cy - hi), yi1 = Math.round(c.cy + hi), o = [];
      mean(yo0, Math.max(yo0, yi0 - 1), xo0, xo1, o); mean(Math.min(yi1 + 1, yo1), yo1, xo0, xo1, o); mean(yo0, yo1, xo0, xi0 - 1, o); mean(yo0, yo1, Math.min(xi1 + 1, xo1), xo1, o); F.push(o); }
    const odd = F.map((v, k) => { let s = 0; for (let j = 0; j < 12; j++) { const t = F.filter((_, i) => i !== k).map(z => z[j]).sort((a, b) => a - b), m = (t[3] + t[4]) / 2; s += (v[j] - m) ** 2; } return Math.sqrt(s); });
    let k = 0; for (let i = 1; i < 9; i++) if (odd[i] > odd[k]) k = i; let sec = 0; for (let i = 0; i < 9; i++) if (Math.abs(i - k) > 1) sec = Math.max(sec, odd[i]); if (odd[k] > 8 && odd[k] > 1.25 * sec) r.slot = k;
    const y0 = Math.max(0, B0 + Math.floor(hh - 39.5 * c.g)), y1 = B0 + Math.ceil(hh - 29.5 * c.g); for (let y = y0; y < y1; y++) for (let x = Math.floor(c.a0); x < c.a0 + 82 * c.g; x++) { const p = (y * W + x) * 4; if (d[p] > 170 && d[p + 1] < 80 && d[p + 2] < 80) r.hearts++; }
    return r; };

  A.step = function (d, detect) { shrink(d, small); const cam = A.shift(), hud = A.hud(d); let box = null; if (detect && net) box = net.detect(small);
    // the hand and what it holds: movement of the lower right corner, to see swings (compared with the middle of the picture)
    return {cam, hud, box}; };
  A.reset = () => { pre = pim = null; };
  A.small = small; A.f = f; return A;
}

// ---- the detector: 192x108x3 -> 48x27 x (score, dx, dy, log w, log h); weights from train.py, 6 bit a weight
const ARCH = [[3, 12, 2, 1], [3, 16, 2, 1], [3, 16, 1, 1], [3, 16, 1, 2], [3, 16, 1, 4], [3, 16, 1, 1], [3, 16, 1, 3], [1, 5, 1, 1]], C64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
function net(q, meta) { // q: all weights as one base64 character each; meta: per layer [scale, biases...]
  let ci = 3, k = 0; const L = ARCH.map(([ks, co, st, dl], i) => { const n = ks * ks * ci * co, w = new Float32Array(n); for (let j = 0; j < n; j++) w[j] = (C64.indexOf(q[k++]) - 32) * meta[i][0]; const l = {ks, co, st, dl, ci, w, b: meta[i].slice(1), relu: i < 7, res: i > 1 && i < 7}; ci = co; return l; });
  function conv(x, h, w, l) { const {ks, co, st, dl, ci, w: K, b} = l, oh = Math.ceil(h / st), ow = Math.ceil(w / st), o = new Float32Array(oh * ow * co), ph = Math.max(0, (oh - 1) * st + (ks - 1) * dl + 1 - h) >> 1, pw = Math.max(0, (ow - 1) * st + (ks - 1) * dl + 1 - w) >> 1;
    for (let y = 0; y < oh; y++) for (let u = 0; u < ow; u++) { const q = (y * ow + u) * co; for (let c = 0; c < co; c++) o[q + c] = b[c];
      for (let i = 0; i < ks; i++) { const yy = y * st - ph + i * dl; if (yy < 0 || yy >= h) continue; for (let j = 0; j < ks; j++) { const xx = u * st - pw + j * dl; if (xx < 0 || xx >= w) continue; const p = (yy * w + xx) * ci; let z = (i * ks + j) * ci * co; for (let a = 0; a < ci; a++) { const v = x[p + a]; if (v === 0) { z += co; continue; } for (let c = 0; c < co; c++) o[q + c] += v * K[z++]; } } }
      for (let c = 0; c < co; c++) { if (l.relu && o[q + c] < 0) o[q + c] = 0; if (l.res) o[q + c] += x[q + c]; } } return [o, oh, ow]; }
  return {detect(small) { let x = new Float32Array(SW * SH * 3), h = SH, w = SW; for (let i = 0; i < x.length; i++) x[i] = small[i] / 127.5 - 1; for (const l of L) [x, h, w] = conv(x, h, w, l);
      const o = x, R = [], sc = W / w;
      for (let y = 0; y < h; y++) for (let u = 0; u < w; u++) { const p = (y * w + u) * 5, s = o[p]; if (s < -1.5) continue; let top = true; for (let a = -1; a < 2 && top; a++) for (let b = -1; b < 2; b++) { const yy = y + a, xx = u + b; if (yy >= 0 && yy < h && xx >= 0 && xx < w && o[(yy * w + xx) * 5] > s) { top = false; break; } } if (!top) continue;
        R.push([1 / (1 + Math.exp(-s)), (u + .5 + o[p + 1]) * sc, (y + .5 + o[p + 2]) * sc, Math.exp(o[p + 3]) * 60, Math.exp(o[p + 4]) * 100]); }
      R.sort((a, b) => b[0] - a[0]); const K = []; for (const r of R) { if (K.some(q => Math.abs(q[1] - r[1]) < .5 * Math.max(q[3], r[3]) && Math.abs(q[2] - r[2]) < .5 * Math.max(q[4], r[4]))) continue; K.push(r); if (K.length === 2) break; } return K; }}; }

// ---- one frame -> 24 whole numbers
const FIELDS = 24; // t ms | yaw, pitch x100 deg | peak | hud x100 | slot | red heart px | hand change, middle change x10 | up to 2 players: score x100, cx, cy, w, h | first player: red share x1000, mean r g b
function recorder(A) { let hp = null, mp = null; const small = A.small;
  const patch = (x0, x1, y0, y1) => { const o = new Float32Array((x1 - x0) * (y1 - y0)); let k = 0; for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) { const p = (y * SW + x) * 3; o[k++] = small[p] + small[p + 1] + small[p + 2]; } return o; }, dif = (a, b) => { if (!b) return 0; let s = 0; for (let i = 0; i < a.length; i++) s += Math.abs(a[i] - b[i]); return s / a.length / 3 * 10; };
  return {reset() { hp = mp = null; A.reset(); }, step(d, t, det) { const r = A.step(d, det), o = new Int16Array(FIELDS), h = patch(130, 190, 58, 98), m = patch(66, 126, 10, 50); o[0] = Math.max(-32768, Math.min(32767, t)); if (r.cam) { o[1] = r.cam[0] * 100; o[2] = r.cam[1] * 100; o[3] = Math.min(32767, r.cam[2]); }
      if (r.hud) { o[4] = r.hud.ncc * 100; o[5] = r.hud.slot; o[6] = r.hud.hearts; } o[7] = dif(h, hp); o[8] = dif(m, mp); hp = h; mp = m;
      if (det) { o[9] = -1; (r.box || []).forEach((b, i) => { const k = 9 + i * 5; o[k] = b[0] * 100; for (let j = 1; j < 5; j++) o[k + j] = b[j]; }); const b = r.box && r.box[0]; if (b) { const x0 = Math.max(0, Math.round(b[1] - b[3] / 2)), x1 = Math.min(W, Math.round(b[1] + b[3] / 2)), y0 = Math.max(0, Math.round(b[2] - b[4] / 2)), y1 = Math.min(H, Math.round(b[2] + b[4] / 2)); let n = 0, red = 0, a = 0, g = 0, c = 0; for (let y = y0; y < y1; y += 2) for (let x = x0; x < x1; x += 2) { const p = (y * W + x) * 4; n++; a += d[p]; g += d[p + 1]; c += d[p + 2]; if (d[p] > 90 && d[p] > 1.5 * d[p + 1] && d[p] > 1.4 * d[p + 2]) red++; } if (n) { o[19] = red / n * 1000; o[20] = a / n; o[21] = g / n; o[22] = c / n; } } } else o[9] = -2;
      return o; }}; }
G.PK = {analyzer, net, recorder, shrink, W, H, B0, SW, SH, FIELDS};
})(typeof globalThis !== 'undefined' ? globalThis : window);
