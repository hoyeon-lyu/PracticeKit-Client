package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * What the keys and /rec do, and when a capture session (Pipeline) runs: while the replay buffer is on and a world is
 * open, and while a recording goes. Nothing here blocks the game; finished files are announced in the chat.
 */
public final class Recorder {
	private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");
	private static volatile Pipeline pipe;
	private static volatile boolean starting, wantRecord, restart, micWarned;
	private static volatile RecConfig config;
	private static FrameGrabber closing;
	private static int closingFrames;

	private Recorder() {
	}

	static RecConfig config() {
		RecConfig c = config;
		if (c == null) config = c = RecConfig.load();
		return c;
	}

	/** Settings changed (/rec set): the next session uses them (an idle one is restarted). */
	static void configChanged() {
		config = RecConfig.load();
		restart = true;
	}

	public static boolean recording() {
		Pipeline p = pipe;
		return p != null && p.recording();
	}

	static boolean replayRunning() {
		Pipeline p = pipe;
		return p != null && p.replay;
	}

	static long seconds() {
		Pipeline p = pipe;
		return p == null ? 0 : (long) p.recordingSeconds();
	}

	/** Is the replay buffer meant to run (setting, and auto = when the encoder is cheap enough)? */
	static boolean replayWanted(Probe.Result tools) {
		RecConfig c = config();
		return switch (c.replayBuffer.toLowerCase(java.util.Locale.ROOT)) {
			case "on" -> true;
			case "off" -> false;
			default -> !tools.builtin() && (tools.hardware() || Runtime.getRuntime().availableProcessors() >= 8);
		};
	}

	/** Client tick: start or stop the session as needed. */
	static void tick(Minecraft mc) {
		Pipeline p = pipe;
		if (starting) return;
		Probe.Result tools = Probe.cached();
		boolean replay = tools != null && replayWanted(tools) && mc.level != null;
		if (p == null) {
			if (wantRecord || replay) begin(replay);
			return;
		}
		if (!micWarned && p.mic != null && !p.mic.muted && p.mic.zeroSeconds() > 3) {
			micWarned = true;
			msg(Component.translatable(Probe.OS == Probe.Os.MAC ? "screenrecorder.mic_silent_mac" : "screenrecorder.mic_silent").withStyle(ChatFormatting.GOLD));
		}
		if (p.busy()) return;
		if (restart || !replay && !wantRecord || replay != p.replay) {
			restart = false;
			end();
		}
	}

	private static void begin(boolean replay) {
		starting = true;
		restart = false; // this session already has the new settings
		RecConfig c = config();
		Thread t = new Thread(() -> {
			try {
				Probe.Result tools = Probe.get(c);
				MicCapture mic = c.microphone ? MicCapture.open(c.microphoneDevice) : null;
				Path dir = c.folderPath();
				Files.createDirectories(dir);
				Minecraft.getInstance().execute(() -> open(c, tools, mic, dir, replay));
			} catch (Throwable e) {
				starting = false;
				wantRecord = false;
				Log.LOG.warn("Screen Recorder: couldn't start", e);
				msg(Component.translatable("screenrecorder.failed", String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED));
			}
		}, "Screen Recorder start");
		t.setDaemon(true);
		t.start();
	}

	/** Render thread. */
	private static void open(RecConfig c, Probe.Result tools, MicCapture mic, Path dir, boolean replay) {
		try {
			RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
			Plan plan = Plan.make(c, tools, main.width, main.height);
			Pipeline p = Pipeline.open(c, plan, mic, dir, replay);
			pipe = p;
			micWarned = false;
			if (c.microphone && mic == null) {
				msg(Component.translatable("screenrecorder.mic_failed", String.valueOf(MicCapture.lastProblem)).withStyle(ChatFormatting.GOLD));
			}
			Log.LOG.info("Screen Recorder: session started ({}, replay buffer {})", plan.describe(), replay ? "on" : "off");
			if (wantRecord) {
				wantRecord = false;
				startRecording(p);
			}
		} catch (Throwable e) {
			wantRecord = false;
			if (mic != null) mic.stop();
			Log.LOG.warn("Screen Recorder: couldn't start", e);
			msg(Component.translatable("screenrecorder.failed", String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED));
		} finally {
			starting = false;
		}
	}

	private static void end() {
		Pipeline p = pipe;
		if (p == null) return;
		pipe = null;
		p.close();
		closing = p.grabber;
		closingFrames = 0;
		Minecraft.getInstance().updateTitle();
	}

	/** Every rendered frame, just before it is shown (render thread). */
	public static void onFrame(RenderTarget main) {
		if (closing != null && (closing.idle() || ++closingFrames > 120)) {
			closing.close();
			closing = null;
		}
		Pipeline p = pipe;
		if (p == null) return;
		Throwable f = p.failure();
		if (f != null) {
			msg(Component.translatable("screenrecorder.failed", String.valueOf(f.getMessage())).withStyle(ChatFormatting.RED));
			end();
			return;
		}
		p.onFrame(main);
	}

	// ------------------------------------------------------------------ keys and commands

	static void toggle() {
		Pipeline p = pipe;
		if (p != null && p.recording()) {
			stop();
		} else if (p != null) {
			startRecording(p);
		} else if (!starting) {
			wantRecord = true; // starts with the session
		}
	}

	static void start() {
		if (!recording()) toggle();
	}

	private static void startRecording(Pipeline p) {
		try {
			p.startRecording(LocalDateTime.now().format(NAME));
			Minecraft.getInstance().updateTitle();
		} catch (Throwable e) {
			Log.LOG.warn("Screen Recorder: couldn't start recording", e);
			msg(Component.translatable("screenrecorder.failed", String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED));
		}
	}

	static void stop() {
		Pipeline p = pipe;
		if (p == null || !p.recording()) return;
		p.stopRecording(r -> announce("screenrecorder.saved", "screenrecorder.saved_with_problem", r));
		Minecraft.getInstance().updateTitle();
	}

	/** The last {@code seconds} of the replay buffer into a file. */
	static void saveReplay(int seconds) {
		Pipeline p = pipe;
		if (p == null || !p.replay) {
			msg(Component.translatable("screenrecorder.replay_off").withStyle(ChatFormatting.GRAY));
			return;
		}
		int s = Math.max(5, Math.min(60, seconds));
		msg(Component.translatable("screenrecorder.replay_saving", s).withStyle(ChatFormatting.GRAY));
		p.saveReplay(s, "Replay_" + LocalDateTime.now().format(NAME), r -> announce("screenrecorder.replay_saved", "screenrecorder.saved_with_problem", r));
	}

	private static void announce(String ok, String withProblem, Pipeline.Result r) {
		if (r.file() == null || !Files.exists(r.file())) {
			msg(Component.translatable("screenrecorder.failed", String.valueOf(r.problem())).withStyle(ChatFormatting.RED));
			return;
		}
		Path f = r.file();
		long secs = Math.round(r.seconds());
		MutableComponent file = Component.literal(f.getFileName().toString()).withStyle(ChatFormatting.UNDERLINE)
			.withStyle(st -> st.withClickEvent(new ClickEvent.OpenFile(f.toAbsolutePath().toString())));
		String len = String.format("%d:%02d", secs / 60, secs % 60);
		msg(r.problem() == null ? Component.translatable(ok, file, len) : Component.translatable(withProblem, file, r.problem()).withStyle(ChatFormatting.GOLD));
	}

	static String statusLine() {
		Pipeline p = pipe;
		if (p == null) return null;
		String mic = p.mic == null ? "mic -" : p.mic.muted ? "mic muted" : String.format("mic %d%%", Math.round(p.mic.level * 100));
		String sound = GameAudio.tap != null ? "game sound on" : "game sound -";
		String rec = p.recording() ? String.format("REC %d:%02d", (long) p.recordingSeconds() / 60, (long) p.recordingSeconds() % 60) : "not recording";
		return String.format("%s | replay %s | %s | %s | %s | frames %d (repeated %d, dropped %d)", rec, p.replay ? "on" : "off",
			p.plan.describe(), sound, mic, p.sink.written, p.sink.repeated, p.sink.dropped + p.grabber.skipped);
	}

	static boolean toggleMute() {
		Pipeline p = pipe;
		if (p == null || p.mic == null) return false;
		p.mic.muted = !p.mic.muted;
		return true;
	}

	/** A session has the microphone open (the test would fight it for the device). */
	static boolean micInUse() {
		Pipeline p = pipe;
		return p != null && p.mic != null;
	}

	static boolean muted() {
		Pipeline p = pipe;
		return p != null && p.mic != null && p.mic.muted;
	}

	static void msg(Component c) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.player != null) mc.player.sendSystemMessage(c);
			else Log.LOG.info("Screen Recorder: {}", c.getString());
		});
	}
}
