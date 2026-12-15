package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Plain text editor for one server config file. */
public class FileEditScreen extends BaseScreen {
	private static final long MAX_BYTES = 512 * 1024;

	private final WorldRef world;
	private final Path file;
	private MultiLineEditBox editor;
	private String text;
	private boolean loadFailed;

	public FileEditScreen(Screen parent, WorldRef world, Path file, String label) {
		super(parent, Component.literal(label));
		this.world = world;
		this.file = file;
		try {
			if (Files.size(file) > MAX_BYTES) {
				loadFailed = true;
				text = "";
			} else {
				text = Files.readString(file, StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			loadFailed = true;
			text = "";
		}
	}

	@Override
	protected void init() {
		infoLines.clear();
		if (loadFailed) infoLines.add(Component.translatable("pluginsp.files.too_big").withStyle(ChatFormatting.RED));
		else if (file.getFileName().toString().equals("server.properties")) infoLines.add(Component.translatable("pluginsp.files.properties_note"));

		int top = contentTop();
		int w = Math.min(width - 40, 600);
		editor = MultiLineEditBox.builder().setX(width / 2 - w / 2).setY(top).setShowDecorations(true)
			.build(font, w, height - top - 36, title);
		editor.setValue(text, true);
		editor.setValueListener(v -> text = v);
		addRenderableWidget(editor);

		Button save = addRenderableWidget(Button.builder(Component.translatable("pluginsp.files.save"), b -> save())
			.bounds(width / 2 - 155, height - 28, 150, 20).build());
		save.active = !loadFailed;
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(width / 2 + 5, height - 28, 150, 20).build());
	}

	@Override
	protected void setInitialFocus() {
		if (editor != null) setInitialFocus(editor);
	}

	private void save() {
		try {
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			MemoryMonitor.onSettingsChanged(world); // view/simulation distance live in server.properties
		} catch (IOException e) {
			PluginSp.LOGGER.error("Could not save {}", file, e);
		}
		onClose();
	}
}
