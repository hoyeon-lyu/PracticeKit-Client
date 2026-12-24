package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;

/**
 * 2.8.0, SMDP: what the learners are paid with - the same definitions as Instrument's options (2.6.6/2.7.1), kept
 * apart from it so the measurement never feeds the learning (the two are compared at export).
 * <ul>
 * <li>Reward interval: from one bot tick's start to the next; r = max(0, H_target before - H_target now) -
 * max(0, H_self before - H_self now), H = max(0, health) + absorption. No bonus, no scaling, no clamp. An interval
 * whose target changed, or without a baseline, is not measured.</li>
 * <li>An interval belongs to the tick it starts with and is credited to a layer's open option only if that layer
 * executed in that tick: intent = the intent stage of melee ran and the tick's final input did not point where the
 * intent forbids; footwork = the footwork pick was written to the movement and nothing changed it after. A tick
 * another controller had (kit tactic, healing, landing...) or a footwork pick the mask had expired is not executed:
 * the layer's clock stands still and its reward is not the layer's.</li>
 * <li>Option return with k executed ticks: R_k = sum_j gamma^(j/period) r_j over the executed ticks; bootstrap
 * discount gamma^(k/period). Intent 0.7 per 10 ticks, footwork 0.6 per 6.</li>
 * </ul>
 */
final class OptionClock {
	static final class Ret {
		final double gamma;
		final int period;
		boolean open;
		int k;
		double r;

		Ret(double gamma, int period) {
			this.gamma = gamma;
			this.period = period;
		}

		void start() {
			open = true;
			k = 0;
			r = 0;
		}

		void close() {
			open = false;
			k = 0;
			r = 0;
		}

		void credit(double reward, boolean executed) {
			if (!open || !executed) return;
			r += Math.pow(gamma, k / (double) period) * reward;
			k++;
		}

		/** gamma^(k/period): the discount of the next state's value after k executed ticks. */
		float bootstrap() {
			return (float) Math.pow(gamma, k / (double) period);
		}
	}

	final Ret intent = new Ret(0.7, 10), foot = new Ret(0.6, 6);
	private LivingEntity hpTarget;
	private float tLast, sLast;
	private boolean baseline;
	/** What the last finished tick executed (its interval is settled at the next begin). */
	private boolean prevIntent, prevFoot;
	/** 2.8.14: the tactic trial's log of the same health losses; null for every other bot. */
	TacticTrial trial;

	private static float h(LivingEntity e) {
		return Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	/** Start of the bot tick: the interval of the last tick goes to the options it executed. */
	void begin(Mannequin self, LivingEntity target) {
		if (trial != null && target != null) trial.distance(self.level().getGameTime(), self, target);
		settle(self, target, prevIntent, prevFoot);
		prevIntent = prevFoot = false;
	}

	/** End of the bot tick: what each layer executed in it. */
	void end(boolean intentExecuted, boolean footExecuted) {
		prevIntent = intentExecuted;
		prevFoot = footExecuted;
	}

	/** The interval up to now, by the given flags; the next one starts here. */
	void settle(Mannequin self, LivingEntity target, boolean iExe, boolean fExe) {
		if (target != null && baseline && target == hpTarget) {
			double r = Math.max(0F, tLast - h(target)) - Math.max(0F, sLast - h(self));
			if (trial != null) trial.reward(self.level().getGameTime(), Math.max(0F, tLast - h(target)), Math.max(0F, sLast - h(self)));
			intent.credit(r, iExe);
			foot.credit(r, fExe);
		}
		rebaseline(self, target);
	}

	/** Death between ticks: the interval since the last tick's start, by what that tick executed. */
	void settleDeath(Mannequin self, LivingEntity target) {
		settle(self, target, prevIntent, prevFoot);
		prevIntent = prevFoot = false;
	}

	/** The target changes: the rest of this tick is measured against the new one (nothing executed yet). */
	void targetChange(Mannequin self, LivingEntity next) {
		rebaseline(self, next);
	}

	private void rebaseline(Mannequin self, LivingEntity target) {
		baseline = true;
		hpTarget = target;
		tLast = target == null ? 0F : h(target);
		sLast = h(self);
	}
}
