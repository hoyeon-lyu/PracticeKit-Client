package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The settings screen's live picture: while the screen is open, each frame the world (before the HUD and the menu are
 * drawn on it) is scaled into a small texture on the graphics card. Nothing is read back to the CPU, so it costs
 * next to nothing, and it is freed a second after the screen closes.
 */
final class Preview {
	private static final int HEIGHT = 270;
	private static PreviewTexture tex;
	/** Replaced last frame: the screen may still have this frame's draw of it queued, so it is closed one frame later. */
	private static PreviewTexture retired;
	private static long wantedUntil;

	private Preview() {
	}

	/** The screen draws the preview this frame (keeps it alive). */
	static void want() {
		wantedUntil = System.nanoTime() + 1_000_000_000L;
	}

	/** Render thread, after the world, before the HUD. */
	static void update(RenderTarget main) {
		if (retired != null) {
			retired.close();
			retired = null;
		}
		if (System.nanoTime() > wantedUntil) {
			if (tex != null) {
				retired = tex;
				tex = null;
			}
			return;
		}
		int h = Math.min(HEIGHT, Math.max(2, main.height));
		int w = Math.max(2, (int) Math.round(main.width * (h / (double) Math.max(1, main.height))));
		if (tex != null && (tex.width != w || tex.height != h)) {
			retired = tex; // not closed yet: the GUI may already hold its view for this frame
			tex = null;
		}
		if (tex == null) tex = new PreviewTexture(w, h);
		tex.update(main);
	}

	/** The latest picture in the box, or false when there is none yet (no world open). */
	static boolean draw(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
		if (tex == null) return false;
		tex.draw(g, x0, y0, x1, y1);
		return true;
	}
}
