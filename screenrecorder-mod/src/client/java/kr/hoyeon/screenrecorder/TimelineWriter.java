package kr.hoyeon.screenrecorder;

/**
 * One sound source's place on the timeline: it writes on from where it was, and when its own clock (a sound card's)
 * has drifted more than 20 ms from the game's it is put back in place - so sound and picture stay together however
 * long the recording is.
 */
final class TimelineWriter {
	private final AudioTimeline timeline;
	private long pos = -1;

	TimelineWriter(AudioTimeline timeline) {
		this.timeline = timeline;
	}

	/** {@code count} stereo frames that have just been produced (they end about now). */
	void write(short[] stereo, int count, float gain) {
		long expected = timeline.now();
		long tolerance = AudioTimeline.RATE / 50;
		if (pos < 0 || Math.abs(pos + count - expected) > tolerance) pos = expected - count;
		timeline.mix(pos, stereo, count, gain);
		pos += count;
	}
}
