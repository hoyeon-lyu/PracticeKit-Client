package kr.hoyeon.screenrecorder;

/**
 * The sound of a recording session on the game's clock: 48 kHz stereo 16-bit, sample 0 = the moment the session
 * started (the same zero as the video). The game's sound and the microphone are each written at their own place
 * on it and added together (like OBS's mixer). It is a ring of the last 100 seconds - enough for a 60 s replay -
 * and anything older than 250 ms is final: readers take it from there (the recording's sound file, a replay clip).
 */
final class AudioTimeline {
	static final int RATE = 48000;
	static final int CHANNELS = 2;
	/** How long after the fact the sound counts as complete (later writes are dropped). */
	static final long SETTLE = RATE / 4;
	private static final int SECONDS = 100;

	private final long startNanos;
	private final short[] ring = new short[RATE * SECONDS * CHANNELS];
	private final int frames = RATE * SECONDS;
	private long clearedTo; // frames [0, clearedTo) have been zeroed for their current lap

	AudioTimeline(long startNanos) {
		this.startNanos = startNanos;
	}

	/** Where the timeline is now, in frames. */
	long now() {
		return (long) ((System.nanoTime() - startNanos) / 1e9 * RATE);
	}

	/** Frames before this are final. */
	long settled() {
		return Math.max(0, now() - SETTLE);
	}

	/**
	 * Adds {@code count} stereo frames (interleaved L, R) at frame {@code at}, times {@code gain}. Parts that are
	 * already final, or too far ahead, are left out.
	 */
	synchronized void mix(long at, short[] data, int count, float gain) {
		long settled = settled();
		long limit = now() + RATE; // never more than a second ahead
		int from = 0;
		if (at < settled) {
			from = (int) Math.min(count, settled - at);
		}
		int to = (int) Math.min(count, Math.max(0, limit - at));
		if (from >= to) return;
		clear(at + to);
		for (int i = from; i < to; i++) {
			int slot = (int) ((at + i) % frames) * 2;
			for (int c = 0; c < 2; c++) {
				int v = ring[slot + c] + Math.round(data[i * 2 + c] * gain);
				ring[slot + c] = (short) Math.max(-32768, Math.min(32767, v));
			}
		}
	}

	/** Zeroes the ring ahead of new writes (each slot once per lap). */
	private void clear(long upTo) {
		if (upTo <= clearedTo) return;
		long from = Math.max(clearedTo, upTo - frames);
		for (long f = from; f < upTo; f++) {
			int slot = (int) (f % frames) * 2;
			ring[slot] = 0;
			ring[slot + 1] = 0;
		}
		clearedTo = upTo;
	}

	/** The oldest frame still in the ring. */
	long oldest() {
		return Math.max(0, now() - frames + RATE * 2L);
	}

	/**
	 * Final sound from frame {@code from} on (at most {@code max} frames), as little-endian bytes into {@code out};
	 * returns the number of frames. Frames nobody wrote are silence.
	 */
	synchronized int read(long from, int max, byte[] out) {
		long end = Math.min(settled(), from + max);
		if (end <= from) return 0;
		clear(end);
		int n = (int) (end - from);
		for (int i = 0; i < n; i++) {
			long f = from + i;
			int slot = (int) (f % frames) * 2;
			short l = f < oldest() ? 0 : ring[slot], r = f < oldest() ? 0 : ring[slot + 1];
			out[i * 4] = (byte) l;
			out[i * 4 + 1] = (byte) (l >> 8);
			out[i * 4 + 2] = (byte) r;
			out[i * 4 + 3] = (byte) (r >> 8);
		}
		return n;
	}
}
