package kr.hoyeon.screenrecorder;

import java.util.ArrayList;
import java.util.List;

/** FFmpeg output options per encoder, tuned for recording while playing (fast, steady, a keyframe every 2 s). */
final class Encoders {
	private Encoders() {
	}

	static boolean isHardware(String e) {
		return Probe.isHardware(e);
	}

	static List<String> videoArgs(String enc, int w, int h, int fps, int kbps) {
		List<String> a = new ArrayList<>(List.of("-c:v", enc));
		String br = kbps + "k", max = (kbps * 3 / 2) + "k", buf = (kbps * 2) + "k";
		switch (enc) {
			case "h264_videotoolbox" -> a.addAll(List.of("-b:v", br, "-maxrate", max, "-bufsize", buf, "-realtime", "1",
				"-profile:v", "high", "-allow_sw", "1"));
			case "h264_nvenc" -> a.addAll(List.of("-preset", "p4", "-rc", "vbr", "-b:v", br, "-maxrate", max, "-bufsize", buf,
				"-profile:v", "high"));
			case "h264_qsv" -> a.addAll(List.of("-preset", "veryfast", "-b:v", br, "-maxrate", max, "-bufsize", buf));
			case "h264_amf" -> a.addAll(List.of("-usage", "lowlatency", "-quality", "speed", "-rc", "vbr_peak", "-b:v", br,
				"-maxrate", max));
			case "libx264" -> {
				// the CPU does all of it: a preset that keeps up with the game on this many cores
				long px = (long) w * h * fps;
				int cores = Runtime.getRuntime().availableProcessors();
				String preset = px > 1920L * 1080 * 45 || cores <= 4 ? "ultrafast" : px > 1280L * 720 * 45 || cores <= 6 ? "superfast" : "veryfast";
				a.addAll(List.of("-preset", preset, "-crf", "23", "-maxrate", max, "-bufsize", buf, "-threads", "0"));
			}
			case "mpeg4" -> a.addAll(List.of("-q:v", "4"));
			default -> a.addAll(List.of("-b:v", br));
		}
		a.addAll(List.of("-pix_fmt", enc.equals("h264_qsv") ? "nv12" : "yuv420p", "-g", String.valueOf(fps * 2)));
		return a;
	}
}
