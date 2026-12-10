package kr.hoyeon.practicekit.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * 2.7.0: watching the player up close for MoveLearner's human prior, once per bot tick whatever the bot itself does
 * that tick (plain melee, a kit tactic, healing...), so kits whose bots seldom play plain melee still learn.
 * <p>
 * The player's movement is read in windows of 10 game ticks. Each tick, with e = the unit vector from the player to
 * the bot (horizontal, taken again every tick), v_radial = player.getKnownMovement() . e: above 0 the player moves
 * toward the bot, below 0 away from it - their own movement, not the change of distance, which the bot's moves
 * would also change. A tick is valid unless the player was hit in the last 3 ticks (2.7.1: hurtTime &gt;= 8, the
 * knockback impulse; was hurtTime &gt; 0, which left out 40-45% of a close fight), is eating, drinking or drawing a
 * bow or crossbow (counted apart; a raised shield is not excluded), or stands on the bot. For choosing that
 * threshold, every tick with a direction is also counted by hurtTime band (10-8, 7-4, 3-1, 0) with its radial
 * speed (Instrument).
 * A window with at least 6 valid ticks is labelled by their mean v_radial: above +0.06 blocks/tick CLOSE, below
 * -0.06 OPEN, else HOLD_EDGE (0.06 = 0.2 x 0.3, the old per-tick threshold), and its valid ticks go into the prior
 * under that intent; a window with fewer is dropped. A target change, or the player leaving the 5-block range,
 * starts a new window.
 * <p>
 * 2.8.0: the window is closed at the end of the bot tick (afterTick), so the tick's own moves are known: a tick on
 * which the bot changed the item in its main hand (pickMelee, a swap to the axe...) is counted, and its sample - its
 * situation used the bot's swing readiness from before the change - is left out of the prior (it still counts for
 * the window's label, which only uses the player's movement). Whether the readiness actually differs at the end of
 * the tick is counted too (by a swap or otherwise, e.g. the bot swung). Every window (also discarded and reset ones)
 * is kept with each tick's hurtTime, radial and lateral speed, item use, readiness and swap (Instrument, exported as
 * windows-*.jsonl), so other exclusion rules can be tried offline on the same data.
 */
final class HumanWatch {
	static final int WINDOW = 10, MIN_VALID = 6;
	static final double THRESHOLD = 0.06, RANGE = 5.0;
	/** 2.7.1: ticks with hurtTime at or above this are the knockback impulse and are left out (not final, 2.8.0). */
	static final int HURT_EXCLUDE = 8;

	enum Tick { VALID, HURT, ITEM_USE, NO_DIRECTION }

	enum End { COMMITTED, DISCARDED, FROZEN, RESET_TARGET, RESET_RANGE }

	private LivingEntity target;
	private int ticks, valid;
	private double sumRadial;
	private final int[] situations = new int[WINDOW], moves = new int[WINDOW], sides = new int[WINDOW];
	private final boolean[] swapped = new boolean[WINDOW];
	// 2.8.0: the window's raw ticks, and this tick's pending check
	private JsonArray raw = new JsonArray();
	private long windowStart;
	private JsonObject pendingTick;
	private int pendingValid = -1;
	private boolean pending, pendingReady;
	private Item pendingHand;
	private BotSettings pendingSettings;
	private Player pendingPlayer;

	private void clear() {
		ticks = valid = 0;
		sumRadial = 0;
		raw = new JsonArray();
		java.util.Arrays.fill(swapped, false);
	}

	/** A window ends: counted, and kept with its ticks. */
	private void finish(End e, Learner.Intent label, int priorSamples, Mannequin bot, Instrument ins) {
		ins.watchEnd(e, label, priorSamples);
		JsonObject w = new JsonObject();
		w.addProperty("player", target == null ? null : target.getStringUUID());
		w.addProperty("start_tick", windowStart);
		w.addProperty("end_tick", bot.level().getGameTime());
		w.addProperty("end", e.name().toLowerCase(java.util.Locale.ROOT));
		w.addProperty("label", label == null ? null : label.name());
		w.addProperty("valid_ticks", valid);
		w.addProperty("mean_radial_valid", valid == 0 ? null : sumRadial / valid);
		w.addProperty("prior_samples", priorSamples);
		w.addProperty("hurt_exclude", HURT_EXCLUDE);
		w.addProperty("threshold", THRESHOLD);
		w.addProperty("min_valid", MIN_VALID);
		w.add("ticks", raw);
		ins.watchWindow(w);
	}

	/** One bot tick. t: the bot's target (only players are watched). */
	void tick(BotSettings s, Mannequin bot, LivingEntity t, boolean botReady, Instrument ins) {
		pending = false;
		if (!(t instanceof Player p) || !p.isAlive() || p.level() != bot.level()) {
			if (ticks > 0) finish(End.RESET_TARGET, null, 0, bot, ins);
			clear();
			target = null;
			return;
		}
		if (p != target) {
			if (ticks > 0) finish(End.RESET_TARGET, null, 0, bot, ins);
			clear();
			target = p;
		}
		double reach = BotBrain.reachTo(bot, p);
		if (reach > RANGE) {
			if (ticks > 0) finish(End.RESET_RANGE, null, 0, bot, ins);
			clear();
			return;
		}
		if (ticks == 0) windowStart = bot.level().getGameTime();
		ticks++;
		Vec3 to = bot.position().subtract(p.position());
		Vec3 flat = new Vec3(to.x, 0, to.z);
		boolean item = usingItem(p);
		boolean charged = BotBrain.chargeOf(p) > 0.9F;
		double radial = 0, lateral = 0;
		boolean direction = flat.lengthSqr() >= 1e-4;
		if (direction) {
			Vec3 e = flat.normalize();
			Vec3 v = p.getKnownMovement();
			radial = v.x * e.x + v.z * e.z;
			lateral = v.x * -e.z + v.z * e.x;
			if (!item) ins.watchHurtBand(p.hurtTime, radial); // 2.7.1: for choosing the threshold
		}
		JsonObject rt = new JsonObject();
		rt.addProperty("h", p.hurtTime);
		rt.addProperty("r", direction ? radial : null);
		rt.addProperty("l", direction ? lateral : null);
		rt.addProperty("item", item);
		rt.addProperty("charged", charged);
		rt.addProperty("reach", Math.round(reach * 1000) / 1000.0);
		rt.addProperty("ready", botReady);
		int validIndex = -1;
		if (p.hurtTime >= HURT_EXCLUDE) ins.watchTick(Tick.HURT);
		else if (item) ins.watchTick(Tick.ITEM_USE);
		else {
			if (!direction) ins.watchTick(Tick.NO_DIRECTION);
			else {
				sumRadial += radial;
				// the footwork option in the player's frame (the old per-tick reading: 0.3 of 0.2 blocks/tick)
				int fi = radial / 0.2 > 0.3 ? 1 : radial / 0.2 < -0.3 ? -1 : 0, si = lateral / 0.2 > 0.3 ? 1 : lateral / 0.2 < -0.3 ? -1 : 0;
				situations[valid] = MoveLearner.situation(reach, charged, botReady);
				moves[valid] = MoveLearner.moveOf(fi, si);
				sides[valid] = si;
				validIndex = valid;
				valid++;
				ins.watchTick(Tick.VALID);
			}
		}
		rt.addProperty("valid", validIndex >= 0);
		raw.add(rt);
		// the rest at the end of the bot tick (afterTick): the swap check, then the window may close
		pending = true;
		pendingTick = rt;
		pendingValid = validIndex;
		pendingReady = botReady;
		pendingHand = bot.getMainHandItem().getItem();
		pendingSettings = s;
		pendingPlayer = p;
	}

	/**
	 * 2.8.0: end of the bot tick, after everything it did. readyNow: the bot's swing readiness computed again now
	 * (same function as melee). A watched tick on which the main-hand item changed is a swap tick.
	 */
	void afterTick(Mannequin bot, boolean readyNow, Instrument ins) {
		if (!pending) return;
		pending = false;
		boolean swap = bot.getMainHandItem().getItem() != pendingHand;
		pendingTick.addProperty("swap", swap);
		pendingTick.addProperty("ready_end", readyNow);
		if (swap) ins.add(Instrument.C.WATCH_SWAP_TICKS);
		if (readyNow != pendingReady) ins.add(swap ? Instrument.C.WATCH_READY_CHANGED_SWAP : Instrument.C.WATCH_READY_CHANGED_OTHER);
		if (swap && pendingValid >= 0) swapped[pendingValid] = true;
		if (ticks < WINDOW) return;
		BotSettings s = pendingSettings;
		if (valid < MIN_VALID) finish(End.DISCARDED, null, valid, bot, ins);
		else {
			double mean = sumRadial / valid;
			Learner.Intent label = mean > THRESHOLD ? Learner.Intent.CLOSE : mean < -THRESHOLD ? Learner.Intent.OPEN : Learner.Intent.HOLD_EDGE;
			// swap-tick samples are left out of the prior (their situation may have the wrong readiness)
			int n = 0;
			int[] si = new int[valid], mv = new int[valid], sd = new int[valid];
			for (int i = 0; i < valid; i++) {
				if (swapped[i]) {
					ins.add(Instrument.C.WATCH_SWAP_SAMPLES_EXCLUDED);
					continue;
				}
				si[n] = situations[i];
				mv[n] = moves[i];
				sd[n] = sides[i];
				n++;
			}
			if (n == 0) finish(End.DISCARDED, label, 0, bot, ins); // every sample was a swap tick
			else {
				boolean changed = s.learn && MoveLearner.addWatched(s.style, pendingPlayer.getUUID(), si, mv, sd, n, label);
				finish(changed ? End.COMMITTED : End.FROZEN, label, changed ? n : 0, bot, ins);
			}
		}
		clear();
	}

	/** Eating, drinking, or drawing a bow or crossbow (a raised shield is not counted). */
	private static boolean usingItem(Player p) {
		if (!p.isUsingItem()) return false;
		ItemStack st = p.getUseItem();
		return st.has(DataComponents.FOOD) || st.is(Items.POTION) || st.is(Items.BOW) || st.is(Items.CROSSBOW);
	}
}
