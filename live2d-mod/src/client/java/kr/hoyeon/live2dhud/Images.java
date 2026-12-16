package kr.hoyeon.live2dhud;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Plain ARGB pixel arrays (not premultiplied): reading, compositing with a clip mask, and good-quality shrinking. */
final class Images {
	private Images() {
	}

	/** An image as 0xAARRGGBB pixels, row by row. */
	record Img(int w, int h, int[] px) {
		static Img empty(int w, int h) {
			return new Img(w, h, new int[w * h]);
		}
	}

	static Img read(Path file) throws IOException {
		BufferedImage b;
		try (var in = Files.newInputStream(file)) {
			b = ImageIO.read(in);
		}
		if (b == null) throw new IOException("not an image: " + file.getFileName());
		int w = b.getWidth(), h = b.getHeight();
		return new Img(w, h, b.getRGB(0, 0, w, h, null, 0, w));
	}

	/** Bilinear sample at (x, y) in pixel units (pixel centres at +0.5), premultiplied result as float[4] {a, r, g, b}. */
	private static void samplePremul(Img im, float x, float y, float[] out) {
		x -= 0.5F;
		y -= 0.5F;
		int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
		float fx = x - x0, fy = y - y0;
		out[0] = out[1] = out[2] = out[3] = 0;
		for (int j = 0; j < 2; j++) {
			for (int i = 0; i < 2; i++) {
				int xx = x0 + i, yy = y0 + j;
				if (xx < 0 || yy < 0 || xx >= im.w || yy >= im.h) continue;
				float wgt = (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy);
				int c = im.px[yy * im.w + xx];
				float a = (c >>> 24) / 255F;
				out[0] += wgt * a;
				out[1] += wgt * a * ((c >> 16) & 255);
				out[2] += wgt * a * ((c >> 8) & 255);
				out[3] += wgt * a * (c & 255);
			}
		}
	}

	/**
	 * Draws {@code part} over {@code base}, keeping only what lies on the base's own pixels (alpha multiplied by the
	 * base's alpha), like the studio's clipBy. Both are placed by their canvas boxes; the part is resampled to the base's
	 * pixel grid.
	 */
	static void drawClipped(Img base, float[] baseBox, Img part, float[] partBox) {
		float sx = base.w / baseBox[2], sy = base.h / baseBox[3]; // base pixels per canvas unit
		float px = part.w / partBox[2], py = part.h / partBox[3];
		float[] s = new float[4];
		for (int y = 0; y < base.h; y++) {
			float cy = baseBox[1] + (y + 0.5F) / sy;
			float v = (cy - partBox[1]) * py;
			if (v < -1 || v > part.h + 1) continue;
			for (int x = 0; x < base.w; x++) {
				int bc = base.px[y * base.w + x];
				int ba = bc >>> 24;
				if (ba == 0) continue;
				float cx = baseBox[0] + (x + 0.5F) / sx;
				float u = (cx - partBox[0]) * px;
				if (u < -1 || u > part.w + 1) continue;
				samplePremul(part, u, v, s);
				float a = s[0] * (ba / 255F); // clipped by the base
				if (a <= 0.0001F) continue;
				float k = ba / 255F; // premultiplied source scaled by the clip
				float sr = s[1] * k, sg = s[2] * k, sb = s[3] * k;
				// source over, in premultiplied space
				float da = ba / 255F;
				float dr = ((bc >> 16) & 255) * da, dg = ((bc >> 8) & 255) * da, db = (bc & 255) * da;
				float oa = a + da * (1 - a);
				float or = sr + dr * (1 - a), og = sg + dg * (1 - a), ob = sb + db * (1 - a);
				base.px[y * base.w + x] = pack(oa, or, og, ob);
			}
		}
	}

	private static int pack(float a, float pr, float pg, float pb) {
		if (a <= 0) return 0;
		int ia = clamp(Math.round(a * 255));
		return ia << 24 | clamp(Math.round(pr / a)) << 16 | clamp(Math.round(pg / a)) << 8 | clamp(Math.round(pb / a));
	}

	private static int clamp(int v) {
		return v < 0 ? 0 : Math.min(255, v);
	}

	/**
	 * Shrinks (or enlarges) to dw x dh with area averaging in premultiplied alpha, so thin lines stay smooth and no dark
	 * fringes appear around transparent edges. A {@code pad}-pixel transparent border is added on every side so that a
	 * slightly rotated, linearly filtered quad still has soft edges.
	 */
	static Img resize(Img src, int dw, int dh, int pad) {
		float[] a = new float[src.w * src.h], r = new float[a.length], g = new float[a.length], b = new float[a.length];
		for (int i = 0; i < a.length; i++) {
			int c = src.px[i];
			float al = (c >>> 24) / 255F;
			a[i] = al;
			r[i] = al * ((c >> 16) & 255);
			g[i] = al * ((c >> 8) & 255);
			b[i] = al * (c & 255);
		}
		// horizontal pass: src.w -> dw
		float[][] h1 = {new float[dw * src.h], new float[dw * src.h], new float[dw * src.h], new float[dw * src.h]};
		float[][] in = {a, r, g, b};
		float scale = (float) src.w / dw;
		for (int x = 0; x < dw; x++) {
			float x0 = x * scale, x1 = x0 + scale;
			if (scale < 1) { // enlarging: interpolate
				float c = (x + 0.5F) * scale - 0.5F;
				x0 = Math.max(0, c);
				x1 = x0;
			}
			for (int y = 0; y < src.h; y++) {
				for (int ch = 0; ch < 4; ch++) h1[ch][y * dw + x] = area(in[ch], y * src.w, src.w, x0, x1);
			}
		}
		float[][] h2 = {new float[dw * dh], new float[dw * dh], new float[dw * dh], new float[dw * dh]};
		float vs = (float) src.h / dh;
		float[] col = new float[src.h];
		for (int x = 0; x < dw; x++) {
			for (int ch = 0; ch < 4; ch++) {
				for (int y = 0; y < src.h; y++) col[y] = h1[ch][y * dw + x];
				for (int y = 0; y < dh; y++) {
					float y0 = y * vs, y1 = y0 + vs;
					if (vs < 1) {
						float c = (y + 0.5F) * vs - 0.5F;
						y0 = Math.max(0, c);
						y1 = y0;
					}
					h2[ch][y * dw + x] = area(col, 0, src.h, y0, y1);
				}
			}
		}
		int ow = dw + 2 * pad, oh = dh + 2 * pad;
		int[] out = new int[ow * oh];
		for (int y = 0; y < dh; y++) {
			for (int x = 0; x < dw; x++) {
				int i = y * dw + x;
				out[(y + pad) * ow + x + pad] = pack(h2[0][i], h2[1][i], h2[2][i], h2[3][i]);
			}
		}
		return new Img(ow, oh, out);
	}

	/** Average of row[off .. off+n) over [x0, x1) with partial pixels weighted; x0 == x1 means cubic interpolation. */
	private static float area(float[] row, int off, int n, float x0, float x1) {
		if (x1 <= x0) { // enlarging: Catmull-Rom cubic (sharper than linear, no blocks)
			int i = (int) x0;
			float f = x0 - i;
			float p0 = row[off + Math.max(0, Math.min(i - 1, n - 1))], p1 = row[off + Math.min(i, n - 1)];
			float p2 = row[off + Math.min(i + 1, n - 1)], p3 = row[off + Math.min(i + 2, n - 1)];
			float v = p1 + 0.5F * f * (p2 - p0 + f * (2 * p0 - 5 * p1 + 4 * p2 - p3 + f * (3 * (p1 - p2) + p3 - p0)));
			// no overshoot past the neighbours (keeps edges free of halos)
			float lo = Math.min(p1, p2), hi = Math.max(p1, p2);
			return Math.max(lo, Math.min(hi, v));
		}
		float sum = 0, wsum = 0;
		int i0 = (int) x0, i1 = (int) Math.ceil(x1);
		for (int i = i0; i < i1 && i < n; i++) {
			float w = Math.min(i + 1, x1) - Math.max(i, x0);
			if (w <= 0) continue;
			sum += row[off + i] * w;
			wsum += w;
		}
		return wsum > 0 ? sum / wsum : 0;
	}
}
