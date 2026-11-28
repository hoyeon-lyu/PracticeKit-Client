package kr.hoyeon.practicekit.net;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Simulated latency for singleplayer (/ping set). Each direction of the in-memory connection is delayed by
 * half the ping, so the round trip (and the ping shown in the tab list) matches. Packets never overtake each
 * other, even with jitter, just like on a real TCP connection.
 */
public final class FakeLag {
	public static volatile int pingMs;
	public static volatile int jitterMs;

	private FakeLag() {
	}

	public static boolean active() {
		return pingMs > 0 || jitterMs > 0;
	}

	/** One-way delay for the next packet, in nanoseconds. */
	public static long oneWayNanos() {
		int j = jitterMs;
		double ms = pingMs / 2.0 + (j > 0 ? ThreadLocalRandom.current().nextDouble(-j / 2.0, j / 2.0) : 0);
		return (long) (Math.max(0, ms) * 1_000_000L);
	}
}
