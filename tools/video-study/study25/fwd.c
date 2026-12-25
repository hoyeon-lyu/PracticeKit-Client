// small nets of hudread.py: n patches h x w x 3 (bytes) -> out. layers: 3x3 conv, relu, 2x2 max after all but the last conv; dense 1 relu; dense 2
#include <stdlib.h>
#include <string.h>
#include <math.h>
void fwd(const unsigned char *X, int n, int h, int w, int L, const int *co, float **W, float **B, int m1, int m2, float *out) {
  int mc = 0; for (int i = 0; i < L; i++) if (co[i] > mc) mc = co[i];
  float *a = malloc(sizeof(float) * (h + 2) * (w + 2) * (mc + 3)), *b = malloc(sizeof(float) * (h + 2) * (w + 2) * (mc + 3)), *q = malloc(sizeof(float) * (m1 + 16));
  for (int z = 0; z < n; z++) { const unsigned char *x = X + (size_t)z * h * w * 3; for (int i = 0; i < h * w * 3; i++) a[i] = (x[i] - 110.f) / 60.f; int H = h, V = w, ci = 3;
    for (int l = 0; l < L; l++) { int c = co[l]; const float *k = W[l];
      for (int y = 0; y < H; y++) for (int u = 0; u < V; u++) { float *restrict o = b + (y * V + u) * c; memcpy(o, B[l], sizeof(float) * c);
        for (int i = 0; i < 3; i++) { int yy = y + i - 1; if (yy < 0 || yy >= H) continue; for (int j = 0; j < 3; j++) { int xx = u + j - 1; if (xx < 0 || xx >= V) continue; const float *p = a + (yy * V + xx) * ci, *kk = k + (i * 3 + j) * ci * c; int e = 0;
          for (; e + 4 <= ci; e += 4) { float p0 = p[e], p1 = p[e + 1], p2 = p[e + 2], p3 = p[e + 3]; const float *k0 = kk + e * c, *k1 = k0 + c, *k2 = k1 + c, *k3 = k2 + c; for (int r = 0; r < c; r++) o[r] += p0 * k0[r] + p1 * k1[r] + p2 * k2[r] + p3 * k3[r]; }
          for (; e < ci; e++) { float p0 = p[e]; const float *k0 = kk + e * c; for (int r = 0; r < c; r++) o[r] += p0 * k0[r]; } } }
        for (int r = 0; r < c; r++) o[r] = o[r] > 0 ? o[r] : 0; }
      if (l < L - 1) { int H2 = H / 2, V2 = V / 2; for (int y = 0; y < H2; y++) for (int u = 0; u < V2; u++) for (int r = 0; r < c; r++) { float v = b[(2 * y * V + 2 * u) * c + r], t = b[(2 * y * V + 2 * u + 1) * c + r]; if (t > v) v = t; t = b[((2 * y + 1) * V + 2 * u) * c + r]; if (t > v) v = t; t = b[((2 * y + 1) * V + 2 * u + 1) * c + r]; if (t > v) v = t; a[(y * V2 + u) * c + r] = v; } H = H2; V = V2; }
      else { float *t = a; a = b; b = t; } ci = c; }
    int m = H * V * ci; memcpy(q, B[L], sizeof(float) * m1); for (int i = 0; i < m; i++) { float p = a[i]; if (p == 0) continue; const float *k = W[L] + (size_t)i * m1; for (int r = 0; r < m1; r++) q[r] += p * k[r]; }
    float *o = out + (size_t)z * m2; memcpy(o, B[L + 1], sizeof(float) * m2); for (int i = 0; i < m1; i++) { float p = q[i] > 0 ? q[i] : 0; const float *k = W[L + 1] + (size_t)i * m2; for (int r = 0; r < m2; r++) o[r] += p * k[r]; } }
  free(a); free(b); free(q); }
