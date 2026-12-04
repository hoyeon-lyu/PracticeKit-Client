package kr.hoyeon.screenrecorder;

/**
 * One sound source's place on the timeline. Chunks arrive a little early or late (thread scheduling, the sound card's
 * own clock); writing each one exactly where "now" says would leave tiny gaps and overlaps - clicks. Instead the
 * source plays on continuously, and how far it is off is averaged over about a second and taken back by stretching
 * or squeezing the sound by at most 0.4 % (inaudible) until it is in place again. Only a big jump (over 250 ms: the
 * device stalled) puts it straight back, with a short fade so that doesn't click either.
 */
final class TimelineWriter {
	private static final int JUMP = AudioTimeline.RATE / 4;
	private static final double MAX_STRETCH = 0.004;

	private final AudioTimeline timeline;
	private final int[] tracks;
	private final int rawTrack;
	private long pos = -1;
	private double offAvg;
	private double carry;
	private float lastL, lastR, lastRawL, lastRawR;
	private int fade;
	private short[] out = new short[0], outRaw = new short[0];

	/** Writes into {@code tracks}; a second stream (the microphone before its filter) can go to {@code rawTrack} (-1: none). */
	TimelineWriter(AudioTimeline timeline, int[] tracks, int rawTrack) {
		this.timeline = timeline;
		this.tracks = tracks;
		this.rawTrack = rawTrack;
	}

	/** {@code count} stereo frames that have just been produced (they end about now). */
	void write(short[] stereo, int count, float gain) {
		write(stereo, null, count, gain);
	}

	/** As above, with the same stretch of {@code raw} for the raw track (null: none). */
	void write(short[] stereo, short[] raw, int count, float gain) {
		if (count <= 0) return;
		long want = timeline.now() - count; // where this chunk would start if it were exactly on time
		if (pos < 0 || Math.abs(want - pos) > JUMP) {
			pos = want;
			offAvg = 0;
			fade = AudioTimeline.RATE / 200; // 5 ms
			lastL = stereo[0];
			lastR = stereo[1];
			if (raw != null) {
				lastRawL = raw[0];
				lastRawR = raw[1];
			}
		}
		offAvg += (want - pos - offAvg) * 0.03;
		// frames to write for this chunk: a touch more when behind, a touch fewer when ahead
		double stretch = Math.max(-MAX_STRETCH, Math.min(MAX_STRETCH, offAvg / (AudioTimeline.RATE * 0.5)));
		double exact = count * (1 + stretch) + carry;
		int n = Math.max(1, (int) Math.floor(exact));
		carry = exact - n;
		if (out.length < n * 2) out = new short[n * 2 + 64];
		stretch(stereo, count, out, n, lastL, lastR);
		lastL = stereo[(count - 1) * 2];
		lastR = stereo[(count - 1) * 2 + 1];
		boolean withRaw = raw != null && rawTrack >= 0;
		if (withRaw) {
			if (outRaw.length < n * 2) outRaw = new short[n * 2 + 64];
			stretch(raw, count, outRaw, n, lastRawL, lastRawR);
			lastRawL = raw[(count - 1) * 2];
			lastRawR = raw[(count - 1) * 2 + 1];
		}
		if (fade > 0) {
			int len = AudioTimeline.RATE / 200;
			int f0 = fade;
			for (int i = 0; i < n && fade > 0; i++, fade--) {
				float k = 1F - fade / (float) len;
				out[i * 2] = (short) (out[i * 2] * k);
				out[i * 2 + 1] = (short) (out[i * 2 + 1] * k);
			}
			if (withRaw) {
				for (int i = 0; i < n && f0 > 0; i++, f0--) {
					float k = 1F - f0 / (float) len;
					outRaw[i * 2] = (short) (outRaw[i * 2] * k);
					outRaw[i * 2 + 1] = (short) (outRaw[i * 2 + 1] * k);
				}
			}
		}
		for (int t : tracks) timeline.mix(t, pos, out, n, gain);
		if (withRaw) timeline.mix(rawTrack, pos, outRaw, n, gain);
		pos += n;
	}

	/** {@code count} frames to {@code n} by linear interpolation, continuing from the previous chunk's last sample. */
	private static void stretch(short[] in, int count, short[] out, int n, float lastL, float lastR) {
		if (n == count) {
			System.arraycopy(in, 0, out, 0, count * 2);
			return;
		}
		double step = count / (double) n;
		for (int i = 0; i < n; i++) {
			double p = (i + 1) * step - 1;
			int a = (int) Math.floor(p);
			float f = (float) (p - a);
			float al = a < 0 ? lastL : in[a * 2], ar = a < 0 ? lastR : in[a * 2 + 1];
			int b = Math.min(count - 1, a + 1);
			out[i * 2] = (short) (al + (in[b * 2] - al) * f);
			out[i * 2 + 1] = (short) (ar + (in[b * 2 + 1] - ar) * f);
		}
	}
}
