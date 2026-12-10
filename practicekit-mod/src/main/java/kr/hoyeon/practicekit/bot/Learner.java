package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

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
 * The learned part of the bot. Mechanics (aiming, crits, crystals, pots...) are coded; what they can't decide
 * well is *which stance to fight in* against this particular player, which depends on how that player plays.
 * That choice is learned online with tabular Q-learning:
 * <ul>
 * <li>state: distance band x own health x target health x target's swing charged x target blocking (180 states)</li>
 * <li>actions: the stances below, re-chosen every half second</li>
 * <li>reward: damage dealt minus damage taken over that half second, +10 for a kill or totem pop</li>
 * </ul>
 * One table per fighting style, shared by all bots of that style and saved in the world
 * (practicekit/learning.txt), so bots keep getting better against the player across sessions.
 */
public final class Learner {
	public enum Stance { MECH, PRESS, SPACE, CIRCLE, BAIT }

	static final int STATES = 5 * 3 * 3 * 2 * 2;
	static final int ACTIONS = Stance.values().length;
	static final int DECIDE_EVERY = 10;
	private static final float ALPHA = 0.15F, GAMMA = 0.7F;

	private static final Map<String, float[][]> TABLES = new TreeMap<>();
	private static final Map<String, Integer> UPDATES = new TreeMap<>();
	private static boolean dirty;
	private static Path file;
	/**
	 * 2.6.4, for measurement runs only: while true no table changes (stances, footwork, the watched player prior),
	 * so two runs start from the same model. Off unless /practicebot instrument freeze on; never saved.
	 */
	public static volatile boolean frozen;

	private Learner() {
	}

	static synchronized float[][] table(String style) {
		return TABLES.computeIfAbsent(style, k -> new float[STATES][ACTIONS]);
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

	/** Epsilon-greedy pick; lower levels explore (play randomly) more. */
	/** All zeros, never written: what a style without a table yet reads (2.6.5: reading no longer creates one). */
	private static final float[] NO_ROW = new float[ACTIONS];

	static synchronized Stance choose(String style, int state, BotSettings s) {
		// 2.6.5: a style never learned reads zeros without creating its table (same pick as an empty table; the
		// table is made by the first update), so the model only changes through learning
		float[][] table = TABLES.get(style);
		float[] q = table == null ? NO_ROW : table[state];
		float t = BotSettings.skill(s.power());
		float eps = 0.05F + 0.3F * (1F - t);
		ThreadLocalRandom r = ThreadLocalRandom.current();
		if (r.nextFloat() < eps) return Stance.values()[r.nextInt(ACTIONS)];
		int best = 0;
		for (int a = 1; a < ACTIONS; a++) if (q[a] > q[best] + 1e-4F) best = a;
		return Stance.values()[best];
	}

	/** @return whether the table changed (2.6.5: false while frozen, for the measurement counters). */
	static synchronized boolean update(String style, int state, Stance action, float reward, int next) {
		if (frozen) return false;
		float[][] q = table(style);
		float maxNext = q[next][0];
		for (int a = 1; a < ACTIONS; a++) maxNext = Math.max(maxNext, q[next][a]);
		float[] row = q[state];
		row[action.ordinal()] += ALPHA * (reward + GAMMA * maxNext - row[action.ordinal()]);
		UPDATES.merge(style, 1, Integer::sum);
		dirty = true;
		return true;
	}

	// ------------------------------------------------------------------ persistence

	public static synchronized void load(MinecraftServer server) {
		MoveLearner.load(server); // 1.13: the learned footwork lives next to the stances
		Instrument.clearAll(); // 2.6.4: measurements belong to one world
		frozen = false;
		TABLES.clear();
		UPDATES.clear();
		dirty = false;
		file = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("learning.txt");
		if (!Files.isRegularFile(file)) return;
		try {
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				String[] p = line.trim().split("\\s+");
				if (p.length < 3 || p[0].startsWith("#")) continue;
				String style = p[0];
				int st = Integer.parseInt(p[1]);
				if (st == -1) {
					UPDATES.put(style, Integer.parseInt(p[2]));
					continue;
				}
				if (st < 0 || st >= STATES || p.length < 2 + ACTIONS) continue;
				float[] row = table(style)[st];
				for (int a = 0; a < ACTIONS; a++) row[a] = Float.parseFloat(p[2 + a]);
			}
		} catch (IOException | RuntimeException e) {
			TABLES.clear();
		}
	}

	public static synchronized void save() {
		MoveLearner.save();
		if (!dirty || file == null) return;
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned stances: style state " + String.join(" ", names()));
		TABLES.forEach((style, q) -> {
			lines.add(style + " -1 " + UPDATES.getOrDefault(style, 0));
			for (int st = 0; st < STATES; st++) {
				boolean any = false;
				for (float v : q[st]) any |= v != 0F;
				if (!any) continue;
				StringBuilder b = new StringBuilder(style).append(' ').append(st);
				for (float v : q[st]) b.append(' ').append(String.format(Locale.ROOT, "%.4f", v));
				lines.add(b.toString());
			}
		});
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, lines, StandardCharsets.UTF_8);
			dirty = false;
		} catch (IOException ignored) {
		}
	}

	/** 2.6.4: the learned stances as they are in memory now, in the file's format (for model snapshots). */
	public static synchronized List<String> modelLines() {
		List<String> lines = new ArrayList<>();
		lines.add("# PracticeKit learned stances: style state " + String.join(" ", names()));
		TABLES.forEach((style, q) -> {
			lines.add(style + " -1 " + UPDATES.getOrDefault(style, 0));
			for (int st = 0; st < STATES; st++) {
				boolean any = false;
				for (float v : q[st]) any |= v != 0F;
				if (!any) continue;
				StringBuilder b = new StringBuilder(style).append(' ').append(st);
				for (float v : q[st]) b.append(' ').append(String.format(Locale.ROOT, "%.6f", v));
				lines.add(b.toString());
			}
		});
		lines.addAll(MoveLearner.modelLines());
		return lines;
	}

	public static synchronized void reset(String style) {
		MoveLearner.reset(style);
		if (style == null) {
			TABLES.clear();
			UPDATES.clear();
		} else {
			TABLES.remove(style);
			UPDATES.remove(style);
		}
		dirty = true;
		save();
	}

	/** One line per style: how many updates, and which stance it now prefers most often. */
	public static synchronized List<String> stats() {
		List<String> out = new ArrayList<>();
		TABLES.forEach((style, q) -> {
			int[] pref = new int[ACTIONS];
			for (float[] row : q) {
				boolean any = false;
				for (float v : row) any |= v != 0F;
				if (!any) continue;
				int best = 0;
				for (int a = 1; a < ACTIONS; a++) if (row[a] > row[best]) best = a;
				pref[best]++;
			}
			StringBuilder b = new StringBuilder(style).append(": ").append(UPDATES.getOrDefault(style, 0)).append(" updates |");
			for (int a = 0; a < ACTIONS; a++) b.append(' ').append(Stance.values()[a]).append('=').append(pref[a]);
			out.add(b.toString());
		});
		out.addAll(MoveLearner.stats());
		return out;
	}

	private static List<String> names() {
		List<String> n = new ArrayList<>();
		for (Stance st : Stance.values()) n.add(st.name());
		return n;
	}

	/** Per-bot episode bookkeeping. */
	static final class Episode {
		int state = -1;
		Stance action = Stance.MECH;
		float targetHp, selfHp;
		int timer;
		LivingEntity target;

		void reset() {
			state = -1;
			action = Stance.MECH;
			timer = 0;
			target = null;
		}
	}
}
