package kr.hoyeon.practicekit.bot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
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
 */
final class HumanWatch {
	static final int WINDOW = 10, MIN_VALID = 6;
	static final double THRESHOLD = 0.06, RANGE = 5.0;
	/** 2.7.1: ticks with hurtTime at or above this are the knockback impulse and are left out. */
	static final int HURT_EXCLUDE = 8;

	enum Tick { VALID, HURT, ITEM_USE, NO_DIRECTION }

	enum End { COMMITTED, DISCARDED, FROZEN, RESET_TARGET, RESET_RANGE }

	private LivingEntity target;
	private int ticks, valid;
	private double sumRadial;
	private final int[] situations = new int[WINDOW], moves = new int[WINDOW], sides = new int[WINDOW];

	private void clear() {
		ticks = valid = 0;
		sumRadial = 0;
	}

	/** One bot tick. t: the bot's target (only players are watched). */
	void tick(BotSettings s, Mannequin bot, LivingEntity t, boolean botReady, Instrument ins) {
		if (!(t instanceof Player p) || !p.isAlive() || p.level() != bot.level()) {
			if (ticks > 0) ins.watchEnd(End.RESET_TARGET, null, 0);
			clear();
			target = null;
			return;
		}
		if (p != target) {
			if (ticks > 0) ins.watchEnd(End.RESET_TARGET, null, 0);
			clear();
			target = p;
		}
		double reach = BotBrain.reachTo(bot, p);
		if (reach > RANGE) {
			if (ticks > 0) ins.watchEnd(End.RESET_RANGE, null, 0);
			clear();
			return;
		}
		ticks++;
		Vec3 to = bot.position().subtract(p.position());
		Vec3 flat = new Vec3(to.x, 0, to.z);
		boolean item = usingItem(p);
		double radial = 0, lateral = 0;
		if (flat.lengthSqr() >= 1e-4) {
			Vec3 e = flat.normalize();
			Vec3 v = p.getKnownMovement();
			radial = v.x * e.x + v.z * e.z;
			lateral = v.x * -e.z + v.z * e.x;
			if (!item) ins.watchHurtBand(p.hurtTime, radial); // 2.7.1: for choosing the threshold
		}
		if (p.hurtTime >= HURT_EXCLUDE) ins.watchTick(Tick.HURT);
		else if (item) ins.watchTick(Tick.ITEM_USE);
		else {
			if (flat.lengthSqr() < 1e-4) ins.watchTick(Tick.NO_DIRECTION);
			else {
				sumRadial += radial;
				// the footwork option in the player's frame (the old per-tick reading: 0.3 of 0.2 blocks/tick)
				int fi = radial / 0.2 > 0.3 ? 1 : radial / 0.2 < -0.3 ? -1 : 0, si = lateral / 0.2 > 0.3 ? 1 : lateral / 0.2 < -0.3 ? -1 : 0;
				situations[valid] = MoveLearner.situation(reach, BotBrain.chargeOf(p) > 0.9F, botReady);
				moves[valid] = MoveLearner.moveOf(fi, si);
				sides[valid] = si;
				valid++;
				ins.watchTick(Tick.VALID);
			}
		}
		if (ticks < WINDOW) return;
		if (valid < MIN_VALID) ins.watchEnd(End.DISCARDED, null, valid);
		else {
			double mean = sumRadial / valid;
			Learner.Intent label = mean > THRESHOLD ? Learner.Intent.CLOSE : mean < -THRESHOLD ? Learner.Intent.OPEN : Learner.Intent.HOLD_EDGE;
			boolean changed = s.learn && MoveLearner.addWatched(s.style, p.getUUID(), situations, moves, sides, valid, label);
			ins.watchEnd(changed ? End.COMMITTED : End.FROZEN, label, valid);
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
