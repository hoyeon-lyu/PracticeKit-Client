package io.github.hoyeonlyu.pluginsp.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Flat dark design used by all server screens (not the Minecraft button look). */
public final class Ui {
	public static final int BACKDROP = 0xE60B0C0F;
	public static final int PANEL = 0xFF16171B;
	public static final int SIDEBAR = 0xFF111215;
	public static final int CARD = 0xFF1D1F24;
	public static final int CARD_HOVER = 0xFF25282E;
	public static final int BORDER = 0xFF2A2D34;
	public static final int FIELD = 0xFF0E0F12;
	public static final int TEXT = 0xFFECEDEF;
	public static final int MUTED = 0xFF8E949C;
	public static final int FAINT = 0xFF5D626A;
	public static final int ACCENT = 0xFF5B8CFF;
	public static final int ACCENT_HOVER = 0xFF7AA2FF;
	public static final int GREEN = 0xFF3DDC84;
	public static final int YELLOW = 0xFFF5C451;
	public static final int RED = 0xFFFF5C5C;
	public static final int RED_DARK = 0xFF3A1D20;
	public static final int RED_DARK_HOVER = 0xFF4A2226;

	private Ui() {}

	/** True while one of this mod's screens is open: vanilla widgets inside it are drawn in the flat style. */
	public static boolean styled() {
		var screen = net.minecraft.client.Minecraft.getInstance().gui.screen();
		return screen instanceof io.github.hoyeonlyu.pluginsp.screen.BaseScreen;
	}

	/** Rectangle with 2 px rounded corners. */
	public static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		if (w <= 4 || h <= 4) {
			g.fill(x, y, x + w, y + h, color);
			return;
		}
		g.fill(x + 2, y, x + w - 2, y + h, color);
		g.fill(x, y + 2, x + 2, y + h - 2, color);
		g.fill(x + w - 2, y + 2, x + w, y + h - 2, color);
		g.fill(x + 1, y + 1, x + 2, y + 2, color);
		g.fill(x + w - 2, y + 1, x + w - 1, y + 2, color);
		g.fill(x + 1, y + h - 2, x + 2, y + h - 1, color);
		g.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, color);
	}

	/** Rounded rectangle with a 1 px border. */
	public static void card(GuiGraphicsExtractor g, int x, int y, int w, int h, int fill, int border) {
		round(g, x, y, w, h, border);
		round(g, x + 1, y + 1, w - 2, h - 2, fill);
	}

	public static void text(GuiGraphicsExtractor g, Font font, Component c, int x, int y, int color) {
		g.text(font, c, x, y, color, false);
	}

	public static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color) {
		g.text(font, s, x, y, color, false);
	}

	public static void centered(GuiGraphicsExtractor g, Font font, Component c, int cx, int y, int color) {
		g.text(font, c, cx - font.width(c) / 2, y, color, false);
	}

	/** Word-wrapped text; returns the y below it. */
	public static int wrapped(GuiGraphicsExtractor g, Font font, Component c, int x, int y, int width, int color) {
		for (FormattedCharSequence line : font.split(c, width)) {
			g.text(font, line, x, y, color, false);
			y += 10;
		}
		return y;
	}

	public static int lines(Font font, Component c, int width) {
		return font.split(c, width).size();
	}

	/** Small round status dot. */
	public static void dot(GuiGraphicsExtractor g, int x, int y, int color) {
		g.fill(x + 1, y, x + 4, y + 5, color);
		g.fill(x, y + 1, x + 5, y + 4, color);
	}
}
