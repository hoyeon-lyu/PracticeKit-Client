package kr.hoyeon.practicekit.bot;

import net.minecraft.util.Mth;

/**
 * 2.7.0: what each Learner intent forbids, and the input geometry both the policy and the measurement use.
 * <p>
 * Directions are radial classes of a movement input (forward = zza, side = xxa) turned into a world direction the
 * way vanilla does (Entity#getInputVector: x = side, z = forward, normalized above length 1, rotated by the yaw), then
 * compared with the line from the bot to the target: cosine above 0.3 = TOWARD, below -0.3 = AWAY, between =
 * TANGENTIAL, no input = NONE. A ban on AWAY therefore stops a clearly backward input; a small backward part (cosine
 * between -0.3 and 0) stays allowed.
 * <p>
 * The rules (d = reachTo(bot, target), R = the bot's reach, ready = the bot's own swing is ready, the same boolean
 * melee() computes from its cooldown, swing timing and jitter):
 * <ul>
 * <li>CLOSE: AWAY is forbidden. It does not force an approach: it only forbids backing off.</li>
 * <li>HOLD_EDGE: TOWARD is forbidden while !ready and d &lt;= R + 0.2 (wait at the edge); AWAY is forbidden while
 * d &gt;= R + 0.8 (don't drift out of the fight).</li>
 * <li>OPEN: TOWARD is forbidden while !ready. Once the swing is ready, going in is allowed again.</li>
 * <li>MECH: nothing is forbidden (the coded footwork, the baseline).</li>
 * </ul>
 */
final class IntentMask {
	static final int TOWARD = 1, AWAY = -1, TANGENTIAL = 0, NONE = 2;
	static final double EDGE_IN = 0.2, EDGE_OUT = 0.8, COS = 0.3;
	private static final double CLOSE_IN = 1.2, OPEN_OUT = 2.0;

	final boolean noToward, noAway;

	private IntentMask(boolean noToward, boolean noAway) {
		this.noToward = noToward;
		this.noAway = noAway;
	}

	static final IntentMask FREE = new IntentMask(false, false);

	static IntentMask of(Learner.Intent intent, boolean ready, double d, double reach) {
		return switch (intent) {
			case CLOSE -> new IntentMask(false, true);
			case HOLD_EDGE -> new IntentMask(!ready && d <= reach + EDGE_IN, d >= reach + EDGE_OUT);
			case OPEN -> new IntentMask(!ready, false);
			case MECH -> FREE;
		};
	}

	/**
	 * 2.8.12 (BotSettings.directIntent): the forward input the intent itself asks for, in place of the coded one:
	 * <ul>
	 * <li>CLOSE: walks in and stays on the target.</li>
	 * <li>HOLD_EDGE: keeps the distance at its reach: backs off when nearer, follows when farther, steps in to hit.</li>
	 * <li>OPEN: backs well out of reach while its swing recharges, and comes back in once it is ready.</li>
	 * <li>MECH: the coded footwork, unchanged.</li>
	 * </ul>
	 * Never points where of() forbids, so the masks, the learned footwork and the executed-tick accounting stay as they are.
	 */
	static float steer(Learner.Intent intent, boolean ready, double d, double reach, float coded) {
		return switch (intent) {
			case CLOSE -> d > CLOSE_IN ? 1F : 0.2F;
			case HOLD_EDGE -> ready ? d > reach - 0.3 ? 1F : 0F : d < reach ? -0.8F : d > reach + EDGE_OUT ? 1F : 0F;
			case OPEN -> ready ? d > reach - 0.3 ? 1F : 0F : d < reach + OPEN_OUT ? -1F : 0F;
			case MECH -> coded;
		};
	}

	/**
	 * 2.8.15 (BotSettings.dive): in where it is safe, out where it is not. It is safe while it will be able to hit before they
	 * can (mine <= theirs, in ticks), or while their swing still needs more than `lead` ticks: then it goes in, down to where it
	 * wants to hit. Otherwise it leaves their reach until its own swing is ready.
	 */
	static boolean diveIn(int mine, int theirs, int lead) {
		return mine <= 0 || mine <= theirs || theirs > lead;
	}

	static float dive(boolean in, double d, double reach, double strikeAt, double out) {
		if (in) return d > strikeAt - 0.4 ? 1F : 0F;
		return d < reach + out ? -1F : 0F;
	}

	boolean any() {
		return noToward || noAway;
	}

	boolean forbids(int direction) {
		return direction == TOWARD && noToward || direction == AWAY && noAway;
	}

	/** Radial class of an input against the line to the target (tx, tz: target minus bot, horizontal). */
	static int direction(float forward, float side, float yRot, double tx, double tz) {
		double len2 = forward * forward + side * side, tl = Math.sqrt(tx * tx + tz * tz);
		if (len2 < 1e-4 || tl < 1e-3) return NONE;
		double[] w = world(forward, side, yRot);
		double cos = (w[0] * tx + w[1] * tz) / (Math.sqrt(w[0] * w[0] + w[1] * w[1]) * tl);
		return cos > COS ? TOWARD : cos < -COS ? AWAY : TANGENTIAL;
	}

	/** The input's world direction (vanilla Entity#getInputVector, speed 1). */
	static double[] world(float forward, float side, float yRot) {
		double x = side, z = forward, len2 = x * x + z * z;
		if (len2 > 1) {
			double l = Math.sqrt(len2);
			x /= l;
			z /= l;
		}
		float sin = Mth.sin(yRot * Mth.DEG_TO_RAD), cos = Mth.cos(yRot * Mth.DEG_TO_RAD);
		return new double[]{x * cos - z * sin, z * cos + x * sin};
	}

	/**
	 * The input with its radial part taken out (what is left goes sideways around the target), as {forward, side}.
	 * Used for the coded footwork when it points where the intent forbids.
	 */
	static float[] withoutRadial(float forward, float side, float yRot, double tx, double tz) {
		double tl = Math.sqrt(tx * tx + tz * tz);
		if (tl < 1e-3) return new float[]{forward, side};
		double ex = tx / tl, ez = tz / tl;
		// the input in world terms, without normalizing (keeps its size), minus its part along the line
		float sin = Mth.sin(yRot * Mth.DEG_TO_RAD), cos = Mth.cos(yRot * Mth.DEG_TO_RAD);
		double wx = side * cos - forward * sin, wz = forward * cos + side * sin;
		double along = wx * ex + wz * ez;
		wx -= along * ex;
		wz -= along * ez;
		// back to the bot's frame (inverse rotation)
		double x = wx * cos + wz * sin, z = -wx * sin + wz * cos;
		return new float[]{(float) z, (float) x};
	}
}
