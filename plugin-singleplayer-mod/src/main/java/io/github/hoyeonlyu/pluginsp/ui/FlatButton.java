package io.github.hoyeonlyu.pluginsp.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Flat button: filled accent (PRIMARY), dark (NORMAL), red (DANGER) or text-only (GHOST, e.g. sidebar tabs). */
public class FlatButton extends AbstractWidget {
	public enum Style { NORMAL, PRIMARY, DANGER, GHOST }

	private final Style style;
	private final Runnable onPress;
	private boolean selected;
	private boolean leftAligned;

	public FlatButton(int x, int y, int w, int h, Component label, Style style, Runnable onPress) {
		super(x, y, w, h, label);
		this.style = style;
		this.onPress = onPress;
	}

	public FlatButton selected(boolean v) {
		selected = v;
		return this;
	}

	public FlatButton leftAligned() {
		leftAligned = true;
		return this;
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		onPress.run();
	}

	@Override
	//#if MC >= 26.4
	//$$ protected void extractWidgetRenderState(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		boolean hover = isHoveredOrFocused() && active;
		int bg, fg = Ui.TEXT;
		switch (style) {
			case PRIMARY -> bg = !active ? Ui.CARD : hover ? Ui.ACCENT_HOVER : Ui.ACCENT;
			case DANGER -> {
				bg = hover ? Ui.RED_DARK_HOVER : Ui.RED_DARK;
				fg = Ui.RED;
			}
			case GHOST -> bg = selected ? Ui.CARD_HOVER : hover ? Ui.CARD : 0;
			default -> bg = hover ? Ui.CARD_HOVER : Ui.CARD;
		}
		if (!active) fg = Ui.FAINT;
		if (bg != 0) Ui.round(g, getX(), getY(), width, height, bg);
		if (style == Style.GHOST && selected) g.fill(getX(), getY() + 4, getX() + 2, getY() + height - 4, Ui.ACCENT);
		var font = Minecraft.getInstance().font;
		Component label = getMessage();
		int ty = getY() + (height - 8) / 2;
		if (leftAligned) {
			Ui.text(g, font, label, getX() + 10, ty, style == Style.GHOST && !selected ? (hover ? Ui.TEXT : Ui.MUTED) : fg);
		} else {
			String s = font.plainSubstrByWidth(label.getString(), width - 8);
			int tw = font.width(s);
			if (s.length() == label.getString().length()) Ui.text(g, font, label, getX() + (width - tw) / 2, ty, fg);
			else Ui.text(g, font, s, getX() + (width - tw) / 2, ty, fg);
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
