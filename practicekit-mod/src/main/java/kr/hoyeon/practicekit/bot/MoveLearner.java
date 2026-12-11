package kr.hoyeon.practicekit.bot;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * Learned footwork (1.13): a small model of close-range movement, learned two ways at once and saved with the world
 * (practicekit/movement.txt), one per fighting style.
 * <ol>
 *   <li><b>Watching the player</b> (imitation, see HumanWatch): the player's own movement up close, read in their
 *   frame (toward the bot = forward, sideways = strafe) and counted under the situation they are in - the distance,
 *   whether their swing is ready, whether the bot's is - and (2.7.0) the intent their movement showed over that
 *   moment. That gives a prior: what a human does here.</li>
 *   <li><b>Trying it</b> (Q-learning): every 6 ticks the bot picks a footwork option for the same situation from
 *   its own side; 2.8.0: paid by the common reward over the ticks the pick was actually applied (SMDP, see
 *   OptionClock).</li>
 * </ol>
 * The pick is a softmax over the learned value plus the log of the human prior, so with little experience it moves
 * like the player it watched, and with more it keeps what pays. The coded techniques (S-tap, spacing, crits, counter
 * strafe) stay in charge; this only fills the plain strafing moments (BotBrain#melee).
 * <p>
 * 2.7.0: the state includes the Learner's intent (16 situations x 4 intents = 64), and only footwork the intent
 * allows is picked: an option whose radial direction the intent forbids (IntentMask) is left out of the softmax and
 * the rest renormalized. "still" is never forbidden, so a pick always exists; if none did, the coded footwork would
 * be used (counted). Circling is footwork now (left/right), no longer a Learner choice. Tables under
 * "footwork-v2:&lt;style&gt;"; the 16-state tables of earlier versions stay in the file unchanged and unused.
 * 2.8.1: "footwork-v3:&lt;style&gt;", the SMDP values from zero; the human prior carried over (see migrate).
 * <p>
 * 1.14, feedback: a fresh bot moves exactly as before (the coded footwork); only after it has watched the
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
	static final String NS = "footwork-v3:";
	/** 2.8.1: the 2.7.x/2.8.0 tables: only their human part (prior, watched ticks, rhythm) is carried over, once. */
	static final String OLD_NS = "footwork-v2:";
	static final int SITUATIONS = 4 * 2 * 2;
	static final int STATES = SITUATIONS * Learner.ACTIONS;
	static final int DECIDE_EVERY = 6;
	private static final float ALPHA = 0.12F; // 2.8.0: gamma 0.6 per 6 executed ticks (OptionClock)

	/** All keyed by NS + style. */
	private static final Map<String, float[][]> Q = new TreeMap<>();
	private static final Map<String, float[][]> PRIOR = new TreeMap<>();
	private static final Map<String, long[]> COUNTS = new TreeMap<>(); // [0] watched ticks, [1] own decisions
	/** Per style: [0] lateral samples, [1] strafe turn-arounds, [2] still ticks (the player's rhythm, 1.14). */
	private static final Map<String, long[]> RHYTHM = new TreeMap<>();
	private static final Map<java.util.UUID, Integer> LAST_SIDE = new java.util.HashMap<>();
	/** Lines of earlier versions' tables, written back unchanged. */
	private static final List<String> LEGACY = new ArrayList<>();
	/** 2.8.1: NS + style -> what was carried over from OLD_NS (saved as "key m ...", so it never runs twice). */
	private static final Map<String, String> MIGRATED = new TreeMap<>();
	/** Close-fight ticks to watch before any of it feeds back (30 s). */
	static final int WARMUP = 600;
	private static boolean dirty;
	private static Path file;

	private MoveLearner() {
	}

	/** The close-range situation (16): distance band x own swing ready x the other's swing ready. */
	static int situation(double reach, boolean selfReady, boolean otherReady) {
		int d = reach < 2.2 ? 0 : reach < 3.0 ? 1 : reach < 3.8 ? 2 : 3;
		return (d * 2 + (selfReady ? 1 : 0)) * 2 + (otherReady ? 1 : 0);
	}

	/** 2.7.0: the situation under an intent (64 states). */
	static int state(int situation, Learner.Intent intent) {
		return situation * Learner.ACTIONS + intent.ordinal();
	}

	private static float[][] q(String style) {
		return Q.computeIfAbsent(NS + style, k -> new float[STATES][ACTIONS]);
	}

	private static float[][] prior(String style) {
		return PRIOR.computeIfAbsent(NS + style, k -> new float[STATES][ACTIONS]);
	}

	private static long[] counts(String style) {
		return COUNTS.computeIfAbsent(NS + style, k -> new long[2]);
	}

	/**
	 * 2.7.1: how much the player has been watched for this style: 0 until the warm-up (30 s of close fighting) is
	 * watched, then up to 1. Drives the coded strafing feedback and part of the share of learned picks.
	 */
	static synchronized float humanConfidence(String style) {
		long[] c = COUNTS.get(NS + style); // reading creates nothing
		if (c == null || c[0] < WARMUP) return 0F;
		return (float) Math.min(1.0, (c[0] - WARMUP) / 3000.0);
	}

	/** 2.7.1: how much it has tried its own footwork for this style (own decisions): 0 to 1. */
	static synchronized float selfConfidence(String style) {
		long[] c = COUNTS.get(NS + style);
		return c == null ? 0F : (float) Math.min(1.0, c[1] / 1500.0);
	}

	/** 2.7.1: how strongly the human prior weighs in the pick: grows with what was watched, 1 from the warm-up on. */
	static synchronized float priorWeight(String style) {
		long[] c = COUNTS.get(NS + style);
		return c == null ? 0F : (float) Math.min(1.0, c[0] / (double) WARMUP);
	}

	/**
	 * 2.7.1: the share of plain moments the learned footwork takes. Apart from the human prior: even a style never
	 * watched (bot against bot) tries its own footwork a little (10%), so it can learn by itself; up to 70% with
	 * plenty tried (25%) and watched (35%). Before, nothing at all until the warm-up was watched.
	 */
	static float share(float human, float self) {
		return 0.10F + 0.25F * self + 0.35F * human;
	}

	/**
	 * The player's rhythm to feed back into the coded strafing: {weight 0..1, ticks between strafe turn-arounds,
	 * share of time standing still}. Weight 0 (play exactly as coded) until the warm-up is watched.
	 */
	static synchronized float[] feedback(String style) {
		long[] r = RHYTHM.get(NS + style);
		float w = Math.min(0.8F, humanConfidence(style)); // 2.7.1: the human part only (it is the player's rhythm)
		if (r == null || r[0] < 200 || w <= 0F) return new float[]{0F, 0F, 0F};
		float run = r[1] > 0 ? (float) r[0] / r[1] : 40F;
		return new float[]{w, Math.max(4F, Math.min(60F, run)), Math.max(0F, Math.min(0.5F, (float) r[2] / r[0]))};
	}

	/** The footwork option a player's movement in their own frame comes closest to (fi, si: -1, 0, 1). */
	static int moveOf(int fi, int si) {
		for (int i = 0; i < ACTIONS; i++) if (MOVES[i][0] == fi && MOVES[i][1] == si) return i;
		return ACTIONS - 1;
	}

	/**
	 * 2.7.0: one watched window of the player (HumanWatch), labelled with the intent its movement showed: every valid
	 * tick of it goes into the prior of its situation under that intent, and into the rhythm. Nothing while frozen.
	 * @return whether the model changed
	 */
	static synchronized boolean addWatched(String style, java.util.UUID player, int[] situations, int[] moves, int[] sides, int n,
		Learner.Intent intent) {
		if (Learner.frozen) return false;
		float[][] pr = prior(style);
		long[] r = RHYTHM.computeIfAbsent(NS + style, k -> new long[3]);
		for (int i = 0; i < n; i++) {
			pr[state(situations[i], intent)][moves[i]] += 1F;
			r[0]++;
			if (moves[i] == ACTIONS - 1) r[2]++;
			int si = sides[i];
			if (si != 0) {
				Integer last = LAST_SIDE.put(player, si);
				if (last != null && last != si) r[1]++;
			}
		}
		counts(style)[0] += n;
		dirty = true;
		return true;
	}

	/**
	 * Picks the footwork for this state among the allowed options: softmax over value + log human prior, the
	 * forbidden options left out and the rest renormalized; lower levels pick looser. -1 when nothing is allowed.
	 */
	/**
	 * 2.8.8, measurement only (no RNG drawn, nothing changed): for one footwork decision, {q, the smoothed human prior
	 * share, pi with Q (what choose() draws from), pi with Q = 0 (the same prior and temperature)}; pi entries of
	 * actions the mask forbids are 0. Null when nothing is allowed.
	 */
	static synchronized double[][] explain(String style, int state, BotSettings s, boolean[] allowed) {
		float[][] qt = Q.get(NS + style), pt = PRIOR.get(NS + style);
		float[] qq = qt == null ? new float[ACTIONS] : qt[state], pr = pt == null ? new float[ACTIONS] : pt[state];
		float total = 0;
		for (float v : pr) total += v;
		float temp = 0.35F + 0.9F * (1F - BotSettings.skill(s.power()));
		float lambda = priorWeight(style);
		double[] q = new double[ACTIONS], p = new double[ACTIONS], wq = new double[ACTIONS], w0 = new double[ACTIONS];
		double sq = 0, s0 = 0;
		for (int a = 0; a < ACTIONS; a++) {
			q[a] = qq[a];
			p[a] = (pr[a] + 1.0) / (total + ACTIONS);
			if (!allowed[a]) continue;
			wq[a] = Math.exp(qq[a] / temp + lambda * Math.log(p[a]));
			w0[a] = Math.exp(lambda * Math.log(p[a]));
			sq += wq[a];
			s0 += w0[a];
		}
		if (sq <= 0 || s0 <= 0) return null;
		for (int a = 0; a < ACTIONS; a++) {
			wq[a] /= sq;
			w0[a] /= s0;
		}
		return new double[][]{q, p, wq, w0};
	}

	static synchronized int choose(String style, int state, BotSettings s, boolean[] allowed, SplittableRandom rng) {
		float[][] qt = Q.get(NS + style), pt = PRIOR.get(NS + style);
		float[] qq = qt == null ? new float[ACTIONS] : qt[state], pr = pt == null ? new float[ACTIONS] : pt[state];
		float total = 0;
		for (float v : pr) total += v;
		float temp = 0.35F + 0.9F * (1F - BotSettings.skill(s.power()));
		float lambda = priorWeight(style); // 2.7.1: the human prior's weight, apart from the share of picks
		double[] w = new double[ACTIONS];
		double sum = 0;
		for (int a = 0; a < ACTIONS; a++) {
			if (!allowed[a]) continue;
			double p = (pr[a] + 1.0) / (total + ACTIONS); // smoothed share of what the player did here
			w[a] = Math.exp(qq[a] / temp + lambda * Math.log(p));
			sum += w[a];
		}
		if (sum <= 0) return -1;
		double r = rng.nextDouble() * sum;
		int last = -1;
		for (int a = 0; a < ACTIONS; a++) {
			if (!allowed[a]) continue;
			last = a;
			r -= w[a];
			if (r <= 0) return a;
		}
		return last;
	}

	/**
	 * 2.7.1: the bootstrap max is taken over the options allowed in the next state only (its intent's mask), so
	 * values of footwork that can't be picked there don't leak in. allowedNext null: the option ended without a next
	 * state (the target changed): no bootstrap. 2.8.0, SMDP: reward = the option's return over its executed ticks,
	 * discount = 0.6^(k/6) after k executed ticks (OptionClock); never called for an option with no executed tick.
	 * @return whether the table changed (false while frozen)
	 */
	static synchronized boolean update(String style, int state, int action, float reward, float discount, int next, boolean[] allowedNext) {
		if (Learner.frozen) return false; // 2.6.4 measurement runs: the model stays as it is
		float[][] qq = q(style);
		float maxNext = 0F;
		if (allowedNext != null) {
			boolean any = false;
			for (int a = 0; a < ACTIONS; a++) {
				if (!allowedNext[a]) continue;
				maxNext = any ? Math.max(maxNext, qq[next][a]) : qq[next][a];
				any = true;
			}
		}
		qq[state][action] += ALPHA * (reward + discount * maxNext - qq[state][action]);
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
		LEGACY.clear();
		MIGRATED.clear();
		dirty = false;
		file = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("movement.txt");
		if (!Files.isRegularFile(file)) return;
		try {
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				String[] p = line.trim().split("\\s+");
				if (p.length < 3 || p[0].startsWith("#")) continue;
				String key = p[0];
				if (!key.startsWith(NS)) {
					LEGACY.add(line.trim()); // a table of an earlier version: kept as it is
					continue;
				}
				if (p[1].equals("m")) {
					MIGRATED.put(key, String.join(" ", java.util.Arrays.copyOfRange(p, 2, p.length)));
					continue;
				}
				if (p[1].equals("r") && p.length >= 5) {
					RHYTHM.put(key, new long[]{Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4])});
					continue;
				}
				if (p[1].equals("n")) {
					long[] c = COUNTS.computeIfAbsent(key, k -> new long[2]);
					c[0] = Long.parseLong(p[2]);
					if (p.length > 3) c[1] = Long.parseLong(p[3]);
					continue;
				}
				int st = Integer.parseInt(p[2]);
				if (st < 0 || st >= STATES || p.length < 3 + ACTIONS) continue;
				float[] row = (p[1].equals("q") ? Q : PRIOR).computeIfAbsent(key, k -> new float[STATES][ACTIONS])[st];
				for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[3 + a]);
			}
		} catch (IOException | RuntimeException e) {
			Q.clear();
			PRIOR.clear();
			COUNTS.clear();
		}
		migrate();
	}

	/**
	 * 2.8.1: the footwork values were learned with another reward (clamped damage trade, a discount per decision) and
	 * mean something else than the SMDP returns: footwork-v3 starts its Q from zero. What it watched of the player is
	 * still good and carried over from footwork-v2 once per style: the prior (p), the watched ticks (n[0]) and the
	 * rhythm (r); its own decisions (n[1]) start at 0 and q is left behind. The old lines stay in the file unchanged.
	 * The carried prior predates 2.8.0, so samples from the bot's weapon-swap ticks (a readiness from before the swap)
	 * are in it; the marker line says so.
	 */
	private static void migrate() {
		Map<String, float[][]> oldP = new TreeMap<>();
		Map<String, long[]> oldN = new TreeMap<>(), oldR = new TreeMap<>();
		for (String line : LEGACY) {
			String[] p = line.split("\\s+");
			if (p.length < 3 || !p[0].startsWith(OLD_NS)) continue;
			try {
				String style = p[0].substring(OLD_NS.length());
				switch (p[1]) {
					case "n" -> oldN.put(style, new long[]{Long.parseLong(p[2]), p.length > 3 ? Long.parseLong(p[3]) : 0});
					case "r" -> {
						if (p.length >= 5) oldR.put(style, new long[]{Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4])});
					}
					case "p" -> {
						int st = Integer.parseInt(p[2]);
						if (st >= 0 && st < STATES && p.length >= 3 + ACTIONS) {
							float[] row = oldP.computeIfAbsent(style, k -> new float[STATES][ACTIONS])[st];
							for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[3 + a]);
						}
					}
					default -> {
					}
				}
			} catch (RuntimeException ignored) {
				// a broken old line is just not carried over
			}
		}
		java.util.Set<String> styles = new java.util.TreeSet<>(oldP.keySet());
		styles.addAll(oldN.keySet());
		styles.addAll(oldR.keySet());
		for (String style : styles) {
			String key = NS + style;
			if (MIGRATED.containsKey(key)) continue; // done before
			if (Q.containsKey(key) || PRIOR.containsKey(key) || COUNTS.containsKey(key) || RHYTHM.containsKey(key)) {
				MIGRATED.put(key, "skipped footwork-v2: footwork-v3 data already present");
				dirty = true;
				continue;
			}
			if (oldP.containsKey(style)) PRIOR.put(key, oldP.get(style));
			long[] n = oldN.get(style);
			COUNTS.put(key, new long[]{n == null ? 0 : n[0], 0});
			if (oldR.containsKey(style)) RHYTHM.put(key, oldR.get(style));
			MIGRATED.put(key, "from footwork-v2 (p, n_watched " + (n == null ? 0 : n[0]) + ", r; q not carried, n_decided reset 0)"
				+ " pre-2.8.0 prior: weapon-swap tick samples not filtered");
			dirty = true;
		}
	}

	/** 2.8.1: NS + style -> the carry-over marker. */
	static synchronized Map<String, String> migrations() {
		return new TreeMap<>(MIGRATED);
	}

	private static List<String> lines() {
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned footwork (" + NS + "style, state = situation x 4 + intent): key q|p state "
			+ String.join(" ", NAMES) + " / key n watched decided / key r samples turns still / key m carried over from footwork-v2 (once);"
			+ " other keys: earlier versions, kept unchanged");
		java.util.Set<String> keys = new java.util.TreeSet<>(COUNTS.keySet());
		keys.addAll(Q.keySet());
		keys.addAll(PRIOR.keySet());
		keys.addAll(RHYTHM.keySet());
		keys.addAll(MIGRATED.keySet());
		for (String key : keys) {
			String m = MIGRATED.get(key);
			if (m != null) lines.add(key + " m " + m);
			long[] c = COUNTS.get(key);
			if (c != null) lines.add(key + " n " + c[0] + " " + c[1]);
			long[] r = RHYTHM.get(key);
			if (r != null) lines.add(key + " r " + r[0] + " " + r[1] + " " + r[2]);
			for (String kind : new String[]{"q", "p"}) {
				float[][] t = kind.equals("q") ? Q.get(key) : PRIOR.get(key);
				if (t == null) continue;
				for (int st = 0; st < STATES; st++) {
					boolean any = false;
					for (float v : t[st]) any |= v != 0F;
					if (!any) continue;
					StringBuilder b = new StringBuilder(key).append(' ').append(kind).append(' ').append(st);
					for (float v : t[st]) b.append(' ').append(Learner.num(v));
					lines.add(b.toString());
				}
			}
		}
		lines.addAll(LEGACY);
		return lines;
	}

	public static synchronized void save() {
		if (Learner.evalModel || !dirty || file == null) return; // 2.8.3: never an evaluation model
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, lines(), StandardCharsets.UTF_8);
			dirty = false;
		} catch (IOException ignored) {
		}
	}

	/** 2.6.4: the learned footwork as it is in memory now, in the file's format (for model snapshots). */
	static synchronized List<String> modelLines() {
		return lines();
	}

	/** 2.8.5, evaluation: footwork Q 0 only (counts, prior and rhythm stay). */
	static synchronized void evalZeroQ() {
		Q.clear();
	}

	/** 2.8.3, evaluation: footwork Q 0 and own decisions 0; the human prior, watched ticks and rhythm stay. */
	static synchronized void evalZero() {
		Q.clear();
		for (long[] c : COUNTS.values()) c[1] = 0;
	}

	/** 2.8.3, evaluation: the current footwork tables of a model snapshot (q, p, n, r; other lines ignored). */
	static synchronized void evalLoad(List<String> lines) {
		Q.clear();
		PRIOR.clear();
		COUNTS.clear();
		RHYTHM.clear();
		for (String line : lines) {
			String[] p = line.trim().split("\\s+");
			if (p.length < 3 || p[0].startsWith("#") || !p[0].startsWith(NS)) continue;
			String key = p[0];
			switch (p[1]) {
				case "m" -> {
				}
				case "r" -> {
					if (p.length >= 5) RHYTHM.put(key, new long[]{Long.parseLong(p[2]), Long.parseLong(p[3]), Long.parseLong(p[4])});
				}
				case "n" -> COUNTS.put(key, new long[]{Long.parseLong(p[2]), p.length > 3 ? Long.parseLong(p[3]) : 0});
				case "q", "p" -> {
					int st = Integer.parseInt(p[2]);
					if (st < 0 || st >= STATES || p.length < 3 + ACTIONS) break;
					float[] row = (p[1].equals("q") ? Q : PRIOR).computeIfAbsent(key, k -> new float[STATES][ACTIONS])[st];
					for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[3 + a]);
				}
				default -> {
				}
			}
		}
	}

	public static synchronized void reset(String style) {
		if (style == null) {
			Q.clear();
			PRIOR.clear();
			COUNTS.clear();
			RHYTHM.clear();
			LEGACY.clear();
			MIGRATED.clear(); // nothing old is left to carry over
		} else {
			Q.remove(NS + style);
			PRIOR.remove(NS + style);
			COUNTS.remove(NS + style);
			RHYTHM.remove(NS + style);
			LEGACY.removeIf(l -> l.startsWith(style + " "));
		}
		dirty = true;
		save();
	}

	/** One line per style: ticks watched, own decisions, and what the player does most. */
	public static synchronized List<String> stats() {
		List<String> out = new ArrayList<>();
		for (Map.Entry<String, long[]> e : COUNTS.entrySet()) {
			String key = e.getKey();
			String style = key.substring(NS.length());
			long[] c = e.getValue();
			float[] mid = new float[ACTIONS];
			float[][] pr = PRIOR.get(key);
			if (pr != null) for (int st = 0; st < STATES; st++) for (int a = 0; a < ACTIONS; a++) mid[a] += pr[st][a];
			int top = 0;
			for (int a = 1; a < ACTIONS; a++) if (mid[a] > mid[top]) top = a;
			float[] fb = feedback(style);
			out.add(key + (MIGRATED.containsKey(key) && MIGRATED.get(key).startsWith("from") ? " (prior from footwork-v2)" : "")
				+ ": watched " + c[0] + " ticks, tried " + c[1] + ", player mostly " + NAMES[top]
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
		/**
		 * 2.8.1/2.8.2: footwork-block ticks in a row the pick was not executed (the mask held it back, or it was applied
		 * and later code changed the input); ticks without the footwork block (other controllers) don't count.
		 */
		int expiredRun;
		/** 2.7.0: the intent the pick was made under (its mask is checked again every tick it is applied). */
		Learner.Intent intent = Learner.Intent.MECH;

		void reset() {
			state = -1;
			action = -1;
			timer = 0;
			expiredRun = 0;
		}
	}
}
