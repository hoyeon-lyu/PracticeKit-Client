// The recorder of ../study22/pk.js + local.js in C (about 6 times as fast). usage: meas <weights.txt> <video> <kit> <id> <duration s> <out.bin> [seconds of fight]
// out.bin: one JSON line (kit, id, g, dur, look, seg [[start, frames], ...]) and then the rows, 24 int16 a frame. Fields: see pk.js.
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef __aarch64__
#include <arm_neon.h>
#endif
enum { W = 640, H = 360, B0 = 280, SW = 192, SH = 108, HH = H - B0, FW = 128, FH = 64, NF = 24, NP = W * H * 4 };
typedef uint8_t u8;
static double jround(double x) { return floor(x + .5); }
static int imax(int a, int b) { return a > b ? a : b; } static int imin(int a, int b) { return a < b ? a : b; }
static int dcmp(const void *a, const void *b) { double x = *(double *)a, y = *(double *)b; return (x > y) - (x < y); }
static int fcmp(const void *a, const void *b) { float x = *(float *)a, y = *(float *)b; return (x > y) - (x < y); }

// ---- small picture
static int X0[SW + 1], Y0[SH + 1]; static float small[SW * SH * 3];
static void shrink(const u8 *d) { for (int y = 0; y < SH; y++) for (int x = 0; x < SW; x++) { int r = 0, g = 0, b = 0, n = 0; for (int v = Y0[y]; v < Y0[y + 1]; v++) for (int u = X0[x]; u < X0[x + 1]; u++) { const u8 *p = d + (v * W + u) * 4; r += p[0]; g += p[1]; b += p[2]; n++; }
  float *o = small + (y * SW + x) * 3; o[0] = (double)r / n; o[1] = (double)g / n; o[2] = (double)b / n; } }

// ---- camera shift
typedef struct { int n; double c[64], s[64]; int r[128]; } Fft; static Fft TX, TY; static double HAN[FW * FH];
static void finit(Fft *t, int n) { t->n = n; for (int i = 0; i < n / 2; i++) { t->c[i] = cos(2 * M_PI * i / n); t->s[i] = -sin(2 * M_PI * i / n); } int b = 0; while (1 << b < n) b++; for (int i = 0; i < n; i++) { int v = 0; for (int k = 0; k < b; k++) v |= (i >> k & 1) << (b - 1 - k); t->r[i] = v; } }
// L transforms side by side: element i of transform l is at [i * st + l]
static void fft(const Fft *T, double *re, double *im, int st, int L, int inv) { int n = T->n;
  for (int i = 0; i < n; i++) { int j = T->r[i]; if (j > i) for (int l = 0; l < L; l++) { double t = re[i * st + l]; re[i * st + l] = re[j * st + l]; re[j * st + l] = t; t = im[i * st + l]; im[i * st + l] = im[j * st + l]; im[j * st + l] = t; } }
  for (int len = 2; len <= n; len <<= 1) { int h = len >> 1, k = n / len; for (int i = 0; i < n; i += len) for (int j = 0; j < h; j++) { double wr = T->c[j * k], wi = inv ? -T->s[j * k] : T->s[j * k]; double *restrict ra = re + (i + j) * st, *restrict ia = im + (i + j) * st, *restrict rb = re + (i + j + h) * st, *restrict ib = im + (i + j + h) * st;
    for (int l = 0; l < L; l++) { double xr = rb[l] * wr - ib[l] * wi, xi = rb[l] * wi + ib[l] * wr; rb[l] = ra[l] - xr; ib[l] = ia[l] - xi; ra[l] += xr; ia[l] += xi; } } } }
static void fft2(double *re, double *im, int inv) { static double a[FW * FH], b[FW * FH]; for (int y = 0; y < FH; y++) for (int x = 0; x < FW; x++) { a[x * FH + y] = re[y * FW + x]; b[x * FH + y] = im[y * FW + x]; } fft(&TX, a, b, FH, FH, inv); for (int y = 0; y < FH; y++) for (int x = 0; x < FW; x++) { re[y * FW + x] = a[x * FH + y]; im[y * FW + x] = b[x * FH + y]; } fft(&TY, re, im, FW, FW, inv); }
static double pre[FW * FH], pim[FW * FH]; static int havep;
static int shift(double out[3]) { static double re[FW * FH], im[FW * FH], a[FW * FH], b[FW * FH]; double m = 0; const double dps = atan(1 / (175. * SH / H)) * 180 / M_PI; int ok = 0;
  for (int y = 0; y < FH; y++) for (int x = 0; x < FW; x++) { const float *p = small + ((y + 4) * SW + x + 6) * 3; double g = (double)p[0] + p[1] + p[2]; re[y * FW + x] = g; m += g; } m /= FW * FH;
  for (int i = 0; i < FW * FH; i++) { re[i] = (re[i] - m) * HAN[i]; im[i] = 0; } fft2(re, im, 0);
  if (havep) { ok = 1; for (int i = 0; i < FW * FH; i++) { double r = pre[i] * re[i] + pim[i] * im[i], q = pim[i] * re[i] - pre[i] * im[i], n = sqrt(r * r + q * q) + 1e-6; a[i] = r / n; b[i] = q / n; } fft2(a, b, 1); int k = 0; double s = 0; for (int i = 0; i < FW * FH; i++) { a[i] = sqrt(a[i] * a[i] + b[i] * b[i]); s += a[i]; if (a[i] > a[k]) k = i; }
    int xi = k % FW, yi = k / FW; double v = a[k], l = a[yi * FW + (xi + FW - 1) % FW], r = a[yi * FW + (xi + 1) % FW], u = a[(yi + FH - 1) % FH * FW + xi], d = a[(yi + 1) % FH * FW + xi]; double x = xi + (r > l ? r / (r + v) : -l / (l + v)), y = yi + (d > u ? d / (d + v) : -u / (u + v)); if (x > FW / 2) x -= FW; if (y > FH / 2) y -= FH; out[0] = x * dps; out[1] = y * dps; out[2] = v / (s / (FW * FH)); }
  memcpy(pre, re, sizeof re); memcpy(pim, im, sizeof im); havep = 1; return ok; }

// ---- hotbar
static struct { int ok, support, y0, x0, x1; double g, a0, cy, cx[9]; float *ref; int n; } cal;
static void edge(const float *g, float *o) { int h = HH - cal.y0 - 1, w = cal.x1 - cal.x0 - 1; double m = 0, v = 0; for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int p = (y + cal.y0) * W + x + cal.x0; double e = fabs((double)g[p + 1] - g[p]) + fabs((double)g[p + W] - g[p]); o[y * w + x] = e; m += e; } int n = h * w; m /= n; for (int i = 0; i < n; i++) v += (o[i] - m) * (o[i] - m); v = sqrt(v / n) + 1e-6; for (int i = 0; i < n; i++) o[i] = (o[i] - m) / v; }
static int calibrate(u8 **bands, int n) { static float g[HH * W], gy[(HH - 1) * W], so[(HH - 1) * W]; for (int i = 0; i < HH * W; i++) { double s = 0; for (int c = 0; c < 3; c++) { int cnt[256] = {0}; for (int k = 0; k < n; k++) cnt[bands[k][i * 3 + c]]++; int a = 0, v = 0; while ((a += cnt[v]) <= n >> 1) v++; s += v; } g[i] = s / 3; }
  int N = (HH - 1) * W; for (int i = 0; i < N; i++) gy[i] = fabsf(g[i + W] - g[i]); memcpy(so, gy, sizeof so); qsort(so, N, 4, fcmp); double T = fmax(6, so[(int)floor(N * .8)]);
  static double L[HH * W / 60][2]; int nl = 0; for (int y = 0; y < HH - 1; y++) { int s = -1, last = -9;
#define END if (s >= 0) { int l = last - s + 1; if (l >= 60 && l <= W * .9 && fabs((s + last) / 2. - (W - 1) / 2.) <= 10) { L[nl][0] = l; L[nl][1] = s; nl++; } }
    for (int x = 0; x < W; x++) if (gy[y * W + x] > T) { if (x - last > 3) { END s = x; } last = x; } END }
  cal.ok = 0; if (!nl) return 0; double best = 0; int bs = -1; for (int i = 0; i < nl; i++) { int s = 0; for (int j = 0; j < nl; j++) s += fabs(L[j][0] - L[i][0]) <= 3; if (s > bs || (s == bs && L[i][0] > best)) { bs = s; best = L[i][0]; } }
  double *t = malloc(sizeof(double) * nl); int k = 0; for (int j = 0; j < nl; j++) if (fabs(L[j][0] - best) <= 3) t[k++] = L[j][0]; qsort(t, k, 8, dcmp); double len = t[k >> 1]; k = 0; for (int j = 0; j < nl; j++) if (fabs(L[j][0] - len) <= 3.5) t[k++] = L[j][1]; qsort(t, k, 8, dcmp); double a0 = t[k >> 1], q = len / 182; free(t);
  cal.g = q; cal.a0 = a0; cal.support = bs; cal.cy = HH - 11 * q; for (int j = 0; j < 9; j++) cal.cx[j] = a0 + q * (11 + 20 * j) - .5; cal.y0 = imax(0, jround(HH - 22 * q)); cal.x0 = imax(0, floor(a0)); cal.x1 = imin(W, ceil(a0 + 182 * q)); cal.n = (HH - cal.y0 - 1) * (cal.x1 - cal.x0 - 1); cal.ref = realloc(cal.ref, 4 * imax(1, cal.n)); edge(g, cal.ref); return cal.ok = 1; }
static void mean4(const u8 *d, int y0, int y1, int x0, int x1, double *o) { double a = 0, b = 0, q = 0; int n = 0; for (int y = imax(0, y0); y <= imin(HH - 1, y1); y++) for (int x = imax(0, x0); x <= imin(W - 1, x1); x++) { const u8 *p = d + ((y + B0) * W + x) * 4; a += p[0]; b += p[1]; q += p[2]; n++; } o[0] = n ? a / n : 0; o[1] = n ? b / n : 0; o[2] = n ? q / n : 0; }
static void hud(const u8 *d, double *ncc, int *slot, int *hearts) { static float g[HH * W], e[HH * W]; *slot = -1; *hearts = 0; for (int i = 0; i < HH * W; i++) { const u8 *p = d + (B0 * W + i) * 4; g[i] = (p[0] + p[1] + p[2]) / 3.; } edge(g, e); double s = 0; for (int i = 0; i < cal.n; i++) s += (double)e[i] * cal.ref[i]; *ncc = s / cal.n; if (*ncc < .4) return;
  double ho = 12.4 * cal.g, hi = 7.2 * cal.g, F[9][12], odd[9]; for (int k = 0; k < 9; k++) { double x = cal.cx[k]; int xo0 = jround(x - ho), xo1 = jround(x + ho), yo0 = imax(0, jround(cal.cy - ho)), yo1 = imin(HH - 1, jround(cal.cy + ho)), xi0 = jround(x - hi), xi1 = jround(x + hi), yi0 = jround(cal.cy - hi), yi1 = jround(cal.cy + hi);
    mean4(d, yo0, imax(yo0, yi0 - 1), xo0, xo1, F[k]); mean4(d, imin(yi1 + 1, yo1), yo1, xo0, xo1, F[k] + 3); mean4(d, yo0, yo1, xo0, xi0 - 1, F[k] + 6); mean4(d, yo0, yo1, imin(xi1 + 1, xo1), xo1, F[k] + 9); }
  for (int k = 0; k < 9; k++) { double q = 0; for (int j = 0; j < 12; j++) { double t[8]; int n = 0; for (int i = 0; i < 9; i++) if (i != k) t[n++] = F[i][j]; qsort(t, 8, 8, dcmp); double m = (t[3] + t[4]) / 2; q += (F[k][j] - m) * (F[k][j] - m); } odd[k] = sqrt(q); }
  int k = 0; for (int i = 1; i < 9; i++) if (odd[i] > odd[k]) k = i; double sec = 0; for (int i = 0; i < 9; i++) if (abs(i - k) > 1) sec = fmax(sec, odd[i]); if (odd[k] > 8 && odd[k] > 1.25 * sec) *slot = k;
  int y0 = imax(0, B0 + (int)floor(HH - 39.5 * cal.g)), y1 = B0 + (int)ceil(HH - 29.5 * cal.g); for (int y = y0; y < y1; y++) for (int x = floor(cal.a0); x < cal.a0 + 82 * cal.g; x++) { if (x < 0) continue; const u8 *p = d + (y * W + x) * 4; if (p[0] > 170 && p[1] < 80 && p[2] < 80) (*hearts)++; } }

// ---- detector
static const int AR[8][4] = {{3, 12, 2, 1}, {3, 16, 2, 1}, {3, 16, 1, 1}, {3, 16, 1, 2}, {3, 16, 1, 4}, {3, 16, 1, 1}, {3, 16, 1, 3}, {1, 5, 1, 1}}; typedef float v16 __attribute__((vector_size(64), aligned(4))); static v16 *KW[8], KB[8];
static void conv(const float *x, int h, int w, int ci, int li, float *o, int *oh_, int *ow_) { int ks = AR[li][0], co = AR[li][1], st = AR[li][2], dl = AR[li][3], oh = (h + st - 1) / st, ow = (w + st - 1) / st, ph = imax(0, (oh - 1) * st + (ks - 1) * dl + 1 - h) >> 1, pw = imax(0, (ow - 1) * st + (ks - 1) * dl + 1 - w) >> 1; int relu = li < 7, res = li > 1 && li < 7;
  // the kernel's taps of one output pixel are gathered first, then added up four inputs at a time into separate sums
#ifdef __aarch64__
#define SUMS float32x4_t s[4][4]; for (int q = 0; q < 4; q++) for (int r = 0; r < 4; r++) s[q][r] = vdupq_n_f32(0);
#define ADD(q, z, v) { const float *zz = (const float *)(z); float32_t vv = v; s[q][0] = vfmaq_n_f32(s[q][0], vld1q_f32(zz), vv); s[q][1] = vfmaq_n_f32(s[q][1], vld1q_f32(zz + 4), vv); s[q][2] = vfmaq_n_f32(s[q][2], vld1q_f32(zz + 8), vv); s[q][3] = vfmaq_n_f32(s[q][3], vld1q_f32(zz + 12), vv); }
#define TOTAL for (int r = 0; r < 4; r++) vst1q_f32(acc + r * 4, vaddq_f32(vaddq_f32(s[0][r], s[1][r]), vaddq_f32(vaddq_f32(s[2][r], s[3][r]), vld1q_f32((const float *)&KB[li] + r * 4))));
#else
#define SUMS v16 s[4] = {{0}};
#define ADD(q, z, v) s[q] += (v) * *(z);
#define TOTAL { v16 t = s[0] + s[1] + s[2] + s[3] + KB[li]; memcpy(acc, &t, 64); }
#endif
  for (int y = 0; y < oh; y++) for (int u = 0; u < ow; u++) { float acc[16]; SUMS
    for (int i = 0; i < ks; i++) { int yy = y * st - ph + i * dl; if (yy < 0 || yy >= h) continue; for (int j = 0; j < ks; j++) { int xx = u * st - pw + j * dl; if (xx < 0 || xx >= w) continue; const float *p = x + (yy * w + xx) * ci; const v16 *z = KW[li] + (i * ks + j) * ci; int a = 0; for (; a + 4 <= ci; a += 4) { ADD(0, z + a, p[a]) ADD(1, z + a + 1, p[a + 1]) ADD(2, z + a + 2, p[a + 2]) ADD(3, z + a + 3, p[a + 3]) } for (; a < ci; a++) ADD(a & 3, z + a, p[a]) } }
    TOTAL float *q = o + (y * ow + u) * co; const float *xi = x + (y * ow + u) * co; if (co == 16) { if (res) for (int c = 0; c < 16; c++) q[c] = (acc[c] > 0 ? acc[c] : 0) + xi[c]; else for (int c = 0; c < 16; c++) q[c] = acc[c] > 0 ? acc[c] : 0; } else for (int c = 0; c < co; c++) q[c] = relu && acc[c] < 0 ? 0 : acc[c]; } *oh_ = oh; *ow_ = ow; }
#if defined(__ARM_FEATURE_FP16_VECTOR_ARITHMETIC) && !defined(PLAIN)
#define FAST16 1
static float16_t *HW[7], HB[7][16];
static void half(void) { int ci = 3; for (int l = 0; l < 7; l++) { int t = AR[l][0] * AR[l][0], cp = l ? 16 : 3; HW[l] = aligned_alloc(64, (t * cp * 16 * 2 + 63) / 64 * 64); memset(HW[l], 0, t * cp * 16 * 2); const float *z = (const float *)KW[l]; for (int k = 0; k < t; k++) for (int a = 0; a < ci; a++) for (int c = 0; c < 16; c++) HW[l][(k * cp + a) * 16 + c] = z[(k * ci + a) * 16 + c]; for (int c = 0; c < 16; c++) HB[l][c] = ((const float *)&KB[l])[c]; ci = AR[l][1]; } }
#define L1(q, a, P, n) s0##q = vfmaq_laneq_f16(s0##q, vld1q_f16(z + (a) * 16), P, n); s1##q = vfmaq_laneq_f16(s1##q, vld1q_f16(z + (a) * 16 + 8), P, n);
static void conv16(const float16_t *x, int h, int w, int li, float16_t *o, int *oh_, int *ow_) { int st = AR[li][2], dl = AR[li][3], oh = (h + st - 1) / st, ow = (w + st - 1) / st, ph = imax(0, (oh - 1) * st + 2 * dl + 1 - h) >> 1, pw = imax(0, (ow - 1) * st + 2 * dl + 1 - w) >> 1, res = li > 1; const float16x8_t Z = vdupq_n_f16(0), b0 = vld1q_f16(HB[li]), b1 = vld1q_f16(HB[li] + 8);
  for (int y = 0; y < oh; y++) for (int u = 0; u < ow; u++) { float16x8_t s00 = b0, s10 = b1, s01 = Z, s11 = Z, s02 = Z, s12 = Z, s03 = Z, s13 = Z;
    for (int i = 0; i < 3; i++) { int yy = y * st - ph + i * dl; if (yy < 0 || yy >= h) continue; for (int j = 0; j < 3; j++) { int xx = u * st - pw + j * dl; if (xx < 0 || xx >= w) continue;
      if (li == 0) { const float16_t *p = x + (yy * w + xx) * 3, *z = HW[0] + (i * 3 + j) * 48; s00 = vfmaq_n_f16(s00, vld1q_f16(z), p[0]); s10 = vfmaq_n_f16(s10, vld1q_f16(z + 8), p[0]); s01 = vfmaq_n_f16(s01, vld1q_f16(z + 16), p[1]); s11 = vfmaq_n_f16(s11, vld1q_f16(z + 24), p[1]); s02 = vfmaq_n_f16(s02, vld1q_f16(z + 32), p[2]); s12 = vfmaq_n_f16(s12, vld1q_f16(z + 40), p[2]); continue; }
      const float16_t *p = x + (yy * w + xx) * 16, *z = HW[li] + (i * 3 + j) * 256; float16x8_t P = vld1q_f16(p), Q = vld1q_f16(p + 8);
      L1(0, 0, P, 0) L1(1, 1, P, 1) L1(2, 2, P, 2) L1(3, 3, P, 3) L1(0, 4, P, 4) L1(1, 5, P, 5) L1(2, 6, P, 6) L1(3, 7, P, 7) L1(0, 8, Q, 0) L1(1, 9, Q, 1) L1(2, 10, Q, 2) L1(3, 11, Q, 3) if (li > 1) { L1(0, 12, Q, 4) L1(1, 13, Q, 5) L1(2, 14, Q, 6) L1(3, 15, Q, 7) } } }
    float16_t *q = o + (y * ow + u) * 16; const float16_t *r = x + (y * ow + u) * 16; float16x8_t a = vmaxq_f16(vaddq_f16(vaddq_f16(s00, s01), vaddq_f16(s02, s03)), Z), b = vmaxq_f16(vaddq_f16(vaddq_f16(s10, s11), vaddq_f16(s12, s13)), Z); if (res) { a = vaddq_f16(a, vld1q_f16(r)); b = vaddq_f16(b, vld1q_f16(r + 8)); } vst1q_f16(q, a); vst1q_f16(q + 8, b); } *oh_ = oh; *ow_ = ow; }
#endif
static int detect(double B[2][5]) { int h = SH, w = SW, ci = 3;
#ifdef FAST16
  static float16_t a[SW * SH * 16], b[SW * SH * 16]; static float fx[SW * SH * 5]; float16_t *f = a, *g = b; for (int i = 0; i < SW * SH * 3; i++) f[i] = small[i] / 127.5f - 1; for (int l = 0; l < 7; l++) { conv16(f, h, w, l, g, &h, &w); float16_t *t = f; f = g; g = t; }
  static float ff[SW * SH * 16]; for (int i = 0; i < h * w * 16; i++) ff[i] = f[i]; conv(ff, h, w, 16, 7, fx, &h, &w); float *x = fx; (void)ci;
#else
  static float a[SW * SH * 16], b[SW * SH * 16]; float *x = a, *o = b; for (int i = 0; i < SW * SH * 3; i++) x[i] = small[i] / 127.5 - 1; for (int l = 0; l < 8; l++) { conv(x, h, w, ci, l, o, &h, &w); ci = AR[l][1]; float *t = x; x = o; o = t; }
#endif
  static double R[4096][5]; int n = 0; double sc = (double)W / w; for (int y = 0; y < h; y++) for (int u = 0; u < w; u++) { float *p = x + (y * w + u) * 5, s = p[0]; if (s < -1.5) continue; int top = 1; for (int i = -1; i < 2 && top; i++) for (int j = -1; j < 2; j++) { int yy = y + i, xx = u + j; if (yy >= 0 && yy < h && xx >= 0 && xx < w && x[(yy * w + xx) * 5] > s) { top = 0; break; } } if (!top || n >= 4096) continue;
      double r[5] = {1 / (1 + exp(-(double)s)), 0, (y + .5 + p[2]) * sc, exp(p[3]) * 60, exp(p[4]) * 100}; r[1] = (u + .5 + p[1]) * sc; int k = n++; while (k > 0 && R[k - 1][0] < r[0]) { memcpy(R[k], R[k - 1], sizeof r); k--; } memcpy(R[k], r, sizeof r); }
  int m = 0; for (int i = 0; i < n && m < 2; i++) { int bad = 0; for (int q = 0; q < m; q++) if (fabs(B[q][1] - R[i][1]) < .5 * fmax(B[q][3], R[i][3]) && fabs(B[q][2] - R[i][2]) < .5 * fmax(B[q][4], R[i][4])) bad = 1; if (!bad) memcpy(B[m++], R[i], sizeof B[0]); } return m; }

// ---- one frame -> 24 numbers
static float hp[60 * 40], mp[60 * 40]; static int havem; static void reset(void) { havep = havem = 0; }
static double patch(int x0, int y0, float *old, float *cur) { double s = 0; int k = 0; for (int y = y0; y < y0 + 40; y++) for (int x = x0; x < x0 + 60; x++, k++) { const float *p = small + (y * SW + x) * 3; cur[k] = (double)p[0] + p[1] + p[2]; if (havem) s += fabs((double)cur[k] - old[k]); } return havem ? s / k / 3 * 10 : 0; }
static void step(const u8 *d, int t, int det, int16_t *o) { memset(o, 0, NF * 2); shrink(d); double c[3]; int hc = shift(c), slot, hearts; double ncc = 0; hud(d, &ncc, &slot, &hearts); static float h[2400], m[2400]; o[0] = t; if (hc) { o[1] = (int)(c[0] * 100); o[2] = (int)(c[1] * 100); o[3] = (int)fmin(32767, c[2]); } o[4] = (int)(ncc * 100); o[5] = slot; o[6] = hearts; o[7] = (int)patch(130, 58, hp, h); o[8] = (int)patch(66, 10, mp, m); memcpy(hp, h, sizeof h); memcpy(mp, m, sizeof m); havem = 1;
  if (!det) { o[9] = -2; return; } double B[2][5]; int n = detect(B); o[9] = -1; for (int i = 0; i < n; i++) { int k = 9 + i * 5; o[k] = (int)(B[i][0] * 100); for (int j = 1; j < 5; j++) o[k + j] = (int)B[i][j]; }
  if (n) { double *b = B[0]; int x0 = imax(0, jround(b[1] - b[3] / 2)), x1 = imin(W, jround(b[1] + b[3] / 2)), y0 = imax(0, jround(b[2] - b[4] / 2)), y1 = imin(H, jround(b[2] + b[4] / 2)), k = 0, red = 0; double a = 0, g = 0, q = 0; for (int y = y0; y < y1; y += 2) for (int x = x0; x < x1; x += 2) { const u8 *p = d + (y * W + x) * 4; k++; a += p[0]; g += p[1]; q += p[2]; if (p[0] > 90 && p[0] > 1.5 * p[1] && p[0] > 1.4 * p[2]) red++; } if (k) { o[19] = (int)((double)red / k * 1000); o[20] = a / k; o[21] = g / k; o[22] = q / k; } } }

// the hotbar with the offhand slot on either side as a picture of 242x24 (one interface pixel each), median over the pictures of a fight
enum { BW = 242, BH = 24 }; static u8 bar1[40][BW * BH * 3]; static int nbar;
// the lower 58 interface pixels (hotbar, offhand, hearts, armour, food, golden hearts) ten times a second, raw, for hudread.py
enum { UH = 58 }; static void crop(const u8 *d, u8 *o, int h) { for (int y = 0; y < h; y++) for (int x = 0; x < BW; x++, o += 3) { double sx = cal.a0 + (x - 30 + .5) * cal.g - .5, sy = B0 + HH - (h - y - .5) * cal.g - .5; int ix = floor(sx), iy = floor(sy); double fx = sx - ix, fy = sy - iy; for (int c = 0; c < 3; c++) { double v = 0; for (int j = 0; j < 2; j++) for (int i = 0; i < 2; i++) v += (i ? fx : 1 - fx) * (j ? fy : 1 - fy) * d[(imin(H - 1, imax(0, iy + j)) * W + imin(W - 1, imax(0, ix + i))) * 4 + c]; o[c] = v + .5; } } }
static void takebar(const u8 *d) { if (nbar < 40) crop(d, bar1[nbar++], BH); }
static void medbar(u8 *o) { for (int i = 0; i < BW * BH * 3; i++) { int cnt[256] = {0}; for (int k = 0; k < nbar; k++) cnt[bar1[k][i]]++; int a = 0, v = 0; while (nbar && (a += cnt[v]) <= nbar >> 1) v++; o[i] = nbar ? v : 0; } }
typedef struct { double t; int play, see; } Look; typedef struct { double t, s; } Win;
int main(int c, char **v) { if (c < 7) return 2; const char *f = v[2], *kit = v[3], *id = v[4]; double T = atof(v[5]), budget = c > 7 ? atof(v[7]) : 64; const int Y = 16; char cmd[4096]; memset(&cal, 0, sizeof cal);
  for (int i = 0; i <= SW; i++) X0[i] = i * W / SW; for (int i = 0; i <= SH; i++) Y0[i] = i * H / SH; finit(&TX, FW); finit(&TY, FH); for (int y = 0; y < FH; y++) for (int x = 0; x < FW; x++) HAN[y * FW + x] = (.5 - .5 * cos(2 * M_PI * x / (FW - 1))) * (.5 - .5 * cos(2 * M_PI * y / (FH - 1)));
  { FILE *w = fopen(v[1], "r"); if (!w) return 3; int ci = 3; for (int l = 0; l < 8; l++) { int ks = AR[l][0], co = AR[l][1]; KW[l] = calloc(ks * ks * ci, sizeof(v16)); for (int i = 0; i < ks * ks * ci; i++) for (int j = 0; j < co; j++) if (fscanf(w, "%f", (float *)&KW[l][i] + j) != 1) return 3; for (int j = 0; j < co; j++) if (fscanf(w, "%f", (float *)&KB[l] + j) != 1) return 3; ci = co; } fclose(w);
#ifdef FAST16
    half();
#endif
  }
  FILE *out = fopen(v[6], "wb"); if (!out) return 4; static u8 fr[NP];
  // filming only: the lower 80 lines of every third picture of the given stretches; the hotbar is found in 30 of them
  if (c > 10) { double pk[64]; int snap = 0, np = 0, tot = 0, cn[64], cap = 0; u8 *A = NULL; const size_t B = HH * W * 3; for (char *q = strtok(v[8], ","); q && np < 64; q = strtok(NULL, ",")) pk[np++] = atof(q);
    for (int s = 0; s < np; s++) { char cm[4096]; snprintf(cm, sizeof cm, "ffmpeg -nostdin -v error -threads 1 -skip_frame noref -ss %.3f -i '%s' -t %d -an -vf \"fps=30,select='not(mod(n,3))',scale=640:360,format=rgb24,crop=640:80:0:280\" -vsync 0 -f rawvideo -pix_fmt rgb24 - 2>/dev/null", pk[s], f, Y); FILE *p = popen(cm, "r"); int k = 0; for (;;) { if (tot + k >= cap) A = realloc(A, (cap += 170) * B); if (k >= Y * 10 || fread(A + (tot + k) * B, 1, B, p) != B) break; k++; } while (fread(fr, 1, NP, p) == NP) {} pclose(p); cn[s] = k; tot += k; }
    u8 *bd[30]; for (int k = 0; k < 30; k++) bd[k] = A + (size_t)(tot * (k + .5) / 30) * B; if (tot < 30 || !calibrate(bd, 30)) { fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"g\":%.4f,\"bad\":\"hotbar not found again\"}\n", id, kit, cal.g); return 0; }
    // the size of the interface is a whole number of screen pixels (screens of 720, 1080, 1440, 2160 lines) and the hotbar sits in the middle: exact values where they fit
    { static const double G[] = {.5, 2 / 3., .75, 5 / 6., 1, 1.25, 4 / 3., 1.5, 5 / 3., 2}; for (int i = 0; i < 10; i++) if (fabs(cal.g - G[i]) < .03 * G[i] && fabs(cal.a0 - (320 - 91 * G[i])) < 3) { cal.g = G[i]; cal.a0 = 320 - 91 * G[i]; snap = 1; break; } }
    FILE *hf = fopen(v[9], "wb"); static u8 hb[BW * UH * 3]; for (int k = 0; k < tot; k++) { for (int i = 0; i < HH * W; i++) memcpy(fr + (B0 * W + i) * 4, A + k * B + i * 3, 3); crop(fr, hb, UH); fwrite(hb, 1, sizeof hb, hf); } fclose(hf);
    fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"g\":%.6f,\"a0\":%.2f,\"support\":%d,\"snap\":%d,\"seg\":[", id, kit, cal.g, cal.a0, cal.support, snap); for (int s = 0; s < np; s++) fprintf(out, "%s[%.3f,%d]", s ? "," : "", pk[s], cn[s]); fprintf(out, "]}\n"); fclose(out); return 0; }
  // the hotbar first, from 30 pictures over the video (jumps to the nearest key frame); then the look: every half second (every second over 20 minutes) through the whole video
  double st = T > 1200 ? 1 : .5; int cap = 2700, n = 0, nb = 0, play = 0, both = 0; u8 *bd[36]; if (T < 8) { fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"bad\":\"no pictures\"}\n", id, kit); return 0; }
  FILE *p; for (int k = 0; k < 30; k++) { snprintf(cmd, sizeof cmd, "ffmpeg -nostdin -v error -threads 1 -noaccurate_seek -ss %.2f -i '%s' -an -frames:v 1 -vf scale=640:360 -f rawvideo -pix_fmt rgba - 2>/dev/null", T * (k + .5) / 30, f); p = popen(cmd, "r"); if (fread(fr, 1, NP, p) == NP) { bd[nb] = malloc(HH * W * 3); for (int i = 0; i < HH * W; i++) memcpy(bd[nb] + i * 3, fr + (B0 * W + i) * 4, 3); nb++; } pclose(p); }
  if (nb < 12) { fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"bad\":\"no pictures\"}\n", id, kit); return 0; }
  if (!calibrate(bd, nb)) { fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"bad\":\"no hotbar\"}\n", id, kit); return 0; }
  snprintf(cmd, sizeof cmd, "ffmpeg -nostdin -v error -threads 1 -skip_frame noref -skip_loop_filter noref -i '%s' -an -vf fps=%g,scale=640:360 -f rawvideo -pix_fmt rgba - 2>/dev/null", f, 1 / st); p = popen(cmd, "r"); Look *L = malloc(sizeof *L * cap);
  while (n < cap && fread(fr, 1, NP, p) == NP) { double ncc = 0, B[2][5]; int sl, he, see = 0; hud(fr, &ncc, &sl, &he); int pl = (int)(ncc * 100) >= 40; if (pl) { shrink(fr); see = detect(B) && (int)(B[0][0] * 100) >= 35 && (int)B[0][4] > 22; } L[n] = (Look){(n + .5) * st, pl, see}; n++; play += pl; both += pl && see; } pclose(p);
  Win *w = malloc(sizeof *w * n); int nw = 0; for (int i = 0; i < n; i++) { int k = 0, a = 0, b = 0; for (int j = i; j < n && L[j].t < L[i].t + Y; j++) { k++; a += L[j].play && L[j].see; b += L[j].play; } if (k > 2 && L[i].t + Y <= T) w[nw++] = (Win){L[i].t, (double)a / k + .3 * b / k}; }
  double pk[256]; int np = 0; char *used = calloc(nw + 1, 1); while (np < 256 && np * Y < budget) { int b = -1; for (int i = 0; i < nw; i++) if (!used[i] && (b < 0 || w[i].s > w[b].s)) b = i; if (b < 0 || w[b].s < .55) break; used[b] = 1; int ok = 1; for (int i = 0; i < np; i++) if (fabs(pk[i] - w[b].t) < Y) ok = 0; if (ok) pk[np++] = w[b].t; } qsort(pk, np, 8, dcmp);
  if (c > 8 && strcmp(v[8], "-")) { np = 0; for (char *q = strtok(v[8], ","); q && np < 256; q = strtok(NULL, ",")) pk[np++] = atof(q); } // the stretches given instead (to compare with another run)
  FILE *hf = c > 9 ? fopen(v[9], "wb") : NULL; static u8 hb[BW * UH * 3];
  u8 *bars = calloc(np + 1, BW * BH * 3); int bn[256];
  int16_t *rows = malloc((size_t)NF * 2 * (np + 1) * Y * 31); int tot = 0, cnt[256];
  for (int s = 0; s < np; s++) { reset(); nbar = 0; snprintf(cmd, sizeof cmd, "ffmpeg -nostdin -v error -threads 1 -ss %.3f -i '%s' -t %d -an -vf fps=30,scale=640:360 -f rawvideo -pix_fmt rgba - 2>/dev/null", pk[s], f, Y); p = popen(cmd, "r"); int k = 0; while (k < Y * 30 && fread(fr, 1, NP, p) == NP) { if (hf && k % 3 == 0) { crop(fr, hb, UH); fwrite(hb, 1, sizeof hb, hf); } step(fr, (int)jround(k * 1000 / 30.), 1, rows + (tot + k) * NF); if (k % 24 == 0 && rows[(tot + k) * NF + 4] >= 55) takebar(fr); k++; } while (fread(fr, 1, NP, p) == NP) {} pclose(p); cnt[s] = k; tot += k; bn[s] = nbar; medbar(bars + (size_t)s * BW * BH * 3); }
  fprintf(out, "{\"id\":\"%s\",\"kit\":\"%s\",\"g\":%.6f,\"support\":%d,\"dur\":%.1f,\"look\":%d,\"play\":%.3f,\"fight\":%.3f,\"seg\":[", id, kit, cal.g, cal.support, T, n, (double)play / imax(1, n), (double)both / imax(1, n)); for (int s = 0; s < np; s++) fprintf(out, "%s[%.3f,%d]", s ? "," : "", pk[s], cnt[s]); fprintf(out, "],\"bar\":["); for (int s = 0; s < np; s++) fprintf(out, "%s%d", s ? "," : "", bn[s]); fprintf(out, "]%s}\n", np ? "" : ",\"bad\":\"no fight found\""); fwrite(rows, NF * 2, tot, out); fwrite(bars, BW * BH * 3, np, out); fclose(out); if (hf) fclose(hf); return 0; }
