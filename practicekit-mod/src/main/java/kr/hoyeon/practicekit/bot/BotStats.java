package kr.hoyeon.practicekit.bot;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Per-bot counters of what it actually did (swings, crits, W-taps, crystals, ...). Shown by
 * /practicebot stats and used to compare the bots' play with the techniques described in PvP guides.
 */
public final class BotStats {
	private final Map<String, Double> values = new LinkedHashMap<>();
	private long startTick = -1;
	/** Camera yaw speed per combat tick (deg/s), measured like the 1.6 YouTube study (same metrics, 20 Hz). */
	private final float[] yaw = new float[6000];
	private int yawN;

	/** Camera pitch speed per combat tick (deg/s), for the 1.9 study's vertical metrics. */
	private final float[] pitch = new float[6000];
	private int pitchN;

	void pitch(float degPerSec) {
		if (pitchN < pitch.length) pitch[pitchN++] = degPerSec;
	}

	void yaw(float degPerSec) {
		if (yawN < yaw.length) yaw[yawN++] = degPerSec;
	}

	public void inc(String key) {
		add(key, 1);
	}

	public void add(String key, double v) {
		values.merge(key, v, Double::sum);
	}

	public double get(String key) {
		return values.getOrDefault(key, 0.0);
	}

	void markStart(long gameTime) {
		if (startTick < 0) startTick = gameTime;
	}

	public void reset() {
		values.clear();
		startTick = -1;
		yawN = 0;
		pitchN = 0;
	}

	/** Seconds of fighting since the first combat tick. */
	public double seconds(long gameTime) {
		return startTick < 0 ? 0 : (gameTime - startTick) / 20.0;
	}

	public String summary(long gameTime) {
		StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "%.0fs", seconds(gameTime)));
		double hits = get("hit");
		if (hits > 0) {
			b.append(String.format(Locale.ROOT, " | 명중 %d/%d, 충전≥84.8%% %.0f%%, 크리 %.0f%%, 스프린트타 %.0f%%, 평균거리 %.2f",
				(int) hits, (int) get("swing"), 100 * get("hit_charged") / hits, 100 * get("crit") / hits,
				100 * get("sprint_hit") / hits, get("hit_dist") / hits));
		}
		double taken = get("taken");
		if (taken > 0) b.append(String.format(Locale.ROOT, " | 피격 %d, 점프리셋 %.0f%%", (int) taken, 100 * get("jump_reset") / taken));
		if (yawN >= 100) b.append(" | ").append(turnSummary());
		for (Map.Entry<String, Double> e : values.entrySet()) {
			String k = e.getKey();
			if (k.equals("hit") || k.equals("swing") || k.equals("hit_charged") || k.equals("crit") || k.equals("sprint_hit")
				|| k.equals("hit_dist") || k.equals("taken") || k.equals("jump_reset")) continue;
			b.append(' ').append(k).append('=').append(e.getValue() % 1 == 0 ? String.valueOf(e.getValue().intValue())
				: String.format(Locale.ROOT, "%.1f", e.getValue()));
		}
		return b.toString();
	}

	/** Turn speed percentiles, flicks (>300 deg/s) per minute, share of flicks corrected back within 3 samples,
	 * jitter while aiming slowly, and direction changes per second; the same rules as tools/analyze.py. */
	String turnSummary() {
		float[] a = new float[yawN];
		for (int i = 0; i < yawN; i++) a[i] = Math.abs(yaw[i]);
		java.util.Arrays.sort(a);
		int flicks = 0, overs = 0;
		for (int i = 1; i < yawN - 3; i++) {
			if (Math.abs(yaw[i]) > 300 && Math.abs(yaw[i - 1]) <= 300) {
				flicks++;
				float s = Math.signum(yaw[i]);
				for (int j = i + 1; j <= i + 3; j++) {
					if (Math.signum(yaw[j]) == -s && Math.abs(yaw[j]) > 20) {
						overs++;
						break;
					}
				}
				i += 3;
			}
		}
		double sum = 0, sum2 = 0;
		int n = 0;
		for (int i = 1; i < yawN; i++) {
			if (Math.abs(yaw[i]) < 60 && Math.abs(yaw[i - 1]) < 60) {
				double d = yaw[i] - yaw[i - 1];
				sum += d;
				sum2 += d * d;
				n++;
			}
		}
		double tremor = n > 10 ? Math.sqrt(Math.max(0, sum2 / n - (sum / n) * (sum / n))) : 0;
		int changes = 0;
		float last = 0;
		for (int i = 0; i < yawN; i++) {
			if (Math.abs(yaw[i]) <= 15) continue;
			float sg = Math.signum(yaw[i]);
			if (last != 0 && sg != last) changes++;
			last = sg;
		}
		double secs = yawN / 20.0;
		String turn = String.format(Locale.ROOT, "회전 p50 %.1f p90 %.1f p99 %.1f°/s, 플릭 %.1f/분, 되돌림 %.2f, 떨림 %.1f, 방향전환 %.2f/s",
			a[yawN / 2], a[(int) (yawN * 0.9)], a[Math.min(yawN - 1, (int) (yawN * 0.99))], flicks / secs * 60,
			flicks > 0 ? (double) overs / flicks : 0.0, tremor, changes / secs);
		if (pitchN < 100) return turn;
		// vertical: pitch speed p90 and pitch flicks (>150 deg/s) per minute, the same rules as the 1.9 analyzer
		float[] p = new float[pitchN];
		for (int i = 0; i < pitchN; i++) p[i] = Math.abs(pitch[i]);
		int pflicks = 0;
		for (int i = 1; i < pitchN; i++) {
			if (p[i] > 150 && p[i - 1] <= 150) {
				pflicks++;
				i += 3;
			}
		}
		java.util.Arrays.sort(p);
		return turn + String.format(Locale.ROOT, ", 세로 p90 %.1f°/s, 세로 플릭 %.1f/분", p[(int) (pitchN * 0.9)], pflicks / (pitchN / 20.0) * 60);
	}
}
