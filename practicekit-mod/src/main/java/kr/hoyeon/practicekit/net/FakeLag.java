package kr.hoyeon.practicekit.net;

import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Simulated latency (/ping set). 2.6.2: one setting per player, so a player on LAN or a server only lags
 * themselves. Packets never overtake each other, even with jitter, just like on a real TCP connection.
 * <ul>
 * <li>The singleplayer host (in-memory connection): each direction is delayed by half the ping, so the round trip
 * (and the ping in the tab list) matches.</li>
 * <li>Anybody on a real connection: the server holds back what that player sends by the whole ping (the
 * player's own client cannot be slowed from the server), so actions land as late as with that ping, and the tab
 * list shows it.</li>
 * </ul>
 */
public final class FakeLag {
	private static final int[] OFF = {0, 0};
	private static final Map<UUID, int[]> BY_PLAYER = new ConcurrentHashMap<>();
	/** The singleplayer host's setting, for the client half of the in-memory connection. */
	public static volatile int hostPing, hostJitter;

	private FakeLag() {
	}

	/** {ping, jitter} of this player (0, 0: off). */
	public static int[] get(UUID id) {
		return BY_PLAYER.getOrDefault(id, OFF);
	}

	public static void set(ServerPlayer p, int ping, int jitter) {
		if (ping <= 0 && jitter <= 0) BY_PLAYER.remove(p.getUUID());
		else BY_PLAYER.put(p.getUUID(), new int[] {ping, jitter});
		if (p.level().getServer().isSingleplayerOwner(p.nameAndId())) {
			hostPing = ping;
			hostJitter = jitter;
		}
	}

	/** A new world (or server) starts without lag. */
	public static void clear() {
		BY_PLAYER.clear();
		hostPing = 0;
		hostJitter = 0;
	}

	public static boolean active(int[] s) {
		return s[0] > 0 || s[1] > 0;
	}

	/** Delay for the next packet, in nanoseconds: share 0.5 for one direction of two, 1 for the whole round trip. */
	public static long delayNanos(int[] s, double share) {
		int j = s[1];
		double ms = (s[0] + (j > 0 ? ThreadLocalRandom.current().nextDouble(-j / 2.0, j / 2.0) : 0)) * share;
		return (long) (Math.max(0, ms) * 1_000_000L);
	}
}
