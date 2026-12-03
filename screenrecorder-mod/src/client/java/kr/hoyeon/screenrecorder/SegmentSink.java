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
 */
final class SegmentSink extends VideoSink {
	static final double PIECE = 2.0;

	record Piece(Path file, double start, double end) {
	}

	private final Process process;
	private final OutputStream in;
	private final Path dir, list;

	SegmentSink(String ffmpeg, String encoder, int width, int height, int fps, int kbps, Path dir, Path log, long startNanos) throws IOException {
		super(width, height, fps, startNanos);
		this.dir = dir;
		this.list = dir.resolve("pieces.csv");
		Files.createDirectories(dir);
		List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-loglevel", "warning", "-y",
			"-f", "rawvideo", "-pix_fmt", "rgba", "-s", width + "x" + height, "-framerate", String.valueOf(fps), "-i", "-",
			"-vf", "vflip"));
		cmd.addAll(Encoders.videoArgs(encoder, width, height, fps, kbps));
		// a keyframe exactly every 2 s, so each piece starts with one and starts on the 2 s grid
		cmd.addAll(List.of("-force_key_frames", "expr:gte(t,n_forced*" + PIECE + ")"));
		if (encoder.equals("libx264")) cmd.addAll(List.of("-sc_threshold", "0"));
		cmd.addAll(List.of("-an", "-f", "segment", "-segment_time", String.valueOf(PIECE), "-segment_format", "mpegts",
			"-reset_timestamps", "0", "-segment_list", list.toString(), "-segment_list_type", "csv", "-segment_list_flags", "+live",
			dir.resolve("p%06d.ts").toString()));
		process = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
		in = new BufferedOutputStream(process.getOutputStream(), 1 << 20);
	}

	/** The finished pieces so far, oldest first. */
	List<Piece> pieces() {
		List<Piece> out = new ArrayList<>();
		try {
			if (!Files.exists(list)) return out;
			for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
				String[] f = line.split(",");
				if (f.length < 3) continue;
				Path p = dir.resolve(f[0].trim());
				try {
					out.add(new Piece(p, Double.parseDouble(f[1]), Double.parseDouble(f[2])));
				} catch (NumberFormatException ignored) {
				}
			}
		} catch (IOException ignored) {
			// being written: next time
		}
		return out;
	}

	Path dir() {
		return dir;
	}

	boolean alive() {
		return process.isAlive();
	}

	@Override
	protected void write(byte[] rgbaBottomUp) throws IOException {
		in.write(rgbaBottomUp, 0, width * height * 4);
	}

	@Override
	protected void close() throws Exception {
		try {
			in.close();
		} catch (IOException ignored) {
			// FFmpeg already gone: its exit code tells
		}
		if (!process.waitFor(60, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			throw new IOException("FFmpeg didn't finish");
		}
		if (process.exitValue() != 0) throw new IOException("FFmpeg exited with " + process.exitValue() + " (see recordings/ffmpeg.log)");
	}
}
