package io.github.hoyeonlyu.pluginsp.screen;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Paged list of plugins / mods / datapacks; clicking one turns it on or off.
 * Jars are switched off by renaming them to *.jar.disabled (servers only load *.jar);
 * datapacks are moved to &lt;world&gt;/pluginsp/datapacks-disabled.
 */
public class ToggleListScreen extends BaseScreen {
	private enum Kind { PLUGINS, MODS, DATAPACKS }

	private record Item(String name, Path path, boolean enabled) {}

	private final WorldRef world;
	private final Kind kind;
	private int page;

	private ToggleListScreen(Screen parent, WorldRef world, Kind kind, String titleKey) {
		super(parent, Component.translatable(titleKey, world.levelName()));
		this.world = world;
		this.kind = kind;
	}

	public static ToggleListScreen plugins(Screen parent, WorldRef world) {
		return new ToggleListScreen(parent, world, Kind.PLUGINS, "pluginsp.list.plugins");
	}

	public static ToggleListScreen mods(Screen parent, WorldRef world) {
		return new ToggleListScreen(parent, world, Kind.MODS, "pluginsp.list.mods");
	}

	public static ToggleListScreen datapacks(Screen parent, WorldRef world) {
		return new ToggleListScreen(parent, world, Kind.DATAPACKS, "pluginsp.list.datapacks");
	}

	private Path folder(WorldServerSettings s) {
		return switch (kind) {
			case PLUGINS -> world.pluginsDir(s);
			case MODS -> world.modsDir();
			case DATAPACKS -> world.datapacksDir();
		};
	}

	private List<Item> scan(WorldServerSettings s) {
		List<Item> items = new ArrayList<>();
		try {
			if (kind == Kind.DATAPACKS) {
				addPacks(items, world.datapacksDir(), true);
				addPacks(items, world.disabledDatapacksDir(), false);
			} else {
				Path dir = folder(s);
				Files.createDirectories(dir);
				try (Stream<Path> st = Files.list(dir)) {
					for (Path p : st.toList()) {
						String f = p.getFileName().toString();
						String lower = f.toLowerCase();
						if (lower.endsWith(".jar")) items.add(new Item(f.substring(0, f.length() - 4), p, true));
						else if (lower.endsWith(".jar.disabled")) items.add(new Item(f.substring(0, f.length() - 13), p, false));
					}
				}
			}
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not list {}", kind, e);
		}
		items.sort(Comparator.comparing(i -> i.name().toLowerCase()));
		return items;
	}

	private static void addPacks(List<Item> items, Path dir, boolean enabled) throws IOException {
		if (!Files.isDirectory(dir)) return;
		try (Stream<Path> st = Files.list(dir)) {
			for (Path p : st.toList()) {
				String f = p.getFileName().toString();
				if (f.toLowerCase().endsWith(".zip") || Files.isRegularFile(p.resolve("pack.mcmeta"))) items.add(new Item(f, p, enabled));
			}
		}
	}

	private void toggle(Item item) {
		try {
			Path target;
			if (kind == Kind.DATAPACKS) {
				Path dir = item.enabled() ? world.disabledDatapacksDir() : world.datapacksDir();
				Files.createDirectories(dir);
				target = dir.resolve(item.path().getFileName().toString());
			} else {
				target = item.path().resolveSibling(item.name() + (item.enabled() ? ".jar.disabled" : ".jar"));
			}
			if (Files.exists(target)) {
				PluginSp.LOGGER.warn("{} already exists, not toggling", target);
				return;
			}
			Files.move(item.path(), target, StandardCopyOption.ATOMIC_MOVE);
			MemoryMonitor.onSettingsChanged(world);
			// datapacks apply live: reload them on the running server
			if (kind == Kind.DATAPACKS && world.isRunning()) io.github.hoyeonlyu.pluginsp.ServerSession.current().sendCommand("minecraft:reload");
		} catch (IOException e) {
			PluginSp.LOGGER.error("Could not toggle {}", item.path(), e);
		}
		rebuildWidgets();
	}

	@Override
	protected void init() {
		WorldServerSettings s = world.loadSettings();
		infoLines.clear();
		if (kind == Kind.PLUGINS && !s.usesPlugins()) infoLines.add(Component.translatable("pluginsp.settings.plugins.fabric_note").withStyle(ChatFormatting.YELLOW));
		if (kind == Kind.MODS && !s.usesMods()) infoLines.add(Component.translatable("pluginsp.settings.mods.paper_note").withStyle(ChatFormatting.YELLOW));
		infoLines.add(Component.translatable("pluginsp.list.help"));
		if (world.isRunning()) {
			infoLines.add(Component.translatable(kind == Kind.DATAPACKS ? "pluginsp.list.datapacks_live" : "pluginsp.hub.restart_auto_note"));
		}

		List<Item> items = scan(s);
		if (items.isEmpty()) {
			infoLines.add(Component.translatable("pluginsp.list.empty").withStyle(ChatFormatting.GRAY));
		}
		int x = width / 2 - 155;
		int y = contentTop();
		if (kind == Kind.PLUGINS) {
			CycleButton<WorldServerSettings.PluginSource> src = addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<WorldServerSettings.PluginSource>cycle(
					v -> Component.translatable("pluginsp.list.source." + v.name().toLowerCase()), s.pluginSource)
				.withValues(WorldServerSettings.PluginSource.values())
				.create(x, y, 310, 20, Component.translatable("pluginsp.list.source"), (b, v) -> {
					WorldServerSettings fresh = world.loadSettings();
					fresh.pluginSource = v;
					fresh.save(world);
					MemoryMonitor.onSettingsChanged(world);
					page = 0;
					rebuildWidgets();
				}));
			src.setTooltip(Tooltip.create(Component.translatable("pluginsp.list.source.tooltip")));
			y += 26;
		}

		int bottom = height - 52;
		int perPage = Math.max(1, (bottom - y) / 22);
		int pages = Math.max(1, (items.size() + perPage - 1) / perPage);
		page = Math.min(page, pages - 1);

		for (int i = page * perPage; i < Math.min(items.size(), (page + 1) * perPage); i++) {
			Item item = items.get(i);
			Component label = item.enabled()
				? Component.literal("✔ ").withStyle(ChatFormatting.GREEN).append(Component.literal(item.name()).withStyle(ChatFormatting.WHITE))
				: Component.literal("✘ ").withStyle(ChatFormatting.RED).append(Component.literal(item.name()).withStyle(ChatFormatting.GRAY))
					.append(Component.translatable("pluginsp.list.off").withStyle(ChatFormatting.DARK_GRAY));
			addRenderableWidget(Button.builder(label, b -> toggle(item)).bounds(x, y, 310, 20).build());
			y += 22;
		}

		int row = height - 50;
		Button prev = addRenderableWidget(Button.builder(Component.literal("◀"), b -> { page--; rebuildWidgets(); }).bounds(x, row, 20, 20).build());
		prev.active = page > 0;
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.open_folder"), b -> {
				Path dir = kind == Kind.DATAPACKS ? world.datapacksDir() : folder(world.loadSettings());
				try {
					Files.createDirectories(dir);
				} catch (IOException ignored) {
				}
				Blaze3D.openPath(dir);
			}).bounds(x + 24, row, 129, 20).build());
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.button.refresh"), b -> { MemoryMonitor.onSettingsChanged(world); rebuildWidgets(); }).bounds(x + 157, row, 129, 20).build());
		Button next = addRenderableWidget(Button.builder(Component.literal("▶"), b -> { page++; rebuildWidgets(); }).bounds(x + 290, row, 20, 20).build());
		next.active = page < pages - 1;

		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 - 100, height - 26, 200, 20).build());
	}
}
