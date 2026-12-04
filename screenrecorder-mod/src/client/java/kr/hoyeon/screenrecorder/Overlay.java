package kr.hoyeon.screenrecorder;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * What the player chose to show on screen while playing (and so in the recording when the HUD is recorded): the
 * recording time, keys being pressed with clicks per second, FPS, coordinates, the clock, the microphone level and a
 * text of their own. The settings preview draws the same thing, shrunk into its box, with sample values.
 */
final class Overlay {
	private static final ArrayDeque<Long> LEFT = new ArrayDeque<>(), RIGHT = new ArrayDeque<>();
	private static boolean wasLeft, wasRight;

	private Overlay() {
	}

	/** Every frame: counts clicks (a press is a change from up to down). */
	static void poll() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options == null) return;
		long now = System.currentTimeMillis();
		boolean l = mc.options.keyAttack.isDown(), r = mc.options.keyUse.isDown();
		if (l && !wasLeft) LEFT.add(now);
		if (r && !wasRight) RIGHT.add(now);
		wasLeft = l;
		wasRight = r;
		while (!LEFT.isEmpty() && now - LEFT.peekFirst() > 1000) LEFT.pollFirst();
		while (!RIGHT.isEmpty() && now - RIGHT.peekFirst() > 1000) RIGHT.pollFirst();
	}

	/** The HUD element. */
	static void hud(GuiGraphicsExtractor g) {
		RecConfig c = Recorder.config();
		if (!c.anyOverlay()) return;
		draw(g, c, g.guiWidth(), g.guiHeight(), false);
	}

	/**
	 * Draws the overlays for a screen of {@code w} x {@code h} (GUI units). {@code sample}: the preview - example values,
	 * so every switched-on item shows even when it has nothing to show yet.
	 */
	static void draw(GuiGraphicsExtractor g, RecConfig c, int w, int h, boolean sample) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		float scale = (float) c.overlayScale;
		int sw = Math.round(w / scale), sh = Math.round(h / scale);
		g.pose().pushMatrix();
		g.pose().scale(scale, scale);
		List<Line> lines = new ArrayList<>();
		if (c.overlayTimer) {
			boolean rec = Recorder.recording();
			if (rec || sample) {
				long s = sample && !rec ? 83 : Recorder.seconds();
				boolean blink = (System.currentTimeMillis() / 500) % 2 == 0;
				lines.add(new Line((blink ? "● " : "  ") + String.format("REC %d:%02d", s / 60, s % 60), 0xFFFF5555));
			} else if (Recorder.replayRunning()) {
				lines.add(new Line("◉ REPLAY", 0xFF55FFFF));
			}
		}
		if (c.overlayFps) lines.add(new Line(mc.getFps() + " FPS", 0xFFFFFFFF));
		if (c.overlayCps) lines.add(new Line("CPS " + (sample && LEFT.isEmpty() ? 9 : LEFT.size()) + " | " + RIGHT.size(), 0xFFFFFFFF));
		if (c.overlayCoords) {
			if (mc.player != null) {
				lines.add(new Line(String.format("XYZ %d / %d / %d", (int) Math.floor(mc.player.getX()), (int) Math.floor(mc.player.getY()),
					(int) Math.floor(mc.player.getZ())), 0xFFFFFFFF));
			} else if (sample) {
				lines.add(new Line("XYZ 120 / 64 / -35", 0xFFFFFFFF));
			}
		}
		if (c.overlayClock) {
			LocalTime t = LocalTime.now();
			lines.add(new Line(String.format("%02d:%02d", t.getHour(), t.getMinute()), 0xFFFFFFFF));
		}
		if (c.overlayMic) {
			float lv = Recorder.micLevel();
			if (lv < 0 && sample) lv = 0.4F;
			if (lv >= 0) lines.add(new Line(Recorder.muted() ? "MIC OFF" : "MIC " + bar(lv), Recorder.muted() ? 0xFFAAAAAA : 0xFF55FF55));
		}
		if (!c.watermark.isBlank()) lines.add(new Line(c.watermark, 0xFFFFFFFF));
		if (!lines.isEmpty()) drawLines(g, font, c, lines, c.overlayCorner, sw, sh);
		if (c.overlayKeys) drawKeys(g, font, c, c.keysCorner, sw, sh, sample);
		g.pose().popMatrix();
	}

	private record Line(String text, int color) {
	}

	private static String bar(float level) {
		// loudness on a log scale: -48 dB empty, 0 dB full
		double db = level <= 0 ? -100 : 20 * Math.log10(level);
		int n = (int) Math.round(Math.max(0, Math.min(1, (db + 48) / 48)) * 8);
		return "|".repeat(n) + ".".repeat(8 - n);
	}

	private static void drawLines(GuiGraphicsExtractor g, Font font, RecConfig c, List<Line> lines, String corner, int sw, int sh) {
		int wMax = 0;
		for (Line l : lines) wMax = Math.max(wMax, font.width(l.text()));
		int lh = 10, pad = 3, m = 4;
		int bw = wMax + pad * 2, bh = lines.size() * lh + pad * 2 - 1;
		boolean right = corner.endsWith("right"), bottom = corner.startsWith("bottom");
		int x = right ? sw - m - bw : m, y = bottom ? sh - m - bh - (corner.equals("bottom_left") || corner.equals("bottom_right") ? 22 : 0) : m;
		if (c.overlayBackground) g.fill(x, y, x + bw, y + bh, 0x90000000);
		int ty = y + pad;
		for (Line l : lines) {
			int tx = right ? x + bw - pad - font.width(l.text()) : x + pad;
			g.text(font, l.text(), tx, ty, l.color(), true);
			ty += lh;
		}
	}

	/** W A S D, jump, and the two mouse actions with their clicks per second; pressed ones light up. */
	private static void drawKeys(GuiGraphicsExtractor g, Font font, RecConfig c, String corner, int sw, int sh, boolean sample) {
		Minecraft mc = Minecraft.getInstance();
		int k = 18, gap = 2, wide = k * 3 + gap * 2;
		int bw = wide, bh = k * 4 + gap * 3;
		boolean right = corner.endsWith("right"), bottom = corner.startsWith("bottom");
		int m = 4;
		int x = right ? sw - m - bw : m, y = bottom ? sh - m - bh - 22 : m;
		if (!bottom && corner.equals(c.overlayCorner) && c.anyOverlay()) y += 4 + 10 * 7; // under the info box
		var o = mc.options;
		key(g, font, c, o.keyUp, x + k + gap, y, k, k, sample);
		key(g, font, c, o.keyLeft, x, y + k + gap, k, k, false);
		key(g, font, c, o.keyDown, x + k + gap, y + k + gap, k, k, false);
		key(g, font, c, o.keyRight, x + (k + gap) * 2, y + k + gap, k, k, false);
		int mw = (wide - gap) / 2;
		mouse(g, font, c, o.keyAttack, x, y + (k + gap) * 2, mw, k, LEFT.size());
		mouse(g, font, c, o.keyUse, x + mw + gap, y + (k + gap) * 2, wide - mw - gap, k, RIGHT.size());
		key(g, font, c, o.keyJump, x, y + (k + gap) * 3, wide, k - 6, false);
	}

	private static void key(GuiGraphicsExtractor g, Font font, RecConfig c, KeyMapping km, int x, int y, int w, int h, boolean lit) {
		boolean down = km.isDown() || lit;
		g.fill(x, y, x + w, y + h, down ? 0xC0FFFFFF : c.overlayBackground ? 0x90000000 : 0x40000000);
		String label = shortName(km);
		g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, down ? 0xFF000000 : 0xFFFFFFFF, false);
	}

	private static void mouse(GuiGraphicsExtractor g, Font font, RecConfig c, KeyMapping km, int x, int y, int w, int h, int cps) {
		boolean down = km.isDown();
		g.fill(x, y, x + w, y + h, down ? 0xC0FFFFFF : c.overlayBackground ? 0x90000000 : 0x40000000);
		String label = shortName(km);
		int color = down ? 0xFF000000 : 0xFFFFFFFF;
		if (c.overlayCps) {
			String t = label + " " + cps;
			g.text(font, t, x + (w - font.width(t)) / 2, y + (h - 8) / 2, color, false);
		} else {
			g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, color, false);
		}
	}

	/** The bound key, short: "W", "LMB", "SPACE" -> "___". */
	private static String shortName(KeyMapping km) {
		String n = km.getTranslatedKeyMessage().getString();
		String low = n.toLowerCase(java.util.Locale.ROOT);
		if (low.contains("left button") || low.equals("button 1") || n.contains("왼쪽")) return "LMB";
		if (low.contains("right button") || low.equals("button 2") || n.contains("오른쪽")) return "RMB";
		if (low.equals("space") || n.equals("스페이스") || n.equals("스페이스 바")) return "―――";
		return n.length() > 4 ? n.substring(0, 4) : n;
	}
}
