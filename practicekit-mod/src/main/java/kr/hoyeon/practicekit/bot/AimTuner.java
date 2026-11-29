package kr.hoyeon.practicekit.bot;

import java.util.Arrays;

/**
 * Keeps the bot's camera close to the kit's players (1.9 video study, KitProfile): it measures its own turning
 * at 20 Hz the way the study measured the videos (BotStats / tools/video-study/study20/profile20.py), and every
 * 5 s of fighting nudges three knobs of BotBrain#aim toward the level's targets:
 *   gain  - how much of the aim error a correction closes per tick (turn speed p90),
 *   dead  - how far the crosshair may drift before it corrects (direction changes per second),
 *   pitch - how eagerly it corrects height (pitch p90).
 * Steps are bounded (at most -20% / +25% per window) and the knobs are bounded, so a short odd fight can't throw it off.
 */
final class AimTuner {
	private static final int WINDOW = 100;   // 5 s of combat ticks
	private final float[] yaw = new float[WINDOW], pitch = new float[WINDOW];
	private int n;
	float gain = 1F, dead = 1F, pitchGain = 1F;
	int windows;

	void reset() {
		n = 0;
		gain = dead = pitchGain = 1F;
		windows = 0;
	}

	/** One combat tick's turn (deg/s). */
	void sample(BotSettings s, float yawSpeed, float pitchSpeed) {
		yaw[n] = yawSpeed;
		pitch[n] = pitchSpeed;
		if (++n < WINDOW) return;
		n = 0;
		windows++;
		if (s.aimTargets == null) return;
		float tP90 = s.aimTargets[0], tDir = s.aimTargets[1], tPitch = s.aimTargets[2];
		float[] a = new float[WINDOW], p = new float[WINDOW];
		for (int i = 0; i < WINDOW; i++) {
			a[i] = Math.abs(yaw[i]);
			p[i] = Math.abs(pitch[i]);
		}
		int changes = 0;
		float last = 0;
		for (float v : yaw) {
			if (Math.abs(v) <= 15) continue;
			float sg = Math.signum(v);
			if (last != 0 && sg != last) changes++;
			last = sg;
		}
		Arrays.sort(a);
		Arrays.sort(p);
		float p90 = a[(int) (WINDOW * 0.9)], pp90 = p[(int) (WINDOW * 0.9)], dir = changes / (WINDOW / 20F);
		// a window with the target standing still says nothing about the aim: skip it
		if (p90 < 3F) return;
		gain = clamp(gain * step(tP90 / p90), 0.2F, 1.8F);
		pitchGain = clamp(pitchGain * step(Math.max(1F, tPitch) / Math.max(1F, pp90)), 0.2F, 2.0F);
		// more direction changes than the players -> a wider deadzone (fewer small corrections), and back
		dead = clamp(dead / step(tDir / Math.max(0.2F, dir)), 0.4F, 2.5F);
	}

	/** Multiplicative step toward a ratio, at most -20% / +25% a window. */
	private static float step(float ratio) {
		if (!Float.isFinite(ratio) || ratio <= 0) return 1F;
		return clamp((float) Math.pow(ratio, 0.5), 0.8F, 1.25F);
	}

	private static float clamp(float v, float lo, float hi) {
		return Math.max(lo, Math.min(hi, v));
	}
}
