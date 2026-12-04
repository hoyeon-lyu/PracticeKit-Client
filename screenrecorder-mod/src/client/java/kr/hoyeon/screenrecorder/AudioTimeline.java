package kr.hoyeon.screenrecorder;

/**
 * The sound of a recording session on the game's clock: 48 kHz stereo, sample 0 = the moment the session started (the
 * same zero as the video). The game's sound and the microphone are each written at their own place on it and added
 * together (like OBS's mixer), in full precision so nothing clips while they are summed.
 * <p>
 * Anything older than 250 ms is final. When sound becomes final it goes once through a smooth limiter (fast attack,
 * slow release, then a soft knee) into 16-bit: loud moments get quieter instead of crackling. Readers take the final
 * sound from there. The ring holds 30 seconds; the session's audio thread copies it to disk long before that (AudioStore).
 * <p>
 * Several stereo tracks side by side (like OBS's audio tracks): track 0 is everything together; with 3 or more,
 * track 1 is the game alone, 2 the microphone alone, 3 the microphone before the voice filter. Each source writes
 * into track 0 and its own track; each track has its own limiter.
 */
final class AudioTimeline {
	static final int RATE = 48000;
	static final int CHANNELS = 2;
	/** How long after the fact the sound counts as complete (later writes are dropped). */
	static final long SETTLE = RATE / 4;
	private static final int SECONDS = 30;
	private static final float CEILING = 0.94F * 32767F; // about -0.5 dBFS
	private static final float ATTACK = (float) (1 - Math.exp(-1.0 / (0.0008 * RATE)));
	private static final float RELEASE = (float) (1 - Math.exp(-1.0 / (0.180 * RATE)));

	private final long startNanos;
	private final int frames = RATE * SECONDS;
	final int tracks;
	private final int width; // shorts per frame: tracks * 2
	private final int[] mix;
	private final short[] done;
	private long clearedTo; // mix frames [0, clearedTo) have been zeroed for their current lap
	private long finalTo;   // frames [0, finalTo) are limited into done[]
	private final float[] gain;

	AudioTimeline(long startNanos, int tracks) {
		this.startNanos = startNanos;
		this.tracks = tracks;
		this.width = tracks * CHANNELS;
		this.mix = new int[frames * width];
		this.done = new short[frames * width];
		this.gain = new float[tracks];
		java.util.Arrays.fill(gain, 1F);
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
	synchronized void mix(int track, long at, short[] data, int count, float gain) {
		if (track < 0 || track >= tracks) return;
		long settled = Math.max(settled(), finalTo);
		long limit = now() + RATE; // never more than a second ahead
		int from = 0;
		if (at < settled) from = (int) Math.min(count, settled - at);
		int to = (int) Math.min(count, Math.max(0, limit - at));
		if (from >= to) return;
		clear(at + to);
		for (int i = from; i < to; i++) {
			int slot = (int) ((at + i) % frames) * width + track * 2;
			mix[slot] += Math.round(data[i * 2] * gain);
			mix[slot + 1] += Math.round(data[i * 2 + 1] * gain);
		}
	}

	/** Zeroes the mix ring ahead of new writes (each slot once per lap). */
	private void clear(long upTo) {
		if (upTo <= clearedTo) return;
		long from = Math.max(clearedTo, upTo - frames);
		for (long f = from; f < upTo; f++) {
			int slot = (int) (f % frames) * width;
			java.util.Arrays.fill(mix, slot, slot + width, 0);
		}
		clearedTo = upTo;
	}

	/** Runs the limiter over the sound that has become final since last time. */
	private void finish(long upTo) {
		if (upTo <= finalTo) return;
		clear(upTo);
		if (upTo - finalTo > frames) finalTo = upTo - frames; // nobody read for 30 s: the oldest is gone anyway
		for (int t = 0; t < tracks; t++) {
			float g = gain[t];
			for (long f = finalTo; f < upTo; f++) {
				int slot = (int) (f % frames) * width + t * 2;
				float l = mix[slot], r = mix[slot + 1];
				float peak = Math.max(Math.abs(l), Math.abs(r));
				float want = peak > CEILING ? CEILING / peak : 1F;
				g += (want - g) * (want < g ? ATTACK : RELEASE);
				done[slot] = soft(l * g);
				done[slot + 1] = soft(r * g);
			}
			gain[t] = g;
		}
		finalTo = upTo;
	}

	/** Soft knee above 85 % of full scale, so what the limiter's attack lets through rounds off instead of clipping. */
	private static short soft(float x) {
		float a = Math.abs(x), knee = 0.85F * 32767F;
		if (a > knee) {
			float room = 32767F - knee;
			a = knee + room * (float) Math.tanh((a - knee) / room);
		}
		return (short) Math.round(Math.copySign(a, x));
	}

	/** Bytes per frame with every track. */
	int frameBytes() {
		return width * 2;
	}

	/**
	 * Final sound from frame {@code from} on (at most {@code max} frames), every track side by side, as little-endian
	 * bytes into {@code out}; returns the number of frames. Frames nobody wrote, or older than the ring, are silence.
	 */
	synchronized int read(long from, int max, byte[] out) {
		return read(from, max, out, false);
	}

	/** As above; {@code firstOnly}: track 0 only (4 bytes a frame). */
	synchronized int read(long from, int max, byte[] out, boolean firstOnly) {
		long end = Math.min(settled(), from + max);
		if (end <= from) return 0;
		finish(end);
		long oldest = finalTo - frames;
		int n = (int) (end - from);
		int shorts = firstOnly ? 2 : width;
		int o = 0;
		for (int i = 0; i < n; i++) {
			long f = from + i;
			int slot = (int) (f % frames) * width;
			boolean gone = f < oldest;
			for (int k = 0; k < shorts; k++) {
				short v = gone ? 0 : done[slot + k];
				out[o++] = (byte) v;
				out[o++] = (byte) (v >> 8);
			}
		}
		return n;
	}
}
