package kr.hoyeon.screenrecorder;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * What this computer can record with, worked out once (in the background at game start): where FFmpeg is, and the
 * best H.264 encoder that really works here - the graphics chip's own encoder first (Apple VideoToolbox, NVIDIA
 * NVENC, Intel Quick Sync, AMD AMF: next to no CPU), then x264 on the CPU, then MPEG-4. Each candidate is tried on
 * a few blank frames, because an encoder FFmpeg lists can still be missing its driver.
 */
final class Probe {
	enum Os { MAC, WINDOWS, LINUX }

	record Result(String ffmpeg, String encoder, boolean hardware) {
		boolean builtin() {
			return ffmpeg == null;
		}
	}

	static final Os OS = detectOs();
	private static volatile Result cached;
	private static volatile String cachedFor;

	private Probe() {
	}

	private static Os detectOs() {
		String n = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		return n.contains("mac") || n.contains("darwin") ? Os.MAC : n.contains("win") ? Os.WINDOWS : Os.LINUX;
	}

	/** What was found so far (null before the first probe is done). */
	static Result cached() {
		return cached;
	}

	/** The result for these settings (probing now if needed; seconds at most). */
	static synchronized Result get(RecConfig c) {
		String key = c.ffmpeg + "|" + c.encoder;
		if (cached != null && key.equals(cachedFor)) return cached;
		cached = run(c);
		cachedFor = key;
		Log.LOG.info("Screen Recorder: ffmpeg={} encoder={} hardware={}", cached.ffmpeg, cached.encoder, cached.hardware);
		return cached;
	}

	private static Result run(RecConfig c) {
		if ("builtin".equalsIgnoreCase(c.encoder)) return new Result(null, "mjpeg", false);
		String ff = findFfmpeg(c.ffmpeg);
		if (ff == null) return new Result(null, "mjpeg", false);
		if (!"auto".equalsIgnoreCase(c.encoder)) {
			return works(ff, c.encoder) ? new Result(ff, c.encoder, isHardware(c.encoder)) : new Result(null, "mjpeg", false);
		}
		List<String> order = new ArrayList<>();
		switch (OS) {
			case MAC -> order.add("h264_videotoolbox");
			case WINDOWS -> {
				order.add("h264_nvenc");
				order.add("h264_qsv");
				order.add("h264_amf");
			}
			case LINUX -> {
				order.add("h264_nvenc");
				order.add("h264_qsv");
			}
		}
		order.add("libx264");
		order.add("mpeg4");
		String listed = listEncoders(ff);
		for (String e : order) {
			if (listed != null && !listed.contains(" " + e + " ")) continue;
			if (works(ff, e)) return new Result(ff, e, isHardware(e));
		}
		return new Result(null, "mjpeg", false);
	}

	private static final java.util.Map<String, String> FILTERS = new java.util.concurrent.ConcurrentHashMap<>();

	/** Does this FFmpeg have the audio filter {@code name} (arnndn, afftdn)? Asked once per FFmpeg. */
	static boolean hasFilter(String ffmpeg, String name) {
		String list = FILTERS.computeIfAbsent(ffmpeg, ff -> {
			try {
				Process p = new ProcessBuilder(ff, "-hide_banner", "-filters").redirectErrorStream(true).start();
				String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
				p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
				return out;
			} catch (Exception e) {
				return "";
			}
		});
		return list.contains(" " + name + " ");
	}

	static boolean isHardware(String e) {
		return e.contains("videotoolbox") || e.contains("nvenc") || e.contains("qsv") || e.contains("amf") || e.contains("vaapi");
	}

	/** The ffmpeg program: the configured one, the usual install places, or the PATH. */
	static String findFfmpeg(String configured) {
		List<String> tries = new ArrayList<>();
		if (configured != null && !"auto".equalsIgnoreCase(configured)) tries.add(configured);
		String exe = OS == Os.WINDOWS ? "ffmpeg.exe" : "ffmpeg";
		// next to the game (a copy dropped into .minecraft or .minecraft/ffmpeg)
		Path game = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir();
		tries.add(game.resolve(exe).toString());
		tries.add(game.resolve("ffmpeg").resolve(exe).toString());
		tries.add(game.resolve("ffmpeg").resolve("bin").resolve(exe).toString());
		switch (OS) {
			case MAC -> {
				tries.add("/opt/homebrew/bin/ffmpeg");
				tries.add("/usr/local/bin/ffmpeg");
				tries.add("/opt/local/bin/ffmpeg");
			}
			case WINDOWS -> {
				tries.add("C:\\ffmpeg\\bin\\ffmpeg.exe");
				String local = System.getenv("LOCALAPPDATA");
				if (local != null) tries.add(local + "\\Microsoft\\WinGet\\Links\\ffmpeg.exe");
				String user = System.getProperty("user.home");
				tries.add(user + "\\scoop\\shims\\ffmpeg.exe");
				tries.add("C:\\ProgramData\\chocolatey\\bin\\ffmpeg.exe");
			}
			case LINUX -> {
				tries.add("/usr/bin/ffmpeg");
				tries.add("/usr/local/bin/ffmpeg");
				tries.add("/snap/bin/ffmpeg");
			}
		}
		String path = System.getenv("PATH");
		if (path != null) {
			for (String dir : path.split(File.pathSeparator)) if (!dir.isBlank()) tries.add(Path.of(dir, exe).toString());
		}
		for (String t : tries) {
			Path p = Path.of(t);
			if (Files.isRegularFile(p) && Files.isExecutable(p) && version(t)) return t;
		}
		return null;
	}

	private static boolean version(String ff) {
		try {
			Process p = new ProcessBuilder(ff, "-hide_banner", "-version").redirectErrorStream(true)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
			return p.waitFor(8, TimeUnit.SECONDS) && p.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	private static String listEncoders(String ff) {
		try {
			Process p = new ProcessBuilder(ff, "-hide_banner", "-encoders").redirectErrorStream(true).start();
			String out = new String(p.getInputStream().readAllBytes());
			p.waitFor(8, TimeUnit.SECONDS);
			return out;
		} catch (Exception e) {
			return null;
		}
	}

	/** Encodes 10 blank 320x240 frames with this encoder; true when FFmpeg finishes cleanly. */
	static boolean works(String ff, String encoder) {
		List<String> cmd = new ArrayList<>(List.of(ff, "-hide_banner", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgba",
			"-s", "320x240", "-framerate", "30", "-i", "-"));
		cmd.addAll(Encoders.videoArgs(encoder, 320, 240, 30, 1000));
		cmd.addAll(List.of("-f", "null", "-"));
		try {
			Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
			try (OutputStream in = p.getOutputStream()) {
				byte[] frame = new byte[320 * 240 * 4];
				for (int i = 0; i < 10; i++) in.write(frame);
			} catch (IOException ignored) {
				// it quit early: the exit code says why
			}
			if (!p.waitFor(15, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				return false;
			}
			return p.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}
}
