package kr.hoyeon.screenrecorder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Settings, kept in config/screenrecorder.json. Every number left at 0 and every text left at "auto" is chosen for
 * this computer when a recording starts (see Plan): that is the default.
 */
public final class RecConfig {
	/** Frames per second; 0 = auto (60 with a hardware encoder and 6+ cores, else 30). */
	public int fps = 0;
	/** Largest output height in pixels; 0 = auto (1080 with a hardware encoder or 8+ cores, else 720). */
	public int maxHeight = 0;
	/** Video bitrate in kbit/s; 0 = auto (from size and frame rate). Ignored by the built-in encoder. */
	public int bitrateKbps = 0;
	/**
	 * "auto", an FFmpeg encoder name (h264_videotoolbox, h264_nvenc, h264_qsv, h264_amf, libx264, mpeg4) or "builtin"
	 * (no FFmpeg: Motion-JPEG AVI written by the mod itself).
	 */
	public String encoder = "auto";
	/** Path to the ffmpeg program; "auto" looks in the usual places and on the PATH. */
	public String ffmpeg = "auto";
	/** Record the microphone. */
	public boolean microphone = true;
	/** Microphone device name (part of it is enough); "auto" = the system default. */
	public String microphoneDevice = "auto";
	/** Microphone volume, 1.0 = as recorded. */
	public double microphoneVolume = 1.0;
	/** Evens out the voice level (compressor). Rumble, hiss and clipping are always taken out. */
	public boolean microphoneVoice = true;
	/**
	 * Noise suppression on the microphone: "off"; "standard" (turns the room's noise down live); "ai" (RNNoise, a neural
	 * network that keeps only the voice, applied when the file is saved); "ai_strong" (RNNoise plus spectral denoising).
	 */
	public String noiseSuppression = "standard";
	/**
	 * Audio tracks in the video: 1 (everything together), 3 (everything / game / microphone), 4 (plus the microphone
	 * before any filtering). Players play track 1; editors (Premiere, DaVinci, CapCut) show each on its own.
	 */
	public int audioTracks = 3;
	/** Record the game's own sound (taken inside the game, no extra program needed). */
	public boolean gameAudio = true;
	/** Game sound volume in the recording, 1.0 = as you hear it. */
	public double gameVolume = 1.0;
	/**
	 * Replay buffer (the last minute kept, saved with F10): "auto" = on when the encoder is cheap (the graphics chip's,
	 * or 8+ cores), "on", "off".
	 */
	public String replayBuffer = "auto";
	/** How much F10 saves, 5-600 seconds (the built-in encoder keeps at most 60). */
	public int replaySeconds = 30;
	/** Picture quality on top of the automatic bitrate: "auto", "low" (x0.6), "high" (x1.6), "best" (x2.5). */
	public String quality = "auto";
	/** Record the HUD (hotbar, chat, the overlays below); off: only the world. */
	public boolean recordHud = true;
	/** Record menus and the inventory; off: while one is open the video holds the last picture without it. */
	public boolean recordMenus = true;
	/** Stop a recording when the disk has less than this many MB free. */
	public int minFreeMb = 1024;

	// ---- on-screen overlays (shown in the game, and so in the recording when the HUD is recorded)
	public boolean overlayTimer = false;
	public boolean overlayKeys = false;
	public boolean overlayCps = false;
	public boolean overlayFps = false;
	public boolean overlayCoords = false;
	public boolean overlayClock = false;
	public boolean overlayMic = false;
	public boolean overlayBackground = true;
	/** Text shown with the overlays (a channel name, say); empty: none. */
	public String watermark = "";
	/** Corner of the info overlays and of the key display: top_left, top_right, bottom_left, bottom_right. */
	public String overlayCorner = "top_left";
	public String keysCorner = "bottom_right";
	/** Size of the overlays: 0.5-2. */
	public double overlayScale = 1.0;
	/** Folder for recordings, relative to the game folder unless absolute. */
	public String folder = "recordings";

	static final java.util.List<String> CORNERS = java.util.List.of("top_left", "top_right", "bottom_left", "bottom_right");

	boolean aiNoise() {
		return noiseSuppression.startsWith("ai");
	}

	/** Tracks kept while recording: the AI noise suppression needs the microphone on its own track. */
	int storedTracks() {
		return audioTracks >= 4 ? 4 : audioTracks >= 3 || aiNoise() ? 3 : 1;
	}

	/** Any overlay switched on? */
	boolean anyOverlay() {
		return overlayTimer || overlayKeys || overlayCps || overlayFps || overlayCoords || overlayClock || overlayMic || !watermark.isBlank();
	}

	RecConfig copy() {
		return GSON.fromJson(GSON.toJson(this), RecConfig.class).sane();
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("screenrecorder.json");
	}

	public static RecConfig load() {
		Path f = file();
		if (Files.exists(f)) {
			try {
				RecConfig c = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), RecConfig.class);
				if (c != null) return c.sane();
			} catch (Exception e) {
				Log.LOG.warn("Bad config/screenrecorder.json, using defaults", e);
			}
		}
		RecConfig c = new RecConfig();
		c.save();
		return c;
	}

	public void save() {
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			Log.LOG.warn("Couldn't save config/screenrecorder.json", e);
		}
	}

	RecConfig sane() {
		fps = Math.max(0, Math.min(fps, 240));
		maxHeight = Math.max(0, Math.min(maxHeight, 4320));
		bitrateKbps = Math.max(0, Math.min(bitrateKbps, 200_000));
		if (encoder == null || encoder.isBlank()) encoder = "auto";
		if (ffmpeg == null || ffmpeg.isBlank()) ffmpeg = "auto";
		if (microphoneDevice == null || microphoneDevice.isBlank()) microphoneDevice = "auto";
		microphoneVolume = Math.max(0, Math.min(microphoneVolume, 8));
		if (folder == null || folder.isBlank()) folder = "recordings";
		gameVolume = Math.max(0, Math.min(gameVolume, 4));
		if (replayBuffer == null || !replayBuffer.matches("(?i)auto|on|off")) replayBuffer = "auto";
		replaySeconds = Math.max(5, Math.min(replaySeconds, 600));
		if (quality == null || !quality.matches("auto|low|high|best")) quality = "auto";
		if (noiseSuppression == null || !noiseSuppression.matches("off|standard|ai|ai_strong")) noiseSuppression = "standard";
		audioTracks = audioTracks >= 4 ? 4 : audioTracks >= 2 ? 3 : 1;
		minFreeMb = Math.max(100, Math.min(minFreeMb, 100_000));
		if (watermark == null) watermark = "";
		if (watermark.length() > 40) watermark = watermark.substring(0, 40);
		if (overlayCorner == null || !CORNERS.contains(overlayCorner)) overlayCorner = "top_left";
		if (keysCorner == null || !CORNERS.contains(keysCorner)) keysCorner = "bottom_right";
		overlayScale = Math.max(0.5, Math.min(overlayScale, 2.0));
		return this;
	}

	public Path folderPath() {
		Path p = Path.of(folder);
		return p.isAbsolute() ? p : FabricLoader.getInstance().getGameDir().resolve(p);
	}
}
