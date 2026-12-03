package kr.hoyeon.screenrecorder;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * The built-in encoder (no FFmpeg on this computer): every frame a JPEG. The last minute of them is kept in memory
 * for the replay buffer (at most 300 MB), and while recording they also go straight into an AVI, the sound with
 * them. Bigger files than H.264, so by default it records 720p30 and the replay buffer stays off.
 */
final class BuiltinSink extends VideoSink {
	private static final long MAX_BYTES = 300L * 1024 * 1024;
	private final ImageWriter jpeg;
	private final ImageWriteParam param;
	private final BufferedImage image;
	private final int[] pixels;
	private final ByteArrayOutputStream bytes = new ByteArrayOutputStream(256 * 1024);
	private final int keepFrames;
	private final ArrayDeque<byte[]> ring = new ArrayDeque<>();
	private long ringFirst; // output frame number of ring's first entry
	private long ringBytes;
	private byte[] lastFrame, lastJpeg;
	private AviWriter avi;
	private Path aviPath;
	private final List<Path> parts = new ArrayList<>();

	BuiltinSink(int width, int height, int fps, int keepSeconds, long startNanos) {
		super(width, height, fps, startNanos);
		jpeg = ImageIO.getImageWritersByFormatName("jpeg").next();
		param = jpeg.getDefaultWriteParam();
		param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
		param.setCompressionQuality(0.8F);
		image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		keepFrames = keepSeconds * fps;
	}

	@Override
	protected void write(byte[] rgba) throws IOException {
		byte[] j;
		if (rgba == lastFrame && lastJpeg != null) {
			j = lastJpeg; // the same frame again
		} else {
			int w = width, h = height;
			for (int y = 0; y < h; y++) {
				int src = (h - 1 - y) * w * 4, dst = y * w;
				for (int x = 0; x < w; x++, src += 4) {
					pixels[dst + x] = (rgba[src] & 0xFF) << 16 | (rgba[src + 1] & 0xFF) << 8 | (rgba[src + 2] & 0xFF);
				}
			}
			bytes.reset();
			try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
				jpeg.setOutput(out);
				jpeg.write(null, new IIOImage(image, null, null), param);
			}
			j = bytes.toByteArray();
			lastJpeg = j;
			lastFrame = rgba;
		}
		synchronized (this) {
			long index = ringFirst + ring.size();
			if (keepFrames > 0) {
				if (ring.isEmpty() || ring.peekLast() != j) ringBytes += j.length;
				ring.addLast(j);
				while (ring.size() > keepFrames || ringBytes > MAX_BYTES) {
					byte[] old = ring.pollFirst();
					ringFirst++;
					if (ring.isEmpty() || ring.peekFirst() != old) ringBytes -= old.length;
				}
			} else {
				ringFirst = index + 1;
			}
			if (avi != null) {
				avi.video(j == lastWritten ? null : j, j == lastWritten ? 0 : j.length);
				lastWritten = j;
				if (avi.size() > AviWriter.LIMIT) nextPart();
			}
		}
	}

	private byte[] lastWritten;

	/** Recording into an AVI from the next frame on; returns that frame's number. */
	synchronized long startAvi(Path path) throws IOException {
		aviPath = path;
		parts.clear();
		parts.add(path);
		avi = new AviWriter(path, width, height, fps, AudioTimeline.RATE, AudioTimeline.CHANNELS);
		lastWritten = null;
		return ringFirst + ring.size();
	}

	private void nextPart() throws IOException {
		avi.close();
		String n = aviPath.getFileName().toString().replace(".avi", "");
		Path p = aviPath.resolveSibling(n + "_part" + (parts.size() + 1) + ".avi");
		parts.add(p);
		avi = new AviWriter(p, width, height, fps, AudioTimeline.RATE, AudioTimeline.CHANNELS);
		lastWritten = null;
	}

	synchronized void aviAudio(byte[] pcm, int len) throws IOException {
		if (avi != null) avi.audio(pcm, len);
	}

	synchronized List<Path> stopAvi() throws IOException {
		if (avi != null) avi.close();
		avi = null;
		return new ArrayList<>(parts);
	}

	/** The kept frames from frame number {@code from} on (fewer if older ones are gone), and the first one's number. */
	synchronized Clip clip(long from) {
		long first = Math.max(from, ringFirst);
		List<byte[]> frames = new ArrayList<>();
		long i = ringFirst;
		for (byte[] f : ring) {
			if (i++ >= first) frames.add(f);
		}
		return new Clip(first, frames);
	}

	record Clip(long first, List<byte[]> frames) {
	}

	@Override
	protected void close() throws IOException {
		synchronized (this) {
			if (avi != null) avi.close();
			avi = null;
			ring.clear();
		}
		jpeg.dispose();
	}
}
