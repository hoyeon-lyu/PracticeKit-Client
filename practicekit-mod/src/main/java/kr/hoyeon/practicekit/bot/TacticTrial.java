package kr.hoyeon.practicekit.bot;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Random;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;

/**
 * 2.8.14, experiment only (/practicebot eval tactics): is there anything to learn in the CHOICE of the mace opener? At each
 * decision on the ground the bot picks evenly at random among what is possible right now - stay on the ground for
 * {@link #GROUND_TICKS}, wind charge launch, pearl catch, elytra glide - in place of MaceTactic's fixed order and chances.
 * Nothing learns from it: the picks and every health change go to a file, the returns are computed from that afterwards.
 * With another kit than the mace ones only the measurements are written. Practice bots never have one (BotBrain#trial is null; only EvalRunner's tactic trial sets it).
 * <p>File, one line each: P &lt;tick&gt; &lt;bot&gt; &lt;possible&gt; &lt;pick&gt; &lt;ok&gt; &lt;state...&gt;; R &lt;tick&gt; &lt;bot&gt; &lt;dealt&gt; &lt;taken&gt; (OptionClock's health
 * losses, before their difference); H &lt;tick&gt; &lt;bot&gt; &lt;reach&gt; a hit; D &lt;tick&gt; &lt;bot&gt; &lt;reach&gt; &lt;horizontal&gt; &lt;yaw off&gt; &lt;crosshair on them&gt; &lt;pitch&gt;; X &lt;tick&gt; &lt;bot&gt; &lt;bot&gt; &lt;why&gt; the pair ends.</p>
 */
final class TacticTrial {
	static final int GROUND = 0, LAUNCH = 1, PEARL = 2, ELYTRA = 3;
	static final int GROUND_TICKS = 40;

	/** The open file of the running trial, or null. Server thread only. */
	private static BufferedWriter out;

	private final Random random;
	private final String bot;
	/** The game tick the current stay on the ground ends. */
	long groundUntil = Long.MIN_VALUE;

	/** The trial has its own random numbers: neither the policy's nor the level's sequence is touched by a pick. */
	TacticTrial(String tag, String bot) {
		this.bot = bot;
		long h = 1125899906842597L;
		for (char c : (tag + "/" + bot).toCharArray()) h = 31 * h + c;
		this.random = new Random(h);
	}

	static void open(Path file) throws IOException {
		close();
		out = Files.newBufferedWriter(file, StandardCharsets.UTF_8);
	}

	static void close() {
		try {
			if (out != null) out.close();
		} catch (IOException ignored) {
		}
		out = null;
	}

	static void flush() {
		try {
			if (out != null) out.flush();
		} catch (IOException ignored) {
		}
	}

	private static void line(String s) {
		try {
			if (out != null) out.write(s + "\n");
		} catch (IOException ignored) {
		}
	}

	/** One of the possible picks (bit i = pick i; staying on the ground always is), each with the same chance. */
	int pick(int possible) {
		int n = random.nextInt(Integer.bitCount(possible));
		for (int a = 0; ; a++) if ((possible & 1 << a) != 0 && n-- == 0) return a;
	}

	private static float hp(LivingEntity e) {
		return Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	/** The situation, read BEFORE the pick is carried out. */
	static String state(Mannequin self, LivingEntity t, double horiz, int sinceAttack, int charges, int pearls) {
		return String.format(Locale.ROOT, "%.2f %.2f %.1f %.1f %d %d %d %.2f %d %d %d", horiz, t.getY() - self.getY(), hp(self), hp(t),
			t.isBlocking() ? 1 : 0, t.onGround() ? 1 : 0, t.isUsingItem() && !t.isBlocking() ? 1 : 0, t.getDeltaMovement().y, sinceAttack, charges, pearls);
	}

	void picked(long tick, int possible, int pick, boolean ok, String state) {
		line("P " + tick + " " + bot + " " + possible + " " + pick + " " + (ok ? 1 : 0) + " " + state);
	}

	void reward(long tick, float dealt, float taken) {
		if (dealt > 0 || taken > 0) line(String.format(Locale.ROOT, "R %d %s %.3f %.3f", tick, bot, dealt, taken));
	}

	/** A hit that did damage, with the reach it landed from (eyes to the nearest point of the hitbox, before knockback). */
	void hit(long tick, double reach) {
		line(String.format(Locale.ROOT, "H %d %s %.2f", tick, bot, reach));
	}

	/** 2.8.16: a swing that lands: reach, crit, sprint hit, the way it was fought in (BotSettings.ways; -1 without). */
	void blow(long tick, double reach, boolean crit, boolean sprint, int way) {
		line(String.format(Locale.ROOT, "B %d %s %.2f %d %d %d", tick, bot, reach, crit ? 1 : 0, sprint ? 1 : 0, way));
	}

	/** Every second tick: reach and horizontal distance, for the spacing around the hits. 2.8.16: then where both are, how hurt it is, and on the ground. */
	void distance(long tick, Mannequin self, LivingEntity t) {
		if (tick % 2 != 0) return;
		// the aim, as it was measured in the videos: degrees off to the side, and whether the crosshair is on the body
		float off = Mth.wrapDegrees(kr.hoyeon.practicekit.bot.nav.Walker.yawTo(self.position(), t.position()) - self.getYRot());
		boolean on = t.getBoundingBox().clip(self.getEyePosition(), self.getEyePosition().add(self.getViewVector(1F).scale(12))).isPresent();
		line(String.format(Locale.ROOT, "D %d %s %.2f %.2f %.1f %d %.0f %.2f %.2f %.2f %.2f %d %d", tick, bot, BotBrain.reachTo(self, t), Math.hypot(t.getX() - self.getX(), t.getZ() - self.getZ()), off, on ? 1 : 0, self.getXRot(),
			self.getX(), self.getZ(), t.getX(), t.getZ(), self.hurtTime, self.onGround() ? 1 : 0));
	}

	static void pairEnd(long tick, String a, String b, String why) {
		line("X " + tick + " " + a + " " + b + " " + why);
	}
}
