package io.github.hoyeonlyu.pluginsp.screen;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Lists the world's editable server config files (server.properties, bukkit.yml, config/…). */
public class FileListScreen extends BaseScreen {
	private static final Set<String> EXT = Set.of("properties", "yml", "yaml", "json", "json5", "toml", "txt", "conf", "cfg");
	private static final Set<String> SKIP = Set.of("usercache.json", "ops.json", "whitelist.json", "banned-players.json", "banned-ips.json");

	private final WorldRef world;
	private int page;

	public FileListScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.files.title", world.levelName()));
		this.world = world;
	}

	private List<Path> scan(Path dir) {
		List<Path> out = new ArrayList<>();
		if (!Files.isDirectory(dir)) return out;
		try (Stream<Path> st = Files.walk(dir, 5)) {
			st.filter(Files::isRegularFile).forEach(p -> {
				Path rel = dir.relativize(p);
				String f = p.getFileName().toString();
				int dot = f.lastIndexOf('.');
				String ext = dot < 0 ? "" : f.substring(dot + 1).toLowerCase();
				boolean top = rel.getNameCount() == 1;
				boolean inConfig = rel.getName(0).toString().equals("config");
				if (EXT.contains(ext) && !SKIP.contains(f) && (top || inConfig) && !f.startsWith(".") && !f.equals("eula.txt")) out.add(rel);
			});
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not list {}", dir, e);
		}
		out.sort(Comparator.comparing((Path p) -> p.getNameCount()).thenComparing(p -> p.toString().toLowerCase()));
		// server.properties first
		out.sort(Comparator.comparing(p -> !p.toString().equals("server.properties")));
		return out;
	}

	@Override
	protected void init() {
		Path dir = world.editableServerFilesDir();
		List<Path> files = scan(dir);
		infoLines.clear();
		infoLines.add(Component.translatable(world.isRunning() ? "pluginsp.files.live" : "pluginsp.files.help"));
		if (files.isEmpty()) infoLines.add(Component.translatable("pluginsp.files.empty").withStyle(ChatFormatting.YELLOW));

		int x = width / 2 - 155;
		int y = contentTop();
		int bottom = height - 52;
		int perPage = Math.max(1, (bottom - y) / 22);
		int pages = Math.max(1, (files.size() + perPage - 1) / perPage);
		page = Math.min(page, pages - 1);
		for (int i = page * perPage; i < Math.min(files.size(), (page + 1) * perPage); i++) {
			Path rel = files.get(i);
			String label = rel.toString().replace('\\', '/');
			addRenderableWidget(Button.builder(Component.literal(label), b -> minecraft.gui.setScreen(new FileEditScreen(this, world, dir.resolve(rel), label)))
				.bounds(x, y, 310, 20).build());
			y += 22;
		}

		int row = height - 50;
		Button prev = addRenderableWidget(Button.builder(Component.literal("◀"), b -> { page--; rebuildWidgets(); }).bounds(x, row, 20, 20).build());
		prev.active = page > 0;
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.open_folder"), b -> {
				try {
					Files.createDirectories(dir);
				} catch (IOException ignored) {
				}
				Blaze3D.openPath(dir);
			}).bounds(x + 24, row, 129, 20).build());
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.refresh"), b -> rebuildWidgets()).bounds(x + 157, row, 129, 20).build());
		Button next = addRenderableWidget(Button.builder(Component.literal("▶"), b -> { page++; rebuildWidgets(); }).bounds(x + 290, row, 20, 20).build());
		next.active = page < pages - 1;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 - 100, height - 26, 200, 20).build());
	}
}
