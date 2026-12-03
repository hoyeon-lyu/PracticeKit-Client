package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.pipeline.RenderTarget;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * A capture session: picture (FrameGrabber -> encoder), the game's sound and the microphone on one timeline, all
 * on the same clock (0 = the session's start). It runs while the replay buffer is on or a recording is going.
 * <ul>
 * <li>A recording keeps everything from its start and is put together when it stops.</li>
 * <li>A replay save takes the last 30 or 60 seconds (rounded out to the 2-second pieces) when asked.</li>
 * </ul>
 * The work that takes time (writing the sound file, joining pieces, deleting old ones) runs on one background thread.
 */
final class Pipeline {
	record Result(Path file, double seconds, String problem) {
	}

	private static final class Recording {
		Path out;
		double start;
		double firstPiece; // FFmpeg: start of the piece the recording begins in
		long audioPos; // next timeline frame to write
		WavWriter wav;
		Path wavPath;
		long builtinFirstFrame;
	}

	final Plan plan;
	final long startNanos;
	final AudioTimeline timeline;
	final VideoSink sink;
	final FrameGrabber grabber;
	final MicCapture mic;
	final boolean replay;
	private final int keepSeconds;
	private final Path dir, work;
	private final Thread house;
	private volatile boolean running = true;
	private final LinkedBlockingQueue<Runnable> jobs = new LinkedBlockingQueue<>();
	private final java.util.concurrent.atomic.AtomicInteger pendingJobs = new java.util.concurrent.atomic.AtomicInteger();
	private volatile Recording rec;

	private Pipeline(Plan plan, long startNanos, AudioTimeline timeline, VideoSink sink, MicCapture mic, boolean replay, int keepSeconds,
					 Path dir, Path work) {
		this.plan = plan;
		this.startNanos = startNanos;
		this.timeline = timeline;
		this.sink = sink;
		this.mic = mic;
		this.replay = replay;
		this.keepSeconds = keepSeconds;
		this.dir = dir;
		this.work = work;
		this.grabber = new FrameGrabber(plan.width(), plan.height(), plan.fps(), sink, startNanos);
		this.house = new Thread(this::houseLoop, "Screen Recorder files");
		house.setDaemon(true);
	}

	/** Render thread: everything opened and started. */
	static Pipeline open(RecConfig c, Plan plan, MicCapture mic, Path dir, boolean replay) throws IOException {
		Path buffers = dir.resolve(".buffer");
		Files.createDirectories(buffers);
		cleanOld(buffers);
		Path work = buffers.resolve(Long.toString(System.currentTimeMillis()));
		Files.createDirectories(work);
		long start = System.nanoTime();
		AudioTimeline tl = new AudioTimeline(start);
		int keep = 64;
		VideoSink sink = plan.tools().builtin()
			? new BuiltinSink(plan.width(), plan.height(), plan.fps(), replay ? keep : 0, start)
			: new SegmentSink(plan.tools().ffmpeg(), plan.tools().encoder(), plan.width(), plan.height(), plan.fps(), plan.kbps(), work,
			dir.resolve("ffmpeg.log"), start);
		Pipeline p = new Pipeline(plan, start, tl, sink, mic, replay, keep, dir, work);
		sink.begin();
		if (c.gameAudio && GameAudio.active()) {
			GameAudio.gain = (float) c.gameVolume;
			GameAudio.tap = new TimelineWriter(tl);
		}
		if (mic != null) mic.start(tl, (float) c.microphoneVolume);
		p.house.start();
		return p;
	}

	/** Sessions left over from a crash (their pieces were a recording's, so they are kept a day). */
	private static void cleanOld(Path buffers) {
		try (Stream<Path> s = Files.list(buffers)) {
			long cut = System.currentTimeMillis() - 24L * 3600 * 1000;
			for (Path d : s.toList()) {
				if (Files.getLastModifiedTime(d).toMillis() < cut) deleteTree(d);
			}
		} catch (IOException ignored) {
		}
	}

	double seconds() {
		return (System.nanoTime() - startNanos) / 1e9;
	}

	boolean recording() {
		return rec != null;
	}

	double recordingSeconds() {
		Recording r = rec;
		return r == null ? 0 : seconds() - r.start;
	}

	/** Recording or saving: not to be shut down. */
	boolean busy() {
		return rec != null || pendingJobs.get() > 0;
	}

	void onFrame(RenderTarget target) {
		grabber.onFrame(target);
	}

	Throwable failure() {
		Throwable f = sink.failure();
		if (f == null && sink instanceof SegmentSink s && !s.alive()) return new IOException("FFmpeg stopped (see recordings/ffmpeg.log)");
		return f;
	}

	// ------------------------------------------------------------------ recording

	void startRecording(String name) throws IOException {
		Recording r = new Recording();
		r.start = seconds();
		if (sink instanceof BuiltinSink b) {
			r.out = dir.resolve(name + ".avi");
			r.builtinFirstFrame = b.startAvi(r.out);
			r.audioPos = r.builtinFirstFrame * AudioTimeline.RATE / plan.fps();
		} else {
			r.out = dir.resolve(name + ".mp4");
			r.firstPiece = Math.floor(r.start / SegmentSink.PIECE) * SegmentSink.PIECE;
			r.audioPos = Math.round(r.firstPiece * AudioTimeline.RATE);
			r.wavPath = work.resolve(name + ".wav");
			r.wav = new WavWriter(r.wavPath, AudioTimeline.RATE, AudioTimeline.CHANNELS);
		}
		rec = r;
	}

	void stopRecording(Consumer<Result> done) {
		Recording r = rec;
		if (r == null) return;
		double stop = seconds();
		job(() -> {
			Result res;
			try {
				res = finishRecording(r, stop);
			} catch (Throwable t) {
				Log.LOG.warn("Screen Recorder: finishing the recording failed", t);
				res = new Result(r.out, stop - r.start, String.valueOf(t.getMessage()));
			}
			rec = null;
			done.accept(res);
		});
	}

	private Result finishRecording(Recording r, double stop) throws Exception {
		if (sink instanceof BuiltinSink b) {
			long end = Math.round(stop * AudioTimeline.RATE);
			waitSettled(end);
			writeAudio(r, end);
			List<Path> parts = b.stopAvi();
			return new Result(parts.get(0), stop - r.start, parts.size() > 1 ? parts.size() + " parts" : null);
		}
		SegmentSink s = (SegmentSink) sink;
		List<SegmentSink.Piece> pieces = waitPieces(s, stop);
		List<SegmentSink.Piece> use = new ArrayList<>();
		for (SegmentSink.Piece p : pieces) if (p.end() > r.firstPiece + 0.01 && p.start() < stop) use.add(p);
		if (use.isEmpty()) throw new IOException("no video");
		double endT = use.get(use.size() - 1).end();
		long endFrame = Math.round(endT * AudioTimeline.RATE);
		waitSettled(endFrame);
		writeAudio(r, endFrame);
		r.wav.close();
		String problem = join(use, r.wavPath, r.out);
		Files.deleteIfExists(r.wavPath);
		return new Result(r.out, stop - r.start, problem);
	}

	/** The settled sound up to frame {@code end} into the recording's sound file (or its AVI). */
	private void writeAudio(Recording r, long end) throws IOException {
		byte[] buf = new byte[AudioTimeline.RATE * 4];
		while (r.audioPos < end) {
			int n = timeline.read(r.audioPos, (int) Math.min(AudioTimeline.RATE, end - r.audioPos), buf);
			if (n <= 0) break;
			if (r.wav != null) r.wav.audio(buf, n * 4);
			else ((BuiltinSink) sink).aviAudio(buf, n * 4);
			r.audioPos += n;
		}
	}

	// ------------------------------------------------------------------ replay

	/** The last {@code seconds} as a file, when the pieces are there (a second or two later). */
	void saveReplay(int seconds, String name, Consumer<Result> done) {
		double at = seconds();
		job(() -> {
			Result res;
			try {
				res = clip(at, seconds, name);
			} catch (Throwable t) {
				Log.LOG.warn("Screen Recorder: saving the replay failed", t);
				res = new Result(null, seconds, String.valueOf(t.getMessage()));
			}
			done.accept(res);
		});
	}

	private Result clip(double at, int seconds, String name) throws Exception {
		double from = Math.max(0, at - seconds);
		if (sink instanceof BuiltinSink b) {
			BuiltinSink.Clip clip = b.clip(Math.round(from * plan.fps()));
			if (clip.frames().isEmpty()) throw new IOException("nothing kept yet");
			long a0 = clip.first() * AudioTimeline.RATE / plan.fps();
			long a1 = (clip.first() + clip.frames().size()) * AudioTimeline.RATE / plan.fps();
			waitSettled(a1);
			Path out = dir.resolve(name + ".avi");
			byte[] buf = new byte[AudioTimeline.RATE * 4];
			try (AviWriter avi = new AviWriter(out, plan.width(), plan.height(), plan.fps(), AudioTimeline.RATE, AudioTimeline.CHANNELS)) {
				long pos = a0;
				byte[] prev = null;
				int i = 0;
				for (byte[] f : clip.frames()) {
					avi.video(f == prev ? null : f, f == prev ? 0 : f.length);
					prev = f;
					// a second of sound with each second of picture
					if (++i % plan.fps() == 0 || i == clip.frames().size()) {
						long to = Math.min(a1, a0 + (long) i * AudioTimeline.RATE / plan.fps());
						while (pos < to) {
							int n = timeline.read(pos, (int) Math.min(AudioTimeline.RATE, to - pos), buf);
							if (n <= 0) break;
							avi.audio(buf, n * 4);
							pos += n;
						}
					}
				}
			}
			return new Result(out, clip.frames().size() / (double) plan.fps(), null);
		}
		SegmentSink s = (SegmentSink) sink;
		List<SegmentSink.Piece> pieces = waitPieces(s, at);
		List<SegmentSink.Piece> use = new ArrayList<>();
		for (SegmentSink.Piece p : pieces) if (p.end() > from + 0.01 && p.start() < at && Files.exists(p.file())) use.add(p);
		if (use.isEmpty()) throw new IOException("nothing kept yet");
		double t0 = use.get(0).start(), t1 = use.get(use.size() - 1).end();
		long a0 = Math.round(t0 * AudioTimeline.RATE), a1 = Math.round(t1 * AudioTimeline.RATE);
		waitSettled(a1);
		Path wav = work.resolve(name + ".wav");
		try (WavWriter w = new WavWriter(wav, AudioTimeline.RATE, AudioTimeline.CHANNELS)) {
			byte[] buf = new byte[AudioTimeline.RATE * 4];
			long pos = a0;
			while (pos < a1) {
				int n = timeline.read(pos, (int) Math.min(AudioTimeline.RATE, a1 - pos), buf);
				if (n <= 0) break;
				w.audio(buf, n * 4);
				pos += n;
			}
		}
		Path out = dir.resolve(name + ".mp4");
		String problem = join(use, wav, out);
		Files.deleteIfExists(wav);
		return new Result(out, t1 - t0, problem);
	}

	// ------------------------------------------------------------------ helpers

	/** Waits (at most 6 s) until a finished piece reaches {@code t}; the pieces then. */
	private List<SegmentSink.Piece> waitPieces(SegmentSink s, double t) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
		while (true) {
			List<SegmentSink.Piece> pieces = s.pieces();
			if (!pieces.isEmpty() && pieces.get(pieces.size() - 1).end() >= t - 0.02) return pieces;
			if (System.nanoTime() > deadline || !s.alive()) return pieces;
			Thread.sleep(100);
		}
	}

	private void waitSettled(long frame) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
		while (timeline.settled() < frame && System.nanoTime() < deadline) Thread.sleep(20);
	}

	/** The pieces joined into one MP4 with the sound (video copied as it is; sound to AAC). Null when it worked. */
	private String join(List<SegmentSink.Piece> pieces, Path wav, Path out) throws IOException, InterruptedException {
		Path list = work.resolve(out.getFileName() + ".txt");
		StringBuilder sb = new StringBuilder();
		for (SegmentSink.Piece p : pieces) sb.append("file '").append(p.file().toAbsolutePath().toString().replace("'", "'\\''")).append("'\n");
		Files.writeString(list, sb, StandardCharsets.UTF_8);
		boolean sound = Files.exists(wav) && Files.size(wav) > 44;
		List<String> cmd = new ArrayList<>(List.of(plan.tools().ffmpeg(), "-hide_banner", "-loglevel", "error", "-y",
			"-f", "concat", "-safe", "0", "-i", list.toString()));
		if (sound) cmd.addAll(List.of("-i", wav.toString(), "-map", "0:v:0", "-map", "1:a:0", "-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-shortest"));
		else cmd.addAll(List.of("-c", "copy"));
		cmd.addAll(List.of("-movflags", "+faststart", out.toString()));
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true)
			.redirectOutput(ProcessBuilder.Redirect.appendTo(dir.resolve("ffmpeg.log").toFile())).start();
		if (!p.waitFor(10, TimeUnit.MINUTES)) {
			p.destroyForcibly();
			return "joining took too long";
		}
		Files.deleteIfExists(list);
		return p.exitValue() == 0 && Files.exists(out) ? null : "FFmpeg exit " + p.exitValue() + " (recordings/ffmpeg.log)";
	}

	private void job(Runnable r) {
		pendingJobs.incrementAndGet();
		jobs.add(() -> {
			try {
				r.run();
			} finally {
				pendingJobs.decrementAndGet();
			}
		});
	}

	private void houseLoop() {
		while (running || !jobs.isEmpty()) {
			try {
				Runnable j = jobs.poll(250, TimeUnit.MILLISECONDS);
				if (j != null) j.run();
				Recording r = rec;
				if (r != null) writeAudio(r, timeline.settled());
				if (sink instanceof SegmentSink s) prune(s, r);
			} catch (Throwable t) {
				Log.LOG.warn("Screen Recorder: background work failed", t);
			}
		}
	}

	/** Pieces nobody needs any more: older than the replay length, and not part of a recording. */
	private void prune(SegmentSink s, Recording r) {
		double keepFrom = seconds() - (replay ? keepSeconds : 4);
		if (r != null) keepFrom = Math.min(keepFrom, r.firstPiece);
		for (SegmentSink.Piece p : s.pieces()) {
			if (p.end() < keepFrom) {
				try {
					Files.deleteIfExists(p.file());
				} catch (IOException ignored) {
				}
			}
		}
	}

	/** Everything stopped and the session's pieces removed (render thread for the GPU side). */
	void close() {
		grabber.stop();
		GameAudio.tap = null;
		if (mic != null) mic.stop();
		Thread t = new Thread(() -> {
			try {
				sink.end(System.nanoTime());
			} catch (InterruptedException ignored) {
			}
			running = false;
			try {
				house.join(TimeUnit.MINUTES.toMillis(10));
			} catch (InterruptedException ignored) {
			}
			deleteTree(work);
		}, "Screen Recorder close");
		t.setDaemon(true);
		t.start();
	}

	static void deleteTree(Path d) {
		try (Stream<Path> s = Files.walk(d)) {
			s.sorted(Comparator.reverseOrder()).forEach(p -> {
				try {
					Files.deleteIfExists(p);
				} catch (IOException ignored) {
				}
			});
		} catch (IOException ignored) {
		}
	}
}
