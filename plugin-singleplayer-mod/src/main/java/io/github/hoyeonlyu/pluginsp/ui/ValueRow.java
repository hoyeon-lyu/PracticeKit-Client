package io.github.hoyeonlyu.pluginsp.ui;

import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * A settings row: label on the left, current value on the right. Clicking anywhere on the row steps to the
 * next value (like the difficulty button). A hint line can sit under the label.
 */
public class ValueRow extends AbstractWidget {
	private final Supplier<Component> value;
	private final Runnable onClick;
	private final @Nullable Component hint;
	private final int valueColor;

	public ValueRow(int x, int y, int w, Component label, @Nullable Component hint, Supplier<Component> value, int valueColor, Runnable onClick) {
		super(x, y, w, hint == null ? 22 : 30, label);
		this.value = value;
		this.onClick = onClick;
		this.hint = hint;
		this.valueColor = valueColor;
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		onClick.run();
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
		int ty = hint == null ? getY() + 7 : getY() + 5;
		Ui.text(g, font, getMessage(), getX() + 10, ty, active ? Ui.TEXT : Ui.FAINT);
		if (hint != null) Ui.text(g, font, font.plainSubstrByWidth(hint.getString(), width / 2 + 20), getX() + 10, ty + 11, Ui.FAINT);
		Component v = value.get();
		int vw = font.width(v);
		int vx = getX() + width - 10 - vw;
		int vy = getY() + (height - 8) / 2;
		Ui.text(g, font, v, vx, vy, active ? valueColor : Ui.FAINT);
		if (active) Ui.text(g, font, "›", vx - 8, vy, hover ? Ui.TEXT : Ui.FAINT);
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
