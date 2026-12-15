package io.github.hoyeonlyu.pluginsp.screen;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Small shared bits: a parent to go back to, a title, and grey info lines under it. */
public abstract class BaseScreen extends Screen {
	protected final @Nullable Screen parent;
	protected final List<Component> infoLines = new ArrayList<>();

	protected BaseScreen(@Nullable Screen parent, Component title) {
		super(title);
		this.parent = parent;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	/** Same flat dark look as the server hub: dark backdrop and a panel behind the content column. */
	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		g.fill(0, 0, width, height, 0xFF0B0C0F);
		int pw = Math.min(width - 8, 340);
		io.github.hoyeonlyu.pluginsp.ui.Ui.card(g, (width - pw) / 2, 4, pw, height - 8,
			io.github.hoyeonlyu.pluginsp.ui.Ui.PANEL, io.github.hoyeonlyu.pluginsp.ui.Ui.BORDER);
	}

	/** y where content can start, below the title and info lines */
	protected int contentTop() {
		int lines = 0;
		for (Component c : infoLines) lines += font.split(c, Math.min(width - 40, 310)).size();
		return 36 + lines * 10 + (lines > 0 ? 6 : 0);
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractRenderState(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		//#if MC >= 26.4
		//$$ super.extractRenderState(g);
		//#else
		super.extractRenderState(g, mouseX, mouseY, a);
		//#endif
		io.github.hoyeonlyu.pluginsp.ui.Ui.centered(g, font, title, width / 2, 15, io.github.hoyeonlyu.pluginsp.ui.Ui.TEXT);
		int y = 34;
		int w = Math.min(width - 40, 310);
		for (Component c : infoLines) {
			for (FormattedCharSequence line : font.split(c, w)) {
				g.text(font, line, width / 2 - font.width(line) / 2, y, io.github.hoyeonlyu.pluginsp.ui.Ui.MUTED, false);
				y += 10;
			}
		}
	}
}
