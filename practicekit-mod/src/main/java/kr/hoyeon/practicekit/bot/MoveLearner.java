package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Learned footwork (1.13): a small model of close-range movement, learned two ways at once and saved with the world
 * (practicekit/movement.txt), one per fighting style.
 * <ol>
 *   <li><b>Watching the player</b> (imitation): every tick in a close fight, the player's own movement is read in
 *   their frame (toward the bot = forward, sideways = strafe) and counted under the situation they are in - the
 *   distance, whether their swing is ready, whether the bot's is. That gives a prior: what a human does here.</li>
 *   <li><b>Trying it</b> (Q-learning): every 6 ticks the bot picks a footwork option for the same situation from
 *   its own side; the reward is damage dealt minus damage taken until the next pick.</li>
 * </ol>
 * The pick is a softmax over the learned value plus the log of the human prior, so with little experience it moves
 * like the player it watched, and with more it keeps what pays. The coded techniques (S-tap, spacing, crits, counter
 * strafe, the stance Learner) stay in charge; this only fills the plain strafing moments (BotBrain#melee).
 * <p>
 * 1.14, feedback: a fresh bot moves exactly as before (the coded footwork of 1.13); only after it has watched the
 * player for a while (30 s of close fighting) does what it saw start to feed back, growing with what it watched:
 * the player's own rhythm (how often they turn their strafe around, how often they just stand) retunes the coded
 * strafing (see feedback), and the learned picks take a growing share of the plain moments.
 */
public final class MoveLearner {
	/** Footwork options: forward and sideways input held for one decision. */
	static final float[][] MOVES = {
		{1F, 0F}, {-1F, 0F}, {0F, -1F}, {0F, 1F}, {1F, -1F}, {1F, 1F}, {-1F, -1F}, {-1F, 1F}, {0F, 0F}};
	static final String[] NAMES = {"in", "out", "left", "right", "in_left", "in_right", "out_left", "out_right", "still"};
	static final int ACTIONS = MOVES.length;
	static final int STATES = 4 * 2 * 2;
	static final int DECIDE_EVERY = 6;
	private static final float ALPHA = 0.12F, GAMMA = 0.6F;

	private static final Map<String, float[][]> Q = new TreeMap<>();
	private static final Map<String, float[][]> PRIOR = new TreeMap<>();
	private static final Map<String, long[]> COUNTS = new TreeMap<>(); // [0] watched ticks, [1] own decisions
	/** Per style: [0] lateral samples, [1] strafe turn-arounds, [2] still ticks (the player's rhythm, 1.14). */
	private static final Map<String, long[]> RHYTHM = new TreeMap<>();
	private static final Map<java.util.UUID, Integer> LAST_SIDE = new java.util.HashMap<>();
	/** Close-fight ticks to watch before any of it feeds back (30 s). */
	static final int WARMUP = 600;
	private static boolean dirty;
	private static Path file;

	private MoveLearner() {
	}

	static int state(double reach, boolean selfReady, boolean otherReady) {
		int d = reach < 2.2 ? 0 : reach < 3.0 ? 1 : reach < 3.8 ? 2 : 3;
		return (d * 2 + (selfReady ? 1 : 0)) * 2 + (otherReady ? 1 : 0);
	}

	private static float[][] q(String style) {
		return Q.computeIfAbsent(style, k -> new float[STATES][ACTIONS]);
	}

	private static float[][] prior(String style) {
		return PRIOR.computeIfAbsent(style, k -> new float[STATES][ACTIONS]);
	}

	private static long[] counts(String style) {
		return COUNTS.computeIfAbsent(style, k -> new long[2]);
	}

	/** How much it has learned for this style: 0 (nothing, or still warming up) to 1 (plenty watched and tried). */
	static synchronized float confidence(String style) {
		long[] c = COUNTS.get(style); // 2.6.5: reading creates nothing
		if (c == null) return 0F;
		if (c[0] < WARMUP) return 0F;
		return (float) Math.min(1.0, (c[0] - WARMUP) / 3000.0 + c[1] / 1500.0);
	}

	/**
	 * The player's rhythm to feed back into the coded strafing: {weight 0..1, ticks between strafe turn-arounds,
	 * share of time standing still}. Weight 0 (play exactly as coded) until the warm-up is watched.
	 */
	static synchronized float[] feedback(String style) {
		long[] r = RHYTHM.get(style);
		float w = Math.min(0.8F, confidence(style));
		if (r == null || r[0] < 200 || w <= 0F) return new float[]{0F, 0F, 0F};
		float run = r[1] > 0 ? (float) r[0] / r[1] : 40F;
		return new float[]{w, Math.max(4F, Math.min(60F, run)), Math.max(0F, Math.min(0.5F, (float) r[2] / r[0]))};
	}

	/** 2.6.5 measurement: what watch() did with a tick. */
	static final int WATCH_SAMPLE = 0, WATCH_FROZEN = 1, WATCH_FAR = 2, WATCH_NO_DIRECTION = 3;

	/**
	 * One tick of watching the player (their frame: toward the bot is forward).
	 * @return WATCH_SAMPLE when the tick was added to the prior, else why not (2.6.5, for the measurement counters)
	 */
	static synchronized int watch(String style, Player p, Mannequin bot, double reach, boolean playerReady, boolean botReady) {
		if (Learner.frozen) return WATCH_FROZEN; // 2.6.4 measurement runs: the model stays as it is
		Vec3 v = p.getKnownMovement();
		Vec3 to = bot.position().subtract(p.position());
		Vec3 fwd = new Vec3(to.x, 0, to.z);
		if (fwd.lengthSqr() < 1e-4 || reach > 5) return reach > 5 ? WATCH_FAR : WATCH_NO_DIRECTION;
		fwd = fwd.normalize();
		Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
		double f = v.dot(fwd) / 0.2, sd = v.dot(right) / 0.2;
		int fi = f > 0.3 ? 1 : f < -0.3 ? -1 : 0, si = sd > 0.3 ? 1 : sd < -0.3 ? -1 : 0;
		int a = 8;
		for (int i = 0; i < ACTIONS; i++) if (MOVES[i][0] == fi && MOVES[i][1] == si) a = i;
		prior(style)[state(reach, playerReady, botReady)][a] += 1F;
		counts(style)[0]++;
		// rhythm: strafe turn-arounds and standing still
		long[] r = RHYTHM.computeIfAbsent(style, k -> new long[3]);
		r[0]++;
		if (si == 0 && fi == 0) r[2]++;
		if (si != 0) {
			Integer last = LAST_SIDE.put(p.getUUID(), si);
			if (last != null && last != si) r[1]++;
		}
		dirty = true;
		return WATCH_SAMPLE;
	}

	/** Picks the footwork for this situation: softmax over value + log human prior; lower levels pick looser. */
	static synchronized int choose(String style, int state, BotSettings s) {
		// 2.6.5: a style without tables reads zeros (same pick) instead of creating them
		float[][] qt = Q.get(style), pt = PRIOR.get(style);
		float[] qq = qt == null ? new float[ACTIONS] : qt[state], pr = pt == null ? new float[ACTIONS] : pt[state];
		float total = 0;
		for (float v : pr) total += v;
		float temp = 0.35F + 0.9F * (1F - BotSettings.skill(s.power()));
		double[] w = new double[ACTIONS];
		double sum = 0;
		for (int a = 0; a < ACTIONS; a++) {
			double p = (pr[a] + 1.0) / (total + ACTIONS); // smoothed share of what the player did here
			w[a] = Math.exp(qq[a] / temp + Math.log(p));
			sum += w[a];
		}
		double r = ThreadLocalRandom.current().nextDouble() * sum;
		for (int a = 0; a < ACTIONS; a++) {
			r -= w[a];
			if (r <= 0) return a;
		}
		return ACTIONS - 1;
	}

	/** @return whether the table changed (false while frozen). */
	static synchronized boolean update(String style, int state, int action, float reward, int next) {
		if (Learner.frozen) return false; // 2.6.4 measurement runs: the model stays as it is
		float[][] qq = q(style);
		float maxNext = qq[next][0];
		for (int a = 1; a < ACTIONS; a++) maxNext = Math.max(maxNext, qq[next][a]);
		qq[state][action] += ALPHA * (reward + GAMMA * maxNext - qq[state][action]);
		counts(style)[1]++;
		dirty = true;
		return true;
	}

	// ------------------------------------------------------------------ persistence (with Learner's)

	public static synchronized void load(MinecraftServer server) {
		Q.clear();
		PRIOR.clear();
		COUNTS.clear();
		RHYTHM.clear();
		dirty = false;
		file = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("movement.txt");
		if (!Files.isRegularFile(file)) return;
		try {
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				String[] p = line.trim().split("\\s+");
				if (p.length < 3 || p[0].startsWith("#")) continue;
				String style = p[0];
				if (p[1].equals("r") && p.length >= 5) {
					RHYTHM.put(style, new long[]{Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4])});
					continue;
				}
				if (p[1].equals("n")) {
					counts(style)[0] = Long.parseLong(p[2]);
					if (p.length > 3) counts(style)[1] = Long.parseLong(p[3]);
					continue;
				}
				int st = Integer.parseInt(p[2]);
				if (st < 0 || st >= STATES || p.length < 3 + ACTIONS) continue;
				float[] row = (p[1].equals("q") ? q(style) : prior(style))[st];
				for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[3 + a]);
			}
		} catch (IOException | RuntimeException e) {
			Q.clear();
			PRIOR.clear();
			COUNTS.clear();
		}
	}

	public static synchronized void save() {
		if (!dirty || file == null) return;
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned footwork: style q|p state " + String.join(" ", NAMES) + " / style n watched decided");
		for (String style : COUNTS.keySet()) {
			long[] c = counts(style);
			lines.add(style + " n " + c[0] + " " + c[1]);
			long[] r = RHYTHM.get(style);
			if (r != null) lines.add(style + " r " + r[0] + " " + r[1] + " " + r[2]);
			for (String kind : new String[]{"q", "p"}) {
				float[][] t = kind.equals("q") ? q(style) : prior(style);
				for (int st = 0; st < STATES; st++) {
					boolean any = false;
					for (float v : t[st]) any |= v != 0F;
					if (!any) continue;
					StringBuilder b = new StringBuilder(style).append(' ').append(kind).append(' ').append(st);
					for (float v : t[st]) b.append(' ').append(String.format(Locale.ROOT, "%.4f", v));
					lines.add(b.toString());
				}
			}
		}
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, lines, StandardCharsets.UTF_8);
			dirty = false;
		} catch (IOException ignored) {
		}
	}

	/** 2.6.4: the learned footwork as it is in memory now, in the file's format (for model snapshots). */
	static synchronized List<String> modelLines() {
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned footwork: style q|p state " + String.join(" ", NAMES) + " / style n watched decided");
		for (String style : COUNTS.keySet()) {
			long[] c = counts(style);
			lines.add(style + " n " + c[0] + " " + c[1]);
			long[] r = RHYTHM.get(style);
			if (r != null) lines.add(style + " r " + r[0] + " " + r[1] + " " + r[2]);
			for (String kind : new String[]{"q", "p"}) {
				float[][] t = kind.equals("q") ? Q.get(style) : PRIOR.get(style);
				if (t == null) continue;
				for (int st = 0; st < STATES; st++) {
					boolean any = false;
					for (float v : t[st]) any |= v != 0F;
					if (!any) continue;
					StringBuilder b = new StringBuilder(style).append(' ').append(kind).append(' ').append(st);
					for (float v : t[st]) b.append(' ').append(String.format(Locale.ROOT, "%.6f", v));
					lines.add(b.toString());
				}
			}
		}
		return lines;
	}

	public static synchronized void reset(String style) {
		if (style == null) RHYTHM.clear();
		else RHYTHM.remove(style);
		if (style == null) {
			Q.clear();
			PRIOR.clear();
			COUNTS.clear();
		} else {
			Q.remove(style);
			PRIOR.remove(style);
			COUNTS.remove(style);
		}
		dirty = true;
		save();
	}

	/** One line per style: ticks watched, own decisions, and what the player does most at mid range. */
	public static synchronized List<String> stats() {
		List<String> out = new ArrayList<>();
		for (String style : COUNTS.keySet()) {
			long[] c = counts(style);
			float[] mid = new float[ACTIONS];
			for (int st = 0; st < STATES; st++) for (int a = 0; a < ACTIONS; a++) mid[a] += prior(style)[st][a];
			int top = 0;
			for (int a = 1; a < ACTIONS; a++) if (mid[a] > mid[top]) top = a;
			float[] fb = feedback(style);
			out.add(style + " footwork: watched " + c[0] + " ticks, tried " + c[1] + ", player mostly " + NAMES[top]
				+ String.format(Locale.ROOT, " (%.0f%%)", 100 * mid[top] / Math.max(1F, sum(mid)))
				+ (fb[0] > 0 ? String.format(Locale.ROOT, ", feedback %.0f%%: turns every %.0f ticks, still %.0f%%", 100 * fb[0], fb[1], 100 * fb[2])
					: c[0] < WARMUP ? ", watching (" + c[0] + "/" + WARMUP + ")" : ""));
		}
		return out;
	}

	private static float sum(float[] v) {
		float s = 0;
		for (float x : v) s += x;
		return s;
	}

	/** Per-bot bookkeeping of the footwork decision in progress. */
	static final class Episode {
		int state = -1, action = -1, timer;
		float targetHp, selfHp;

		void reset() {
			state = -1;
			action = -1;
			timer = 0;
		}
	}
}
