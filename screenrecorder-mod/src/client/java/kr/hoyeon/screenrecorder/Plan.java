package kr.hoyeon.screenrecorder;

/**
 * The settings for one recording. What is left on auto in RecConfig is picked for this computer:
 * <ul>
 * <li>size: the game window scaled down to at most 1080 lines (720 when only the CPU encodes on 6 cores or fewer;
 * 720 for the built-in encoder), never scaled up, even width and height;</li>
 * <li>frame rate: 60 with a hardware encoder on 6+ cores at up to 1080p, otherwise 30;</li>
 * <li>bitrate: about 0.09 bit per pixel per frame - 1080p60 ~11 Mbit/s, 1080p30 ~6 Mbit/s, 720p30 ~2.5 Mbit/s.</li>
 * </ul>
 */
record Plan(int width, int height, int fps, int kbps, Probe.Result tools) {
	static Plan make(RecConfig c, Probe.Result tools, int windowW, int windowH) {
		int cores = Runtime.getRuntime().availableProcessors();
		boolean hw = tools.hardware();
		int maxH = c.maxHeight > 0 ? c.maxHeight : tools.builtin() ? 720 : hw || cores >= 8 ? 1080 : 720;
		double scale = Math.min(1.0, maxH / (double) windowH);
		int w = Math.max(2, (int) Math.round(windowW * scale) & ~1);
		int h = Math.max(2, (int) Math.round(windowH * scale) & ~1);
		int fps = c.fps > 0 ? c.fps : !tools.builtin() && hw && cores >= 6 && (long) w * h <= 1920L * 1200 ? 60 : 30;
		int kbps = c.bitrateKbps > 0 ? c.bitrateKbps : (int) Math.max(1500, Math.min(50_000, (long) w * h * fps * 0.09 / 1000));
		return new Plan(w, h, fps, kbps, tools);
	}

	String describe() {
		return width + "x" + height + " " + fps + "fps " + (tools.builtin() ? "built-in MJPEG" : tools.encoder() + " " + kbps + "kbps");
	}
}
