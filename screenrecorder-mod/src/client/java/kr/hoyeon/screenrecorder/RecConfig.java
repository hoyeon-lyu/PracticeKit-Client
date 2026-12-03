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
	/** Record the game's own sound (taken inside the game, no extra program needed). */
	public boolean gameAudio = true;
	/** Game sound volume in the recording, 1.0 = as you hear it. */
	public double gameVolume = 1.0;
	/**
	 * Replay buffer (the last minute kept, saved with F10): "auto" = on when the encoder is cheap (the graphics chip's,
	 * or 8+ cores), "on", "off".
	 */
	public String replayBuffer = "auto";
	/** How much F10 saves, 5-60 seconds. */
	public int replaySeconds = 30;
	/** Folder for recordings, relative to the game folder unless absolute. */
	public String folder = "recordings";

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
		replaySeconds = Math.max(5, Math.min(replaySeconds, 60));
		return this;
	}

	public Path folderPath() {
		Path p = Path.of(folder);
		return p.isAbsolute() ? p : FabricLoader.getInstance().getGameDir().resolve(p);
	}
}
