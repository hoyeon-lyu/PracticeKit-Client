package kr.hoyeon.screenrecorder;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/**
 * A plain AVI file (RIFF, AVI 1.0 with an idx1 index): Motion-JPEG video and, optionally, 16-bit PCM sound - what
 * the built-in encoder writes when there is no FFmpeg. Every player and editor opens these. An empty video chunk
 * repeats the frame before (how AVI keeps a constant frame rate without storing the picture twice).
 */
final class AviWriter implements AutoCloseable {
	static final long LIMIT = 1_900_000_000L; // stay well inside RIFF's 2 GB for old readers: the caller starts a new part

	private final FileChannel ch;
	private final int width, height, fps;
	private final int sampleRate, channels;
	private final boolean audio;
	private final ByteBuffer small = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
	private long moviStart; // position of the 'movi' fourcc
	private long avihTotalFramesPos, vStrhLengthPos, aStrhLengthPos, moviSizePos, vSuggestPos, avihSuggestPos;
	private int frames, maxChunk;
	private long audioBytes;
	private int[] index = new int[4 * 4096];
	private int indexLen;

	AviWriter(Path file, int width, int height, int fps, int sampleRate, int channels) throws IOException {
		this.ch = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
		this.width = width;
		this.height = height;
		this.fps = fps;
		this.sampleRate = sampleRate;
		this.channels = channels;
		this.audio = sampleRate > 0;
		writeHeader();
	}

	private void writeHeader() throws IOException {
		ByteBuffer b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN);
		fourcc(b, "RIFF");
		b.putInt(0); // patched
		fourcc(b, "AVI ");
		fourcc(b, "LIST");
		int hdrlSizePos = b.position();
		b.putInt(0);
		fourcc(b, "hdrl");
		fourcc(b, "avih");
		b.putInt(56);
		b.putInt(1_000_000 / fps);
		b.putInt(width * height * 3 * fps);
		b.putInt(0);
		b.putInt(0x10 | 0x100); // has index, interleaved
		avihTotalFramesPos = b.position();
		b.putInt(0); // total frames, patched
		b.putInt(0);
		b.putInt(audio ? 2 : 1);
		avihSuggestPos = b.position();
		b.putInt(0);
		b.putInt(width);
		b.putInt(height);
		b.putInt(0).putInt(0).putInt(0).putInt(0);
		// video stream
		fourcc(b, "LIST");
		b.putInt(4 + 8 + 56 + 8 + 40);
		fourcc(b, "strl");
		fourcc(b, "strh");
		b.putInt(56);
		fourcc(b, "vids");
		fourcc(b, "MJPG");
		b.putInt(0);
		b.putShort((short) 0).putShort((short) 0);
		b.putInt(0);
		b.putInt(1); // scale
		b.putInt(fps); // rate
		b.putInt(0);
		vStrhLengthPos = b.position();
		b.putInt(0); // length, patched
		vSuggestPos = b.position();
		b.putInt(0);
		b.putInt(-1);
		b.putInt(0);
		b.putShort((short) 0).putShort((short) 0).putShort((short) width).putShort((short) height);
		fourcc(b, "strf");
		b.putInt(40);
		b.putInt(40);
		b.putInt(width);
		b.putInt(height);
		b.putShort((short) 1);
		b.putShort((short) 24);
		fourcc(b, "MJPG");
		b.putInt(width * height * 3);
		b.putInt(0).putInt(0).putInt(0).putInt(0);
		if (audio) {
			int blockAlign = 2 * channels;
			fourcc(b, "LIST");
			b.putInt(4 + 8 + 56 + 8 + 18);
			fourcc(b, "strl");
			fourcc(b, "strh");
			b.putInt(56);
			fourcc(b, "auds");
			b.putInt(0);
			b.putInt(0);
			b.putShort((short) 0).putShort((short) 0);
			b.putInt(0);
			b.putInt(blockAlign); // scale
			b.putInt(sampleRate * blockAlign); // rate (bytes per second)
			b.putInt(0);
			aStrhLengthPos = b.position();
			b.putInt(0); // length in blocks, patched
			b.putInt(sampleRate * blockAlign / 4);
			b.putInt(-1);
			b.putInt(blockAlign);
			b.putShort((short) 0).putShort((short) 0).putShort((short) 0).putShort((short) 0);
			fourcc(b, "strf");
			b.putInt(18);
			b.putShort((short) 1); // PCM
			b.putShort((short) channels);
			b.putInt(sampleRate);
			b.putInt(sampleRate * blockAlign);
			b.putShort((short) blockAlign);
			b.putShort((short) 16);
			b.putShort((short) 0);
		}
		b.putInt(hdrlSizePos, b.position() - hdrlSizePos - 4);
		fourcc(b, "LIST");
		moviSizePos = b.position();
		b.putInt(0);
		moviStart = b.position();
		fourcc(b, "movi");
		b.flip();
		while (b.hasRemaining()) ch.write(b);
	}

	private static void fourcc(ByteBuffer b, String s) {
		for (int i = 0; i < 4; i++) b.put((byte) s.charAt(i));
	}

	long size() throws IOException {
		return ch.position();
	}

	/** One JPEG frame; null or empty repeats the previous frame. */
	synchronized void video(byte[] jpeg, int len) throws IOException {
		chunk("00dc", jpeg, jpeg == null ? 0 : len, len > 0 ? 0x10 : 0);
		frames++;
	}

	synchronized void audio(byte[] pcm, int len) throws IOException {
		if (!audio || len <= 0) return;
		chunk("01wb", pcm, len, 0x10);
		audioBytes += len;
	}

	private void chunk(String id, byte[] data, int len, int flags) throws IOException {
		long at = ch.position();
		small.clear();
		fourcc(small, id);
		small.putInt(len);
		small.flip();
		while (small.hasRemaining()) ch.write(small);
		if (len > 0) {
			ByteBuffer d = ByteBuffer.wrap(data, 0, len);
			while (d.hasRemaining()) ch.write(d);
			if ((len & 1) == 1) ch.write(ByteBuffer.wrap(new byte[1]));
		}
		maxChunk = Math.max(maxChunk, len);
		if (indexLen + 4 > index.length) index = Arrays.copyOf(index, index.length * 2);
		index[indexLen++] = fcc(id);
		index[indexLen++] = flags;
		index[indexLen++] = (int) (at - moviStart);
		index[indexLen++] = len;
	}

	private static int fcc(String s) {
		return (s.charAt(0) & 0xFF) | (s.charAt(1) & 0xFF) << 8 | (s.charAt(2) & 0xFF) << 16 | (s.charAt(3) & 0xFF) << 24;
	}

	@Override
	public synchronized void close() throws IOException {
		long moviEnd = ch.position();
		ByteBuffer idx = ByteBuffer.allocate(8 + indexLen * 4).order(ByteOrder.LITTLE_ENDIAN);
		fourcc(idx, "idx1");
		idx.putInt(indexLen * 4);
		for (int i = 0; i < indexLen; i++) idx.putInt(index[i]);
		idx.flip();
		while (idx.hasRemaining()) ch.write(idx);
		long end = ch.position();
		patch(4, (int) (end - 8));
		patch(moviSizePos, (int) (moviEnd - moviSizePos - 4));
		patch(avihTotalFramesPos, frames);
		patch(avihSuggestPos, maxChunk + 8);
		patch(vStrhLengthPos, frames);
		patch(vSuggestPos, maxChunk + 8);
		if (audio) patch(aStrhLengthPos, (int) (audioBytes / (2L * channels)));
		ch.close();
	}

	private void patch(long pos, int v) throws IOException {
		ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v);
		b.flip();
		ch.write(b, pos);
	}
}
