package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Whitelist on/off and the list of allowed player names. Changes reach a running server right away. */
public class WhitelistScreen extends BaseScreen {
	private final WorldRef world;
	private EditBox nameBox;
	private int page;
	private String draft = "";

	public WhitelistScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.whitelist.title", world.levelName()));
		this.world = world;
	}

	private static void live(WorldRef world, String command) {
		if (world.isRunning()) ServerSession.current().sendCommand(command);
	}

	@Override
	protected void init() {
		WorldServerSettings s = world.loadSettings();
		infoLines.clear();
		infoLines.add(Component.translatable("pluginsp.whitelist.help"));
		int x = width / 2 - 155;
		int y = contentTop();

		addRenderableWidget(CycleButton.onOffBuilder(s.whitelistEnabled)
			.create(x, y, 310, 20, Component.translatable("pluginsp.whitelist.enabled"), (b, v) -> {
				WorldServerSettings fresh = world.loadSettings();
				fresh.whitelistEnabled = v;
				fresh.save(world);
				live(world, v ? "whitelist on" : "whitelist off");
			}));
		y += 24;

		nameBox = new EditBox(font, x, y, 226, 20, Component.translatable("pluginsp.whitelist.name"));
		nameBox.setMaxLength(16);
		nameBox.setHint(Component.translatable("pluginsp.whitelist.name"));
		nameBox.setValue(draft);
		nameBox.setResponder(v -> draft = v);
		addRenderableWidget(nameBox);
		addRenderableWidget(Button.builder(Component.translatable("pluginsp.whitelist.add"), b -> add()).bounds(x + 230, y, 80, 20).build());
		y += 28;

		List<String> names = new ArrayList<>(s.whitelist);
		int bottom = height - 52;
		int perPage = Math.max(1, (bottom - y) / 22);
		int pages = Math.max(1, (names.size() + perPage - 1) / perPage);
		page = Math.min(page, pages - 1);
		for (int i = page * perPage; i < Math.min(names.size(), (page + 1) * perPage); i++) {
			String name = names.get(i);
			Component label = Component.literal(name).append(Component.literal("   ✕").withStyle(ChatFormatting.RED));
			addRenderableWidget(Button.builder(label, b -> remove(name)).bounds(x, y, 310, 20).build());
			y += 22;
		}

		int row = height - 50;
		Button prev = addRenderableWidget(Button.builder(Component.literal("◀"), b -> { page--; rebuildWidgets(); }).bounds(x, row, 20, 20).build());
		prev.active = page > 0;
		Button next = addRenderableWidget(Button.builder(Component.literal("▶"), b -> { page++; rebuildWidgets(); }).bounds(x + 290, row, 20, 20).build());
		next.active = page < pages - 1;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 - 100, height - 26, 200, 20).build());
	}

	private void add() {
		String name = draft.trim();
		if (!name.matches("[A-Za-z0-9_]{1,16}")) return;
		WorldServerSettings s = world.loadSettings();
		if (!s.containsWhitelisted(name)) {
			s.whitelist.add(name);
			s.save(world);
			live(world, "whitelist add " + name);
		}
		draft = "";
		rebuildWidgets();
	}

	private void remove(String name) {
		WorldServerSettings s = world.loadSettings();
		s.whitelist.removeIf(n -> n.equalsIgnoreCase(name));
		s.save(world);
		live(world, "whitelist remove " + name);
		rebuildWidgets();
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if (nameBox != null && nameBox.isFocused() && event.isConfirmation()) {
			add();
			return true;
		}
		return super.keyPressed(event);
	}
}
