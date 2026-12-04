package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.pipeline.RenderTarget;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 * <li>A recording keeps everything from its start and is put together when it stops - any length.</li>
 * <li>A replay save takes the last 5 seconds to 10 minutes (rounded out to the 2-second pieces) when asked.</li>
 * </ul>
 * Three threads of its own, so none can hold up another: video (VideoSink), sound to disk (the audio thread, every
 * 50 ms), and the slow work (the house thread: joining files, deleting old pieces, watching FFmpeg).
 * <p>
 * Safety nets: FFmpeg restarts by itself (SegmentSink); when joining fails the pieces and the sound are kept in a
 * "_parts" folder instead of being lost; a recording cut off by a crash or a forced quit is put together from what
 * reached the disk the next time a session starts ("_recovered").
 */
final class Pipeline {
	record Result(Path file, double seconds, String problem) {
	}

	private static final String MARKER = "recording.txt";

	private static final class Recording {
		String name;
		Path out;
		double start;
		double firstPiece; // FFmpeg: start of the piece the recording begins in
		long audioPos; // built-in: next timeline frame for the AVI
		long builtinFirstFrame;
	}

	final Plan plan;
	final long startNanos;
	final AudioTimeline timeline;
	final AudioStore store;
	final VideoSink sink;
	final FrameGrabber grabber;
	final MicCapture mic;
	final boolean replay;
	final Mix mixSpec;
	final int keepSeconds;
	private final Path dir, work;
	private final Thread house, audio;
	private volatile boolean running = true;
	private final LinkedBlockingQueue<Runnable> jobs = new LinkedBlockingQueue<>();
	private final java.util.concurrent.atomic.AtomicInteger pendingJobs = new java.util.concurrent.atomic.AtomicInteger();
	private volatile Recording rec;

	/**
	 * How the stored tracks become the video's audio: how many tracks are kept, how many go in the file, and the noise
	 * suppression done by FFmpeg while joining.
	 */
	record Mix(int stored, int output, String noise, boolean hasRnn, boolean hasFft) {
		static Mix of(RecConfig c, String ffmpeg) {
			return new Mix(c.storedTracks(), c.audioTracks, c.noiseSuppression,
				ffmpeg != null && Probe.hasFilter(ffmpeg, "arnndn"), ffmpeg != null && Probe.hasFilter(ffmpeg, "afftdn"));
		}
	}

	private Pipeline(Plan plan, long startNanos, AudioTimeline timeline, VideoSink sink, MicCapture mic, boolean replay, int keepSeconds,
					 Path dir, Path work, Mix mixSpec) throws IOException {
		this.plan = plan;
		this.startNanos = startNanos;
		this.timeline = timeline;
		this.mixSpec = mixSpec;
		this.store = new AudioStore(work, timeline.tracks);
		this.sink = sink;
		this.mic = mic;
		this.replay = replay;
		this.keepSeconds = keepSeconds;
		this.dir = dir;
		this.work = work;
		this.grabber = new FrameGrabber(plan.width(), plan.height(), plan.fps(), sink, startNanos);
		this.house = new Thread(this::houseLoop, "Screen Recorder files");
		house.setDaemon(true);
		this.audio = new Thread(this::audioLoop, "Screen Recorder sound");
		audio.setDaemon(true);
		audio.setPriority(Thread.NORM_PRIORITY + 2);
	}

	/** How many seconds the replay buffer of this session can save. */
	static int replayCapacity(RecConfig c, Plan plan) {
		return plan.tools().builtin() ? Math.min(60, c.replaySeconds) : Math.max(60, c.replaySeconds);
	}

	/** Render thread: everything opened and started. */
	static Pipeline open(RecConfig c, Plan plan, MicCapture mic, Path dir, boolean replay) throws IOException {
		Path buffers = dir.resolve(".buffer");
		Files.createDirectories(buffers);
		Path work = buffers.resolve(Long.toString(System.currentTimeMillis()));
		Files.createDirectories(work);
		long start = System.nanoTime();
		Mix mixSpec = Mix.of(c, plan.tools().builtin() ? null : plan.tools().ffmpeg());
		AudioTimeline tl = new AudioTimeline(start, mixSpec.stored());
		int keep = replay ? replayCapacity(c, plan) + (plan.tools().builtin() ? 4 : 6) : 6;
		VideoSink sink = plan.tools().builtin()
			? new BuiltinSink(plan.width(), plan.height(), plan.fps(), replay ? keep : 0, start)
			: new SegmentSink(plan.tools().ffmpeg(), plan.tools().encoder(), plan.width(), plan.height(), plan.fps(), plan.kbps(), work,
			dir.resolve("ffmpeg.log"), start);
		Pipeline p = new Pipeline(plan, start, tl, sink, mic, replay, keep, dir, work, mixSpec);
		Files.writeString(work.resolve("mix.txt"), c.audioTracks + "\n" + c.noiseSuppression + "\n", StandardCharsets.UTF_8);
		sink.begin();
		boolean split = mixSpec.stored() >= 3;
		if (c.gameAudio && GameAudio.active()) {
			GameAudio.gain = (float) c.gameVolume;
			GameAudio.tap = new TimelineWriter(tl, split ? new int[]{0, 1} : new int[]{0}, -1);
		}
		if (mic != null) {
			// with AI noise suppression the neural network gets the voice nearly untouched (it works best that way)
			boolean gate = c.noiseSuppression.equals("standard");
			mic.start(new TimelineWriter(tl, split ? new int[]{0, 2} : new int[]{0}, mixSpec.stored() >= 4 ? 3 : -1),
				(float) c.microphoneVolume, gate, c.microphoneVoice && !c.aiNoise());
		}
		p.audio.start();
		p.house.start();
		// what earlier sessions left behind: a recording cut off by a crash is put together, the rest removed
		p.job(() -> tidyOld(buffers, work, plan.tools().builtin() ? null : plan.tools().ffmpeg(), dir));
		return p;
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
		return sink.failure();
	}

	/** Free space where recordings go, in bytes (-1: unknown). */
	long freeBytes() {
		try {
			return Files.getFileStore(dir).getUsableSpace();
		} catch (IOException e) {
			return -1;
		}
	}

	// ------------------------------------------------------------------ recording

	void startRecording(String name) throws IOException {
		Recording r = new Recording();
		r.name = name;
		r.start = seconds();
		if (sink instanceof BuiltinSink b) {
			r.out = dir.resolve(name + ".avi");
			r.builtinFirstFrame = b.startAvi(r.out);
			r.audioPos = r.builtinFirstFrame * AudioTimeline.RATE / plan.fps();
		} else {
			r.out = dir.resolve(name + ".mp4");
			r.firstPiece = Math.max(0, r.start - SegmentSink.PIECE);
			// for crash recovery: which recording these pieces belong to
			Files.writeString(work.resolve(MARKER), name + "\n" + r.firstPiece + "\n" + r.start + "\n", StandardCharsets.UTF_8);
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
			try {
				Files.deleteIfExists(work.resolve(MARKER));
			} catch (IOException ignored) {
			}
			done.accept(res);
		});
	}

	private Result finishRecording(Recording r, double stop) throws Exception {
		if (sink instanceof BuiltinSink b) {
			long end = Math.round(stop * AudioTimeline.RATE);
			waitSettled(end);
			writeBuiltinAudio(r, end);
			List<Path> parts = b.stopAvi();
			return new Result(parts.get(0), stop - r.start, parts.size() > 1 ? parts.size() + " parts" : null);
		}
		SegmentSink s = (SegmentSink) sink;
		List<SegmentSink.Piece> pieces = waitPieces(s, stop);
		List<SegmentSink.Piece> use = new ArrayList<>();
		for (SegmentSink.Piece p : pieces) if (p.end() > r.start + 0.01 && p.start() < stop && Files.exists(p.file())) use.add(p);
		if (use.isEmpty()) throw new IOException("no video");
		double t0 = use.get(0).start(), t1 = use.get(use.size() - 1).end();
		long a0 = Math.round(t0 * AudioTimeline.RATE), a1 = Math.round(t1 * AudioTimeline.RATE);
		waitStored(a1);
		String problem = join(plan.tools().ffmpeg(), use, s.mixedEncoders(use), work, mixSpec, a0, a1, r.out, dir);
		if (problem != null) problem = salvage(use, work, mixSpec.stored(), a0, a1, r.name, dir, problem);
		return new Result(r.out, t1 - t0, problem);
	}

	/** Built-in encoder: the settled sound up to frame {@code end} into the recording's AVI. */
	private void writeBuiltinAudio(Recording r, long end) throws IOException {
		byte[] buf = new byte[AudioTimeline.RATE * 4];
		while (r.audioPos < end) {
			int n = timeline.read(r.audioPos, (int) Math.min(AudioTimeline.RATE, end - r.audioPos), buf, true);
			if (n <= 0) break;
			((BuiltinSink) sink).aviAudio(buf, n * 4);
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
			waitStored(a1);
			ByteArrayOutputStream pcm = new ByteArrayOutputStream((int) Math.min(Integer.MAX_VALUE - 16, (a1 - a0) * 4));
			AudioStore.copyTrack(work, store.tracks, 0, a0, a1, pcm);
			byte[] sound = pcm.toByteArray();
			Path out = dir.resolve(name + ".avi");
			try (AviWriter avi = new AviWriter(out, plan.width(), plan.height(), plan.fps(), AudioTimeline.RATE, AudioTimeline.CHANNELS)) {
				int pos = 0;
				byte[] prev = null;
				int i = 0;
				for (byte[] f : clip.frames()) {
					avi.video(f == prev ? null : f, f == prev ? 0 : f.length);
					prev = f;
					// a second of sound with each second of picture
					if (++i % plan.fps() == 0 || i == clip.frames().size()) {
						int to = (int) Math.min(sound.length, (long) i * AudioTimeline.RATE / plan.fps() * 4);
						if (to > pos) avi.audio(java.util.Arrays.copyOfRange(sound, pos, to), to - pos);
						pos = Math.max(pos, to);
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
		waitStored(a1);
		Path out = dir.resolve(name + ".mp4");
		String problem = join(plan.tools().ffmpeg(), use, s.mixedEncoders(use), work, mixSpec, a0, a1, out, dir);
		if (problem != null) problem = salvage(use, work, mixSpec.stored(), a0, a1, name, dir, problem);
		return new Result(out, t1 - t0, problem);
	}

	// ------------------------------------------------------------------ helpers

	/** Waits (at most 8 s) until a finished piece reaches {@code t}; the pieces then. */
	private List<SegmentSink.Piece> waitPieces(SegmentSink s, double t) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
		while (true) {
			List<SegmentSink.Piece> pieces = s.pieces();
			if (!pieces.isEmpty() && pieces.get(pieces.size() - 1).end() >= t - 0.02) return pieces;
			if (System.nanoTime() > deadline) return pieces;
			Thread.sleep(100);
		}
	}

	private void waitSettled(long frame) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
		while (timeline.settled() < frame && System.nanoTime() < deadline) Thread.sleep(20);
	}

	/** Waits until the sound up to {@code frame} is on disk (at most 4 s). */
	private void waitStored(long frame) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
		while (store.written() < frame && System.nanoTime() < deadline) Thread.sleep(20);
	}

	/**
	 * The pieces joined into one MP4 with the sound frames [a0, a1) from the audio files streamed straight into FFmpeg
	 * (video copied as it is - or encoded again when an FFmpeg restart changed the encoder). The stored tracks are
	 * split apart and named; with AI noise suppression the microphone track goes through RNNoise and the "all" track
	 * is mixed again from the game and the cleaned microphone. Sound to AAC 192k a track.
	 * Null when it worked, otherwise what went wrong.
	 */
	static String join(String ffmpeg, List<SegmentSink.Piece> pieces, boolean reencode, Path work, Mix mix, long a0, long a1, Path out, Path logDir)
		throws IOException, InterruptedException {
		Path list = work.resolve(out.getFileName() + ".txt");
		StringBuilder sb = new StringBuilder();
		for (SegmentSink.Piece p : pieces) sb.append("file '").append(p.file().toAbsolutePath().toString().replace("'", "'\\''")).append("'\n");
		Files.writeString(list, sb, StandardCharsets.UTF_8);
		int stored = mix.stored();
		List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
			"-f", "concat", "-safe", "0", "-i", list.toString(),
			"-f", "s16le", "-ar", String.valueOf(AudioTimeline.RATE), "-ac", String.valueOf(stored * 2), "-i", "pipe:0",
			"-map", "0:v:0"));
		List<String> titles = new ArrayList<>();
		if (stored == 1) {
			cmd.addAll(List.of("-map", "1:a:0"));
			titles.add("Game + Mic");
		} else {
			String denoise = denoiseChain(mix, work);
			boolean ai = denoise != null;
			int nOut = Math.min(mix.output(), stored);
			// which stored tracks are needed, and how often (asplit)
			List<String> graph = new ArrayList<>();
			int uses = 1 + (nOut >= 3 ? 2 : 0) + (nOut >= 4 ? 1 : 0) + (ai ? 2 : 0);
			StringBuilder split = new StringBuilder("[1:a]asplit=" + uses);
			for (int i = 0; i < uses; i++) split.append("[s").append(i).append(']');
			graph.add(split.toString());
			int next = 0;
			if (ai) {
				graph.add("[s" + next++ + "]pan=stereo|c0=c2|c1=c3[g0]");
				graph.add("[s" + next++ + "]pan=mono|c0=c4," + denoise + ",pan=stereo|c0=c0|c1=c0,asplit=2[m0][m1]");
				graph.add("[g0][m0]amix=inputs=2:duration=longest:normalize=0,alimiter=limit=0.95:level=disabled[all]");
				graph.add("[s" + next++ + "]anullsink"); // the stored "all" track isn't used: it is mixed again
			} else {
				graph.add("[s" + next++ + "]pan=stereo|c0=c0|c1=c1[all]");
			}
			List<String> maps = new ArrayList<>(List.of("[all]"));
			titles.add("Game + Mic");
			if (nOut >= 3) {
				graph.add("[s" + next++ + "]pan=stereo|c0=c2|c1=c3[game]");
				maps.add("[game]");
				titles.add("Game");
				if (ai) {
					graph.add("[m1]anull[mic]");
					// the asplit slot for the microphone isn't needed: the cleaned one is used
					graph.add("[s" + next++ + "]anullsink");
				} else {
					graph.add("[s" + next++ + "]pan=stereo|c0=c4|c1=c5[mic]");
				}
				maps.add("[mic]");
				titles.add(ai ? "Mic (noise suppressed)" : "Mic");
			} else if (ai) {
				graph.add("[m1]anullsink");
			}
			if (nOut >= 4) {
				graph.add("[s" + next++ + "]pan=stereo|c0=c6|c1=c7[raw]");
				maps.add("[raw]");
				titles.add("Mic (original)");
			}
			// slots handed out but not used (with AI: the stored "all" track)
			while (next < uses) graph.add("[s" + next++ + "]anullsink");
			cmd.addAll(List.of("-filter_complex", String.join(";", graph)));
			for (String m : maps) cmd.addAll(List.of("-map", m));
		}
		if (reencode) cmd.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p"));
		else cmd.addAll(List.of("-c:v", "copy"));
		cmd.addAll(List.of("-c:a", "aac", "-b:a", "192k"));
		for (int i = 0; i < titles.size(); i++) {
			// MP4 keeps a track's name as its handler name; "title" is for other players
			cmd.addAll(List.of("-metadata:s:a:" + i, "title=" + titles.get(i), "-metadata:s:a:" + i, "handler_name=" + titles.get(i)));
			if (i == 0) cmd.addAll(List.of("-disposition:a:0", "default"));
			else cmd.addAll(List.of("-disposition:a:" + i, "0"));
		}
		cmd.addAll(List.of("-shortest", "-movflags", "+faststart", out.toString()));
		ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true)
			.redirectOutput(ProcessBuilder.Redirect.appendTo(logDir.resolve("ffmpeg.log").toFile()));
		pb.directory(work.toFile()); // the noise model is referred to by its plain name (no quoting trouble on Windows)
		Process p = pb.start();
		Path audioDir = work;
		Thread feeder = new Thread(() -> {
			try (OutputStream o = new java.io.BufferedOutputStream(p.getOutputStream(), 1 << 18)) {
				AudioStore.copy(audioDir, stored, a0, a1, o);
			} catch (IOException ignored) {
				// FFmpeg stopped reading: its exit code tells
			}
		}, "Screen Recorder join sound");
		feeder.setDaemon(true);
		feeder.start();
		// long recordings take longer to put together: 10 minutes plus a quarter of the length
		long limit = TimeUnit.MINUTES.toMillis(10) + (a1 - a0) * 1000L / AudioTimeline.RATE / 4 * (reencode ? 4 : 1);
		if (!p.waitFor(limit, TimeUnit.MILLISECONDS)) {
			p.destroyForcibly();
			return "joining took too long";
		}
		feeder.join(2000);
		Files.deleteIfExists(list);
		return p.exitValue() == 0 && Files.exists(out) && Files.size(out) > 0 ? null : "FFmpeg exit " + p.exitValue() + " (recordings/ffmpeg.log)";
	}

	/**
	 * The FFmpeg filters for the microphone's noise suppression, or null for none. "ai": RNNoise with a model made for
	 * voice in everyday noise (keyboard, fans, room); "ai_strong": then FFT denoising for what is left. Without RNNoise
	 * in this FFmpeg, FFT denoising alone.
	 */
	private static String denoiseChain(Mix mix, Path work) {
		if (!mix.noise().startsWith("ai")) return null;
		boolean strong = mix.noise().equals("ai_strong");
		if (mix.hasRnn() && copyModel(work)) {
			return "arnndn=m=" + MODEL + (strong && mix.hasFft() ? ",afftdn=nr=12:nf=-40" : "");
		}
		return mix.hasFft() ? "afftdn=nr=" + (strong ? 20 : 12) + ":nf=-40" : null;
	}

	private static final String MODEL = "rnnoise.rnnn";

	private static boolean copyModel(Path work) {
		Path m = work.resolve(MODEL);
		if (Files.exists(m)) return true;
		try (var in = Pipeline.class.getResourceAsStream("/assets/screenrecorder/rnnoise/lq.rnnn")) {
			if (in == null) return false;
			Files.copy(in, m, StandardCopyOption.REPLACE_EXISTING);
			return true;
		} catch (IOException e) {
			Log.LOG.warn("Screen Recorder: couldn't unpack the noise model", e);
			return false;
		}
	}

	/** Joining failed: the pieces and the sound go into recordings/<name>_parts so nothing is lost. */
	static String salvage(List<SegmentSink.Piece> pieces, Path work, int tracks, long a0, long a1, String name, Path dir, String problem) {
		Path parts = dir.resolve(name + "_parts");
		try {
			Files.createDirectories(parts);
			int i = 0;
			for (SegmentSink.Piece p : pieces) Files.copy(p.file(), parts.resolve(String.format("video_%05d.ts", i++)), StandardCopyOption.REPLACE_EXISTING);
			String[] names = {"sound_all.wav", "sound_game.wav", "sound_mic.wav", "sound_mic_original.wav"};
			for (int t = 0; t < tracks; t++) {
				try (WavWriter w = new WavWriter(parts.resolve(names[t]), AudioTimeline.RATE, AudioTimeline.CHANNELS)) {
					AudioStore.copyTrack(work, tracks, t, a0, a1, w.stream());
				}
			}
			return problem + "; pieces kept in " + parts.getFileName();
		} catch (Exception e) {
			Log.LOG.warn("Screen Recorder: keeping the pieces failed", e);
			return problem;
		}
	}

	/** Earlier sessions' folders: a cut-off recording is put together ("_recovered"), everything else removed. */
	private static void tidyOld(Path buffers, Path current, String ffmpeg, Path dir) {
		List<Path> old;
		try (Stream<Path> s = Files.list(buffers)) {
			old = s.filter(d -> !d.equals(current) && Files.isDirectory(d)).toList();
		} catch (IOException e) {
			return;
		}
		for (Path d : old) {
			Path marker = d.resolve(MARKER);
			if (Files.exists(marker) && ffmpeg != null) {
				try {
					List<String> m = Files.readAllLines(marker, StandardCharsets.UTF_8);
					String name = m.get(0).trim();
					double start = Double.parseDouble(m.get(2).trim());
					List<SegmentSink.Piece> use = new ArrayList<>();
					for (SegmentSink.Piece p : SegmentSink.pieces(d)) if (p.end() > start + 0.01 && Files.exists(p.file())) use.add(p);
					if (!use.isEmpty()) {
						long a0 = Math.round(use.get(0).start() * AudioTimeline.RATE), a1 = Math.round(use.get(use.size() - 1).end() * AudioTimeline.RATE);
						Path out = dir.resolve(name + "_recovered.mp4");
						boolean mixed = use.stream().map(SegmentSink.Piece::generation).distinct().count() > 1;
						int tracks = AudioStore.tracksIn(d);
						int output = tracks;
						String noise = "standard";
						try {
							List<String> mx = Files.readAllLines(d.resolve("mix.txt"), StandardCharsets.UTF_8);
							output = Integer.parseInt(mx.get(0).trim());
							noise = mx.get(1).trim();
						} catch (Exception ignored) {
						}
						Mix mix = new Mix(tracks, output, noise, Probe.hasFilter(ffmpeg, "arnndn"), Probe.hasFilter(ffmpeg, "afftdn"));
						String problem = join(ffmpeg, use, mixed, d, mix, a0, a1, out, dir);
						if (problem != null) problem = salvage(use, d, tracks, a0, a1, name + "_recovered", dir, problem);
						Log.LOG.info("Screen Recorder: recovered an unfinished recording into {}{}", out.getFileName(), problem == null ? "" : " (" + problem + ")");
						Recorder.recovered(out, problem);
					}
				} catch (Exception e) {
					Log.LOG.warn("Screen Recorder: couldn't recover the recording in {}", d, e);
					try {
						// keep it a week in case it can be done by hand
						if (Files.getLastModifiedTime(d).toMillis() > System.currentTimeMillis() - 7L * 24 * 3600 * 1000) continue;
					} catch (IOException ignored) {
					}
				}
			}
			deleteTree(d);
		}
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
		long lastPrune = 0, lastWatch = System.nanoTime();
		while (running || !jobs.isEmpty()) {
			try {
				Runnable j = jobs.poll(250, TimeUnit.MILLISECONDS);
				if (j != null) j.run();
				long now = System.nanoTime();
				if (sink instanceof SegmentSink s) {
					if (now - lastPrune > TimeUnit.SECONDS.toNanos(1)) {
						lastPrune = now;
						prune(s, rec);
					}
					if (running && now - lastWatch > TimeUnit.SECONDS.toNanos(2)) {
						lastWatch = now;
						s.kickIfHung(seconds());
					}
				}
			} catch (Throwable t) {
				Log.LOG.warn("Screen Recorder: background work failed", t);
			}
		}
	}

	/** Sound to disk as it settles; the built-in encoder's recording gets its sound here too. */
	private void audioLoop() {
		byte[] buf = new byte[AudioTimeline.RATE / 2 * timeline.frameBytes()];
		long lastPrune = 0;
		while (running) {
			try {
				long settled = timeline.settled();
				store.writeUpTo(timeline, settled, buf);
				Recording r = rec;
				if (r != null && sink instanceof BuiltinSink) writeBuiltinAudio(r, settled);
				long now = System.nanoTime();
				if (now - lastPrune > TimeUnit.SECONDS.toNanos(2)) {
					lastPrune = now;
					double keepFrom = seconds() - keepSeconds - SegmentSink.PIECE;
					if (r != null) keepFrom = Math.min(keepFrom, r.firstPiece - SegmentSink.PIECE);
					store.prune((long) (Math.max(0, keepFrom) * AudioTimeline.RATE));
				}
				Thread.sleep(50);
			} catch (InterruptedException e) {
				break;
			} catch (Throwable t) {
				Log.LOG.warn("Screen Recorder: writing the sound failed", t);
				try {
					Thread.sleep(500);
				} catch (InterruptedException e) {
					break;
				}
			}
		}
		// the last of it
		try {
			store.writeUpTo(timeline, timeline.settled(), buf);
		} catch (Throwable ignored) {
		}
		store.close();
	}

	/** Pieces nobody needs any more: older than the replay length, and not part of a recording. */
	private void prune(SegmentSink s, Recording r) {
		double keepFrom = seconds() - keepSeconds;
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
				audio.join(5000);
				house.join(TimeUnit.MINUTES.toMillis(30));
			} catch (InterruptedException ignored) {
			}
			if (!Files.exists(work.resolve(MARKER))) deleteTree(work);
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
