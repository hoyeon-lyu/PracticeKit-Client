package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.Mannequin;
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
 * The learned part of the bot. Mechanics (aiming, crits, crystals, pots...) are coded; what they can't decide
 * well is how to hold the distance against this particular player, which depends on how that player plays.
 * <p>
 * 2.7.0: the Learner picks an <b>intent</b> - a rule about the radial direction (toward / away from the target) the
 * close-range footwork may take - and MoveLearner picks the footwork inside it (see IntentMask for the rules):
 * <ul>
 * <li>CLOSE: never back off (it does not force going in);</li>
 * <li>HOLD_EDGE: wait at the edge of reach while the own swing is not ready, don't drift out of the fight;</li>
 * <li>OPEN: don't go in while the own swing is not ready (going in is allowed once it is);</li>
 * <li>MECH: no rule (the coded footwork, the baseline).</li>
 * </ul>
 * Learned online with tabular Q-learning: state = distance band x own health x target health x target's swing
 * charged x target blocking (180 states), a decision every 10 executed ticks (2.8.1; was every half second of
 * fighting). 2.8.0, SMDP (see OptionClock):
 * an intent is paid only for the ticks it executed (the intent stage ran and the final input kept its rule), with
 * the common reward discounted 0.7 per 10 executed ticks, and bootstraps with 0.7^(k/10); an option with no
 * executed tick is not learned from; a target change, the target's or the bot's death end it with no bootstrap.
 * (Before: damage dealt minus taken over the half second, x0.5, +10 for a kill, gamma 0.7 per decision.) Ties between the best values are broken uniformly at random, and every random number comes from
 * the policy's own generator (PolicyRng), not Minecraft's.
 * <p>
 * One table per fighting style, shared by all bots of that style, saved in the world (practicekit/learning.txt) under
 * the key "intent-v2:&lt;style&gt;" (2.8.1; "intent-v1" of 2.7.x/2.8.0 had another reward). The stance tables of earlier versions stay in the file as they were (kept, not
 * used, not carried over to the intents).
 */
public final class Learner {
	public enum Intent { CLOSE, HOLD_EDGE, OPEN, MECH }

	static final String NS = "intent-v2:"; // 2.8.1: SMDP values from zero (intent-v1 had another reward; kept, unused)
	static final int STATES = 5 * 3 * 3 * 2 * 2;
	static final int ACTIONS = Intent.values().length;
	static final int DECIDE_EVERY = 10;
	private static final float ALPHA = 0.15F; // 2.8.0: gamma 0.7 per 10 executed ticks (OptionClock)
	static final float TIE = 1e-4F;

	/** Keyed by NS + style. */
	private static final Map<String, float[][]> TABLES = new TreeMap<>();
	private static final Map<String, Integer> UPDATES = new TreeMap<>();
	/** Lines of earlier versions' tables (the stances), written back unchanged. */
	private static final List<String> LEGACY = new ArrayList<>();
	private static boolean dirty;
	private static Path file;
	/**
	 * 2.6.4, for measurement runs only: while true no table changes (intents, footwork, the watched player prior),
	 * so two runs start from the same model. Off unless /practicebot instrument freeze on; never saved.
	 */
	public static volatile boolean frozen;
	/**
	 * 2.8.3, evaluation: while true the tables in memory are an evaluation model (zeroed or loaded from a snapshot),
	 * never written to the world's files; /practicebot eval model restore reads the world's files back.
	 */
	static volatile boolean evalModel;
	static String evalSource = "";

	/**
	 * 2.8.3: one value as saved and hashed: the shortest decimal that parses back to exactly this float, so a model
	 * saved and loaded again has the same hash (before: saved with 4 decimals, hashed with 6).
	 */
	static String num(float v) {
		return Float.toString(v);
	}

	private Learner() {
	}

	static synchronized float[][] table(String style) {
		return TABLES.computeIfAbsent(NS + style, k -> new float[STATES][ACTIONS]);
	}

	static int state(Mannequin self, LivingEntity t, double reach) {
		int d = reach < 2.5 ? 0 : reach < 3.5 ? 1 : reach < 5 ? 2 : reach < 9 ? 3 : 4;
		int me = band(self.getHealth() + self.getAbsorptionAmount(), self.getMaxHealth());
		int them = band(t.getHealth() + t.getAbsorptionAmount(), t.getMaxHealth());
		int charged = BotBrain.chargeOf(t) > 0.9F ? 1 : 0;
		int blocking = t.isBlocking() ? 1 : 0;
		return (((d * 3 + me) * 3 + them) * 2 + charged) * 2 + blocking;
	}

	private static int band(float hp, float max) {
		float f = hp / Math.max(1F, max);
		return f < 0.35F ? 0 : f < 0.7F ? 1 : 2;
	}

	/** All zeros, never written: what a style without a table yet reads (reading never creates one). */
	private static final float[] NO_ROW = new float[ACTIONS];

	/**
	 * Epsilon-greedy pick (lower levels explore more). 2.7.0: the greedy pick is uniform among the intents within TIE
	 * of the best value (an unlearned state picks any of the four alike), all from the given policy generator.
	 */
	/**
	 * 2.8.8, measurement only (no RNG drawn, nothing changed): the Q row of a decision and the exploration rate choose()
	 * uses, as {q0, q1, q2, q3, eps}.
	 */
	static synchronized float[] explain(String style, int state, BotSettings s) {
		float[][] table = TABLES.get(NS + style);
		float[] q = table == null ? NO_ROW : table[state];
		float eps = 0.05F + 0.3F * (1F - BotSettings.skill(s.power()));
		return new float[]{q[0], q[1], q[2], q[3], eps};
	}

	static synchronized Intent choose(String style, int state, BotSettings s, SplittableRandom rng) {
		float[][] table = TABLES.get(NS + style);
		float[] q = table == null ? NO_ROW : table[state];
		float t = BotSettings.skill(s.power());
		float eps = 0.05F + 0.3F * (1F - t);
		if (rng.nextDouble() < eps) return Intent.values()[rng.nextInt(ACTIONS)];
		float best = q[0];
		for (int a = 1; a < ACTIONS; a++) best = Math.max(best, q[a]);
		int[] ties = new int[ACTIONS];
		int n = 0;
		for (int a = 0; a < ACTIONS; a++) if (q[a] >= best - TIE) ties[n++] = a;
		return Intent.values()[ties[rng.nextInt(n)]];
	}

	/**
	 * 2.8.0, SMDP: Q(s,a) += alpha (R + discount max Q(next) - Q(s,a)), with R the option's discounted return over its
	 * executed ticks and discount = gamma^(k/period) (OptionClock). next &lt; 0: the option ended without a next state
	 * (target changed or died, the bot died): no bootstrap.
	 * @return whether the table changed (false while frozen, for the measurement counters).
	 */
	static synchronized boolean update(String style, int state, Intent action, float reward, float discount, int next) {
		if (frozen) return false;
		float[][] q = table(style);
		float maxNext = 0F;
		if (next >= 0) {
			maxNext = q[next][0];
			for (int a = 1; a < ACTIONS; a++) maxNext = Math.max(maxNext, q[next][a]);
		}
		float[] row = q[state];
		row[action.ordinal()] += ALPHA * (reward + discount * maxNext - row[action.ordinal()]);
		UPDATES.merge(NS + style, 1, Integer::sum);
		dirty = true;
		return true;
	}

	// ------------------------------------------------------------------ persistence

	public static synchronized void load(MinecraftServer server) {
		MoveLearner.load(server); // 1.13: the learned footwork lives next to the intents
		Instrument.clearAll(); // 2.6.4: measurements belong to one world
		frozen = false;
		evalModel = false;
		evalSource = "";
		file = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("learning.txt");
		readFile();
	}

	/** The world's learning.txt into memory (tables, update counts, earlier versions' lines). */
	private static void readFile() {
		TABLES.clear();
		UPDATES.clear();
		LEGACY.clear();
		dirty = false;
		if (file == null || !Files.isRegularFile(file)) return;
		try {
			parse(Files.readAllLines(file, StandardCharsets.UTF_8), true);
		} catch (IOException | RuntimeException e) {
			TABLES.clear();
		}
	}

	private static void parse(List<String> lines, boolean keepLegacy) {
		for (String line : lines) {
			String[] p = line.trim().split("\\s+");
			if (p.length < 3 || p[0].startsWith("#")) continue;
			String key = p[0];
			if (!key.startsWith(NS)) {
				if (keepLegacy) LEGACY.add(line.trim()); // a stance table of an earlier version: kept as it is
				continue;
			}
			int st = Integer.parseInt(p[1]);
			if (st == -1) {
				UPDATES.put(key, Integer.parseInt(p[2]));
				continue;
			}
			if (st < 0 || st >= STATES || p.length < 2 + ACTIONS) continue;
			float[] row = TABLES.computeIfAbsent(key, k -> new float[STATES][ACTIONS])[st];
			for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[2 + a]);
		}
	}

	// ------------------------------------------------------------------ evaluation models (2.8.3)

	/** Initial values: every intent and footwork Q 0, own decisions 0 (the human prior stays). Frozen only. */
	static synchronized void evalZero() {
		evalZero("zero");
	}

	/** 2.8.4: zero the Q of the model in memory now (e.g. a snapshot just loaded), keeping its prior: a Q = 0 control. */
	static synchronized void evalZero(String source) {
		evalModel = true;
		evalSource = source;
		TABLES.clear();
		UPDATES.clear();
		MoveLearner.evalZero();
	}

	/** The current tables of a model snapshot (earlier versions' lines in it are ignored). Frozen only. */
	static synchronized void evalLoad(List<String> lines, String source) {
		evalModel = true;
		evalSource = source;
		TABLES.clear();
		UPDATES.clear();
		parse(lines, false);
		MoveLearner.evalLoad(lines);
	}

	/**
	 * 2.8.5: only the Q of the model in memory now set to 0 (intent and footwork); own decision counts (the share of
	 * learned footwork), watched ticks, the human prior and rhythm all stay: Q's own contribution, nothing else.
	 */
	static synchronized void evalZeroQ(String source) {
		evalModel = true;
		evalSource = source;
		TABLES.clear();
		MoveLearner.evalZeroQ();
	}

	/** 2.8.9: intent Q only set to 0 (footwork Q, counts, prior and rhythm stay) - the intent layer's own effect. */
	static synchronized void evalZeroIntentQ(String source) {
		evalModel = true;
		evalSource = source;
		TABLES.clear();
	}

	/** 2.8.9: footwork Q only set to 0 (intent Q, counts, prior and rhythm stay) - the footwork layer's own effect. */
	static synchronized void evalZeroFootQ(String source) {
		evalModel = true;
		evalSource = source;
		MoveLearner.evalZeroQ();
	}

	/** Back to the world's own files. */
	static synchronized void evalRestore(MinecraftServer server) {
		evalModel = false;
		evalSource = "";
		readFile();
		MoveLearner.load(server);
	}

	private static List<String> lines() {
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned intents (" + NS + "style): key state " + String.join(" ", names())
			+ " / key -1 updates; other keys: earlier versions' stance tables, kept unchanged");
		TABLES.forEach((key, q) -> {
			lines.add(key + " -1 " + UPDATES.getOrDefault(key, 0));
			for (int st = 0; st < STATES; st++) {
				boolean any = false;
				for (float v : q[st]) any |= v != 0F;
				if (!any) continue;
				StringBuilder b = new StringBuilder(key).append(' ').append(st);
				for (float v : q[st]) b.append(' ').append(num(v));
				lines.add(b.toString());
			}
		});
		lines.addAll(LEGACY);
		return lines;
	}

	public static synchronized void save() {
		if (evalModel) return; // 2.8.3: an evaluation model is never written over the world's
		MoveLearner.save();
		if (!dirty || file == null) return;
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, lines(), StandardCharsets.UTF_8);
			dirty = false;
		} catch (IOException ignored) {
		}
	}

	/**
	 * 2.6.4: the learned tables as they are in memory now, exactly as they would be saved (2.8.3: same lines, same
	 * number format), for model snapshots and the model hash.
	 */
	public static synchronized List<String> modelLines() {
		List<String> lines = lines();
		lines.addAll(MoveLearner.modelLines());
		return lines;
	}

	public static synchronized void reset(String style) {
		MoveLearner.reset(style);
		if (style == null) {
			TABLES.clear();
			UPDATES.clear();
			LEGACY.clear();
		} else {
			TABLES.remove(NS + style);
			UPDATES.remove(NS + style);
			LEGACY.removeIf(l -> l.startsWith(style + " "));
		}
		dirty = true;
		save();
	}

	/** One line per style: how many updates, and which intent it now prefers most often. */
	public static synchronized List<String> stats() {
		List<String> out = new ArrayList<>();
		TABLES.forEach((key, q) -> {
			int[] pref = new int[ACTIONS];
			for (float[] row : q) {
				boolean any = false;
				for (float v : row) any |= v != 0F;
				if (!any) continue;
				int best = 0;
				for (int a = 1; a < ACTIONS; a++) if (row[a] > row[best]) best = a;
				pref[best]++;
			}
			StringBuilder b = new StringBuilder(key).append(": ").append(UPDATES.getOrDefault(key, 0)).append(" updates |");
			for (int a = 0; a < ACTIONS; a++) b.append(' ').append(Intent.values()[a]).append('=').append(pref[a]);
			out.add(b.toString());
		});
		out.addAll(MoveLearner.stats());
		return out;
	}

	private static List<String> names() {
		List<String> n = new ArrayList<>();
		for (Intent i : Intent.values()) n.add(i.name());
		return n;
	}

	/** Per-bot episode bookkeeping. */
	static final class Episode {
		int state = -1;
		Intent action = Intent.MECH;
		LivingEntity target;

		void reset() {
			state = -1;
			action = Intent.MECH;
			target = null;
		}
	}
}
