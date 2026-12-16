package kr.hoyeon.live2dhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.util.List;

/**
 * Accessories for the LangCore renderer: the built-in ones and the player's own PNGs in live2d/accessories/ (head_*.png
 * on the head, body_*.png on the chest, float_*.png beside the head). Up to six at once; the game stays visible so the
 * look can be checked while choosing.
 */
final class AccessoryScreen extends Screen {
	private final Screen parent;
	private final Config c = Live2DHud.cfg;

	AccessoryScreen(Screen parent) {
		super(Component.translatable("live2dhud.ui.accessories.title"));
		this.parent = parent;
	}

	private static Component t(String key, Object... args) {
		return Component.translatable("live2dhud.ui." + key, args);
	}

	private int panelX, panelW, panelBottom;

	@Override
	protected void init() {
		panelW = Math.min(230, width / 2);
		panelX = width - panelW - 6;
		List<Studio.Accessory> all = Studio.accessories();
		int row = Math.max(14, Math.min(22, (height - 60) / Math.max(4, (all.size() + 1) / 2 + 3)));
		int btnH = row - 2, half = (panelW - 2) / 2, y = 22;
		for (int i = 0; i < all.size(); i++) {
			Studio.Accessory a = all.get(i);
			boolean on = c.accessories.contains(a.key());
			Button b = Button.builder(Component.literal((on ? "✔ " : "  ") + a.name()), btn -> {
				if (c.accessories.contains(a.key())) c.accessories.remove(a.key());
				else if (c.accessories.size() < 6) c.accessories.add(a.key());
				c.save();
				rebuildWidgets();
			}).bounds(panelX + (i % 2) * (half + 2), y + (i / 2) * row, half, btnH)
				.tooltip(Tooltip.create(t("anchor." + a.anchor()))).build();
			addRenderableWidget(b);
		}
		y += ((all.size() + 1) / 2) * row + 4;
		addRenderableWidget(Button.builder(t("accessories.none"), b -> {
			c.accessories.clear();
			c.save();
			rebuildWidgets();
		}).bounds(panelX, y, half, btnH).build());
		addRenderableWidget(Button.builder(t("accessories.folder"), b -> {
			try {
				Files.createDirectories(Hud.folder().resolve("accessories"));
			} catch (Exception ignored) {
			}
			Live2DHud.openFolder(Hud.folder().resolve("accessories"));
		}).bounds(panelX + half + 2, y, half, btnH).tooltip(Tooltip.create(t("accessories.folder.tip"))).build());
		y += row;
		addRenderableWidget(Button.builder(t("done"), b -> onClose()).bounds(panelX, y, panelW, btnH).build());
		panelBottom = y + btnH + 4;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		c.clean().save();
		Mc.setScreen(parent);
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		if (minecraft == null || minecraft.level == null) g.fill(0, 0, width, height, 0xFF202024);
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractRenderState(GuiGraphicsExtractor g) {
	//#else
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		Keys.poll();
		Live2DHud.HUD.render(g, c);
		g.fill(panelX - 4, 4, width - 2, panelBottom, 0xB0000000);
		//#if MC >= 26.4
		//$$ super.extractRenderState(g);
		//#else
		super.extractRenderState(g, mouseX, mouseY, a);
		//#endif
		g.centeredText(font, title.getString(), panelX + panelW / 2, 10, 0xFFFFFFFF);
	}
}
