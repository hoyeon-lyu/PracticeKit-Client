package io.github.hoyeonlyu.pluginsp.screen;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.Crossplay;
import io.github.hoyeonlyu.pluginsp.MemoryEstimator;
import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.PerfPreset;
import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import io.github.hoyeonlyu.pluginsp.QuickSetup;
import io.github.hoyeonlyu.pluginsp.ServerFiles;
import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings.ServerType;
import io.github.hoyeonlyu.pluginsp.ui.FlatButton;
import io.github.hoyeonlyu.pluginsp.ui.Toggle;
import io.github.hoyeonlyu.pluginsp.ui.Ui;
import io.github.hoyeonlyu.pluginsp.ui.ValueRow;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The one place for a world's server, in its own flat look: a sidebar with 개요 / 설정 / 플러그인·모드 / 콘솔 / 고급.
 * Settings change with one click and are saved immediately.
 */
public class ServerHubScreen extends Screen {
	public enum Tab { OVERVIEW, SETTINGS, CONTENT, CONSOLE, ADVANCED }

	private static final int[] MEMORY_STEPS = {1024, 1536, 2048, 3072, 4096, 6144, 8192, 12288, 16384};
	private static final List<String> HISTORY = new ArrayList<>();
	private enum Access { ME, LAN, INTERNET }

	private final @Nullable Screen parent;
	private final WorldRef world;
	private final @Nullable Runnable onStart;
	private Tab tab;

	// layout
	private int px, py, pw, ph, sb, cx, cy, cw, ch;

	// content tab
	private int listScroll;
	private boolean wasInstalling;

	// console tab
	private @Nullable EditBox input;
	private String draft = "";
	private int consoleScroll;
	private int historyPos = -1;
	private List<String> lines = List.of();
	private long seenVersion = -1;

	private ServerSession.@Nullable State lastState;
	/** settings changed that need a restart (shown in the sidebar, applied automatically on close when nobody else is on) */
	private boolean pendingRestart;
	/** settings, memory and jar list as of the last (re)build — drawing never touches the disk */
	private WorldServerSettings snap;
	private int memNow;
	private Component memLabel = Component.empty();
	private List<Jar> jarList = List.of();
	private int ticks;

	/** @param onStart "서버 열기" action when opened from the world list (null elsewhere) */
	public ServerHubScreen(@Nullable Screen parent, WorldRef world, @Nullable Runnable onStart, Tab tab) {
		super(Component.translatable("pluginsp.hub.title"));
		this.parent = parent;
		this.world = world;
		this.onStart = onStart;
		this.tab = tab;
	}

	private @Nullable ServerSession session() {
		return world.isRunning() ? ServerSession.current() : null;
	}

	// ------------------------------------------------------------------ layout

	@Override
	protected void init() {
		pw = Math.min(width - 16, 520);
		ph = Math.min(height - 16, 330);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		sb = 112;
		cx = px + sb + 14;
		cy = py + 12;
		cw = pw - sb - 26;
		ch = ph - 24;
		input = null;
		snap = world.loadSettings();
		ServerSession live = session();
		memNow = live != null && live.memoryMb() > 0 ? live.memoryMb() : snap.effectiveMemory(world);
		memLabel = memoryName(snap);
		jarList = jars(snap);

		Tab[] tabs = Tab.values();
		for (int i = 0; i < tabs.length; i++) {
			Tab t = tabs[i];
			addRenderableWidget(new FlatButton(px + 6, py + 46 + i * 22, sb - 12, 20,
				Component.translatable("pluginsp.hub.tab." + t.name().toLowerCase(Locale.ROOT)), FlatButton.Style.GHOST,
				() -> { tab = t; listScroll = 0; rebuildWidgets(); }).selected(t == tab).leftAligned());
		}
		addRenderableWidget(new FlatButton(px + 6, py + ph - 26, sb - 12, 20, Component.translatable("pluginsp.hub.close"),
			FlatButton.Style.GHOST, this::onClose).leftAligned());
		pendingRestart = live != null && live.needsRestart();
		if (pendingRestart) {
			FlatButton apply = new FlatButton(px + 6, py + ph - 50, sb - 12, 20, Component.translatable("pluginsp.hub.apply_now"),
				FlatButton.Style.PRIMARY, () -> PluginSpClient.restartServer(minecraft, live));
			apply.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("pluginsp.hub.apply_now.tooltip")));
			addRenderableWidget(apply);
		}

		int y = cy + 24;
		switch (tab) {
			case OVERVIEW -> initOverview(y);
			case SETTINGS -> initSettings(y);
			case CONTENT -> initContent(y);
			case CONSOLE -> initConsole(y);
			case ADVANCED -> initAdvanced(y);
		}
		lastState = session() == null ? null : session().state();
	}

	// ------------------------------------------------------------------ 개요

	private void initOverview(int y) {
		ServerSession s = session();
		int btnY = cy + ch - 24;
		if (s == null) {
			if (onStart != null) {
				FlatButton start = new FlatButton(cx, btnY, 120, 20, Component.translatable("pluginsp.button.open"), FlatButton.Style.PRIMARY, onStart);
				start.active = !ServerSession.busy();
				addRenderableWidget(start);
			}
			return;
		}
		String addr = address(s);
		if (addr != null) {
			addRenderableWidget(new FlatButton(cx + cw - 56, y + 46, 56, 16, Component.translatable("pluginsp.hub.copy"), FlatButton.Style.NORMAL,
				() -> minecraft.keyboardHandler.setClipboard(addr)));
		}
		int x = cx;
		if (minecraft.level == null && s.state() == ServerSession.State.RUNNING) {
			addRenderableWidget(new FlatButton(x, btnY, 90, 20, Component.translatable("pluginsp.hub.join"), FlatButton.Style.PRIMARY,
				() -> minecraft.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STARTING))));
			x += 96;
		}
		if (s.state() == ServerSession.State.RUNNING) {
			addRenderableWidget(new FlatButton(x, btnY, 100, 20, Component.translatable("pluginsp.only.enter"), FlatButton.Style.NORMAL,
				() -> ServerOnlyScreen.open(minecraft, s)));
			x += 106;
		}
		FlatButton close = new FlatButton(cx + cw - 90, btnY, 90, 20, Component.translatable("pluginsp.only.close_server"), FlatButton.Style.DANGER, () -> {
			s.requestStop();
			if (minecraft.level != null) minecraft.disconnectFromWorld(Component.translatable("pluginsp.only.closing"));
			minecraft.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STOPPING));
		});
		close.active = s.state() == ServerSession.State.RUNNING || s.state() == ServerSession.State.STARTING;
		addRenderableWidget(close);
	}

	private void drawOverview(GuiGraphicsExtractor g, int y) {
		ServerSession s = session();
		WorldServerSettings ws = snap;
		int col = cx + 110;
		row(g, y, "pluginsp.hub.state", stateText(s), s == null ? Ui.MUTED : s.state() == ServerSession.State.RUNNING ? Ui.GREEN : Ui.YELLOW);
		row(g, y + 16, "pluginsp.hub.players", s == null ? Component.literal("-") : Component.translatable("pluginsp.hub.players_n", s.playersOnline()), Ui.TEXT);
		String addr = s == null ? null : address(s);
		// the same-Wi-Fi address (internal IP / computer name) is never drawn on screen; the copy button still copies it
		Component shown = addr == null ? Component.literal(s == null ? "-" : "127.0.0.1:" + s.port())
			: addr.equals(s.publicAddress()) ? Component.literal(addr) : Component.translatable("pluginsp.hub.lan_hidden");
		row(g, y + 32, "pluginsp.hub.address", shown, Ui.ACCENT);
		if (addr != null) Ui.text(g, font, Component.translatable("pluginsp.hub.address_hint"), col, y + 46 + 4, Ui.FAINT);
		int y2 = y + 70;
		row(g, y2, "pluginsp.general.type", typeName(ws.serverType), Ui.TEXT);
		row(g, y2 + 16, "pluginsp.perf", perfName(ws.perfPreset), Ui.TEXT);
		row(g, y2 + 32, "pluginsp.general.memory", Component.translatable(ws.isAutoMemory() ? "pluginsp.hub.mem_auto" : "pluginsp.hub.mem", memNow), Ui.TEXT);
		row(g, y2 + 48, "pluginsp.access", Component.translatable("pluginsp.access." + access(ws).name().toLowerCase(Locale.ROOT)), Ui.TEXT);
		if (s != null) Ui.wrapped(g, font, Component.translatable("pluginsp.hub.settings_note"), cx, y2 + 70, cw, Ui.FAINT);
		else if (onStart == null) Ui.wrapped(g, font, Component.translatable("pluginsp.hub.off_note"), cx, y2 + 70, cw, Ui.FAINT);
	}

	private void row(GuiGraphicsExtractor g, int y, String labelKey, Component value, int color) {
		Ui.text(g, font, Component.translatable(labelKey), cx, y, Ui.MUTED);
		Ui.text(g, font, value, cx + 110, y, color);
	}

	private Component stateText(@Nullable ServerSession s) {
		if (s == null) return Component.translatable("pluginsp.hub.state.off");
		return switch (s.state()) {
			case RUNNING -> Component.translatable("pluginsp.hub.state.on");
			case STOPPING -> Component.translatable("pluginsp.hub.state.stopping");
			case STOPPED, FAILED -> Component.translatable("pluginsp.hub.state.off");
			default -> Component.translatable("pluginsp.hub.state.starting");
		};
	}

	// ------------------------------------------------------------------ 설정

	private void initSettings(int y) {
		WorldServerSettings s = world.loadSettings();
		boolean compact = ch < 230;
		int step = compact ? 24 : 33;

		addRenderableWidget(new ValueRow(cx, y, cw, Component.translatable("pluginsp.general.type"),
			compact ? null : Component.translatable("pluginsp.hub.hint.type"), () -> typeName(snap.serverType), Ui.TEXT,
			() -> change(w -> w.serverType = next(ServerType.values(), w.serverType))));
		y += step;
		addRenderableWidget(new ValueRow(cx, y, cw, Component.translatable("pluginsp.perf"),
			compact ? null : Component.translatable("pluginsp.hub.hint.perf", s.perfPreset.resolve().view, s.perfPreset.resolve().simulation),
			() -> perfName(snap.perfPreset), Ui.TEXT,
			() -> change(w -> w.perfPreset = next(PerfPreset.values(), w.perfPreset))));
		y += step;
		addRenderableWidget(new ValueRow(cx, y, cw, Component.translatable("pluginsp.general.memory"),
			compact ? null : Component.translatable("pluginsp.hub.hint.memory"), () -> memLabel, Ui.TEXT,
			() -> change(this::nextMemory)));
		y += step;
		addRenderableWidget(new ValueRow(cx, y, cw, Component.translatable("pluginsp.access"),
			compact ? null : Component.translatable("pluginsp.hub.hint.access"),
			() -> Component.translatable("pluginsp.access." + access(snap).name().toLowerCase(Locale.ROOT)), Ui.TEXT,
			() -> {
				boolean[] publicNow = new boolean[1];
				change(w -> {
					Access a = next(Access.values(), access(w));
					w.allowLan = a != Access.ME;
					w.publicAddress = a == Access.INTERNET;
					publicNow[0] = w.publicAddress;
				});
				ServerSession live = session();
				if (live != null) live.setPublicLive(publicNow[0]); // the public address opens/closes right away
			}));
		y += step;
		if (onStart != null && session() == null) {
			FlatButton start = new FlatButton(cx + cw - 120, cy + ch - 20, 120, 20, Component.translatable("pluginsp.button.open"), FlatButton.Style.PRIMARY, onStart);
			start.active = !ServerSession.busy();
			addRenderableWidget(start);
		}
		addRenderableWidget(new Toggle(cx, y, cw, Component.translatable("pluginsp.whitelist.enabled"),
			Component.translatable("pluginsp.hub.hint.whitelist", s.whitelist.size()), s.whitelistEnabled, v -> {
				change(w -> w.whitelistEnabled = v);
				ServerSession live = session();
				if (live != null) live.sendCommand(v ? "whitelist on" : "whitelist off");
			}));
	}

	private void drawSettings(GuiGraphicsExtractor g) {
		WorldServerSettings s = snap;
		Component note = s.publicAddress && !s.whitelistEnabled ? Component.translatable("pluginsp.public.whitelist_off")
			: session() != null ? Component.translatable("pluginsp.hub.live_note") : null;
		int noteW = onStart != null && session() == null ? cw - 130 : cw;
		if (note != null) Ui.wrapped(g, font, note, cx, cy + ch - 10 - (Ui.lines(font, note, noteW) - 1) * 10, noteW,
			s.publicAddress && !s.whitelistEnabled ? Ui.RED : Ui.FAINT);
	}

	private void nextMemory(WorldServerSettings w) {
		List<Integer> opts = new ArrayList<>();
		opts.add(0);
		int cap = MemoryEstimator.capMb();
		for (int m : MEMORY_STEPS) if (m <= cap) opts.add(m);
		int cur = w.isAutoMemory() ? 0 : w.effectiveMemory(world);
		if (!opts.contains(cur)) opts.add(cur);
		opts.sort(Integer::compare);
		int nextV = opts.get((opts.indexOf(cur) + 1) % opts.size());
		w.autoMemory = nextV == 0;
		if (nextV > 0) w.memoryMb = nextV;
		w.opened = true; // the user chose: no more "first open = minimum"
	}

	private Component memoryName(WorldServerSettings s) {
		if (s.isAutoMemory()) return Component.translatable("pluginsp.settings.memory.auto", MemoryEstimator.estimate(world, s).mb());
		int v = s.effectiveMemory(world);
		Component size = Component.literal(v % 1024 == 0 ? (v / 1024) + "GB" : v + "MB");
		return Boolean.FALSE.equals(s.opened) && s.memoryMb <= 0 ? Component.translatable("pluginsp.settings.memory.minimum", size) : size;
	}

	/** Saves one change, re-checks memory and redraws. */
	private void change(Consumer<WorldServerSettings> edit) {
		WorldServerSettings w = world.loadSettings();
		edit.accept(w);
		w.save(world);
		MemoryMonitor.onSettingsChanged(world);
		rebuildWidgets();
	}

	private static <T> T next(T[] values, T current) {
		for (int i = 0; i < values.length; i++) if (values[i] == current) return values[(i + 1) % values.length];
		return values[0];
	}

	// ------------------------------------------------------------------ 플러그인·모드

	private record Jar(String name, Path path, boolean on, boolean plugin) {}

	private void initContent(int y) {
		WorldServerSettings s = world.loadSettings();
		int bw = (cw - 8) / 3;
		boolean installing = QuickSetup.busy();
		wasInstalling = installing;

		boolean bedrock = Crossplay.find(world, s, Crossplay.Addon.GEYSER) != null;
		boolean versions = Crossplay.find(world, s, s.usesPlugins() ? Crossplay.Addon.VIAVERSION : Crossplay.Addon.VIAFABRIC) != null;
		FlatButton b1 = new FlatButton(cx, y, bw, 22, Component.translatable(bedrock ? "pluginsp.hub.bedrock_done" : "pluginsp.hub.bedrock"),
			bedrock ? FlatButton.Style.NORMAL : FlatButton.Style.PRIMARY, () -> QuickSetup.installAsync(world, QuickSetup.Pack.BEDROCK));
		b1.active = !installing && !bedrock;
		FlatButton b2 = new FlatButton(cx + bw + 4, y, bw, 22, Component.translatable(versions ? "pluginsp.hub.versions_done" : "pluginsp.hub.versions"),
			versions ? FlatButton.Style.NORMAL : FlatButton.Style.PRIMARY, () -> QuickSetup.installAsync(world, QuickSetup.Pack.VERSIONS));
		b2.active = !installing && !versions;
		FlatButton b3 = new FlatButton(cx + 2 * (bw + 4), y, cw - 2 * (bw + 4), 22, Component.translatable("pluginsp.hub.my_mods"),
			FlatButton.Style.PRIMARY, () -> minecraft.gui.setScreen(new ModPickerScreen(this, world)));
		b3.active = !installing;
		addRenderableWidget(b1);
		addRenderableWidget(b2);
		addRenderableWidget(b3);

		int listTop = y + 50;
		addRenderableWidget(new FlatButton(cx + cw - 70, listTop - 18, 70, 14, Component.translatable("pluginsp.hub.open_folder"), FlatButton.Style.NORMAL, () -> {
			Path dir = s.usesPlugins() ? world.pluginsDir(s) : world.modsDir();
			try {
				Files.createDirectories(dir);
			} catch (IOException ignored) {
			}
			Blaze3D.openPath(dir);
		}));
		List<Jar> jars = jarList;
		int visible = Math.max(1, (cy + ch - listTop) / 24);
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, jars.size() - visible)));
		for (int i = listScroll; i < Math.min(jars.size(), listScroll + visible); i++) {
			Jar j = jars.get(i);
			addRenderableWidget(new Toggle(cx, listTop + (i - listScroll) * 24, cw, Component.literal(j.name()),
				s.serverType == ServerType.HYBRID ? Component.translatable(j.plugin() ? "pluginsp.hub.kind.plugin" : "pluginsp.hub.kind.mod") : null,
				j.on(), on -> toggleJar(j, on)));
		}
	}

	private void drawContent(GuiGraphicsExtractor g) {
		WorldServerSettings s = snap;
		int y = cy + 24 + 26;
		String status = QuickSetup.status();
		if (!status.isEmpty()) Ui.text(g, font, font.plainSubstrByWidth(status, cw), cx, y, QuickSetup.busy() ? Ui.YELLOW : Ui.MUTED);
		int listTop = cy + 24 + 50;
		Component head = Component.translatable(s.serverType == ServerType.PAPER ? "pluginsp.hub.list.plugins"
			: s.serverType == ServerType.FABRIC ? "pluginsp.hub.list.mods" : "pluginsp.hub.list.both");
		Ui.text(g, font, head, cx, listTop - 15, Ui.MUTED);
		if (jarList.isEmpty()) Ui.wrapped(g, font, Component.translatable("pluginsp.hub.list.empty"), cx, listTop + 4, cw, Ui.FAINT);
	}

	private List<Jar> jars(WorldServerSettings s) {
		List<Jar> out = new ArrayList<>();
		if (s.usesPlugins()) scanJars(world.pluginsDir(s), true, out);
		if (s.usesMods()) scanJars(world.modsDir(), false, out);
		out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
		return out;
	}

	private static void scanJars(Path dir, boolean plugin, List<Jar> out) {
		if (!Files.isDirectory(dir)) return;
		try (Stream<Path> st = Files.list(dir)) {
			for (Path p : st.toList()) {
				String f = p.getFileName().toString();
				String l = f.toLowerCase(Locale.ROOT);
				if (l.endsWith(".jar")) out.add(new Jar(f.substring(0, f.length() - 4), p, true, plugin));
				else if (l.endsWith(".jar.disabled")) out.add(new Jar(f.substring(0, f.length() - 13), p, false, plugin));
			}
		} catch (IOException ignored) {
		}
	}

	private void toggleJar(Jar j, boolean on) {
		Path target = j.path().resolveSibling(j.name() + (on ? ".jar" : ".jar.disabled"));
		try {
			if (!Files.exists(target)) Files.move(j.path(), target, StandardCopyOption.ATOMIC_MOVE);
			MemoryMonitor.onSettingsChanged(world);
		} catch (IOException e) {
			io.github.hoyeonlyu.pluginsp.PluginSp.LOGGER.error("Could not toggle {}", j.path(), e);
		}
		rebuildWidgets();
	}

	// ------------------------------------------------------------------ 콘솔

	private int consoleBottom() {
		return cy + ch - 26;
	}

	private void initConsole(int y) {
		ServerSession s = session();
		if (s == null) return;
		input = new EditBox(font, cx + 6, cy + ch - 16, cw - 76, 12, Component.translatable("pluginsp.console.input"));
		input.setBordered(false);
		input.setMaxLength(32500);
		input.setTextColor(Ui.TEXT);
		input.setValue(draft);
		input.setHint(Component.translatable("pluginsp.console.hint"));
		input.setResponder(v -> draft = v);
		addRenderableWidget(input);
		setInitialFocus(input);
		addRenderableWidget(new FlatButton(cx + cw - 64, cy + ch - 20, 64, 20, Component.translatable("pluginsp.console.send"),
			FlatButton.Style.PRIMARY, this::submit));
		refreshConsole(true);
	}

	private void submit() {
		ServerSession s = session();
		if (s == null || input == null) return;
		String cmd = input.getValue().strip();
		if (cmd.isEmpty()) return;
		if (s.runFromConsole(cmd)) {
			if (HISTORY.isEmpty() || !HISTORY.get(HISTORY.size() - 1).equals(cmd)) HISTORY.add(cmd);
			while (HISTORY.size() > 100) HISTORY.remove(0);
			input.setValue("");
			historyPos = -1;
			consoleScroll = 0;
		}
	}

	private int consoleVisible() {
		return Math.max(1, (consoleBottom() - (cy + 24) - 6) / 10);
	}

	// long lines are wrapped to the box width; scrolling counts these wrapped rows
	private final List<net.minecraft.util.FormattedCharSequence> rows = new ArrayList<>();
	private final List<Integer> rowColors = new ArrayList<>();
	private int rowsWidth = -1;

	private void rebuildRows() {
		int w = cw - 12;
		if (w == rowsWidth) return; // set to -1 whenever new log lines arrive
		rows.clear();
		rowColors.clear();
		for (String line : lines) {
			int color = line.contains("ERROR") || line.contains("SEVERE") ? Ui.RED
				: line.contains("WARN") ? Ui.YELLOW
				: line.startsWith("> ") ? Ui.ACCENT
				: line.startsWith("[PluginSP]") ? Ui.GREEN : 0xFFCFD3D8;
			List<net.minecraft.util.FormattedCharSequence> parts = font.split(Component.literal(line), Math.max(20, w));
			if (parts.isEmpty()) parts = List.of(net.minecraft.util.FormattedCharSequence.EMPTY);
			for (net.minecraft.util.FormattedCharSequence p : parts) {
				rows.add(p);
				rowColors.add(color);
			}
		}
		rowsWidth = w;
	}

	private void refreshConsole(boolean force) {
		ServerSession s = session();
		if (s == null) return;
		long v = s.consoleVersion();
		if (!force && v == seenVersion) return;
		int before = rows.size();
		lines = s.consoleLines();
		rowsWidth = -1;
		rebuildRows();
		if (consoleScroll > 0) consoleScroll = Math.min(Math.max(0, rows.size() - consoleVisible()), consoleScroll + Math.max(0, rows.size() - before));
		seenVersion = v;
	}

	private void drawConsole(GuiGraphicsExtractor g) {
		ServerSession s = session();
		int top = cy + 24, bottom = consoleBottom();
		Ui.card(g, cx, top, cw, bottom - top - 4, Ui.FIELD, Ui.BORDER);
		if (s == null) {
			Ui.centered(g, font, Component.translatable("pluginsp.console.state.stopped"), cx + cw / 2, top + (bottom - top) / 2 - 4, Ui.MUTED);
			return;
		}
		rebuildRows();
		int visible = consoleVisible();
		int end = Math.max(0, rows.size() - consoleScroll);
		int start = Math.max(0, end - visible);
		int y = bottom - 10 - (end - start) * 10;
		for (int i = start; i < end; i++) {
			g.text(font, rows.get(i), cx + 6, y, rowColors.get(i), false);
			y += 10;
		}
		Ui.card(g, cx, cy + ch - 20, cw - 68, 20, Ui.FIELD, input != null && input.isFocused() ? Ui.ACCENT : Ui.BORDER);
	}

	// ------------------------------------------------------------------ 고급

	private void initAdvanced(int y) {
		record Link(String key, Runnable action) {}
		List<Link> links = List.of(
			new Link("pluginsp.settings.general", () -> minecraft.gui.setScreen(new GeneralSettingsScreen(this, world))),
			new Link("pluginsp.settings.whitelist", () -> minecraft.gui.setScreen(new WhitelistScreen(this, world))),
			new Link("pluginsp.settings.datapacks", () -> minecraft.gui.setScreen(ToggleListScreen.datapacks(this, world))),
			new Link("pluginsp.settings.resourcepack", () -> minecraft.gui.setScreen(new ResourcePackScreen(this, world))),
			new Link("pluginsp.settings.crossplay", () -> minecraft.gui.setScreen(new CrossplayScreen(this, world))),
			new Link("pluginsp.settings.public", () -> minecraft.gui.setScreen(new PublicAddressScreen(this, world))),
			new Link("pluginsp.settings.files", () -> minecraft.gui.setScreen(new FileListScreen(this, world))),
			new Link("pluginsp.settings.open_world", () -> Blaze3D.openPath(world.dir())));
		int colW = (cw - 6) / 2;
		for (int i = 0; i < links.size(); i++) {
			Link l = links.get(i);
			addRenderableWidget(new FlatButton(cx + (i % 2) * (colW + 6), y + (i / 2) * 26, colW, 22,
				Component.translatable(l.key()), FlatButton.Style.NORMAL, l.action()));
		}
	}

	// ------------------------------------------------------------------ events

	@Override
	public void tick() {
		ticks++;
		ServerSession s = session();
		ServerSession.State st = s == null ? null : s.state();
		if (st != lastState) {
			rebuildWidgets(); // started / stopped while open
			return;
		}
		if (tab == Tab.CONSOLE) refreshConsole(false);
		if (ticks % 20 == 0 && s != null && s.needsRestart() != pendingRestart) {
			rebuildWidgets();
			return;
		}
		if (tab == Tab.CONTENT && wasInstalling && !QuickSetup.busy()) rebuildWidgets();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (tab == Tab.CONSOLE && input != null && input.isFocused()) {
			if (event.isConfirmation()) {
				submit();
				return true;
			}
			if (event.isUp() && !HISTORY.isEmpty()) {
				historyPos = historyPos < 0 ? HISTORY.size() - 1 : Math.max(0, historyPos - 1);
				input.setValue(HISTORY.get(historyPos));
				return true;
			}
			if (event.isDown() && historyPos >= 0) {
				historyPos++;
				input.setValue(historyPos < HISTORY.size() ? HISTORY.get(historyPos) : "");
				if (historyPos >= HISTORY.size()) historyPos = -1;
				return true;
			}
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (tab == Tab.CONSOLE) {
			consoleScroll = (int) Math.max(0, Math.min(Math.max(0, rows.size() - consoleVisible()), consoleScroll + Math.round(scrollY * 3)));
			return true;
		}
		if (tab == Tab.CONTENT) {
			int before = listScroll;
			listScroll = Math.max(0, listScroll - (int) Math.signum(scrollY));
			if (listScroll != before) rebuildWidgets();
			return true;
		}
		return super.mouseScrolled(x, y, scrollX, scrollY);
	}

	@Override
	public void onClose() {
		ServerSession s = session();
		if (s != null && s.needsRestart() && PluginSpClient.othersOnline(minecraft, s) == 0) {
			// nobody else would be kicked: apply the changes now instead of asking
			PluginSpClient.toast(minecraft, "pluginsp.restart.title", Component.translatable("pluginsp.restart.auto"));
			PluginSpClient.restartServer(minecraft, s);
			return;
		}
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return parent != null && parent.isPauseScreen();
	}

	// ------------------------------------------------------------------ drawing

	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		g.fill(0, 0, width, height, Ui.BACKDROP);
		Ui.card(g, px, py, pw, ph, Ui.PANEL, Ui.BORDER);
		g.fill(px + 1, py + 1, px + sb, py + ph - 1, Ui.SIDEBAR);
		g.fill(px + sb, py + 1, px + sb + 1, py + ph - 1, Ui.BORDER);

		// sidebar header: world + status
		Ui.text(g, font, font.plainSubstrByWidth(world.levelName(), sb - 18), px + 10, py + 12, Ui.TEXT);
		ServerSession s = session();
		int dotColor = s == null ? Ui.FAINT : s.state() == ServerSession.State.RUNNING ? Ui.GREEN : Ui.YELLOW;
		Ui.dot(g, px + 10, py + 27, dotColor);
		Ui.text(g, font, stateText(s), px + 19, py + 26, Ui.MUTED);

		if (pendingRestart) {
			int top = Math.max(py + 46 + Tab.values().length * 22 + 4, py + ph - 50 - 34);
			Ui.wrapped(g, font, Component.translatable("pluginsp.hub.pending"), px + 10, top, sb - 18, Ui.YELLOW);
		}

		// content header
		Ui.text(g, font, Component.translatable("pluginsp.hub.tab." + tab.name().toLowerCase(Locale.ROOT)), cx, cy + 2, Ui.TEXT);
		// console scrolled up: the hint takes the subtitle's place above the box instead of covering the log
		Component sub = tab == Tab.CONSOLE && consoleScroll > 0 ? Component.translatable("pluginsp.console.scrolled", consoleScroll)
			: Component.translatable("pluginsp.hub.sub." + tab.name().toLowerCase(Locale.ROOT));
		Ui.text(g, font, font.plainSubstrByWidth(sub.getString(), cw - font.width(Component.translatable("pluginsp.hub.tab." + tab.name().toLowerCase(Locale.ROOT))) - 12),
			cx + font.width(Component.translatable("pluginsp.hub.tab." + tab.name().toLowerCase(Locale.ROOT))) + 8, cy + 2, Ui.FAINT);
		g.fill(cx, cy + 16, cx + cw, cy + 17, Ui.BORDER);

		switch (tab) {
			case OVERVIEW -> drawOverview(g, cy + 26);
			case SETTINGS -> drawSettings(g);
			case CONTENT -> drawContent(g);
			case CONSOLE -> drawConsole(g);
			case ADVANCED -> {}
		}
	}

	// ------------------------------------------------------------------ helpers

	private static Access access(WorldServerSettings s) {
		return s.publicAddress ? Access.INTERNET : s.allowLan ? Access.LAN : Access.ME;
	}

	static Component typeName(ServerType t) {
		return Component.translatable(t == ServerType.PAPER ? "pluginsp.type.paper" : t == ServerType.FABRIC ? "pluginsp.type.fabric" : "pluginsp.type.hybrid");
	}

	static Component perfName(PerfPreset p) {
		if (p == PerfPreset.AUTO) {
			return Component.translatable("pluginsp.perf.auto_short", Component.translatable("pluginsp.perf." + PerfPreset.forThisComputer().name().toLowerCase(Locale.ROOT)));
		}
		return Component.translatable("pluginsp.perf." + p.name().toLowerCase(Locale.ROOT));
	}

	private static @Nullable String address(ServerSession session) {
		if (session.publicAddress() != null) return session.publicAddress();
		if (!session.lan()) return null;
		if (ServerFiles.localName() != null) return ServerFiles.localName() + ":" + session.port();
		List<String> ips = ServerFiles.lanAddresses();
		return ips.isEmpty() ? null : ips.get(0) + ":" + session.port();
	}

	/** Opens the hub for a world that this game is hosting (no-op otherwise). */
	public static void openFor(net.minecraft.client.Minecraft mc, @Nullable Screen parent, Tab tab) {
		ServerSession s = ServerSession.current();
		if (s != null && ServerSession.busy()) mc.gui.setScreen(new ServerHubScreen(parent, s.world, null, tab));
	}

}
