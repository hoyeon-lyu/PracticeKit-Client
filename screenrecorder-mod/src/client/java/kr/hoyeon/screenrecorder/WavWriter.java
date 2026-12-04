package kr.hoyeon.screenrecorder;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

/** A 16-bit PCM WAV file, its sizes filled in when it is closed. */
final class WavWriter implements AudioOut, AutoCloseable {
	private final RandomAccessFile f;
	private final int sampleRate, channels;
	private long data;

	WavWriter(Path file, int sampleRate, int channels) throws IOException {
		f = new RandomAccessFile(file.toFile(), "rw");
		f.setLength(0);
		this.sampleRate = sampleRate;
		this.channels = channels;
		f.write(header(0));
	}

	private byte[] header(long dataLen) {
		ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
		b.put("RIFF".getBytes()).putInt((int) Math.min(0xFFFFFFFFL, 36 + dataLen)).put("WAVE".getBytes());
		b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) channels).putInt(sampleRate)
			.putInt(sampleRate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
		b.put("data".getBytes()).putInt((int) Math.min(0xFFFFFFFFL - 36, dataLen));
		return b.array();
	}

	@Override
	public synchronized void audio(byte[] pcm, int len) {
		try {
			f.write(pcm, 0, len);
			data += len;
		} catch (IOException e) {
			Log.LOG.warn("Screen Recorder: sound write failed", e);
		}
	}

	/** The file as a stream (closing it does not close the file). */
	java.io.OutputStream stream() {
		return new java.io.OutputStream() {
			@Override
			public void write(int b) {
				audio(new byte[]{(byte) b}, 1);
			}

			@Override
			public void write(byte[] b, int off, int len) {
				audio(off == 0 ? b : java.util.Arrays.copyOfRange(b, off, off + len), len);
			}
		};
	}

	long bytes() {
		return data;
	}

	@Override
	public synchronized void close() throws IOException {
		f.seek(0);
		f.write(header(data));
		f.close();
	}
}
