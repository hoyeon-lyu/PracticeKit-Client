package kr.hoyeon.screenrecorder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * The recorder's own menu (Esc menu -> "Recorder", or /rec menu). Four tabs:
 * <ul>
 * <li>Screen: a live preview of what the recording will look like, and what is shown on it (HUD, menus, overlays);</li>
 * <li>Quality: resolution, frame rate, quality, encoder - with what that gives on this computer;</li>
 * <li>Sound: game sound, microphone (device, volume, voice filter, test);</li>
 * <li>Replay: the replay buffer and how long it is, and the folder.</li>
 * </ul>
 * Every change is saved at once; settings that change the session start it again when this screen closes.
 */
public final class RecorderScreen extends Screen {
	enum Tab {SCREEN, QUALITY, SOUND, REPLAY}

	private final Screen parent;
	private Tab tab;
	private final RecConfig c;
	private Button recordButton, replayButton;
	private volatile Probe.Result probe;
	private volatile String micTest;
	private int previewX0, previewY0, previewX1, previewY1;
	private int infoX, infoY, infoW;

	public RecorderScreen(Screen parent) {
		this(parent, Tab.SCREEN);
	}

	RecorderScreen(Screen parent, Tab tab) {
		super(t("title"));
		this.parent = parent;
		this.tab = tab;
		this.c = Recorder.config().copy();
		reprobe();
	}

	private static Component t(String key, Object... args) {
		return Component.translatable("screenrecorder.ui." + key, args);
	}

	private void reprobe() {
		RecConfig snapshot = c.copy();
		Thread th = new Thread(() -> probe = Probe.get(snapshot), "Screen Recorder probe");
		th.setDaemon(true);
		th.start();
	}

	private void save(boolean restartSession) {
		c.sane().save();
		Recorder.configChanged(restartSession);
	}

	@Override
	public boolean isPauseScreen() {
		return true;
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}

	// ------------------------------------------------------------------ layout

	@Override
	protected void init() {
		int w = width, h = height;
		// tabs
		Tab[] tabs = Tab.values();
		int tw = Math.min(90, (w - 20) / tabs.length - 4);
		int tx = (w - (tw + 4) * tabs.length + 4) / 2;
		for (Tab tb : tabs) {
			Button b = Button.builder(t("tab." + tb.name().toLowerCase(java.util.Locale.ROOT)), x -> {
				tab = tb;
				rebuildWidgets();
			}).bounds(tx, 22, tw, 18).build();
			b.active = tb != tab;
			addRenderableWidget(b);
			tx += tw + 4;
		}
		// bottom bar
		int bw = Math.min(110, (w - 20) / 4 - 4), by = h - 26;
		int bx = (w - (bw + 4) * 4 + 4) / 2;
		recordButton = addRenderableWidget(Button.builder(Component.empty(), b -> Recorder.toggle()).bounds(bx, by, bw, 20).build());
		replayButton = addRenderableWidget(Button.builder(Component.empty(), b -> Recorder.saveReplay(c.replaySeconds)).bounds(bx + bw + 4, by, bw, 20).build());
		addRenderableWidget(Button.builder(t("folder"), b -> {
			try {
				Files.createDirectories(c.folderPath());
			} catch (Exception ignored) {
			}
			ScreenRecorderMod.openFolder(c.folderPath());
		}).bounds(bx + (bw + 4) * 2, by, bw, 20).build());
		addRenderableWidget(Button.builder(t("done"), b -> onClose()).bounds(bx + (bw + 4) * 3, by, bw, 20).build());
		updateBottom();

		int top = 48, bottom = h - 32;
		switch (tab) {
			case SCREEN -> initScreen(top, bottom);
			case QUALITY -> initQuality(top, bottom);
			case SOUND -> initSound(top, bottom);
			case REPLAY -> initReplay(top, bottom);
		}
	}

	/** Right half: the switches; left half: the preview. */
	private void initScreen(int top, int bottom) {
		int rows = 8;
		int rowH = Math.max(14, Math.min(20, (bottom - top) / rows - 2));
		int x0 = width / 2 + 4, colW = (width / 2 - 14 - 4) / 2;
		Grid g = new Grid(x0, top, colW, rowH);
		g.add(toggle("record_hud", c.recordHud, v -> c.recordHud = v));
		g.add(toggle("record_menus", c.recordMenus, v -> c.recordMenus = v));
		g.add(cycle("corner", RecConfig.CORNERS, c.overlayCorner, v -> c.overlayCorner = v, v -> t("corner." + v)));
		g.add(cycle("keys_corner", RecConfig.CORNERS, c.keysCorner, v -> c.keysCorner = v, v -> t("corner." + v)));
		g.add(cycle("scale", List.of(0.75, 1.0, 1.25, 1.5, 2.0), nearest(List.of(0.75, 1.0, 1.25, 1.5, 2.0), c.overlayScale), v -> c.overlayScale = v,
			v -> Component.literal(Math.round(v * 100) + "%")));
		g.add(toggle("background", c.overlayBackground, v -> c.overlayBackground = v));
		g.add(toggle("timer", c.overlayTimer, v -> c.overlayTimer = v));
		g.add(toggle("keys", c.overlayKeys, v -> c.overlayKeys = v));
		g.add(toggle("cps", c.overlayCps, v -> c.overlayCps = v));
		g.add(toggle("fps", c.overlayFps, v -> c.overlayFps = v));
		g.add(toggle("coords", c.overlayCoords, v -> c.overlayCoords = v));
		g.add(toggle("clock", c.overlayClock, v -> c.overlayClock = v));
		g.add(toggle("mic", c.overlayMic, v -> c.overlayMic = v));
		g.next();
		EditBox wm = new EditBox(font, x0, g.y, colW * 2 + 4, rowH, t("watermark"));
		wm.setMaxLength(40);
		wm.setValue(c.watermark);
		wm.setHint(t("watermark_hint"));
		wm.setResponder(v -> {
			c.watermark = v;
			save(false);
		});
		wm.setTooltip(Tooltip.create(t("watermark.tip")));
		addRenderableWidget(wm);

		// preview box: the window's shape, as big as fits on the left
		var win = minecraft.getWindow();
		double aspect = win.getWidth() / (double) Math.max(1, win.getHeight());
		int maxW = width / 2 - 14, maxH = bottom - top - 24;
		int pw = maxW, ph = (int) Math.round(pw / aspect);
		if (ph > maxH) {
			ph = maxH;
			pw = (int) Math.round(ph * aspect);
		}
		previewX0 = 10 + (maxW - pw) / 2;
		previewY0 = top;
		previewX1 = previewX0 + pw;
		previewY1 = top + ph;
		infoX = 10;
		infoY = previewY1 + 4;
		infoW = maxW;
	}

	private void initQuality(int top, int bottom) {
		int rowH = 20, colW = Math.min(200, width / 2 - 14);
		Grid g = new Grid(10 + (width / 2 - 14 - colW) / 2, top, colW, rowH, 1);
		List<Integer> heights = List.of(0, 4320, 1440, 1080, 720, 480);
		g.add(cycle("resolution", heights, heights.contains(c.maxHeight) ? c.maxHeight : 0, v -> c.maxHeight = v,
			v -> v == 0 ? t("auto") : v == 4320 ? t("resolution.window") : Component.literal(v + "p")));
		List<Integer> rates = List.of(0, 24, 30, 48, 60, 120);
		g.add(cycle("fps_rate", rates, rates.contains(c.fps) ? c.fps : 0, v -> c.fps = v, v -> v == 0 ? t("auto") : Component.literal(v + " fps")));
		g.add(cycle("quality", List.of("auto", "low", "high", "best"), c.quality, v -> c.quality = v, v -> t("quality." + v)));
		List<String> encs = List.of("auto", "libx264", "builtin");
		g.add(cycle("encoder", encs, encs.contains(c.encoder) ? c.encoder : "auto", v -> {
			c.encoder = v;
			probe = null;
			reprobe();
		}, v -> t("encoder." + v)));
		List<Integer> free = List.of(512, 1024, 2048, 5120);
		g.add(cycle("min_free", free, nearest(free, c.minFreeMb), v -> c.minFreeMb = v,
			v -> Component.literal(v >= 1024 ? v / 1024 + " GB" : v + " MB")));
		infoX = width / 2 + 4;
		infoY = top;
		infoW = width / 2 - 14;
	}

	private void initSound(int top, int bottom) {
		int rowH = 20, colW = Math.min(170, (width - 24) / 2);
		int x0 = (width - colW * 2 - 4) / 2;
		Grid g = new Grid(x0, top, colW, rowH, 2);
		g.add(toggleR("game_audio", c.gameAudio, v -> c.gameAudio = v));
		g.add(slider("game_volume", c.gameVolume / 2.0, v -> c.gameVolume = v * 2.0, v -> Component.literal(Math.round(v * 200) + "%")));
		g.add(toggleR("microphone", c.microphone, v -> c.microphone = v));
		g.add(slider("mic_volume", c.microphoneVolume / 4.0, v -> c.microphoneVolume = v * 4.0, v -> Component.literal(Math.round(v * 400) + "%")));
		g.add(cycle("noise", List.of("off", "standard", "ai", "ai_strong"), c.noiseSuppression, v -> c.noiseSuppression = v, v -> t("noise." + v)));
		g.add(toggleR("voice", c.microphoneVoice, v -> c.microphoneVoice = v));
		g.add(cycle("tracks", List.of(1, 3, 4), c.audioTracks, v -> c.audioTracks = v, v -> t("tracks." + v)));
		List<String> devices = new ArrayList<>();
		devices.add("auto");
		devices.addAll(MicCapture.list());
		if (!devices.contains(c.microphoneDevice)) devices.add(c.microphoneDevice);
		g.add(cycle("mic_device", devices, c.microphoneDevice, v -> c.microphoneDevice = v,
			v -> v.equals("auto") ? t("auto") : Component.literal(v.length() > 18 ? v.substring(0, 17) + "…" : v)));
		g.add(Button.builder(t("mic_test"), b -> micTest()).tooltip(Tooltip.create(t("mic_test.tip"))).build());
		g.next();
		infoX = x0;
		infoY = g.y + 2;
		infoW = colW * 2 + 4;
	}

	private void initReplay(int top, int bottom) {
		int rowH = 20, colW = Math.min(200, width / 2 - 14);
		Grid g = new Grid(10 + (width / 2 - 14 - colW) / 2, top, colW, rowH, 1);
		g.add(cycle("replay", List.of("auto", "on", "off"), c.replayBuffer.toLowerCase(java.util.Locale.ROOT), v -> c.replayBuffer = v,
			v -> t("replay." + v)));
		List<Integer> lens = List.of(15, 30, 60, 90, 120, 180, 300, 600);
		g.add(cycle("replay_length", lens, nearest(lens, c.replaySeconds), v -> c.replaySeconds = v, RecorderScreen::length));
		g.next();
		EditBox folder = new EditBox(font, g.x, g.y, colW, rowH, t("folder_path"));
		folder.setMaxLength(260);
		folder.setValue(c.folder);
		folder.setResponder(v -> {
			c.folder = v;
			save(false);
		});
		folder.setTooltip(Tooltip.create(t("folder_path.tip")));
		addRenderableWidget(folder);
		infoX = width / 2 + 4;
		infoY = top;
		infoW = width / 2 - 14;
	}

	static Component length(int s) {
		return s >= 60 ? (s % 60 == 0 ? t("minutes", s / 60) : t("min_sec", s / 60, s % 60)) : t("seconds", s);
	}

	private void micTest() {
		if (Recorder.micInUse()) {
			micTest = t("mic_test.busy").getString();
			return;
		}
		micTest = t("mic_test.running").getString();
		RecConfig snap = c.copy();
		Thread th = new Thread(() -> {
			MicCapture m = MicCapture.open(snap.microphoneDevice);
			if (m == null) {
				micTest = t("mic_test.failed", String.valueOf(MicCapture.lastProblem)).getString();
				return;
			}
			float peak = m.test(2000);
			String db = peak <= 0 ? "-∞" : String.format("%.0f", 20 * Math.log10(peak));
			micTest = t(peak == 0 ? "mic_test.silent" : "mic_test.result", m.description, db).getString();
		}, "Screen Recorder mic test");
		th.setDaemon(true);
		th.start();
	}

	// ------------------------------------------------------------------ widgets

	/** Places widgets row by row, in one or two columns. */
	private final class Grid {
		final int x0, colW, rowH, cols;
		int x, y, col;

		Grid(int x0, int y0, int colW, int rowH) {
			this(x0, y0, colW, rowH, 2);
		}

		Grid(int x0, int y0, int colW, int rowH, int cols) {
			this.x0 = x0;
			this.colW = colW;
			this.rowH = rowH;
			this.cols = cols;
			this.x = x0;
			this.y = y0;
		}

		<T extends net.minecraft.client.gui.components.AbstractWidget> void add(T w) {
			w.setX(x0 + col * (colW + 4));
			w.setY(y);
			w.setWidth(colW);
			w.setHeight(rowH);
			addRenderableWidget(w);
			if (++col >= cols) next();
		}

		void next() {
			if (col != 0) {
				col = 0;
				y += rowH + 2;
			}
			x = x0;
		}
	}

	private CycleButton<Boolean> toggle(String key, boolean value, Consumer<Boolean> set) {
		CycleButton<Boolean> b = Cycles.onOff(t("on"), t("off"), value)
			.withTooltip(v -> Tooltip.create(t(key + ".tip")))
			.create(0, 0, 100, 20, t(key), (btn, v) -> {
				set.accept(v);
				save(false);
			});
		return b;
	}

	/** A switch that changes what a session records (it starts again after the screen closes). */
	private CycleButton<Boolean> toggleR(String key, boolean value, Consumer<Boolean> set) {
		return Cycles.onOff(t("on"), t("off"), value)
			.withTooltip(v -> Tooltip.create(t(key + ".tip")))
			.create(0, 0, 100, 20, t(key), (btn, v) -> {
				set.accept(v);
				save(true);
			});
	}

	private <T> CycleButton<T> cycle(String key, List<T> values, T value, Consumer<T> set, java.util.function.Function<T, Component> name) {
		boolean restart = !(key.equals("corner") || key.equals("keys_corner") || key.equals("scale"));
		return Cycles.cycle(name, value)
			.withValues(values)
			.withTooltip(v -> Tooltip.create(t(key + ".tip")))
			.create(0, 0, 100, 20, t(key), (btn, v) -> {
				set.accept(v);
				save(restart);
			});
	}

	private AbstractSliderButton slider(String key, double value, DoubleConsumer set, DoubleFunction<Component> label) {
		Component name = t(key);
		AbstractSliderButton s = new AbstractSliderButton(0, 0, 100, 20, Component.empty(), Math.max(0, Math.min(1, value))) {
			{
				updateMessage();
			}

			@Override
			protected void updateMessage() {
				setMessage(Component.empty().append(name).append(": ").append(label.apply(this.value)));
			}

			@Override
			protected void applyValue() {
				set.accept(this.value);
				save(true);
			}
		};
		s.setTooltip(Tooltip.create(t(key + ".tip")));
		return s;
	}

	private static <T extends Number> T nearest(List<T> list, double v) {
		T best = list.get(0);
		for (T x : list) if (Math.abs(x.doubleValue() - v) < Math.abs(best.doubleValue() - v)) best = x;
		return best;
	}

	// ------------------------------------------------------------------ live parts

	@Override
	public void tick() {
		updateBottom();
	}

	private void updateBottom() {
		if (recordButton == null) return;
		if (Recorder.recording()) {
			long s = Recorder.seconds();
			recordButton.setMessage(t("stop", String.format("%d:%02d", s / 60, s % 60)));
		} else {
			recordButton.setMessage(t("start"));
		}
		int cap = Recorder.replayCapacity();
		replayButton.active = cap > 0;
		replayButton.setMessage(t("save_replay", length(Math.min(c.replaySeconds, Math.max(5, cap)))));
		replayButton.setTooltip(Tooltip.create(cap > 0 ? t("save_replay.tip") : t("save_replay.off")));
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractRenderState(GuiGraphicsExtractor g) {
	//$$ 	super.extractRenderState(g);
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		super.extractRenderState(g, mouseX, mouseY, a);
	//#endif
		g.centeredText(font, title.getString() + "  -  " + status(), width / 2, 8, 0xFFFFFFFF);
		switch (tab) {
			case SCREEN -> drawPreview(g);
			case QUALITY -> drawQualityInfo(g);
			case SOUND -> drawSoundInfo(g);
			case REPLAY -> drawReplayInfo(g);
		}
	}

	private String status() {
		if (Recorder.recording()) {
			long s = Recorder.seconds();
			return t("status.recording", String.format("%d:%02d", s / 60, s % 60)).getString();
		}
		return (Recorder.replayRunning() ? t("status.replay") : t("status.idle")).getString();
	}

	private void drawPreview(GuiGraphicsExtractor g) {
		Preview.want();
		int x0 = previewX0, y0 = previewY0, x1 = previewX1, y1 = previewY1;
		g.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 0xFF808080);
		if (!Preview.draw(g, x0, y0, x1, y1)) {
			g.fill(x0, y0, x1, y1, 0xFF101010);
			g.centeredText(font, t("preview.none").getString(), (x0 + x1) / 2, (y0 + y1) / 2 - 4, 0xFFAAAAAA);
		}
		g.enableScissor(x0, y0, x1, y1);
		int gw = minecraft.getWindow().getGuiScaledWidth(), gh = minecraft.getWindow().getGuiScaledHeight();
		float k = (x1 - x0) / (float) gw;
		g.pose().pushMatrix();
		g.pose().translate(x0, y0);
		g.pose().scale(k, k);
		if (c.recordHud) {
			mockHud(g, gw, gh);
			Overlay.draw(g, c, gw, gh, true);
		}
		g.pose().popMatrix();
		g.disableScissor();
		// what this is, under it
		List<String> lines = new ArrayList<>();
		lines.add(t(c.recordHud ? "preview.hud_on" : "preview.hud_off").getString());
		if (!c.recordMenus) lines.add(t("preview.menus_off").getString());
		int y = infoY;
		for (String l : lines) {
			for (var seq : font.split(Component.literal(l), infoW)) {
				g.text(font, seq, infoX, y, 0xFFC0C0C0);
				y += 10;
			}
		}
	}

	/** A sketch of the hotbar and hearts where the real HUD would be (the preview shows the world only). */
	private void mockHud(GuiGraphicsExtractor g, int gw, int gh) {
		int hw = 182, x = (gw - hw) / 2, y = gh - 22;
		g.fill(x, y, x + hw, y + 22, 0x80000000);
		for (int i = 0; i < 9; i++) g.outline(x + 1 + i * 20, y + 1, 20, 20, 0x80FFFFFF);
		g.outline(x, y, 24, 22, 0xFFFFFFFF);
		for (int i = 0; i < 10; i++) g.fill(x + i * 8, y - 10, x + i * 8 + 7, y - 3, 0xC0D02020);
		for (int i = 0; i < 10; i++) g.fill(x + hw - 7 - i * 8, y - 10, x + hw - i * 8, y - 3, 0xC0B07030);
	}

	private void drawQualityInfo(GuiGraphicsExtractor g) {
		List<String> lines = new ArrayList<>();
		Probe.Result r = probe;
		if (r == null) {
			lines.add(t("info.checking").getString());
		} else {
			var main = Mc.mainTarget();
			Plan p = Plan.make(c, r, main.width, main.height);
			lines.add(t("info.size", p.width() + "x" + p.height(), p.fps()).getString());
			lines.add(r.builtin() ? t("info.builtin").getString() : t(r.hardware() ? "info.encoder_hw" : "info.encoder_cpu", r.encoder()).getString());
			if (!r.builtin()) lines.add(t("info.bitrate", String.format("%.1f", p.kbps() / 1000.0)).getString());
			lines.add(t("info.per_minute", p.mbPerMinute()).getString());
			try {
				Files.createDirectories(c.folderPath());
				long free = Files.getFileStore(c.folderPath()).getUsableSpace();
				long minutes = free / (1024L * 1024) / Math.max(1, p.mbPerMinute());
				lines.add(t("info.disk", free / (1024L * 1024 * 1024), minutes / 60, minutes % 60).getString());
			} catch (Exception ignored) {
			}
			lines.add(r.builtin() ? t("info.no_ffmpeg").getString() : t("info.ffmpeg", r.ffmpeg()).getString());
			lines.add("");
			lines.add(t("info.length").getString());
		}
		textBlock(g, lines);
	}

	private void drawSoundInfo(GuiGraphicsExtractor g) {
		List<String> lines = new ArrayList<>();
		lines.add(t(GameAudio.active() ? "info.game_audio_ok" : "info.game_audio_no").getString());
		float lv = Recorder.micLevel();
		int y = infoY;
		if (lv >= 0) {
			// live microphone meter (while a session has the microphone)
			double db = lv <= 0 ? -60 : 20 * Math.log10(lv);
			int bw = Math.min(infoW, 160);
			g.text(font, t("info.mic_level").getString(), infoX, y, 0xFFFFFFFF);
			y += 11;
			g.fill(infoX, y, infoX + bw, y + 6, 0xFF303030);
			int fillW = (int) Math.round(bw * Math.max(0, Math.min(1, (db + 60) / 60)));
			g.fill(infoX, y, infoX + fillW, y + 6, db > -6 ? 0xFFFF5555 : db > -18 ? 0xFFFFFF55 : 0xFF55FF55);
			y += 12;
		}
		if (micTest != null) lines.add(micTest);
		lines.add(t("info.tracks." + c.audioTracks).getString());
		lines.add(t("info.noise." + c.noiseSuppression).getString());
		textBlock(g, lines, y);
	}

	private void drawReplayInfo(GuiGraphicsExtractor g) {
		List<String> lines = new ArrayList<>();
		int cap = Recorder.replayCapacity();
		lines.add(cap > 0 ? t("info.replay_on", length(cap)).getString() : t("info.replay_off").getString());
		Plan p = Recorder.plan();
		if (p != null && !p.tools().builtin()) lines.add(t("info.replay_disk", Math.max(1, p.mbPerMinute() * Math.max(60, c.replaySeconds) / 60)).getString());
		if (p != null && p.tools().builtin()) lines.add(t("info.replay_builtin").getString());
		lines.add("");
		lines.add(t("info.replay_keys").getString());
		textBlock(g, lines);
	}

	private void textBlock(GuiGraphicsExtractor g, List<String> lines) {
		textBlock(g, lines, infoY);
	}

	private void textBlock(GuiGraphicsExtractor g, List<String> lines, int y) {
		for (String l : lines) {
			if (l.isEmpty()) {
				y += 5;
				continue;
			}
			for (var seq : font.split(Component.literal(l), infoW)) {
				g.text(font, seq, infoX, y, 0xFFE0E0E0);
				y += 10;
			}
		}
	}

	/** Opened from a command: the chat closes first, so this waits a tick. */
	static void openSoon() {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> mc.execute(() -> Mc.setScreen(new RecorderScreen(Mc.screen()))));
	}
}
