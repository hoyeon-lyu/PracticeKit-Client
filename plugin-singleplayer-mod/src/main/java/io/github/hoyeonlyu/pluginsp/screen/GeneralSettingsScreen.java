package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.MemoryEstimator;
import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings.OnlineMode;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings.ServerType;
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
import net.minecraft.util.FormattedCharSequence;

/** Details: exact memory (auto or typed), max players, port, online mode, MOTD. Type, performance and access are on the main screen. */
public class GeneralSettingsScreen extends BaseScreen {
	private final WorldRef world;
	private final WorldServerSettings settings;
	private CycleButton<Boolean> autoMemory;
	private CycleButton<OnlineMode> online;
	private EditBox memory, maxPlayers, port, motd;
	/** what the user typed while auto was off, restored when auto is switched off again */
	private String manualText;
	private int labelsY;
	private int notesY;
	private final List<Component> notes = new ArrayList<>();

	public GeneralSettingsScreen(Screen parent, WorldRef world) {
		super(parent, Component.translatable("pluginsp.general.title", world.levelName()));
		this.world = world;
		this.settings = world.loadSettings();
		// a world whose server never ran yet shows the minimum it will start with
		this.manualText = settings.memoryMb > 0 ? String.valueOf(settings.memoryMb)
			: Boolean.FALSE.equals(settings.opened) ? String.valueOf(MemoryEstimator.minimum(world, settings)) : "";
	}

	@Override
	protected void init() {
		infoLines.clear();
		if (world.isRunning()) infoLines.add(Component.translatable("pluginsp.settings.restart_note"));
		int x = width / 2 - 155;
		int col2 = width / 2 + 5;
		int y = contentTop();

		// memory row: [메모리 자동 부여: 켜짐/꺼짐] [ value box ]
		boolean auto = autoMemory == null ? settings.isAutoMemory() : autoMemory.getValue();
		autoMemory = addRenderableWidget(CycleButton.onOffBuilder(auto)
			.create(x, y, 150, 20, Component.translatable("pluginsp.general.auto_memory"), (b, v) -> onAutoToggled(v)));
		autoMemory.setTooltip(Tooltip.create(Component.translatable("pluginsp.general.auto_memory.tooltip")));
		memory = new EditBox(font, col2, y, 150, 20, Component.translatable("pluginsp.general.memory"));
		memory.setMaxLength(6);
		addRenderableWidget(memory);
		y += 24;

		labelsY = y;
		maxPlayers = box(col2, y, maxPlayers == null ? String.valueOf(settings.maxPlayers) : maxPlayers.getValue(), 4, "pluginsp.general.max_players");
		maxPlayers.setResponder(v -> refreshMemory());
		y += 24;
		port = box(col2, y, port == null ? (settings.port > 0 ? String.valueOf(settings.port) : "") : port.getValue(), 5, "pluginsp.general.port");
		port.setHint(Component.translatable("pluginsp.general.port.auto"));
		y += 24;
		motd = box(col2, y, motd == null ? settings.motd : motd.getValue(), 59, "pluginsp.general.motd");
		motd.setHint(Component.literal(world.levelName()));
		y += 24;

		online = addRenderableWidget(io.github.hoyeonlyu.pluginsp.ui.Cycles.<OnlineMode>cycle(
				m -> Component.translatable("pluginsp.general.online." + m.name().toLowerCase()), online == null ? settings.onlineMode : online.getValue())
			.withValues(OnlineMode.values())
			.create(x, y, 310, 20, Component.translatable("pluginsp.general.online")));
		online.setTooltip(Tooltip.create(Component.translatable("pluginsp.general.online.tooltip")));
		notesY = y + 26;

		int bottom = height - 28;
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> save()).bounds(x, bottom, 150, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(col2, bottom, 150, 20).build());

		applyMemoryMode(auto);
	}

	private EditBox box(int x, int y, String value, int maxLen, String key) {
		EditBox b = new EditBox(font, x, y, 150, 20, Component.translatable(key));
		b.setMaxLength(maxLen);
		b.setValue(value);
		return addRenderableWidget(b);
	}

	private static int parse(String s, int fallback) {
		try {
			return s == null || s.isBlank() ? fallback : Integer.parseInt(s.trim());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	/** Settings as currently entered (not saved yet), for a live estimate. */
	private WorldServerSettings draft() {
		WorldServerSettings d = world.loadSettings();
		if (maxPlayers != null) d.maxPlayers = Math.max(1, Math.min(1000, parse(maxPlayers.getValue(), d.maxPlayers)));
		return d;
	}

	private void onAutoToggled(boolean auto) {
		if (!auto && manualText.isBlank()) {
			// start from the current estimate so the box is never empty
			manualText = String.valueOf(MemoryEstimator.estimate(world, draft()).mb());
		}
		applyMemoryMode(auto);
	}

	private void applyMemoryMode(boolean auto) {
		if (memory == null) return;
		if (auto) {
			if (memory.isFocused()) setFocused(null);
			memory.setResponder(v -> {});
			memory.setValue("");
			memory.setEditable(false);
			memory.active = false;
		} else {
			memory.active = true;
			memory.setEditable(true);
			memory.setValue(manualText);
			memory.setResponder(v -> {
				manualText = v;
				refreshMemory();
			});
		}
		refreshMemory();
	}

	/** Recomputes the estimate shown in the memory box and the notes under the form. */
	private void refreshMemory() {
		if (memory == null || autoMemory == null) return;
		notes.clear();
		boolean auto = autoMemory.getValue();
		MemoryEstimator.Estimate e = MemoryEstimator.estimate(world, draft());
		if (auto) {
			// greyed text inside the box: "1536MB 메모리 부여됨"
			memory.setHint(Component.translatable("pluginsp.general.memory.assigned", e.mb()));
			ServerType dt = draft().serverType;
			notes.add(Component.translatable(dt == ServerType.PAPER ? "pluginsp.general.memory.breakdown_plugins"
				: dt == ServerType.FABRIC ? "pluginsp.general.memory.breakdown_mods" : "pluginsp.general.memory.breakdown_both",
				e.mb(), e.base(), e.pluginCount(), e.plugins(), e.players(), e.chunks()));
			if (e.capped()) notes.add(Component.translatable("pluginsp.general.memory.capped", e.capMb()).withStyle(ChatFormatting.YELLOW));
		} else {
			memory.setHint(Component.translatable("pluginsp.general.memory.hint"));
			String text = memory.getValue().trim();
			if (!text.isEmpty() && !text.matches("\\d+")) {
				notes.add(Component.translatable("pluginsp.general.memory.not_number").withStyle(ChatFormatting.RED));
			} else if (!text.isEmpty()) {
				int v = parse(text, 0);
				if (v < WorldServerSettings.MIN_MEMORY_MB) {
					notes.add(Component.translatable("pluginsp.general.memory.too_low", WorldServerSettings.MIN_MEMORY_MB, WorldServerSettings.MIN_MEMORY_MB).withStyle(ChatFormatting.YELLOW));
				} else if (v > e.capMb()) {
					notes.add(Component.translatable("pluginsp.general.memory.too_high", e.capMb()).withStyle(ChatFormatting.RED));
				} else if (v < e.mb()) {
					notes.add(Component.translatable("pluginsp.general.memory.below_estimate", e.mb()).withStyle(ChatFormatting.YELLOW));
				}
			}
		}
		if (world.isRunning()) {
			int running = ServerSession.current().memoryMb();
			if (running > 0) notes.add(Component.translatable("pluginsp.general.memory.running", running));
		}
	}

	private void save() {
		boolean auto = autoMemory.getValue();
		String text = memory.getValue().trim();
		if (!auto && !text.isEmpty() && !text.matches("\\d+")) return; // red note already shown
		WorldServerSettings s = world.loadSettings();
		s.autoMemory = auto;
		s.opened = true; // the user set memory: no more "first open = minimum"
		if (!auto) {
			int v = parse(text, 0);
			if (v <= 0) v = MemoryEstimator.estimate(world, draft()).mb();
			s.memoryMb = Math.max(WorldServerSettings.MIN_MEMORY_MB, v);
		}
		s.maxPlayers = Math.max(1, Math.min(1000, parse(maxPlayers.getValue(), s.maxPlayers)));
		s.port = Math.max(0, Math.min(65535, parse(port.getValue(), 0)));
		s.motd = motd.getValue().trim();
		s.onlineMode = online.getValue();
		s.save(world);
		MemoryMonitor.onSettingsChanged(world);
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
		int x = width / 2 - 155;
		String[] keys = {"pluginsp.general.max_players", "pluginsp.general.port", "pluginsp.general.motd"};
		for (int i = 0; i < keys.length; i++) {
			g.text(font, Component.translatable(keys[i]), x, labelsY + 24 * i + 6, 0xFFFFFFFF, true);
		}
		int ly = notesY;
		for (Component note : notes) {
			for (FormattedCharSequence line : font.split(note, 310)) {
				if (ly > height - 40) return;
				g.text(font, line, x, ly, 0xFFAAAAAA, true);
				ly += 10;
			}
		}
	}
}
