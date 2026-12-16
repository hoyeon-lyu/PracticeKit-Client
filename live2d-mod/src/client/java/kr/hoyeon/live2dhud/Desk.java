package kr.hoyeon.live2dhud;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A standing desk in front of the character with a keyboard and a mouse on a pad, drawn in perspective (seen from the
 * front and a little above) into images in the character's canvas units, so they scale and move with her like her own
 * parts. The arms reach forward (shortened, turned inward) so the screen-left hand rests on the WASD keys and the
 * other on the mouse; the hands are drawn over the desk. Each game key that is shown has its own "lit" image, drawn
 * while the key is held.
 */
final class Desk {
	static final float ARM_ANGLE = 0F; // the arms hang naturally; the desk comes to the hands
	static final float ARM_SCALE = 0.94F; // arm length, a little foreshortened (reaching forward)
	private static final float RES = 3F; // image pixels per canvas unit

	/**
	 * The layers, which game key each lit layer shows, the figure's extent with the desk (canvas x, y, w, h), and
	 * whether the mouse is on the screen's left (under the character's right hand).
	 */
	record Built(List<CharacterPack.Layer> layers, Map<CharacterPack.Layer, Keys.Key> keys, float[] extent, boolean mouseLeft,
		Map<Keys.Key, float[]> keyAt, float[] rest, float[] grip, java.util.Set<CharacterPack.Layer> onMouse) {
		/** {key top x, y} in canvas units of a game key, null if the keyboard has no such key. */
		float[] at(Keys.Key k) {
			return keyAt.get(k);
		}
	}

	private Desk() {
	}

	static float armAngle(CharacterPack.Layer arm) {
		return arm.side == 'L' ? ARM_ANGLE : -ARM_ANGLE;
	}

	private static final Map<CharacterPack.Layer, float[]> TIPS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

	/**
	 * The fingertips relative to the shoulder, arm as drawn: {x, y}. Found in the arm's picture: the middle of the
	 * lowest rows of solid pixels (the hand hangs at the bottom, wherever it is across the sleeve).
	 */
	static float[] tip(CharacterPack.Layer l) {
		return TIPS.computeIfAbsent(l, Desk::findTip);
	}

	private static float[] findTip(CharacterPack.Layer l) {
		Images.Img im = l.image;
		int w = im.w(), h = im.h();
		int bottom = -1;
		for (int y = h - 1; y >= 0 && bottom < 0; y--) {
			int n = 0;
			for (int x = 0; x < w; x++) if ((im.px()[y * w + x] >>> 24) > 128) n++;
			if (n >= Math.max(2, w / 100)) bottom = y;
		}
		if (bottom < 0) return new float[]{l.box[0] + l.box[2] / 2 - l.pivot[0], l.box[1] + l.box[3] * 0.97F - l.pivot[1]};
		// the fingers: the solid pixels in the bottom 6 % of the picture, weighted towards the very tips
		int band = Math.max(2, h * 6 / 100);
		double sx = 0, sw = 0;
		for (int y = Math.max(0, bottom - band); y <= bottom; y++) {
			double wy = 1 + (y - (bottom - band)) / (double) band;
			for (int x = 0; x < w; x++) {
				if ((im.px()[y * w + x] >>> 24) > 128) {
					sx += x * wy;
					sw += wy;
				}
			}
		}
		float ix = (float) (sx / Math.max(1e-6, sw)), iy = bottom - band * 0.25F;
		float cx = l.box[0] + (ix + 0.5F) / w * l.box[2], cy = l.box[1] + (iy + 0.5F) / h * l.box[3];
		return new float[]{cx - l.pivot[0], cy - l.pivot[1]};
	}

	/** Where a reaching hand's fingertips rest (canvas units), the arm shortened a little and turned. */
	static float[] hand(CharacterPack.Layer l) {
		float[] t = tip(l);
		float a = (float) Math.toRadians(armAngle(l));
		float hx = t[0], hy = t[1] * ARM_SCALE;
		float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
		return new float[]{l.pivot[0] + hx * cos - hy * sin, l.pivot[1] + hx * sin + hy * cos};
	}

	/** The desk's perspective: across a (-1 .. 1) and depth d (0 front edge .. 1 back edge) to canvas units. */
	private record View(float cx, float yFront, float yBack, float half) {
		float x(float a, float d) {
			return cx + a * half * (1 - 0.18F * d);
		}

		float y(float d) {
			return yFront - (yFront - yBack) * d;
		}

		float a(float x, float d) {
			return (x - cx) / (half * (1 - 0.18F * d));
		}

		float d(float y) {
			return (yFront - y) / (yFront - yBack);
		}
	}

	/**
	 * mouseLeft: the mouse under the screen-left hand (the character's right hand, for a right-handed player: she
	 * mirrors the player), the keyboard under the other one. The keyboard faces her: from the viewer it is turned
	 * around, space bar at the back, WASD on her left.
	 */
	static Built build(CharacterPack p, boolean mouseLeft) {
		CharacterPack.Layer left = null, right = null;
		for (CharacterPack.Layer l : p.layers) {
			if (l.role != CharacterPack.Role.ARM) continue;
			if (l.side == 'L') right = l;
			else left = l;
		}
		float[] ext = p.extent;
		float cxFig = ext[0] + ext[2] / 2;
		float[] sl = left != null ? hand(left) : new float[]{cxFig - 90, ext[1] + ext[3] * 0.6F};
		float[] sr = right != null ? hand(right) : new float[]{cxFig + 90, sl[1]};
		float[] hl = mouseLeft ? sr : sl; // the keyboard hand
		float[] hr = mouseLeft ? sl : sr; // the mouse hand
		float handY = Math.max(hl[1], hr[1]);
		View v = new View((hl[0] + hr[0]) / 2, handY + 80, Math.min(hl[1], hr[1]) - 70, Math.max(300, ext[2] * 0.62F));
		float bottom = ext[1] + ext[3];

		// the desk image covers the desk top, its front and the legs
		float x0 = v.x(-1, 0) - 6, x1 = v.x(1, 0) + 6, y0 = v.yBack() - 12, y1 = bottom;
		float thick = 34;
		List<CharacterPack.Layer> layers = new ArrayList<>();
		Map<CharacterPack.Layer, Keys.Key> keys = new HashMap<>();

		// keyboard placement: about 61 % of a keyboard (Esc .. Enter columns); her WASD under the keyboard hand, the
		// keyboard reaching away from the mouse
		float dHand = v.d(hl[1] + 6);
		float unitX = 27; // one key, canvas units at the front edge
		float kbCols = 13.5F;
		float kbFront = Math.max(0.04F, dHand - 0.34F), kbBack = Math.min(0.96F, dHand + 0.40F);
		float aUnit = unitX / v.half();
		float handA = v.a(hl[0], dHand);
		float mouseA = v.a(hr[0], v.d(hr[1] + 6)), mouseD = v.d(hr[1] + 6);
		// her left is the screen's right: WASD (about 2.6 keys from her left edge) sits under the hand
		float kbA1 = handA + 2.6F * aUnit, kbA0 = kbA1 - kbCols * aUnit;
		if (mouseLeft && kbA0 < mouseA + 0.16F) {
			float shift = mouseA + 0.16F - kbA0;
			kbA0 += shift;
			kbA1 += shift;
		} else if (!mouseLeft && kbA1 > mouseA - 0.16F) {
			float shift = kbA1 - (mouseA - 0.16F);
			kbA0 -= shift;
			kbA1 -= shift;
		}

		BufferedImage img = image(x1 - x0, y1 - y0);
		Graphics2D g = graphics(img, x0, y0);
		// legs (behind the top), then the top and its front edge
		float legW = 24;
		for (float a : new float[]{-0.93F, 0.93F}) {
			float lx = v.x(a, 0) - legW / 2;
			g.setPaint(new GradientPaint(lx, 0, new Color(58, 42, 32), lx + legW, 0, new Color(40, 29, 22)));
			g.fill(new Rectangle2D.Float(lx, v.yFront() + thick - 2, legW, bottom - (v.yFront() + thick) - 4));
			g.setColor(new Color(30, 22, 17));
			g.fill(new Rectangle2D.Float(lx - 4, bottom - 8, legW + 8, 6)); // foot
		}
		// back legs, further away (shorter, nearer the middle)
		for (float a : new float[]{-0.9F, 0.9F}) {
			float lx = v.x(a, 1) - legW * 0.4F;
			g.setColor(new Color(34, 25, 19));
			g.fill(new Rectangle2D.Float(lx, v.yBack() + 4, legW * 0.8F, bottom - v.yBack() - 30));
		}
		g.setPaint(new GradientPaint(0, v.yBack(), new Color(118, 88, 66), 0, v.yFront(), new Color(96, 70, 52)));
		g.fill(quad(v, -1, 1, 0, 1));
		g.setColor(new Color(74, 53, 40));
		g.fill(poly(v.x(-1, 0), v.yFront(), v.x(1, 0), v.yFront(), v.x(1, 0), v.yFront() + thick, v.x(-1, 0), v.yFront() + thick));
		g.setColor(new Color(150, 118, 92));
		g.setStroke(new BasicStroke(2.2F));
		g.draw(new java.awt.geom.Line2D.Float(v.x(-1, 0), v.yFront(), v.x(1, 0), v.yFront()));

		// mouse pad and mouse
		float padA = 0.2F, padD0 = Math.max(0.03F, mouseD - 0.36F), padD1 = Math.min(0.97F, mouseD + 0.3F);
		g.setColor(new Color(0, 0, 0, 60));
		g.fill(shift(quad(v, mouseA - padA, mouseA + padA, padD0, padD1), 3, 4));
		g.setColor(new Color(36, 37, 43));
		g.fill(quad(v, mouseA - padA, mouseA + padA, padD0, padD1));
		// keyboard: case, then the keys row by row (back row first)
		g.setColor(new Color(0, 0, 0, 70));
		g.fill(shift(quad(v, kbA0, kbA1, kbFront, kbBack), 3, 5));
		g.setColor(new Color(20, 21, 25));
		g.fill(poly(v.x(kbA0, kbFront), v.y(kbFront), v.x(kbA1, kbFront), v.y(kbFront), v.x(kbA1, kbFront), v.y(kbFront) + 9, v.x(kbA0, kbFront),
			v.y(kbFront) + 9));
		g.setColor(new Color(42, 44, 51));
		g.fill(quad(v, kbA0, kbA1, kbFront, kbBack));
		float[][] rows = {
			{1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.5F}, // numbers .. backspace (cut)
			{1.5F, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1}, // tab Q W E ...
			{1.75F, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1.75F}, // caps A S D ...
			{2.25F, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2.25F}, // shift Z X ...
			{1.5F, 1.25F, 1.5F, 6.25F, 1.5F, 1.5F}, // ctrl win alt space alt fn
		};
		float pad = 0.25F; // gap between keys, key units
		float depthPerRow = (kbBack - kbFront - 0.06F) / rows.length;
		List<float[]> lit = new ArrayList<>(); // {row, col, a0, a1, d0, d1}
		// drawn back to front so the nearer keys cover the sides of the ones behind
		for (int r = rows.length - 1; r >= 0; r--) {
			// her row r: the number row (0) is furthest from her = the front edge for the viewer
			float dFront = kbFront + 0.03F + r * depthPerRow, dBack = dFront + depthPerRow * 0.84F;
			float x = 0.25F; // key units from her left edge
			for (int c = 0; c < rows[r].length; c++) {
				float w = rows[r][c];
				float h0 = x + pad / 2, h1 = Math.min(x + w - pad / 2, kbCols - 0.15F);
				x += w;
				if (h1 <= h0) continue;
				float a0 = kbA1 - h1 * aUnit, a1 = kbA1 - h0 * aUnit; // mirrored for the viewer
				g.setColor(new Color(18, 19, 23)); // key side
				g.fill(quad(v, a0, a1, dFront, dBack));
				Shape top = shift(quad(v, a0 + aUnit * 0.04F, a1 - aUnit * 0.04F, dFront + depthPerRow * 0.12F, dBack), 0, -2.4F);
				g.setPaint(new GradientPaint(0, v.y(dBack), new Color(84, 87, 99), 0, v.y(dFront), new Color(66, 69, 80)));
				g.fill(top);
				if (gameKey(r, c) != null) lit.add(new float[]{r, c, a0 + aUnit * 0.04F, a1 - aUnit * 0.04F, dFront + depthPerRow * 0.12F, dBack});
			}
		}
		g.dispose();
		layers.add(layer("desk", CharacterPack.Role.DESK, img, x0, y0));

		// the mouse: its own image, so it can slide on the pad with the hand
		Shape mouse = ellipse(v, mouseA, mouseD + 0.02F, 0.075F, 0.17F);
		Rectangle2D mb = shift(mouse, 2, 4).getBounds2D().createUnion(mouse.getBounds2D());
		float mx0 = (float) mb.getX() - 3, my0 = (float) mb.getY() - 3;
		BufferedImage mimg = image((float) mb.getWidth() + 6, (float) mb.getHeight() + 6);
		Graphics2D mg = graphics(mimg, mx0, my0);
		mg.setColor(new Color(0, 0, 0, 90));
		mg.fill(shift(mouse, 2, 4));
		mg.setPaint(new GradientPaint(0, v.y(mouseD + 0.19F), new Color(86, 89, 101), 0, v.y(mouseD - 0.15F), new Color(50, 52, 60)));
		mg.fill(mouse);
		mg.setColor(new Color(24, 25, 30));
		mg.setStroke(new BasicStroke(1.6F));
		mg.draw(new java.awt.geom.Line2D.Float(v.x(mouseA, mouseD + 0.02F), v.y(mouseD + 0.02F), v.x(mouseA, mouseD - 0.15F), v.y(mouseD - 0.15F)));
		mg.draw(new java.awt.geom.Line2D.Float(v.x(mouseA - 0.075F, mouseD + 0.01F), v.y(mouseD + 0.01F), v.x(mouseA + 0.075F, mouseD + 0.01F),
			v.y(mouseD + 0.01F)));
		mg.dispose();
		java.util.Set<CharacterPack.Layer> onMouse = new java.util.HashSet<>();
		CharacterPack.Layer ml = layer("mouse", CharacterPack.Role.DESK, mimg, mx0, my0);
		layers.add(ml);
		onMouse.add(ml);

		// the lit keys and mouse buttons, each its own small image
		for (float[] k : lit) {
			Shape top = shift(quad(v, k[2], k[3], k[4], k[5]), 0, -1.2F);
			CharacterPack.Layer l = litLayer("key_" + (int) k[0] + "_" + (int) k[1], top);
			layers.add(l);
			keys.put(l, gameKey((int) k[0], (int) k[1]));
		}
		// her left button is on the screen's right
		Path2D.Float lb = half(v, mouseA, mouseD + 0.02F, false), rb = half(v, mouseA, mouseD + 0.02F, true);
		CharacterPack.Layer ll = litLayer("mouse_left", lb), rl = litLayer("mouse_right", rb);
		layers.add(ll);
		layers.add(rl);
		onMouse.add(ll);
		onMouse.add(rl);
		keys.put(ll, Keys.Key.ATTACK);
		keys.put(rl, Keys.Key.USE);
		// where the fingertips go: each key's top, WASD's middle at rest, the mouse buttons while holding it
		Map<Keys.Key, float[]> keyAt = new HashMap<>();
		for (float[] k : lit) {
			float a = (k[2] + k[3]) / 2, d = (k[4] + k[5]) / 2;
			keyAt.put(gameKey((int) k[0], (int) k[1]), new float[]{v.x(a, d), v.y(d) - 2.4F});
		}
		float[] rest = {0, 0};
		int n = 0;
		for (Keys.Key k : new Keys.Key[]{Keys.Key.FORWARD, Keys.Key.LEFT, Keys.Key.BACK, Keys.Key.RIGHT}) {
			float[] q = keyAt.get(k);
			if (q == null) continue;
			rest[0] += q[0];
			rest[1] += q[1];
			n++;
		}
		if (n > 0) {
			rest[0] /= n;
			rest[1] /= n;
		} else rest = hl.clone();
		float[] grip = {v.x(mouseA, mouseD - 0.06F), v.y(mouseD - 0.06F)}; // fingertips on the buttons
		float ex0 = Math.min(ext[0], x0), ey0 = Math.min(ext[1], y0);
		float ex1 = Math.max(ext[0] + ext[2], x1), ey1 = Math.max(ext[1] + ext[3], y1);
		return new Built(layers, keys, new float[]{ex0, ey0, ex1 - ex0, ey1 - ey0}, mouseLeft, keyAt, rest, grip, onMouse);
	}

	/** The game key at a keyboard spot (QWERTY): W, A S D, Shift, Ctrl, space. */
	private static Keys.Key gameKey(int r, int c) {
		if (r == 1 && c == 2) return Keys.Key.FORWARD;
		if (r == 2 && c == 1) return Keys.Key.LEFT;
		if (r == 2 && c == 2) return Keys.Key.BACK;
		if (r == 2 && c == 3) return Keys.Key.RIGHT;
		if (r == 3 && c == 0) return Keys.Key.SNEAK;
		if (r == 4 && c == 0) return Keys.Key.SPRINT;
		if (r == 4 && c == 3) return Keys.Key.JUMP;
		return null;
	}

	private static CharacterPack.Layer litLayer(String id, Shape s) {
		Rectangle2D b = s.getBounds2D();
		float x0 = (float) b.getX() - 3, y0 = (float) b.getY() - 3;
		BufferedImage img = image((float) b.getWidth() + 6, (float) b.getHeight() + 6);
		Graphics2D g = graphics(img, x0, y0);
		g.setColor(new Color(255, 158, 196, 110)); // glow
		g.setStroke(new BasicStroke(3F));
		g.draw(s);
		g.setPaint(new GradientPaint(0, (float) b.getY(), new Color(255, 196, 220), 0, (float) b.getMaxY(), new Color(255, 140, 186)));
		g.fill(s);
		g.dispose();
		return layer(id, CharacterPack.Role.KEY, img, x0, y0);
	}

	private static CharacterPack.Layer layer(String id, CharacterPack.Role role, BufferedImage img, float x0, float y0) {
		int w = img.getWidth(), h = img.getHeight();
		int[] px = img.getRGB(0, 0, w, h, null, 0, w);
		float[] box = {x0, y0, w / RES, h / RES};
		return new CharacterPack.Layer(id, role, (char) 0, 10_000, box, new float[]{x0, y0}, 0, 1, new Images.Img(w, h, px), "");
	}

	private static BufferedImage image(float w, float h) {
		return new BufferedImage(Math.max(1, (int) Math.ceil(w * RES)), Math.max(1, (int) Math.ceil(h * RES)), BufferedImage.TYPE_INT_ARGB);
	}

	private static Graphics2D graphics(BufferedImage img, float x0, float y0) {
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.scale(RES, RES);
		g.translate(-x0, -y0);
		return g;
	}

	private static Shape quad(View v, float a0, float a1, float d0, float d1) {
		return poly(v.x(a0, d0), v.y(d0), v.x(a1, d0), v.y(d0), v.x(a1, d1), v.y(d1), v.x(a0, d1), v.y(d1));
	}

	private static Path2D.Float poly(float... xy) {
		Path2D.Float p = new Path2D.Float();
		p.moveTo(xy[0], xy[1]);
		for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
		p.closePath();
		return p;
	}

	private static Shape shift(Shape s, float dx, float dy) {
		return java.awt.geom.AffineTransform.getTranslateInstance(dx, dy).createTransformedShape(s);
	}

	private static Shape ellipse(View v, float a, float d, float ra, float rd) {
		Path2D.Float p = new Path2D.Float();
		for (int i = 0; i <= 48; i++) {
			double t = Math.PI * 2 * i / 48;
			float aa = a + ra * (float) Math.cos(t), dd = d + rd * (float) Math.sin(t);
			if (i == 0) p.moveTo(v.x(aa, dd), v.y(dd));
			else p.lineTo(v.x(aa, dd), v.y(dd));
		}
		p.closePath();
		return p;
	}

	/** One mouse button: the front part of the mouse (away from her), on the screen's left or right of the middle line. */
	private static Path2D.Float half(View v, float a, float d, boolean screenLeft) {
		Path2D.Float p = new Path2D.Float();
		float ra = 0.075F, rd = 0.17F;
		p.moveTo(v.x(a, d), v.y(d));
		for (int i = 0; i <= 24; i++) {
			double t = screenLeft ? Math.PI + Math.PI / 2 * i / 24 : 2 * Math.PI - Math.PI / 2 * i / 24; // front quarter
			float aa = a + ra * (float) Math.cos(t) * 0.96F, dd = d + rd * (float) Math.sin(t) * 0.96F;
			p.lineTo(v.x(aa, dd), v.y(dd));
		}
		p.closePath();
		return p;
	}
}
