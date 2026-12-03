package kr.hoyeon.screenrecorder;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Where captured frames go: a writer thread that turns the frames into a constant frame rate - a frame that came late
 * fills the gap by repeating the one before (so the picture never runs ahead of or behind the sound), one that came
 * too early for its slot is dropped - and hands each output frame to the encoder.
 * Frames are RGBA, bottom row first, width x height x 4 bytes, from a small pool (no garbage per frame).
 */
abstract class VideoSink {
	private static final byte[] END = new byte[0];
	private record Item(byte[] data, long nanos) {
	}

	protected final int width, height, fps;
	protected final long startNanos;
	private final BlockingQueue<Item> queue = new ArrayBlockingQueue<>(6);
	private final BlockingQueue<byte[]> pool = new ArrayBlockingQueue<>(10);
	private final Thread thread;
	private volatile Throwable failure;
	volatile long written, repeated, dropped;

	VideoSink(int width, int height, int fps, long startNanos) {
		this.width = width;
		this.height = height;
		this.fps = fps;
		this.startNanos = startNanos;
		for (int i = 0; i < 8; i++) pool.add(new byte[width * height * 4]);
		thread = new Thread(this::run, "Screen Recorder video");
		thread.setDaemon(true);
		thread.setPriority(Thread.NORM_PRIORITY + 1);
	}

	void begin() {
		thread.start();
	}

	/** A buffer to read a frame into, or null when the encoder is behind (that frame is skipped). */
	byte[] borrow() {
		return pool.poll();
	}

	void frame(byte[] data, long nanos) {
		if (!queue.offer(new Item(data, nanos))) pool.offer(data);
	}

	Throwable failure() {
		return failure;
	}

	/** No more frames: the writer finishes the queue and the encoder; waits for it. */
	void end(long stopNanos) throws InterruptedException {
		queue.put(new Item(END, stopNanos));
		thread.join(TimeUnit.SECONDS.toMillis(60));
	}

	private void run() {
		byte[] last = null;
		try {
			while (true) {
				Item it = queue.take();
				long index = Math.round((it.nanos - startNanos) * (double) fps / 1e9);
				if (it.data == END) {
					// up to the stop moment, so the video is as long as the sound
					while (last != null && written < index) {
						write(last);
						written++;
						repeated++;
					}
					break;
				}
				if (index < written) { // its slot is already filled
					dropped++;
					pool.offer(it.data);
					continue;
				}
				while (last != null && written < index) {
					write(last);
					written++;
					repeated++;
				}
				write(it.data);
				written++;
				if (last != null) pool.offer(last);
				last = it.data;
			}
		} catch (Throwable t) {
			failure = t;
			Log.LOG.warn("Screen Recorder: video writer stopped", t);
			// keep draining so the game side never blocks
			while (true) {
				try {
					Item it = queue.poll(1, TimeUnit.SECONDS);
					if (it == null || it.data == END) break;
					pool.offer(it.data);
				} catch (InterruptedException e) {
					break;
				}
			}
		} finally {
			try {
				close();
			} catch (Throwable t) {
				if (failure == null) failure = t;
				Log.LOG.warn("Screen Recorder: closing the video failed", t);
			}
		}
	}

	/** One output frame (RGBA, bottom row first). */
	protected abstract void write(byte[] rgbaBottomUp) throws Exception;

	/** All frames written: finish the file. */
	protected abstract void close() throws Exception;
}
