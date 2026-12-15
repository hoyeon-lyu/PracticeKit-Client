package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * Screen Recorder: F9 starts and stops a recording of what the game window shows, with the microphone, like OBS.
 * /rec does the same and shows or changes the settings (config/screenrecorder.json). While recording the window title
 * reads "● REC m:ss". The Esc menu's "Recorder" button (or /rec menu) opens the recorder's own settings screen with a
 * live preview; overlays (recording time, keys, CPS, ...) are drawn only when switched on there.
 */
public final class ScreenRecorderMod implements ClientModInitializer {

	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("screenrecorder", "main"));
	private static KeyMapping toggle, mute, replay, replay60, menu;
	private static long lastTitleSecond = -1;
	private static final List<String> KEYS = List.of("fps", "maxHeight", "bitrateKbps", "encoder", "ffmpeg", "microphone",
		"microphoneDevice", "microphoneVolume", "microphoneVoice", "gameAudio", "gameVolume", "replayBuffer", "replaySeconds", "folder",
		"quality", "recordHud", "recordMenus", "minFreeMb", "watermark");

	@Override
	public void onInitializeClient() {
		toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.screenrecorder.toggle", InputConstants.KEY_F9, CATEGORY));
		replay = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.screenrecorder.replay", InputConstants.KEY_F10, CATEGORY));
		replay60 = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.screenrecorder.replay60", InputConstants.UNKNOWN.getValue(), CATEGORY));
		mute = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.screenrecorder.mic", InputConstants.UNKNOWN.getValue(), CATEGORY));
		menu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.screenrecorder.menu", InputConstants.UNKNOWN.getValue(), CATEGORY));

		// overlays the player switched on (recording time, keys, CPS, ...), drawn over the rest of the HUD
		//#if MC >= 26.4
		//$$ HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("screenrecorder", "overlay"), g -> Overlay.hud(g));
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("screenrecorder", "overlay"), (g, delta) -> Overlay.hud(g));
		//#endif

		// the Esc menu gets a "Recorder" button (bottom left corner) that opens the recorder's own menu
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (screen instanceof PauseScreen ps && ps.showsPauseMenu()) {
				Button b = Button.builder(Component.translatable("screenrecorder.ui.pause_button"), x -> Mc.setScreen(new RecorderScreen(screen)))
					.bounds(4, h - 24, 90, 20).tooltip(Tooltip.create(Component.translatable("screenrecorder.ui.pause_button.tip"))).build();
				Screens.getWidgets(screen).add(b);
			}
		});

		// quitting the game while recording: the recording is finished and saved first
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> Recorder.shutdown());

		// find FFmpeg and the best encoder now, so pressing F9 starts at once
		Thread probe = new Thread(() -> Probe.get(RecConfig.load()), "Screen Recorder probe");
		probe.setDaemon(true);
		probe.start();

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (toggle.consumeClick()) Recorder.toggle();
			while (replay.consumeClick()) Recorder.saveReplay(Recorder.config().replaySeconds);
			while (replay60.consumeClick()) Recorder.saveReplay(60);
			while (menu.consumeClick()) Mc.setScreen(new RecorderScreen(Mc.screen()));
			Recorder.tick(mc);
			while (mute.consumeClick()) {
				if (Recorder.toggleMute() && mc.player != null) {
					Mc.actionBar(Component.translatable(Recorder.muted() ? "screenrecorder.mic_muted" : "screenrecorder.mic_on"));
				}
			}
			// the title shows the running time
			long sec = Recorder.recording() ? Recorder.seconds() : Recorder.replayRunning() ? -2 : -1;
			if (sec != lastTitleSecond) {
				lastTitleSecond = sec;
				mc.updateTitle();
			}
		});

		// like OBS's hotkey, it also works with a menu or the inventory open (key mappings alone don't fire there),
		// but not while typing into a text box
		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> ScreenKeyboardEvents.afterKeyPress(screen).register((sc, key) -> {
			if (sc.getFocused() instanceof EditBox) return;
			if (matches(toggle, key.key())) Recorder.toggle();
			if (matches(replay, key.key())) Recorder.saveReplay(Recorder.config().replaySeconds);
			if (matches(replay60, key.key())) Recorder.saveReplay(60);
		}));

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> dispatcher.register(ClientCommands.literal("rec")
			.executes(c -> {
				Recorder.toggle();
				return 1;
			})
			.then(ClientCommands.literal("start").executes(c -> {
				Recorder.start();
				return 1;
			}))
			.then(ClientCommands.literal("stop").executes(c -> {
				Recorder.stop();
				return 1;
			}))
			.then(ClientCommands.literal("status").executes(ScreenRecorderMod::status))
			.then(ClientCommands.literal("menu").executes(c -> {
				RecorderScreen.openSoon();
				return 1;
			}))
			.then(ClientCommands.literal("mute").executes(c -> {
				if (Recorder.toggleMute()) say(c, Component.translatable(Recorder.muted() ? "screenrecorder.mic_muted" : "screenrecorder.mic_on"));
				return 1;
			}))
			.then(ClientCommands.literal("folder").executes(c -> {
				try {
					Files.createDirectories(RecConfig.load().folderPath());
				} catch (Exception ignored) {
				}
				openFolder(RecConfig.load().folderPath());
				return 1;
			}))
			.then(ClientCommands.literal("save")
				.executes(c -> {
					Recorder.saveReplay(Recorder.config().replaySeconds);
					return 1;
				})
				.then(ClientCommands.argument("seconds", IntegerArgumentType.integer(5, 600)).executes(c -> {
					Recorder.saveReplay(IntegerArgumentType.getInteger(c, "seconds"));
					return 1;
				})))
			.then(ClientCommands.literal("replay")
				.then(ClientCommands.argument("mode", StringArgumentType.word())
					.suggests((c, b) -> suggest(List.of("on", "off", "auto"), b))
					.executes(c -> {
						RecConfig cfg = RecConfig.load();
						cfg.replayBuffer = StringArgumentType.getString(c, "mode");
						cfg.sane().save();
						Recorder.configChanged();
						say(c, Component.translatable("screenrecorder.set", "replayBuffer", cfg.replayBuffer));
						return 1;
					})))
			.then(ClientCommands.literal("mictest").executes(c -> {
				say(c, Component.translatable("screenrecorder.mictest_start"));
				Thread t = new Thread(() -> {
					Minecraft mc = Minecraft.getInstance();
					if (Recorder.micInUse()) {
						mc.execute(() -> say(c, Component.translatable("screenrecorder.mictest_busy")));
						return;
					}
					MicCapture m = MicCapture.open(Recorder.config().microphoneDevice);
					if (m == null) {
						mc.execute(() -> say(c, Component.translatable("screenrecorder.mic_failed", String.valueOf(MicCapture.lastProblem)).withStyle(ChatFormatting.RED)));
						return;
					}
					float peak = m.test(2000);
					String db = peak <= 0 ? "-inf" : String.format("%.0f", 20 * Math.log10(peak));
					mc.execute(() -> {
						say(c, Component.translatable("screenrecorder.mictest_result", m.description, db + " dB"));
						if (peak == 0) say(c, Component.translatable(Probe.OS == Probe.Os.MAC ? "screenrecorder.mic_silent_mac" : "screenrecorder.mic_silent").withStyle(ChatFormatting.GOLD));
					});
				}, "Screen Recorder mic test");
				t.setDaemon(true);
				t.start();
				return 1;
			}))
			.then(ClientCommands.literal("mics").executes(c -> {
				List<String> mics = MicCapture.list();
				say(c, Component.translatable("screenrecorder.mics", mics.isEmpty() ? "-" : String.join(", ", mics)));
				return 1;
			}))
			.then(ClientCommands.literal("reset").executes(c -> {
				new RecConfig().save();
				Recorder.configChanged();
				say(c, Component.translatable("screenrecorder.reset"));
				return 1;
			}))
			.then(ClientCommands.literal("set")
				.then(ClientCommands.argument("key", StringArgumentType.word())
					.suggests((c, b) -> suggest(KEYS, b))
					.then(ClientCommands.argument("value", StringArgumentType.greedyString())
						.executes(ScreenRecorderMod::set))))));
	}

	private static void say(CommandContext<FabricClientCommandSource> c, Component msg) {
		c.getSource().sendFeedback(msg);
	}

	private static int status(CommandContext<FabricClientCommandSource> c) {
		String line = Recorder.statusLine();
		if (line != null) {
			say(c, Component.translatable("screenrecorder.status_recording", line));
			return 1;
		}
		RecConfig cfg = RecConfig.load();
		Minecraft mc = Minecraft.getInstance();
		Thread t = new Thread(() -> {
			Probe.Result r = Probe.get(cfg);
			var main = Mc.mainTarget();
			Plan p = Plan.make(cfg, r, main.width, main.height);
			mc.execute(() -> {
				say(c, Component.translatable("screenrecorder.status_idle", p.describe(),
					r.builtin() ? Component.translatable("screenrecorder.no_ffmpeg") : Component.literal(r.ffmpeg()),
					onOff(cfg.microphone),
					cfg.gameAudio && GameAudio.active() ? onOff(true) : cfg.gameAudio ? Component.translatable("screenrecorder.unavailable") : onOff(false),
					onOff(Recorder.replayWanted(r)),
					cfg.folderPath().toString()));
				if (r.builtin() && !"builtin".equalsIgnoreCase(cfg.encoder)) say(c, Component.translatable("screenrecorder.ffmpeg_hint").withStyle(ChatFormatting.GRAY));
			});
		}, "Screen Recorder status");
		t.setDaemon(true);
		t.start();
		return 1;
	}

	private static int set(CommandContext<FabricClientCommandSource> c) {
		String key = StringArgumentType.getString(c, "key");
		String v = StringArgumentType.getString(c, "value").trim();
		RecConfig cfg = RecConfig.load();
		try {
			switch (key) {
				case "fps" -> cfg.fps = auto(v);
				case "maxHeight" -> cfg.maxHeight = auto(v);
				case "bitrateKbps" -> cfg.bitrateKbps = auto(v);
				case "encoder" -> cfg.encoder = v;
				case "ffmpeg" -> cfg.ffmpeg = v;
				case "microphone" -> cfg.microphone = v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on") || v.equals("1");
				case "microphoneDevice" -> cfg.microphoneDevice = v;
				case "microphoneVolume" -> cfg.microphoneVolume = Double.parseDouble(v);
				case "folder" -> cfg.folder = v;
				case "gameAudio" -> cfg.gameAudio = v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on") || v.equals("1");
				case "gameVolume" -> cfg.gameVolume = Double.parseDouble(v);
				case "replayBuffer" -> cfg.replayBuffer = v;
				case "replaySeconds" -> cfg.replaySeconds = Integer.parseInt(v);
				case "microphoneVoice" -> cfg.microphoneVoice = v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on") || v.equals("1");
				case "quality" -> cfg.quality = v.toLowerCase(Locale.ROOT);
				case "recordHud" -> cfg.recordHud = v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on") || v.equals("1");
				case "recordMenus" -> cfg.recordMenus = v.equalsIgnoreCase("true") || v.equalsIgnoreCase("on") || v.equals("1");
				case "minFreeMb" -> cfg.minFreeMb = Integer.parseInt(v);
				case "watermark" -> cfg.watermark = v;
				default -> {
					say(c, Component.translatable("screenrecorder.bad_key", key, String.join(", ", KEYS)).withStyle(ChatFormatting.RED));
					return 0;
				}
			}
		} catch (NumberFormatException e) {
			say(c, Component.translatable("screenrecorder.bad_value", v).withStyle(ChatFormatting.RED));
			return 0;
		}
		cfg.sane().save();
		Recorder.configChanged();
		say(c, Component.translatable("screenrecorder.set", key, v));
		return 1;
	}

	private static int auto(String v) {
		return v.toLowerCase(Locale.ROOT).equals("auto") ? 0 : Integer.parseInt(v);
	}

	private static Component onOff(boolean on) {
		return Component.translatable(on ? "screenrecorder.on" : "screenrecorder.off");
	}

	private static boolean matches(KeyMapping k, int code) {
		var bound = KeyMappingHelper.getBoundKeyOf(k);
		return bound.getName().startsWith("key.keyboard.") && bound.getValue() == code;
	}

	/** The folder in Finder / Explorer / the file manager. */
	static void openFolder(java.nio.file.Path dir) {
		String p = dir.toAbsolutePath().toString();
		String[] cmd = switch (Probe.OS) {
			case MAC -> new String[]{"open", p};
			case WINDOWS -> new String[]{"explorer", p};
			case LINUX -> new String[]{"xdg-open", p};
		};
		try {
			new ProcessBuilder(cmd).start();
		} catch (Exception e) {
			Log.LOG.warn("Screen Recorder: couldn't open {}", p, e);
		}
	}

	/** The window title while recording (Minecraft's own title after it). */
	public static String title(String original) {
		if (!Recorder.recording()) return Recorder.replayRunning() ? "◉ REPLAY | " + original : original;
		long s = Recorder.seconds();
		return String.format("● REC %d:%02d%s | %s", s / 60, s % 60, Recorder.muted() ? " (mic off)" : "", original);
	}

	/**
	 * Command suggestions exactly as SharedSuggestionProvider.suggest made them (gone in 26.4): a word matches when
	 * what was typed is at its start or right after a '.', '_' or '/' (case ignored), in the order given.
	 */
	private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(Iterable<String> words,
		com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
		String typed = b.getRemaining().toLowerCase(java.util.Locale.ROOT);
		for (String w : words) if (matchesPart(typed, w.toLowerCase(java.util.Locale.ROOT))) b.suggest(w);
		return b.buildFuture();
	}

	private static boolean matchesPart(String typed, String word) {
		for (int i = 0; !word.startsWith(typed, i); ) {
			int next = -1;
			for (int j = i; j < word.length(); j++) {
				char c = word.charAt(j);
				if (c == '.' || c == '_' || c == '/') {
					next = j;
					break;
				}
			}
			if (next < 0) return false;
			i = next + 1;
		}
		return true;
	}
}
