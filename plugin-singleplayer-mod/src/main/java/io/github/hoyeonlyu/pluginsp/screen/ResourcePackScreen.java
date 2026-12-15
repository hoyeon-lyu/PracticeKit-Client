package io.github.hoyeonlyu.pluginsp.screen;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.ResourcePackServer;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings.PackMode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Server resource pack: none, a download link, or a zip / pack folder from &lt;world&gt;/pluginsp/resourcepacks
 * which the mod hands out itself (folders are zipped on every launch, so editing the folder is enough).
 */
public class ResourcePackScreen extends BaseScreen {
	private final WorldRef world;
	private PackMode mode;
	private String url, sha1, file, prompt;
	private boolean required;
	private EditBox urlBox, shaBox, promptBox;
	private Component error;
	private int errorY;

	public ResourcePackScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.pack.title", world.levelName()));
		this.world = world;
		WorldServerSettings s = world.loadSettings();
		mode = s.packMode;
		url = s.packUrl;
		sha1 = s.packSha1;
		file = s.packFile;
		prompt = s.packPrompt;
		required = s.packRequired;
	}

	@Override
	protected void init() {
		infoLines.clear();
		infoLines.add(Component.translatable("pluginsp.pack.help"));
		if (world.isRunning()) infoLines.add(Component.translatable("pluginsp.settings.restart_note"));
		List<String> packs = mode == PackMode.FILE ? ResourcePackServer.candidates(world.resourcePacksDir()) : List.of();
		if (mode == PackMode.FILE && packs.isEmpty()) {
			infoLines.add(Component.translatable("pluginsp.pack.no_files").withStyle(ChatFormatting.YELLOW));
		}
		int x = width / 2 - 155, col2 = width / 2 + 5;
		int y = contentTop();

		addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<PackMode>cycle(m -> Component.translatable("pluginsp.pack.mode." + m.name().toLowerCase()), mode)
			.withValues(PackMode.values())
			.create(x, y, 310, 20, Component.translatable("pluginsp.pack.mode"), (b, v) -> { mode = v; rebuildWidgets(); }));
		y += 24;

		if (mode == PackMode.URL) {
			urlBox = new EditBox(font, x, y, 310, 20, Component.translatable("pluginsp.pack.url"));
			urlBox.setMaxLength(1000);
			urlBox.setValue(url);
			urlBox.setHint(Component.translatable("pluginsp.pack.url.hint"));
			urlBox.setResponder(v -> url = v);
			addRenderableWidget(urlBox);
			y += 24;
			shaBox = new EditBox(font, x, y, 310, 20, Component.translatable("pluginsp.pack.sha1"));
			shaBox.setMaxLength(40);
			shaBox.setValue(sha1);
			shaBox.setHint(Component.translatable("pluginsp.pack.sha1.hint"));
			shaBox.setResponder(v -> sha1 = v);
			addRenderableWidget(shaBox);
			y += 24;
		} else if (mode == PackMode.FILE) {
			if (packs.isEmpty()) {
				Button none = addRenderableWidget(Button.builder(Component.translatable("pluginsp.pack.no_files.short"), b -> {}).bounds(x, y, 150, 20).build());
				none.active = false;
			} else {
				if (!packs.contains(file)) file = packs.get(0);
				addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<String>cycle(Component::literal, file).withValues(packs)
					.create(x, y, 150, 20, Component.translatable("pluginsp.pack.file"), (b, v) -> file = v));
			}
			addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.open_folder"), b -> {
					try {
						Files.createDirectories(world.resourcePacksDir());
					} catch (IOException ignored) {
					}
					Blaze3D.openPath(world.resourcePacksDir());
				}).bounds(col2, y, 72, 20).build());
			addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.refresh"), b -> rebuildWidgets()).bounds(col2 + 78, y, 72, 20).build());
			y += 24;
		}

		if (mode != PackMode.NONE) {
			addRenderableWidget(CycleButton.onOffBuilder(required)
				.create(x, y, 150, 20, Component.translatable("pluginsp.pack.required"), (b, v) -> required = v))
				.setTooltip(Tooltip.create(Component.translatable("pluginsp.pack.required.tooltip")));
			promptBox = new EditBox(font, col2, y, 150, 20, Component.translatable("pluginsp.pack.prompt"));
			promptBox.setMaxLength(150);
			promptBox.setValue(prompt);
			promptBox.setHint(Component.translatable("pluginsp.pack.prompt.hint"));
			promptBox.setResponder(v -> prompt = v);
			addRenderableWidget(promptBox);
			y += 24;
		}
		errorY = y + 4;

		int bottom = height - 28;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> save()).bounds(x, bottom, 150, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(col2, bottom, 150, 20).build());
	}

	private void save() {
		error = null;
		String u = url.trim(), h = sha1.trim().toLowerCase();
		if (mode == PackMode.URL) {
			if (!(u.startsWith("http://") || u.startsWith("https://"))) {
				error = Component.translatable("pluginsp.pack.url.invalid").withStyle(ChatFormatting.RED);
				return;
			}
			if (!h.isEmpty() && !h.matches("[0-9a-f]{40}")) {
				error = Component.translatable("pluginsp.pack.sha1.invalid").withStyle(ChatFormatting.RED);
				return;
			}
		}
		WorldServerSettings s = world.loadSettings();
		s.packMode = mode;
		s.packUrl = u;
		s.packSha1 = h;
		s.packFile = file == null ? "" : file;
		s.packRequired = required;
		s.packPrompt = prompt.trim();
		s.save(world);
		onClose();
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
		if (error != null) g.centeredText(font, error, width / 2, errorY, 0xFFFFFFFF);
	}
}
