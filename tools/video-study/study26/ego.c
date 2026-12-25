// ego.c: the fit of ego.py (pair, run, pitch) for speed. gcc -O3 -ffast-math -fno-finite-math-only -shared -fPIC -o egofit.so ego.c -lm
#include <math.h>
#include <string.h>
#define NP 512
#define H0 1.62
typedef struct { double x, y, z; } V;
static inline int see(V p, const double *m, const double cs[6], double *o) { // cs: cos, sin of the turn; cos, sin of the pitch after
    double X = p.x - m[2], Y = p.y - m[3], Z = p.z - m[4], a = cs[0] * X - cs[1] * Z, b = cs[1] * X + cs[0] * Z, y = Y * cs[2] - b * cs[3], z = Y * cs[3] + b * cs[2];
    if (z < .02) return 0; double u = a / z, v = y / z; o[0] = u * cs[4] + v * cs[5]; o[1] = v * cs[4] - u * cs[5]; return 1; }
static inline void trig(const double *m, double p, double roll, double *cs) { cs[4] = cos(roll + m[5]); cs[5] = sin(roll + m[5]); cs[0] = cos(m[0]); cs[1] = sin(m[0]); cs[2] = cos(p + m[1]); cs[3] = sin(p + m[1]); }
static int solve(double A[6][7]) { for (int i = 0; i < 6; i++) { int b = i; for (int k = i + 1; k < 6; k++) if (fabs(A[k][i]) > fabs(A[b][i])) b = k; if (fabs(A[b][i]) < 1e-15) return 0; if (b != i) for (int j = 0; j < 7; j++) { double t = A[i][j]; A[i][j] = A[b][j]; A[b][j] = t; }
        for (int k = 0; k < 6; k++) if (k != i) { double q = A[k][i] / A[i][i]; for (int j = i; j < 7; j++) A[k][j] -= q * A[i][j]; } } return 1; }
// r: x0 y0 x1 y1 (rays). out: cost, floor points, others
void pair(const double *r, int n, double p, double roll, double h, double *m, double sig, double *out) {
    static const double E[6] = {1e-4, 1e-4, 1e-3, 1e-3, 1e-3, 1e-4}, PR[6] = {1e-9, 1e-9, 5e-5, 5e-5, 5e-5, 2e-4}; if (n > NP) n = NP; V G[NP], U[NP]; char fl[NP]; double c = cos(p), s = sin(p), cr = cos(roll), sr = sin(roll);
    for (int i = 0; i < n; i++) { double rx = r[4 * i] * cr - r[4 * i + 1] * sr, ry = r[4 * i + 1] * cr + r[4 * i] * sr; V w = {rx, ry * c + s, c - ry * s}; double L = sqrt(w.x * w.x + w.y * w.y + w.z * w.z); fl[i] = w.y > .08; double q = fl[i] ? h / w.y : 1; G[i] = (V){w.x * q, w.y * q, w.z * q}; U[i] = (V){w.x / L, w.y / L, w.z / L}; }
    for (int k = 0; k <= 8; k++) { double sk = sig * fmax(1, 24. / (1 << k)), rot[6] = {m[0], m[1], 0, 0, 0, m[5]}, cs[6], cj[6][6], mj[6][6]; trig(m, p, roll, cs); for (int j = 0; j < 6; j++) { memcpy(mj[j], m, 48); mj[j][j] += E[j]; trig(mj[j], p, roll, cj[j]); }
        double A[6][7] = {{0}}, cost = 0; int nf = 0, no = 0;
        for (int i = 0; i < n; i++) { const double *q1 = r + 4 * i + 2; double a[2], b0[2], b1[2], b[2], ea = 9, eb = 9, D[2] = {0, 0}, rho = 0; V P = {U[i].x * 1e4, U[i].y * 1e4, U[i].z * 1e4}, T = {U[i].x * 10, U[i].y * 10, U[i].z * 10};
            if (fl[i] && see(G[i], m, cs, a)) ea = hypot(a[0] - q1[0], a[1] - q1[1]);
            if (see(P, rot, cs, b0)) { if (see(T, m, cs, b1)) { D[0] = (b1[0] - b0[0]) * 10; D[1] = (b1[1] - b0[1]) * 10; } double d2 = D[0] * D[0] + D[1] * D[1]; rho = (D[0] * (q1[0] - b0[0]) + D[1] * (q1[1] - b0[1])) / (d2 + .09 * sig * sig); rho = rho < 0 ? 0 : rho > .7 ? .7 : rho; double q = 1 / fmax(rho, 1e-4); P = (V){U[i].x * q, U[i].y * q, U[i].z * q}; if (see(P, m, cs, b)) eb = hypot(b[0] - q1[0], b[1] - q1[1]); }
            int g = fl[i] && ea < eb + 1.5 * sk; double e = g ? ea : eb, za = ea / sig, zb = eb / sig, z = zb * zb + fmin(7, rho * rho / .0144); z = fmin(z, 9); if (fl[i]) z = fmin(z, za * za); cost += z;   // things that stand nearer than about 8 blocks are rare: else a wrong pitch makes the floor a crowd of them
            if (g && ea < 2 * sig) nf++; if (!g && eb < 2 * sig) no++;
            if (k == 8 || e > 60 * sig || e >= 9) continue; if (g) P = G[i]; double *B = g ? a : b, w = 1 / (1 + e * e / sk / sk), J[2][6], R[2] = {q1[0] - B[0], q1[1] - B[1]}, o[2]; w *= w; int bad = 0;
            for (int j = 0; j < 6; j++) { if (!see(P, mj[j], cj[j], o)) { bad = 1; break; } J[0][j] = (o[0] - B[0]) / E[j]; J[1][j] = (o[1] - B[1]) / E[j]; } if (bad) continue;
            double d2 = D[0] * D[0] + D[1] * D[1]; if (!g && rho > 0 && rho < .7 && d2 > .09 * sig * sig) { double q = 1 / sqrt(d2), qx = D[0] * q, qy = D[1] * q, t; for (int j = 0; j < 6; j++) { t = qx * J[0][j] + qy * J[1][j]; J[0][j] -= qx * t; J[1][j] -= qy * t; } t = qx * R[0] + qy * R[1]; R[0] -= qx * t; R[1] -= qy * t; }
            for (int x = 0; x < 2; x++) for (int j = 0; j < 6; j++) { double t = w * J[x][j]; for (int l = 0; l < 6; l++) A[j][l] += t * J[x][l]; A[j][6] += t * R[x]; } }
        if (k == 8) { out[0] = cost / n; out[1] = nf; out[2] = no; break; }
        for (int j = 0; j < 6; j++) { A[j][j] += PR[j] * n; A[j][6] -= (j < 2 ? 0 : PR[j] * n * m[j]); } if (!solve(A)) { out[0] = 9; out[1] = out[2] = 0; return; }
        for (int j = 0; j < 6; j++) { double d = A[j][6] / A[j][j]; m[j] += d > .3 ? .3 : d < -.3 ? -.3 : d; } } }
static int cmp(const void *a, const void *b) { double x = *(double *)a - *(double *)b; return x < 0 ? -1 : x > 0; }
#include <stdlib.h>
// ng: how many first guesses are tried (4; 2 is quicker). all pairs: r one after another, n[t] points each (0: none). M: t x 12 = m0..m4, cost, floor, others, pitch before, height over the floor before, roll step, roll before
double run(const double *r, const int *n, int T, double f, double p, double px, double *M, int ng) { double m[6] = {0}, roll = 0, y = 0, sum = 0; int cnt = 0;
    for (int t = 0; t < T; r += 4 * n[t], t++) { double *o = M + 12 * t; if (n[t] < 12) { for (int j = 0; j < 8; j++) o[j] = NAN; o[8] = p; o[9] = y; o[10] = 0; o[11] = roll; continue; }
        static __thread double q[4 * NP], dx[NP], dy[NP]; int N = n[t] > NP ? NP : n[t]; for (int i = 0; i < N; i++) { for (int j = 0; j < 4; j++) q[4 * i + j] = r[4 * i + j] / f; dx[i] = q[4 * i + 2] - q[4 * i]; dy[i] = q[4 * i + 3] - q[4 * i + 1]; } qsort(dx, N, 8, cmp); qsort(dy, N, 8, cmp);
        double best[6], bo[3] = {1e9}, g[4][6] = {{m[0], m[1], m[2], m[3], m[4], m[5]}, {-dx[N / 2], -dy[N / 2], 0, 0, 0, 0}, {m[0], m[1], m[2], -.27, m[4], 0}, {m[0], m[1], m[2], m[3], m[4], -.5 * roll}}, u[3]; for (int k = 0; k < ng; k++) { pair(q, N, p, roll, H0 + y, g[k], px / f, u); if (u[0] < bo[0]) { memcpy(bo, u, 24); memcpy(best, g[k], 48); } }
        memcpy(m, best, 48); memcpy(o, m, 40); o[10] = m[5]; o[11] = roll; roll = (roll + m[5]) * .97; roll = roll > .6 ? .6 : roll < -.6 ? -.6 : roll; memcpy(o + 5, bo, 24); o[8] = p; o[9] = y; y = (y - m[3]) * .97; y = y < 0 ? 0 : y > 1.4 ? 1.4 : y; p += m[1]; p = p > 1.5 ? 1.5 : p < -1.5 ? -1.5 : p; sum += bo[0]; cnt++; } return cnt ? sum / cnt : 9; }
