package kr.hoyeon.screenrecorder;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Frames piped into FFmpeg, which encodes them (graphics chip encoder when there is one) into 2-second MPEG-TS pieces
 * on disk with a keyframe at the start of each, and lists every finished piece with its start and end time. A
 * recording or a replay clip is then just the right pieces joined together - nothing is encoded twice, and the
 * replay buffer and a recording share one encoder. Pieces older than needed are deleted (Pipeline).
 * <p>
 * If FFmpeg stops (a crash, a graphics driver reset) or hangs, a new FFmpeg takes over from the next frame
 * ("generation" g1, g2, ...; its pieces' times are moved on by where it started), so the recording goes on with at
 * most a second missing. When the graphics chip's encoder fails three times in a row soon after starting, the next one
 * uses the CPU encoder (x264) instead.
 */
final class SegmentSink extends VideoSink {
	static final double PIECE = 2.0;
	private static final int MAX_RESTARTS = 8;

	record Piece(Path file, double start, double end, int generation) {
	}

	private final String ffmpeg;
	private final int kbps;
	private final Path dir, log;
	private String encoder;
	private volatile Process process;
	private OutputStream in;
	private int generation = -1;
	private long genStartNanos;
	private int restarts, quickFails;
	private final List<Double> offsets = new ArrayList<>();
	private final List<String> encoders = new ArrayList<>();

	SegmentSink(String ffmpeg, String encoder, int width, int height, int fps, int kbps, Path dir, Path log, long startNanos) throws IOException {
		super(width, height, fps, startNanos);
		this.ffmpeg = ffmpeg;
		this.encoder = encoder;
		this.kbps = kbps;
		this.dir = dir;
		this.log = log;
		Files.createDirectories(dir);
		launch(0.0);
	}

	/** A new FFmpeg whose pieces start at {@code offset} seconds of the session. */
	private synchronized void launch(double offset) throws IOException {
		generation++;
		String g = "g" + generation;
		List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-loglevel", "warning", "-y",
			"-f", "rawvideo", "-pix_fmt", "rgba", "-s", width + "x" + height, "-framerate", String.valueOf(fps), "-i", "-",
			"-vf", "vflip"));
		cmd.addAll(Encoders.videoArgs(encoder, width, height, fps, kbps));
		// a keyframe exactly every 2 s, so each piece starts with one and starts on the 2 s grid
		cmd.addAll(List.of("-force_key_frames", "expr:gte(t,n_forced*" + PIECE + ")"));
		if (encoder.equals("libx264")) cmd.addAll(List.of("-sc_threshold", "0"));
		cmd.addAll(List.of("-an", "-f", "segment", "-segment_time", String.valueOf(PIECE), "-segment_format", "mpegts",
			"-reset_timestamps", "0", "-segment_list", dir.resolve(g + ".csv").toString(), "-segment_list_type", "csv",
			"-segment_list_flags", "+live", dir.resolve(g + "_p%06d.ts").toString()));
		Files.writeString(dir.resolve(g + ".offset"), offset + "\n" + encoder + "\n", StandardCharsets.UTF_8);
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
		offsets.add(offset);
		encoders.add(encoder);
		process = p;
		in = new BufferedOutputStream(p.getOutputStream(), 1 << 20);
		genStartNanos = System.nanoTime();
	}

	/** The finished pieces so far, oldest first, on the session's clock. */
	List<Piece> pieces() {
		return pieces(dir);
	}

	/** The pieces of a session folder (also one left over from a crash). */
	static List<Piece> pieces(Path dir) {
		List<Piece> out = new ArrayList<>();
		for (int g = 0; ; g++) {
			Path list = dir.resolve("g" + g + ".csv"), off = dir.resolve("g" + g + ".offset");
			if (!Files.exists(off)) break;
			double offset;
			try {
				offset = Double.parseDouble(Files.readAllLines(off, StandardCharsets.UTF_8).get(0).trim());
			} catch (Exception e) {
				continue;
			}
			try {
				if (!Files.exists(list)) continue;
				for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
					String[] f = line.split(",");
					if (f.length < 3) continue;
					try {
						out.add(new Piece(dir.resolve(f[0].trim()), offset + Double.parseDouble(f[1]), offset + Double.parseDouble(f[2]), g));
					} catch (NumberFormatException ignored) {
					}
				}
			} catch (IOException ignored) {
				// being written: next time
			}
		}
		return out;
	}

	/** Did the pieces from {@code a} to {@code b} come from different encoders (then they can't simply be copied together)? */
	boolean mixedEncoders(List<Piece> use) {
		String first = null;
		for (Piece p : use) {
			String e = p.generation() < encoders.size() ? encoders.get(p.generation()) : encoder;
			if (first == null) first = e;
			else if (!first.equals(e)) return true;
		}
		return false;
	}

	Path dir() {
		return dir;
	}

	boolean alive() {
		Process p = process;
		return p != null && p.isAlive();
	}

	/** Watchdog (house thread): FFmpeg is running but has made no piece for a long while - it hung. */
	void kickIfHung(double sessionSeconds) {
		Process p = process;
		if (p == null || !p.isAlive()) return;
		double since = (System.nanoTime() - genStartNanos) / 1e9;
		if (since < 15) return;
		List<Piece> ps = pieces();
		double lastEnd = ps.isEmpty() ? offsets.get(offsets.size() - 1) : ps.get(ps.size() - 1).end();
		if (sessionSeconds - lastEnd > 15) {
			Log.LOG.warn("Screen Recorder: FFmpeg made no video for {} s; restarting it", Math.round(sessionSeconds - lastEnd));
			p.destroyForcibly();
		}
	}

	@Override
	protected void write(byte[] rgbaBottomUp) throws IOException {
		try {
			in.write(rgbaBottomUp, 0, width * height * 4);
		} catch (IOException e) {
			restart(e);
			in.write(rgbaBottomUp, 0, width * height * 4);
		}
	}

	private void restart(IOException cause) throws IOException {
		if (restarts >= MAX_RESTARTS) throw cause;
		restarts++;
		Process old = process;
		try {
			in.close();
		} catch (IOException ignored) {
		}
		if (old != null) {
			try {
				if (!old.waitFor(3, TimeUnit.SECONDS)) old.destroyForcibly();
			} catch (InterruptedException ignored) {
			}
		}
		boolean quick = (System.nanoTime() - genStartNanos) < TimeUnit.SECONDS.toNanos(20);
		quickFails = quick ? quickFails + 1 : 0;
		if (quickFails >= 3 && Encoders.isHardware(encoder)) {
			Log.LOG.warn("Screen Recorder: {} keeps failing; switching to the CPU encoder", encoder);
			encoder = "libx264";
			quickFails = 0;
		}
		double offset = written / (double) fps;
		Log.LOG.warn("Screen Recorder: FFmpeg stopped ({}); starting it again at {} s", cause.getMessage(), String.format("%.1f", offset));
		launch(offset);
	}

	@Override
	protected void close() throws Exception {
		try {
			in.close();
		} catch (IOException ignored) {
			// FFmpeg already gone: its exit code tells
		}
		Process p = process;
		if (!p.waitFor(60, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			throw new IOException("FFmpeg didn't finish");
		}
		if (p.exitValue() != 0) throw new IOException("FFmpeg exited with " + p.exitValue() + " (see recordings/ffmpeg.log)");
	}
}
