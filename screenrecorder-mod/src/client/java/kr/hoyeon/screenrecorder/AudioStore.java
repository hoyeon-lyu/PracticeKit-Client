package kr.hoyeon.screenrecorder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * The session's sound on disk, in 2-second files of raw 16-bit audio, every track's stereo pair side by side
 * (a%06d.pcm, file k = frames
 * [k*96000, (k+1)*96000)). The audio thread appends the final sound as it settles, so the memory ring can stay small,
 * a replay can be minutes long, and a recording cut short by a crash still has its sound. A recording or a clip
 * streams any stretch of it into FFmpeg without making a copy first.
 */
final class AudioStore {
	static final int CHUNK = (int) (AudioTimeline.RATE * SegmentSink.PIECE);
	private final Path dir;
	final int tracks;
	private final int frame;
	private long written; // frames on disk
	private FileChannel open;
	private long openIndex = -1;

	AudioStore(Path dir, int tracks) throws IOException {
		this.dir = dir;
		this.tracks = tracks;
		this.frame = tracks * 4;
		Files.writeString(dir.resolve("audio.txt"), tracks + "\n");
	}

	/** How many tracks the sound in a session folder has (1 for folders from before 1.2). */
	static int tracksIn(Path dir) {
		try {
			return Integer.parseInt(Files.readString(dir.resolve("audio.txt")).trim());
		} catch (Exception e) {
			return 1;
		}
	}

	Path file(long index) {
		return dir.resolve(String.format("a%06d.pcm", index));
	}

	long written() {
		return written;
	}

	/** Appends the timeline's final sound up to {@code upTo} (audio thread). */
	void writeUpTo(AudioTimeline tl, long upTo, byte[] buf) throws IOException {
		while (written < upTo) {
			long index = written / CHUNK;
			int room = (int) Math.min((index + 1) * CHUNK - written, upTo - written);
			int n = tl.read(written, Math.min(room, buf.length / frame), buf);
			if (n <= 0) return;
			if (openIndex != index) {
				closeOpen();
				open = FileChannel.open(file(index), StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
				openIndex = index;
			}
			ByteBuffer b = ByteBuffer.wrap(buf, 0, n * frame);
			while (b.hasRemaining()) open.write(b);
			written += n;
		}
	}

	private void closeOpen() {
		if (open != null) {
			try {
				open.close();
			} catch (IOException ignored) {
			}
			open = null;
			openIndex = -1;
		}
	}

	/** Frames [from, to) as raw bytes into {@code out}; missing parts are silence. */
	void copy(long from, long to, OutputStream out) throws IOException {
		copy(dir, tracks, from, to, out);
	}

	/** One track only (plain stereo), e.g. track 0 for the built-in encoder's AVI or a salvaged WAV. */
	static void copyTrack(Path dir, int tracks, int track, long from, long to, OutputStream out) throws IOException {
		if (tracks == 1) {
			copy(dir, 1, from, to, out);
			return;
		}
		int fb = tracks * 4;
		OutputStream pick = new OutputStream() {
			private final byte[] part = new byte[fb];
			private int have;
			private final byte[] outBuf = new byte[64 * 1024];
			private int outN;

			@Override
			public void write(int b) throws IOException {
				part[have++] = (byte) b;
				if (have == fb) {
					System.arraycopy(part, track * 4, outBuf, outN, 4);
					outN += 4;
					have = 0;
					if (outN == outBuf.length) flush();
				}
			}

			@Override
			public void write(byte[] b, int off, int len) throws IOException {
				for (int i = 0; i < len; i++) write(b[off + i]);
			}

			@Override
			public void flush() throws IOException {
				out.write(outBuf, 0, outN);
				outN = 0;
			}
		};
		copy(dir, tracks, from, to, pick);
		pick.flush();
	}

	static void copy(Path dir, int tracks, long from, long to, OutputStream out) throws IOException {
		final int FRAME = tracks * 4;
		byte[] zeros = new byte[64 * 1024];
		byte[] buf = new byte[256 * 1024];
		long pos = Math.max(0, from);
		while (pos < to) {
			long index = pos / CHUNK;
			long chunkEnd = Math.min((index + 1) * CHUNK, to);
			Path f = dir.resolve(String.format("a%06d.pcm", index));
			long have = 0, haveBytes = 0;
			if (Files.exists(f)) {
				long size = Files.size(f) / FRAME;
				long skip = pos - index * CHUNK;
				if (skip < size) {
					try (InputStream in = Files.newInputStream(f)) {
						in.skipNBytes(skip * FRAME);
						long left = (Math.min(size, chunkEnd - index * CHUNK) - skip) * FRAME;
						while (left > 0) {
							int n = in.read(buf, 0, (int) Math.min(buf.length, left));
							if (n <= 0) break;
							out.write(buf, 0, n);
							left -= n;
							haveBytes += n;
						}
					}
				}
			}
			have = haveBytes / FRAME;
			if (haveBytes % FRAME != 0) { // a torn last frame (crash): pad it out
				out.write(new byte[FRAME - (int) (haveBytes % FRAME)]);
				have++;
			}
			pos += have;
			// silence for what the file doesn't have
			while (pos < chunkEnd) {
				int n = (int) Math.min(zeros.length / FRAME, chunkEnd - pos);
				out.write(zeros, 0, n * FRAME);
				pos += n;
			}
		}
	}

	/** Deletes the files that end before frame {@code before}. */
	void prune(long before) {
		long last = Math.min(before / CHUNK - 1, openIndex < 0 ? Long.MAX_VALUE : openIndex - 1);
		for (long i = prunedBelow; i <= last; i++) {
			try {
				Files.deleteIfExists(file(i));
			} catch (IOException ignored) {
			}
		}
		prunedBelow = Math.max(prunedBelow, last + 1);
	}

	private long prunedBelow;

	void close() {
		closeOpen();
	}
}
