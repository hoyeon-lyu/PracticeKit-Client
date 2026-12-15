package io.github.hoyeonlyu.pluginsp.ui;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** A row with a label (and optional small text) and an on/off switch on the right. */
public class Toggle extends AbstractWidget {
	private boolean on;
	private final Consumer<Boolean> onChange;
	private final @Nullable Component sub;

	public Toggle(int x, int y, int w, Component label, @Nullable Component sub, boolean on, Consumer<Boolean> onChange) {
		super(x, y, w, 22, label);
		this.on = on;
		this.onChange = onChange;
		this.sub = sub;
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		on = !on;
		onChange.accept(on);
	}

	@Override
	//#if MC >= 26.4
	//$$ protected void extractWidgetRenderState(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		var font = Minecraft.getInstance().font;
		boolean hover = isHoveredOrFocused() && active;
		Ui.round(g, getX(), getY(), width, height, hover ? Ui.CARD_HOVER : Ui.CARD);
		int sx = getX() + width - 30, sy = getY() + 6;
		int labelMax = width - 50 - (sub != null ? Math.min(font.width(sub), width / 3) + 8 : 0);
		Ui.text(g, font, font.plainSubstrByWidth(getMessage().getString(), labelMax), getX() + 10, getY() + 7, on ? Ui.TEXT : Ui.MUTED);
		if (sub != null) {
			String s = font.plainSubstrByWidth(sub.getString(), width / 3);
			Ui.text(g, font, s, sx - 8 - font.width(s), getY() + 7, Ui.FAINT);
		}
		Ui.round(g, sx, sy, 20, 10, on ? Ui.ACCENT : Ui.BORDER);
		int kx = on ? sx + 11 : sx + 1;
		Ui.round(g, kx, sy + 1, 8, 8, Ui.TEXT);
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
