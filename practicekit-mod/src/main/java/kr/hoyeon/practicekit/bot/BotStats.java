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
		for (Map.Entry<String, Double> e : values.entrySet()) {
			String k = e.getKey();
			if (k.equals("hit") || k.equals("swing") || k.equals("hit_charged") || k.equals("crit") || k.equals("sprint_hit")
				|| k.equals("hit_dist") || k.equals("taken") || k.equals("jump_reset")) continue;
			b.append(' ').append(k).append('=').append(e.getValue() % 1 == 0 ? String.valueOf(e.getValue().intValue())
				: String.format(Locale.ROOT, "%.1f", e.getValue()));
		}
		return b.toString();
	}
}
