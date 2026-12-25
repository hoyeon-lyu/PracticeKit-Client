package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Walker;
import kr.hoyeon.practicekit.item.ModItems;
import kr.hoyeon.practicekit.item.PlayerTrackerItem;
import kr.hoyeon.practicekit.bot.nav.Breakout;
import kr.hoyeon.practicekit.bot.nav.Nav;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
//#if MC >= 26.2
//#else
//$$ import net.minecraft.world.item.component.AttackRange;
//#endif
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Per-bot brain. Runs on the server once per tick from Mannequin#serverAiStep; vanilla LivingEntity#aiStep
 * then turns xxa/zza/jumping into movement with normal physics.
 *
 * Within FollowRange it fights: kit tactics first (crystals, mace, carts, pots, ...), then melee that
 * follows the player attack rules (attack cooldown and charge, crits while falling, sprint knockback,
 * enchantments, mace smash bonus). Beyond FollowRange it hunts: with a Player Tracker it walks (or tunnels)
 * toward the player; without one it gathers iron and redstone and crafts one (see Farming).
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class BotBrain {
	final Walker walker = new Walker();
	public final BotStats stats = new BotStats();
	/** 1.10: the food bar, and Mending with bottles o' enchanting. */
	final Hunger hunger = new Hunger();
	final Mending mending = new Mending();
	final Mobility mobility = new Mobility(); // 1.9: pearl, wind charge and cobweb techniques for every kit
	final LiquidPickup liquids = new LiquidPickup(); // 2.3: poured water and lava back into the bucket
	final CrossbowUse crossbow = new CrossbowUse(); // 1.15: loaded crossbows fired and loaded again like a player's
	final Farming farming = new Farming();
	private LivingEntity target;
	private int reactionLeft;
	int ticksSinceAttack = 100;
	private int strafeTimer;
	private float strafeDir = 1F;
	private boolean eating;
	private boolean sprintResetPending;
	int actionCooldown;
	int pearlCooldown;
	int potionCooldown;
	private int goldenHeadCooldown;
	private int totemDelay;
	private int popTicks = 1000;
	private boolean lastOffTotem;
	private float aimYawOff, aimPitchOff, aimYawGoal, aimPitchGoal;
	private float flickTokens = 2F;      // flicks allowed right now (refilled at the kit's flicks per minute)
	private int aimTimer;
	// 1.6 human-like play: per-event reaction times and timing noise instead of fixed numbers
	private boolean aimCorrecting;       // in a correction burst (outside the aim deadzone)
	private int swingJitter;             // -1..+2 ticks on the next swing (or a panic spam)
	private int critLead = 8;            // when to jump for the next crit (ticks before the swing is ready)
	private boolean skipCrit;            // forgets the crit jump this time
	private float strafeMag = 0.8F;      // irregular strafe speed, sometimes a pause
	private int blockSeen;               // ticks the target has held its shield up
	private int blockReact = 4;          // ticks before reacting to that shield
	private KitTactics.Tactic tactic;
	private int sTap;
	private int lastHurtTime;
	// 1.9 study techniques (sword guides, tier 1 / 2 lectures); levels on the 0-1000 scale (1.14: old x2 + 100)
	// (each 20 levels sooner since the "a little more technique" pass)
	static final int LV_SHIELD_FLASH = 300, LV_PUNISH_HEAL = 300, LV_AD_FLIP = 340, LV_KB_HOLD = 380, LV_MOMENTUM_BREAK = 380,
			LV_HIT_THEN_GAP = 420, LV_S_HOLD = 460, LV_SHIELD_WINDOW = 460, LV_DOUBLE_CRIT = 500, LV_STANDING_CRIT = 540,
			LV_DELAY_HIT = 580;
	private int stillJump;                  // ticks of a straight-up crit jump (no forward drift)
	private int doubleCritArm, standingCritArm, kbHoldTicks, delayLeft, sHoldCooldown, momentumBreak, jrCheck;
	private boolean jrWasGround, healDeferred, delayedThisSwing;
	private float targetJumpResets = 0.3F;  // how often this target jump-resets our hits (moving average)
	private float lastTargetCharge;
	private int shieldWindow;               // ticks left in which the target's shield is still coming back up
	private long comboStart;
	private int comboHits;
	private String tacticKit;

	private float prevYaw, prevPitch;
	private boolean combatPrev;
	/** Keeps the camera near the kit's players (1.9 study). */
	final AimTuner tuner = new AimTuner();
	/** 2.6.4: measurement only (see Instrument): never read by the bot. */
	public final Instrument ins = new Instrument();
	/** 2.7.0: watches the player for MoveLearner's human prior, once per tick whatever the bot does. */
	final HumanWatch humanWatch = new HumanWatch();
	/** 2.7.0: decision indexes of the policy's own random numbers (PolicyRng), per layer. */
	final PolicyRng.Counter intentRng = new PolicyRng.Counter(), footRng = new PolicyRng.Counter();
	/** 2.8.0: the learners' reward intervals and option returns (SMDP). */
	final OptionClock clock = new OptionClock();
	// 2.8.0: what each learning layer executed this tick (same tests as Instrument's)
	private boolean smBlock, smMoveApplied, smFootPick;
	/** 2.8.15 (BotSettings.dive): reach at a hit, 0/10/25/50/75/90/100% of 371 hits of the sword video 7nHQw1zcV84. */
	private static final float[] STRIKE_P = {0F, 0.10F, 0.25F, 0.50F, 0.75F, 0.90F, 1F}, STRIKE = {0.9F, 1.41F, 1.87F, 2.33F, 2.70F, 3.00F, 3.00F};
	private float strikeAt = 2.33F; // how close this swing wants to be
	private int hitDelayed;         // ticks a hit has been possible (hitDelay, eval only)
	private int strikeWait;         // ticks it has been able to swing and went on in instead
	private boolean strikeRisk;     // goes in for this swing although they could hit first
	private float theirDelay = 2F;  // ticks between their hit becoming possible and their swing, a running mean over about 3 swings
	private int theirEdge;          // such ticks of the swing they have ready now
	private boolean theyWereReady;
	private float holdHit = 0.35F;  // how often it got hit during a hold, a running mean over about 5 holds
	private int holds, holdsHit;    // counts, for the eval's record
	private float holdHp = -1F;     // own health when it began to hold a risky swing, -1: no hold open

	// 2.8.16 (BotSettings.retreatMax): blocks given up by backing off, and whether the limit is reached
	private double backNet, backX = Double.NaN, backZ;
	private boolean backStop;
	// 2.8.16 (BotSettings.ways): the way now (crit up close, else combo: in and out as without ways), what each brought on this opponent
	// (health taken from them minus health lost between two picks, a running mean over about four), and what is needed to pick
	private boolean critWay;
	private final float[] wayScore = new float[2];
	private float wayGain, waySelf = -1F, wayTarget;
	private int onUs, streak, stands;
	private LivingEntity wayOf;

	boolean fixedIntent(BotSettings s) {
		return s.dive > 0 || s.ways > 0;
	}

	float[] wayState() {
		return new float[]{wayScore[0], wayScore[1], critWay ? 1 : 0, (float) backNet, backStop ? 1 : 0};
	}

	/** 2.8.16, every melee tick: health on both sides, how long they have been on us, and four ticks after a swing the next way. */
	private void watchWays(Mannequin self, BotSettings s, LivingEntity t, double reach, RandomSource random) {
		if (wayOf != t) { // another opponent: nothing known about it
			wayOf = t;
			wayScore[0] = wayScore[1] = wayGain = 0F;
			waySelf = -1F;
			onUs = streak = stands = 0;
		}
		float a = hp(self), b = hp(t);
		if (waySelf >= 0) {
			float lost = Math.max(0F, waySelf - a), took = Math.max(0F, wayTarget - b);
			wayGain += took - lost;
			if (lost > 0.5F) streak = 0;
			else if (took > 0.5F) streak++;
		}
		waySelf = a;
		wayTarget = b;
		onUs = reach < 2.0 ? onUs + 1 : 0;
		Vec3 km = t.getKnownMovement();
		stands = km.x * km.x + km.z * km.z < 0.0025 ? stands + 1 : 0;
		if (s.ways > 1) critWay = s.ways == 2 || s.ways == 5;
		if (s.ways > 1 || ticksSinceAttack != 4) return; // late enough to see them fly, early enough for a crit jump
		int w = critWay ? 1 : 0;
		wayScore[w] += 0.25F * (wayGain - wayScore[w]);
		wayGain = 0F;
		boolean before = critWay;
		if (streak > 1 && reach >= 2.2) critWay = false;     // two hits or more without an answer, and they fly back: keep them there
		else if (onUs >= 6) critWay = true;                  // they stay on us: no room for a run-up, so crits
		else critWay = random.nextFloat() >= Math.max(0.05F, Math.min(0.8F, 0.25F + 0.1F * (wayScore[0] - wayScore[1])));
		stats.inc(critWay ? "way_crit" : "way_combo");
		if (critWay != before) stats.inc("way_switch");
	}

	/** 2.8.16: true while it has backed off as far as it may. Own steps only: being knocked back is not a retreat. */
	private boolean retreatLimit(Mannequin self, BotSettings s, LivingEntity t) {
		double dx = self.getX() - backX, dz = self.getZ() - backZ, ax = self.getX() - t.getX(), az = self.getZ() - t.getZ(), l = Math.sqrt(ax * ax + az * az);
		boolean known = !Double.isNaN(backX) && dx * dx + dz * dz < 1; // not after a pearl
		backX = self.getX();
		backZ = self.getZ();
		if (known && l > 1e-3 && self.hurtTime == 0) backNet += (dx * ax + dz * az) / l;
		backNet = Math.max(0, backNet - 0.03);
		if (!backStop && backNet >= s.retreatMax) {
			backStop = true;
			stats.inc("retreat_stop");
		} else if (backStop && backNet <= s.retreatMax * 0.4) backStop = false;
		return backStop;
	}

	/** 2.8.15, every tick near the target: how long they take from being able to hit to swinging. */
	private void watchDelay(Mannequin self, LivingEntity t) {
		if (chargeOf(t) > 0.9F) {
			double r = Math.sqrt(self.getBoundingBox().distanceToSqr(t.getEyePosition()));
			if (r <= 3.0 && ++theirEdge == 8) { // lets the chance go by: as slow as it gets
				theirDelay += 0.3F * (8 - theirDelay);
				theirEdge = 0;
			}
			if (r > 3.4) theirEdge = 0;
			theyWereReady = true;
		} else if (theyWereReady) {
			theyWereReady = false;
			if (theirEdge > 0) theirDelay += 0.3F * (Math.min(theirEdge, 8) - theirDelay);
			theirEdge = 0;
		}
	}

	/**
	 * 2.8.15: the share of swings to go in deep with although they could hit first. It follows their reaction: one who swings the
	 * moment a hit is possible punishes every step inside (one swing in twenty; also at the start, before it has seen them swing), one with a human's 100-150 ms does
	 * not (every swing). And it stops when it gets hit in most of the holds all the same.
	 */
	static float risk(float delay, float holdHit) {
		return Math.max(0.05F, Math.min(1F, Math.min((delay - DELAY_FAST) / (DELAY_SLOW - DELAY_FAST), (0.60F - holdHit) / 0.25F)));
	}

	private static final float DELAY_FAST = 2F, DELAY_SLOW = 4F;

	float[] diveState() {
		return new float[]{holds, holdsHit, theirDelay};
	}

	private static float strikeReach(float u) {
		int k = 1;
		while (k < STRIKE.length - 1 && u > STRIKE_P[k]) k++;
		return STRIKE[k - 1] + (STRIKE[k] - STRIKE[k - 1]) * (u - STRIKE_P[k - 1]) / Math.max(1e-6F, STRIKE_P[k] - STRIKE_P[k - 1]);
	}
	// 2.8.4, resume check experiment (BotSettings.resumeMinGap): the health bands at the intent's last executed tick
	private boolean rvHadExec;
	private int rvGapTicks; // 2.8.5: the suspension's not-executed ticks so far
	private int rvSelfBand = -1, rvTargetBand = -1;

	private void rvReset() {
		rvHadExec = false;
		rvGapTicks = 0;
		rvSelfBand = rvTargetBand = -1;
	}
	private IntentMask smMask = IntentMask.FREE;
	private float smMoveF, smMoveS;

	public void tick(Mannequin self, BotSettings s) {
		ins.begin(self, s, self.level().getGameTime(), target);
		clock.begin(self, target);
		smBlock = smMoveApplied = smFootPick = false;
		smMask = IntentMask.FREE;
		if (combatPrev) {
			float ys = Mth.wrapDegrees(self.getYRot() - prevYaw) * 20F, ps = (self.getXRot() - prevPitch) * 20F;
			stats.yaw(ys);
			stats.pitch(ps);
			tuner.sample(s, ys, ps);
		}
		prevYaw = self.getYRot();
		prevPitch = self.getXRot();
		combatPrev = false;
		if (self.level() instanceof ServerLevel lv && s.enabled && self.isAlive() && breakoutTick(lv, self, s)) {
			voidGuard(lv, self);
			ins.exit(Instrument.Exit.BREAKOUT);
			endTick(self, s);
			ins.end(self, target, lv.getGameTime());
			return;
		}
		tickInner(self, s);
		if (self.level() instanceof ServerLevel level && self.isAlive()) {
			if (s.enabled) {
				unstick(level, self, s);
				voidGuard(level, self);
				dripstoneGuard(level, self);
			}
			// after the moves of this tick: hunger costs (and no sprinting at 6 food or less), orbs for Mending
			hunger.tick(level, self, s, stats);
			mending.absorb(level, self, stats);
		}
		endTick(self, s);
		ins.end(self, target, self.level().getGameTime());
	}

	/**
	 * 2.8.0: what the learning layers executed this tick, from the tick's final input: the intent if its stage ran and
	 * the final input keeps its rule; the footwork if its pick was written and nothing changed it after. Then the
	 * player watching closes its tick (the swap check needs the tick's moves).
	 */
	private void endTick(Mannequin self, BotSettings s) {
		boolean iExe = false, fExe = false;
		if (target != null && (smBlock || smMoveApplied)) {
			float fz = self.zza, fx = self.xxa;
			int dir = IntentMask.direction(fz, fx, self.getYRot(), target.getX() - self.getX(), target.getZ() - self.getZ());
			iExe = smBlock && !smMask.forbids(dir);
			fExe = smMoveApplied && Math.abs(fz - smMoveF) < 1e-3F && Math.abs(fx - smMoveS) < 1e-3F;
		}
		clock.end(iExe, fExe);
		// 2.8.4: the resume check experiment keeps the health bands of the intent's last executed tick (off: nothing)
		if (s.resumeMinGap > 0 && s.learn && clock.intent.open) {
			if (iExe) {
				if (target != null && target.isAlive() && target.level() == self.level()) {
					int st = Learner.state(self, target, reachTo(self, target));
					rvSelfBand = (st / 12) % 3;
					rvTargetBand = (st / 4) % 3;
					rvHadExec = true;
				}
				rvGapTicks = 0;
			} else if (rvHadExec) {
				rvGapTicks++;
			}
		}
		// 2.8.2: the footwork block ran with a pick open: executed (applied and kept to the final input) or not - the
		// mask held it back, or later code changed the input after it was applied. Ticks another controller had never
		// get here (no footwork block) and don't count either way.
		if (smFootPick) {
			MoveLearner.Episode me = moveEpisode;
			if (fExe) me.expiredRun = 0;
			else {
				me.expiredRun++;
				if (smMoveApplied) ins.add(Instrument.C.MOVE_PICK_OVERWRITTEN_TICKS);
			}
		}
		if (s.learn) humanWatch.afterTick(self, swingReady(self, s), ins);
	}

	/**
	 * 2.8.0: the bot dies (LivingEntity#die; it is removed after and never ticks dead). The interval since its last
	 * tick goes to what that tick executed, then both layers' options end with no bootstrap.
	 */
	public void onDeath(Mannequin self, BotSettings s) {
		try {
			clock.settleDeath(self, target);
			if (s != null && s.learn) {
				endIntent(self, s, "self_dead");
				endFootwork(self, s, target);
			}
			ins.deathHook(self, target, self.level().getGameTime());
		} catch (RuntimeException ignored) {
			// learning must never get in the way of dying
		}
	}

	private void tickInner(Mannequin self, BotSettings s) {
		if (!(self.level() instanceof ServerLevel level)) {
			ins.exit(Instrument.Exit.NOT_SERVER);
			return;
		}
		ticksSinceAttack++;
		if (actionCooldown > 0) actionCooldown--;
		if (pearlCooldown > 0) pearlCooldown--;
		if (shieldCooldown > 0) shieldCooldown--;
		if (potionCooldown > 0) potionCooldown--;
		if (goldenHeadCooldown > 0) goldenHeadCooldown--;
		if (giveUpTicks > 0) giveUpTicks--;
		self.xxa = 0F;
		self.zza = 0F;
		self.setJumping(false);
		if (!s.enabled || !self.isAlive()) {
			stopUsing(self);
			self.setSprinting(false);
			walker.stopMining(level, self);
			ins.exit(Instrument.Exit.DISABLED);
			ins.disabled(self, target, level.getGameTime());
			return;
		}
		// 2.7.0: the player is watched here, every tick, not only in plain melee (kit tactics, healing... too)
		if (s.learn) humanWatch.tick(s, self, target, swingReady(self, s), ins);
		if (tactic == null || !s.style.equals(tacticKit)) {
			tactic = KitTactics.forKit(s.style);
			tacticKit = s.style;
		}
		keepLoaded(level, self);
		// elytra safety: out of a dive (finished, aborted, target lost) the chestplate always goes back on
		if (tactic.gliding() && (target == null || !target.isAlive() || self.distanceTo(target) > s.followRange)) tactic.reset();
		if (self.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) && !tactic.gliding() && elytraClimb <= 0) {
			((PracticeBotHolder) self).practicekit$setGliding(false);
			// the mace kits swap the chestplate back on; the Elytra kit wears nothing else (hold finds nothing)
			BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(ItemTags.CHEST_ARMOR));
		}
		// 1.15: refill shulker boxes (MCPVP Mace, Spear Mace, Cart) are opened once their contents fit
		if (self.tickCount % 20 == 0 && BotInventory.unpackShulker(s.inventory)) stats.inc("shulker_open");
		// before the eating block: a popped totem is replaced even mid-bite (eating uses the main hand)
		keepTotem(self, s);
		mobility.tickAlways(self);
		// 1.18/2.0 crouch hitbox combo: the few ticks of crouching after a hit run out
		if (crouchTicks > 0 && --crouchTicks == 0 && self.getPose() == net.minecraft.world.entity.Pose.CROUCHING) {
			self.setPose(net.minecraft.world.entity.Pose.STANDING);
		}
		// a long fall: land it with water, a wind charge or a pearl (1.9: looks ahead, any time, even mid-bite)
		if (landing(level, self, s)) {
			if (eating) cancelEating(self, s);
			ins.exit(Instrument.Exit.LANDING);
			return;
		}

		if (eating) {
			// the enemy is back in reach early in the bite: stop and fight (from level 120; a nearly finished bite goes on)
			if (self.isUsingItem() && target != null && BotSettings.knows(self, s, "eat_cancel", 340, true) && self.getTicksUsingItem() < 16
				&& !"crystal".equals(s.style) && reachTo(self, target) < s.reach + 0.5 && chargeOf(target) > 0.8F) {
				cancelEating(self, s);
				disengageTicks = 0;
			} else if (self.isUsingItem()) {
				if ("crystal".equals(s.style) && target != null) {
					// crystal players keep their position while eating instead of running away
					double d = self.distanceTo(target);
					Vec3 to = target.position().subtract(self.position());
					if (d > 4.5) Walker.steer(self, to, 0.6F);
					self.xxa = strafeDir * 0.5F;
					aim(self, s, target);
				} else {
					retreat(self);
				}
				ins.exit(Instrument.Exit.EATING);
				return;
			}
			if (eating) finishEating(self, s); // a cancelled bite was already put away
		}
		if (hazards(level, self, s)) {
			ins.exit(Instrument.Exit.HAZARDS);
			return;
		}

		// 1.18: whom to fight comes from the bot's target spec (BotTargets); "most/least" picks are looked at again once a second
		LivingEntity found = BotTargets.choose(level, self, s, target, self.tickCount % 20 == 0);
		if (found != target) {
			// 2.7.1/2.8.0: both layers' options end on the old target (no bootstrap from the new one), before anything moves on
			if (s.learn) {
				endFootwork(self, s, target);
				endIntent(self, s, "target_change");
			} else {
				moveEpisode.reset();
				episode.reset();
				clock.foot.close();
				clock.intent.close();
			}
			clock.targetChange(self, found);
			ins.targetChange(target, found, level.getGameTime(), self);
			target = found;
			reactionLeft = sampleReaction(s, self.getRandom());
			walker.reset();
			tactic.reset();
			crossbow.reset();
		}
		if (target != null) ins.add(Instrument.C.WITH_TARGET);
		if (blasts(level, self, s)) {
			ins.exit(Instrument.Exit.BLASTS);
			return;
		}
		if (dodgeCreeper(level, self, s)) {
			ins.exit(Instrument.Exit.DODGE_CREEPER);
			return;
		}
		if (dodgeTnt(level, self, s)) {
			ins.exit(Instrument.Exit.DODGE_TNT);
			return;
		}
		if (retaliate(level, self, s)) {
			ins.exit(Instrument.Exit.RETALIATE);
			return;
		}
		if (liquids.tick(this, level, self, s, target)) {
			ins.exit(Instrument.Exit.LIQUIDS);
			return;
		}
		if (target == null) {
			walker.stopMining(level, self);
			self.setSprinting(false);
			// nobody around: top up the food bar and mend the gear (1.10)
			if (!eating && hungry(s, false) && hasSteak(self, s)) {
				startEating(self, s, foodFor(self, s));
				ins.exit(Instrument.Exit.IDLE_EAT);
				return;
			}
			if (mending.tick(level, self, s, stats, true)) {
				ins.exit(Instrument.Exit.IDLE_MEND);
				return;
			}
			stopUsing(self);
			ins.exit(Instrument.Exit.IDLE);
			return;
		}

		double dist = self.distanceTo(target);
		if (dist > s.followRange) {
			if (readPearl(level, self, s)) { // far off: a pearl after theirs still beats walking
				ins.exit(Instrument.Exit.FAR_PEARL);
				return;
			}
			chase(level, self, s);
			ins.exit(Instrument.Exit.CHASE);
			return;
		}
		ins.add(Instrument.C.IN_RANGE);
		farming.reset();
		if (towerState == 0) walker.stopMining(level, self); // (a tower in progress may be digging)
		pointTrackers(level, self, s);
		aim(self, s, target);
		if (reactionLeft > 0) {
			reactionLeft--;
			holdWeapon(self, s);
			ins.exit(Instrument.Exit.REACTION);
			return;
		}
		stats.markStart(level.getGameTime());
		combatPrev = true;
		ins.engaged();
		if (s.learn) learnTick(self, s, target);
		if (s.learn) ins.intentActive(episode.action);
		// mid elytra dive the tactic flies the bot; it lands (chestplate back on) before healing or anything else
		if (tactic.gliding()) {
			tactic.tick(this, level, self, s, target, dist);
			ins.exit(Instrument.Exit.GLIDING);
			return;
		}
		if (heal(level, self, s, dist)) {
			ins.exit(Instrument.Exit.HEAL);
			return;
		}
		// 2.6.2: their pearl comes last of the urgent things (after dodging, hitting back, liquids, healing), and only
		// while they are out of reach: a player still in reach is hit, not left for where their pearl will land
		if (dist > s.reach + 1.5 && readPearl(level, self, s)) {
			ins.exit(Instrument.Exit.PEARL_READ);
			return;
		}
		// worn Mending gear (armor first of all): bottles at the feet whenever it has a moment (1.12: mid-fight too,
		// like players do - a few blocks of room is enough, and when the armor is nearly gone even less)
		boolean closing = target.getKnownMovement().horizontalDistanceSqr() > 0.01
			&& target.getKnownMovement().dot(self.position().subtract(target.position())) > 0;
		float worn = Mending.worst(self);
		boolean room = dist > 4.5 && !(closing && dist < 6.5) || worn < 0.25F && dist > 3.2;
		if (mending.tick(level, self, s, stats, room)) {
			retreat(self);
			ins.exit(Instrument.Exit.MENDING);
			return;
		}
		if (escape(level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.ESCAPE);
			return;
		}
		// a long drop costs hearts: deeper the healthier it is (fall damage is the drop minus 3)
		float hpNow = self.getHealth();
		walker.maxDrop = hpNow >= 14F ? 8 : hpNow >= 10F ? 6 : hpNow >= 7F ? 4 : 3;
		if (climb(level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.CLIMB);
			return;
		}
		if (tower(level, self, s, target)) {
			ins.exit(Instrument.Exit.TOWER);
			return;
		}
		if (buffs(level, self, s)) {
			ins.exit(Instrument.Exit.BUFFS);
			return;
		}
		if (mobility.tick(this, level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.MOBILITY);
			return;
		}
		// 1.15: a crossbow being loaded keeps loading; a loaded one is a free shot from mid range
		if (crossbow.charging() && crossbow.reload(this, level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.CROSSBOW_LOADING);
			return;
		}
		// crystal: the kit's slow falling bolts are for a target already up in the air (it floats there for the crystals)
		boolean boltNow = !"crystal".equals(s.style) || !target.onGround() && target.getDeltaMovement().y > -0.3;
		// 2.0: the cart kit keeps a loaded crossbow for "rail, cart, fire, crossbow" when it has flint and steel
		if ("tnt_cart".equals(s.style) && BotInventory.has(s.inventory, Items.FLINT_AND_STEEL)) boltNow = false;
		if (boltNow && crossbow.fire(this, level, self, s, target, dist, "crystal".equals(s.style) ? 6.0 : 4.5, 30.0)) {
			ins.exit(Instrument.Exit.CROSSBOW_FIRE);
			return;
		}
		if (tactic.tick(this, level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.TACTIC);
			return;
		}
		ins.add(Instrument.C.TACTIC_DECLINED);
		if (crossbow.reload(this, level, self, s, target, dist)) {
			ins.exit(Instrument.Exit.CROSSBOW_RELOAD);
			return;
		}
		ins.exit(Instrument.Exit.MELEE);
		holdWeapon(self, s);
		melee(level, self, s, target, dist, true);
	}

	// ------------------------------------------------------------------ targeting and aiming


	/**
	 * Turns head and body toward the target's chest like a hand on a mouse: it aims where the target was a moment
	 * ago (tracking lag), closes a fixed share of the remaining error each tick (capped by turn speed), overshoots
	 * big flicks a little and has a small tremor. Higher levels: less lag, faster correction, less tremor.
	 */
	void aim(Mannequin self, BotSettings s, Entity t) {
		RandomSource r = self.getRandom();
		float skill = BotSettings.skill(s.power());
		if (--aimTimer <= 0) {
			aimTimer = 6 + r.nextInt(10);
			aimYawGoal = (r.nextFloat() * 2 - 1) * s.aimError;
			aimPitchGoal = (r.nextFloat() * 2 - 1) * s.aimError * 0.5F;
		}
		aimYawOff += (aimYawGoal - aimYawOff) * 0.25F;
		aimPitchOff += (aimPitchGoal - aimPitchOff) * 0.25F;
		double lag = 1.5 * (1 - skill);
		Vec3 at = aimPoint(self, t).subtract(t.getDeltaMovement().scale(lag));
		Vec3 eye = self.getEyePosition();
		double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
		double horiz = Math.sqrt(dx * dx + dz * dz);
		float wantYaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90F + aimYawOff;
		float wantPitch = (float) (-(Mth.atan2(dy, horiz) * Mth.RAD_TO_DEG)) + aimPitchOff;
		float err = Mth.wrapDegrees(wantYaw - self.getYRot());
		float perr = wantPitch - self.getXRot();
		// Players don't track every tick: while the crosshair is on the body they leave the mouse alone and
		// correct in bursts once it drifts off (1.6 video study: median turn speed ~5 deg/s, ~60% of fast turns
		// are corrected back right after). Deadzone = part of the target's angular half-width.
		double d = Math.max(0.8, self.distanceTo(t));
		float half = (float) Math.toDegrees(Math.atan2(t.getBbWidth() * 0.5, d));
		float dead = half * (0.3F + 0.35F * (1 - skill)) * tuner.dead;
		if (!aimCorrecting && (Math.abs(err) > dead || Math.abs(perr) > dead * 2.5F)) aimCorrecting = true;
		else if (aimCorrecting && Math.abs(err) < dead * 0.3F && Math.abs(perr) < dead) aimCorrecting = false;
		float gain = aimCorrecting ? Math.min(1F, (0.5F + 0.4F * skill) * tuner.gain) : 0F;
		float step = err * gain;
		// a big error is closed with one fast flick - as often as the kit's players flick (1.9 study: flicks per
		// minute, a token every so often); a flick usually carries past the target and gets pulled back (overshoot,
		// the players' flick-back share). Out of tokens, the error is closed at the normal correction speed.
		if (s.aimTargets != null && s.aimTargets.length > 3) {
			flickTokens = Math.min(2F, flickTokens + s.aimTargets[3] / 1200F);
		} else {
			flickTokens = 2F;
		}
		if (aimCorrecting && Math.abs(err) > 15F && flickTokens >= 1F) {
			flickTokens -= 1F;
			stats.inc("aim_flick");
			if (r.nextFloat() < s.flickBack) {
				step = err * (1.08F + 0.17F * r.nextFloat() * (1.2F - 0.4F * skill));
				stats.inc("aim_overshoot");
			} else {
				step = err;
			}
		}
		float tremor = (float) r.nextGaussian() * (0.08F + 0.45F * (1 - skill));
		float yaw = self.getYRot() + Compat.clamp(step, -s.turnSpeed, s.turnSpeed) + tremor;
		self.setYRot(yaw);
		self.setYHeadRot(yaw);
		self.setYBodyRot(Mth.approachDegrees(self.yBodyRot, yaw, 45F));
		// players correct height more lazily than direction (2026 study: tier-1 pitch p90 ~100 deg/s, ~50 pitch
		// flicks/min, about half of what a full-gain pitch gave the bot)
		float pitch = self.getXRot() + Compat.clamp(perr * Math.min(1F, gain * 0.65F * tuner.pitchGain), -s.turnSpeed, s.turnSpeed) + tremor * 0.4F;
		self.setXRot(Compat.clamp(pitch, -90F, 90F));
	}

	/** True when the bot's crosshair is actually on the target (a little leeway for the hitbox edge). */
	/**
	 * Did the crosshair land on them? Like vanilla picking: the view ray has to reach their hitbox before it
	 * reaches a block, so a target behind a block edge (in a hole, below a ledge) is only hit where it shows.
	 */
	private static boolean onTarget(Mannequin self, Entity t, double reach) {
		Vec3 eye = self.getEyePosition();
		AABB box = t.getBoundingBox().inflate(0.2);
		if (box.contains(eye)) return true;
		Vec3 end = eye.add(self.getViewVector(1F).scale(reach + 1.0));
		var hit = box.clip(eye, end);
		if (hit.isEmpty()) return false;
		var block = self.level().clip(new net.minecraft.world.level.ClipContext(eye, hit.get(),
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		return block.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
	}

	/** True when nothing solid lies between the bot's eyes and the point. */
	/** 2.8.8, measurement only: what stops the eye-to-eye ray when the target is not seen (the block's id, or why not). */
	static String noLosBlock(Mannequin self, Entity t) {
		try {
			var hit = self.level().clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), t.getEyePosition(),
				net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
			if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return "eye_ray_clear";
			var bh = (net.minecraft.world.phys.BlockHitResult) hit;
			var id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(self.level().getBlockState(bh.getBlockPos()).getBlock()).getPath();
			boolean inside = bh.isInside() || bh.getBlockPos().equals(BlockPos.containing(self.getEyePosition()));
			return inside ? "eye_inside:" + id : id;
		} catch (RuntimeException e) {
			return "error";
		}
	}

	private static boolean clear(Mannequin self, Vec3 point) {
		var hit = self.level().clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), point,
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
	}

	/**
	 * Where to put the crosshair: the chest, as players do, unless a block hides it. A target down in a hole or
	 * just below a ledge often shows only its head (or only its legs from below): then aim at the part that shows.
	 * Vanilla's line of sight (eye to eye) calls such a target hidden, which made bots stop attacking enemies
	 * below them (1.9).
	 */
	static Vec3 aimPoint(Mannequin self, Entity t) {
		AABB b = t.getBoundingBox();
		double cx = (b.minX + b.maxX) / 2, cz = (b.minZ + b.maxZ) / 2;
		Vec3 chest = t.getEyePosition().subtract(0, 0.35, 0);
		if (clear(self, chest)) return chest;
		Vec3[] parts = {
			t.getEyePosition(),
			new Vec3(cx, b.maxY - 0.12, cz),          // top of the head
			new Vec3(cx, b.minY + 0.5, cz),           // legs
		};
		for (Vec3 p : parts) if (clear(self, p)) return p;
		return chest;
	}

	/** Some part of the target can be seen (chest, eyes, top of the head or legs). */
	static boolean canSeeTarget(Mannequin self, Entity t) {
		if (self.hasLineOfSight(t)) return true;
		AABB b = t.getBoundingBox();
		double cx = (b.minX + b.maxX) / 2, cz = (b.minZ + b.maxZ) / 2;
		return clear(self, t.getEyePosition().subtract(0, 0.35, 0)) || clear(self, new Vec3(cx, b.maxY - 0.12, cz))
			|| clear(self, new Vec3(cx, b.minY + 0.5, cz));
	}

	/** One reaction time in ticks: log-normal around the level's average, like human reaction times. */
	static int sampleReaction(BotSettings s, RandomSource r) {
		if (s.reactionTicks <= 0) return 0;
		double v = s.reactionTicks * Math.exp(0.25 * r.nextGaussian());
		int n = (int) Math.floor(v);
		if (r.nextDouble() < v - n) n++;
		return Compat.clamp(n, 1, s.reactionTicks * 3);
	}

	/** Timing noise for the next swing and crit jump: humans don't click on the exact tick every time. */
	private void nextSwingNoise(Mannequin self, BotSettings s, int cooldown) {
		RandomSource r = self.getRandom();
		float skill = BotSettings.skill(s.power());
		float x = r.nextFloat();
		float wide = 1F - skill;                                       // 0.75 at level 0, 0 at level 100
		// the top band clicks on time far more often: the late +1/+2 tick swings shrink toward level 100 (1.9)
		float late = 1F - 0.5F * BotSettings.elite(s.power());
		swingJitter = x < 0.12F * wide + 0.03F ? -1 : x < 1F - 0.45F * late ? 0 : x < 1F - 0.15F * late ? 1 : 2;
		// hurt and low level: panic clicking well before the sword is charged
		if (self.getHealth() < self.getMaxHealth() * 0.4F && r.nextFloat() < 0.25F * (1F - s.utility)) {
			swingJitter = -Math.round(cooldown * 0.45F);
			stats.inc("panic_click");
		}
		float y = r.nextFloat();
		critLead = y < 0.15F * wide + 0.05F ? 10 : y < 0.25F * wide + 0.12F ? 6 : 8;
		skipCrit = r.nextFloat() < 0.05F + 0.2F * wide - 0.03F * BotSettings.elite(s.power());
	}

	void lookAt(Mannequin self, BotSettings s, Vec3 at, float yawOff, float pitchOff) {
		Vec3 eye = self.getEyePosition();
		double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
		double horiz = Math.sqrt(dx * dx + dz * dz);
		float wantYaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90F + yawOff;
		float wantPitch = (float) (-(Mth.atan2(dy, horiz) * Mth.RAD_TO_DEG)) + pitchOff;
		face(self, wantYaw, s.turnSpeed);
		self.setXRot(Compat.clamp(Mth.approachDegrees(self.getXRot(), wantPitch, s.turnSpeed), -90F, 90F));
	}

	static void face(Mannequin self, float yaw, float speed) {
		float y = Mth.approachDegrees(self.getYRot(), yaw, speed);
		self.setYRot(y);
		self.setYHeadRot(y);
		self.setYBodyRot(Mth.approachDegrees(self.yBodyRot, y, 45F));
	}

	Consumer<Float> turner(Mannequin self, BotSettings s) {
		return yaw -> face(self, yaw, Math.max(30F, s.turnSpeed));
	}

	float yawError(Mannequin self, Entity t) {
		return Math.abs(Mth.wrapDegrees(Walker.yawTo(self.position(), t.position()) - self.getYRot()));
	}

	// ------------------------------------------------------------------ hunting a far target

	private void chase(ServerLevel level, Mannequin self, BotSettings s) {
		stopUsing(self);
		if (!Farming.hasTracker(s.inventory, self)) {
			ins.add(Instrument.C.CHASE_FARMING_TICKS); // 2.8.9 measurement only
			farming.tick(level, self, s, walker, turner(self, s));
			return;
		}
		farming.reset();
		boolean dig = Farming.mayMine(level, s);
		ItemStack pick = findInHandsOrInv(self, s, st -> st.is(ItemTags.PICKAXES));
		if (walker.isMining()) {
			BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.PICKAXES));
		} else {
			BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ModItems.PLAYER_TRACKER));
		}
		pointTrackers(level, self, s);
		double dist = self.distanceTo(target);
		if (s.usePearls && dist < 45 && pearl(level, self, s, target.position(), dist, Supplies.Use.CONVENIENCE)) return;
		walker.tick(level, self, target.position(), 2.0, s.sprint, true, dig, pick, turner(self, s));
		if (self.getXRot() != 0) self.setXRot(Mth.approachDegrees(self.getXRot(), 0F, 10F));
	}

	/** Bots are not players, so nothing keeps their chunks loaded when the player is far away. */
	private static void keepLoaded(ServerLevel level, Mannequin self) {
		if (level.getGameTime() % 20 != 0) return;
		Player near = level.getNearestPlayer(self, 64);
		if (near == null) {
			//#if MC >= 26.1
			level.getChunkSource().addTicketWithRadius(TicketType.ENDER_PEARL, ChunkPos.containing(self.blockPosition()), 2);
			//#else
			//$$ level.getChunkSource().addTicketWithRadius(TicketType.ENDER_PEARL, new ChunkPos(self.blockPosition()), 2);
			//#endif
		}
	}

	private void pointTrackers(ServerLevel level, Mannequin self, BotSettings s) {
		if (level.getGameTime() % 10 != 0 || target == null) return;
		for (EquipmentSlot hand : new EquipmentSlot[]{EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
			ItemStack st = self.getItemBySlot(hand);
			if (st.is(ModItems.PLAYER_TRACKER)) PlayerTrackerItem.point(st, level, target);
		}
	}

	// ------------------------------------------------------------------ melee

	/** Holds the kit's main weapon unless it already holds a weapon. */
	void holdWeapon(Mannequin self, BotSettings s) {
		ItemStack main = self.getMainHandItem();
		if (main.is(Items.SHIELD) && self.isUsingItem()) return; // blocking with a main-hand shield right now
		if (Kits.isPrimaryWeapon(s.weaponKit(), main)) return;
		// a blade first when the kit has one (the spear only comes out for its reach or a dash: pickMelee)
		if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> Kits.isPrimaryWeapon(s.weaponKit(), st)
			&& (st.is(ItemTags.SWORDS) || st.is(ItemTags.AXES)))) return;
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> Kits.isPrimaryWeapon(s.weaponKit(), st))) {
			// kit has no weapon: anything sword- or axe-like, else empty hand
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.SWORDS) || st.is(ItemTags.AXES))) {
				if (!main.isEmpty() && !main.is(Items.MACE) && !main.has(DataComponents.PIERCING_WEAPON)) {
					BotInventory.add(s.inventory, main.copy());
					self.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				}
			}
		}
	}

	/**
	 * The melee weapon for this distance (1.13), with every melee weapon it carries in mind - sword, axe, spear:
	 * the spear only while they stand in its reach band (out past sword reach, not inside its minimum reach), a
	 * blade (the sword, else the axe) any closer. Switching resets the swing charge like a player's hotbar change,
	 * and the bands overlap a little so it doesn't flicker between them. A spear dash (lunge, charge) is the
	 * tactics' business and is not touched here.
	 */
	private void pickMelee(Mannequin self, BotSettings s, double reach) {
		if (self.isUsingItem()) return;
		ItemStack main = self.getMainHandItem();
		boolean mainSpear = main.has(DataComponents.PIERCING_WEAPON);
		boolean mainBlade = main.is(ItemTags.SWORDS) || main.is(ItemTags.AXES);
		if (!mainSpear && !mainBlade) return; // a mace, a bow, a tool... the tactic in charge holds those
		ItemStack spear = mainSpear ? main : ItemStack.EMPTY;
		boolean sword = main.is(ItemTags.SWORDS), axe = main.is(ItemTags.AXES);
		for (ItemStack st : s.inventory) {
			if (spear.isEmpty() && st.has(DataComponents.PIERCING_WEAPON)) spear = st;
			sword |= st.is(ItemTags.SWORDS);
			axe |= st.is(ItemTags.AXES);
		}
		if (spear.isEmpty() || !sword && !axe) return; // one kind of melee weapon: nothing to choose
		//#if MC >= 26.1
		var range = self.getAttackRangeWith(spear);
		//#else
		//$$ AttackRange range = spear.getOrDefault(DataComponents.ATTACK_RANGE, self.entityAttackRange());
		//#endif
		double min = range.effectiveMinRange(self), max = range.effectiveMaxRange(self);
		boolean band = mainSpear
			? reach >= min + 0.05 && reach <= max && reach > s.reach - 0.15
			: reach >= min + 0.25 && reach <= max - 0.1 && reach > s.reach + 0.15;
		if (band && !mainSpear) {
			if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.has(DataComponents.PIERCING_WEAPON))) {
				ticksSinceAttack = 0;
				stats.inc("pick_spear");
			}
		} else if (!band && mainSpear) {
			boolean useSword = sword;
			if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> useSword ? st.is(ItemTags.SWORDS) : st.is(ItemTags.AXES))) {
				ticksSinceAttack = 0;
				stats.inc("pick_blade");
			}
		}
	}

	static int cooldownTicks(LivingEntity self) {
		// a mob has no attack speed: a player's empty hand
		double speed = self.getAttribute(Attributes.ATTACK_SPEED) == null ? 4 : self.getAttributeValue(Attributes.ATTACK_SPEED);
		return Math.max(1, (int) Math.round(20.0 / Math.max(0.1, speed)));
	}

	static double reachTo(Mannequin self, Entity t) {
		return Math.sqrt(t.getBoundingBox().distanceToSqr(self.getEyePosition()));
	}

	/**
	 * Approach, strafe, shield and swing. move=false lets a tactic handle movement itself.
	 * Techniques (from 1.9+ sword/axe PvP guides): spacing at the edge of reach while the sword recharges,
	 * jump reset when knocked back, W-tap / S-tap after sprint hits, jump crits and crit punishing,
	 * shield raised only when the enemy has a charged hit, axe swap to disable a raised shield,
	 * zig-zag against a drawn bow, and blocking off a combo with a placed block.
	 */
	void melee(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist, boolean move) {
		RandomSource random = self.getRandom();
		pickMelee(self, s, reachTo(self, t));
		int cooldown = cooldownTicks(self);
		int needTicks = needTicks(self, s);
		boolean ready = ticksSinceAttack >= needTicks;
		double reach = reachTo(self, t);
		boolean los = canSeeTarget(self, t);
		boolean targetCharged = chargeOf(t) > 0.9F;
		if (s.dive > 0) watchDelay(self, t);
		if (s.ways > 0) watchWays(self, s, t, reach, random);
		boolean crits = (s.ways == 1 || s.ways == 2) && critWay && reach < s.reach + 0.8; // 2.8.16: the crit way, up close
		boolean backed = s.retreatMax > 0 && retreatLimit(self, s, t);
		// 2.8.15 (dive): ticks until their next hit counts, and whether it is safe to be close now
		int theirs = s.dive > 0 ? Math.max(0, Math.round((0.9F - chargeOf(t)) * cooldownTicks(t))) : 0;
		boolean diveIn = s.dive > 0 && IntentMask.diveIn(needTicks - ticksSinceAttack, theirs, s.diveLead);
		boolean targetAirborne = !t.onGround() && !t.isInWater();
		boolean targetBlocking = t.isBlocking();
		if (targetBlocking) {
			blockSeen++;
		} else {
			if (blockSeen > 0) blockReact = sampleReaction(s, random);
			blockSeen = 0;
		}
		boolean seesBlock = targetBlocking && blockSeen > blockReact; // noticed the shield after a reaction time
		trackHits(self, t);
		if (doubleCritArm > 0) doubleCritArm--;
		if (!targetAirborne) kbHoldTicks = 0;
		if (sHoldCooldown > 0) sHoldCooldown--;
		if (shieldWindow > 0) shieldWindow--;
		// does this target jump-reset our hits? (they jump within two ticks of a hit taken on the ground)
		if (jrCheck > 0) {
			// a jump reset: up in the air, yet barely pushed away (players' own movement, as the client reports it)
			Vec3 km = t.getKnownMovement();
			Vec3 away = t.position().subtract(self.position());
			double push = away.horizontalDistanceSqr() > 1e-4 ? (km.x * away.x + km.z * away.z) / Math.sqrt(away.horizontalDistanceSqr()) : 0;
			boolean jumped = !t.onGround() && km.y > 0.3 && push < 0.25;
			if (jumped || --jrCheck == 0) {
				if (jrWasGround) targetJumpResets += ((jumped ? 1F : 0F) - targetJumpResets) * 0.25F;
				jrCheck = 0;
			}
		}
		// their swing just went off (the charge dropped): their shield needs 5 ticks to come back up (shield guide)
		float charge0 = chargeOf(t);
		if (lastTargetCharge > 0.8F && charge0 < 0.3F) shieldWindow = 5;
		lastTargetCharge = charge0;

		if (!move) ins.meleeReason(Instrument.MR.NO_MOVE); // 2.8.6 measurement only
		if (move) {
			boolean useNav = !los || dist > 7 || (Math.abs(t.getY() - self.getY()) > 1.5 && dist > 3);
			if (useNav) ins.meleeReason(!los ? Instrument.MR.NAV_NO_LOS : dist > 7 ? Instrument.MR.NAV_FAR : Instrument.MR.NAV_HEIGHT);
			if (useNav && !los) ins.noLosHit(noLosBlock(self, t)); // 2.8.8 measurement only
			boolean wantSprint = s.sprint && dist > 2.0 && !sprintResetPending && sTap <= 0;
			if (useNav) {
				walker.tick(level, self, t.position(), Math.max(1.0, s.reach - 0.8), wantSprint, false, false, ItemStack.EMPTY, turner(self, s));
				if (walker.loops != seenLoops) {
					seenLoops = walker.loops;
					stats.inc("path_loop"); // went round in circles: that stretch is avoided and another way planned
				}
				self.setSprinting(wantSprint && self.isSprinting());
			} else {
				walker.reset();
				float forward;
				// they drink or eat: they're slow and can't swing, so walk in and hit them away (pot/nethpot guides)
				boolean targetHealing = BotSettings.knows(self, s, "punish_heal", LV_PUNISH_HEAL, true) && t.isUsingItem()
						&& (t.getUseItem().has(DataComponents.FOOD) || t.getUseItem().is(Items.POTION));
				// hold S before their sprint hit lands instead of after it (sword guide: "hold S before you get stunned")
				if (BotSettings.knows(self, s, "s_hold", LV_S_HOLD, false) && sHoldCooldown <= 0 && sTap <= 0 && !ready && targetCharged && t.isSprinting()
						&& reach > 2.4 && reach < 3.9) {
					Vec3 closing = t.getKnownMovement().subtract(self.getDeltaMovement());
					if (closing.dot(self.position().subtract(t.position()).normalize()) > 0.05 && clean(self, s, "s_hold", LV_S_HOLD, false)) {
						sTap = 3;
						sHoldCooldown = 30;
						stats.inc("s_hold");
					}
				}
				// 1.18 backstep behind the shield: their charged hit is coming and ours isn't ready - shield up and step
				// back out of it (it lands on the shield, then their swing is spent)
				if (shieldStepCooldown > 0) shieldStepCooldown--;
				if (BotSettings.knows(self, s, "shield_backstep", 480, false) && shieldStepCooldown <= 0 && sTap <= 0 && !ready && targetCharged && reach < 3.3 && shieldCooldown <= 0
						&& self.getOffhandItem().is(Items.SHIELD) && clean(self, s, "shield_backstep", 480, false) && raiseShield(self, s)) {
					sTap = 3;
					shieldStepCooldown = 40;
					stats.inc("shield_backstep");
				}
				if (targetHealing && sTap <= 0) {
					forward = 1F;
					stats.inc("punish_heal_ticks");
				} else if (sTap > 0) {
					sTap--;
					forward = -1F;                                   // S-tap: step back after a hit to keep the gap
				} else if (s.spacing && !ready && reach < s.reach + 0.6) {
					forward = reach < s.reach - 0.2 ? -0.8F : 0F;     // spacing: wait just outside their reach
				} else if (reach > s.reach - 0.3) {
					forward = 1F;
				} else {
					forward = dist < 1.6 ? -0.5F : 0.35F;
				}
				float side = 0F;
				boolean special = true;
				boolean noAxe = !s.axeSwap || findInHandsOrInv(self, s, st -> st.is(ItemTags.AXES)).isEmpty();
				if (seesBlock && noAxe && s.utility >= 0.5F) {
					// backstab: a shield only covers the front, so circle around to its back
					side = strafeDir;
					forward = reach > s.reach - 0.3 ? 0.6F : 0F;
					if (self.horizontalCollision) strafeDir = -strafeDir;
				} else if (s.dodge && t.isUsingItem() && (t.getUseItem().is(Items.BOW) || t.getUseItem().is(Items.CROSSBOW)) && dist > 5) {
					if (--strafeTimer <= 0) {                        // zig-zag against a drawn bow
						strafeDir = -strafeDir;
						strafeTimer = 5 + random.nextInt(6);
					}
					side = strafeDir;
					forward = 1F;
				} else {
					special = false;
					if (s.strafe && dist < s.reach + 2.5) {
						if (--strafeTimer <= 0) {
							strafeDir = random.nextBoolean() ? 1F : -1F;
							// top players change direction about 3 times a second (2026 study): shorter runs up top
							int span = Math.max(8, Math.round(28 - 18 * BotSettings.elite(s.power())));
							// 1.14 feedback: once it has watched this player long enough, their rhythm pulls the runs
							// (and the share of standing still) toward their own
							float[] fb = s.learn ? MoveLearner.feedback(s.style) : new float[]{0F, 0F, 0F};
							float meanRun = 6 + span / 2F, still = 0.12F;
							// 1.14 community study: up top the runs and the pauses follow the clips of this kit's players
							KitProfile.P kp = KitProfile.of(s.kit, s.style);
							float el = BotSettings.elite(s.power());
							meanRun += (kp.strafeRun() - meanRun) * el;
							still += (0.12F * kp.calm() / 0.5F - still) * el;
							if (fb[0] > 0) {
								meanRun = (1 - fb[0]) * meanRun + fb[0] * fb[1];
								still = (1 - fb[0]) * still + fb[0] * fb[2];
							}
							strafeTimer = Math.max(3, Math.round(meanRun * (0.5F + random.nextFloat())));
							// uneven like a real player: speeds vary and now and then they just stand still
							strafeMag = random.nextFloat() < still ? 0F : 0.5F + 0.5F * random.nextFloat();
						}
						side = strafeDir * strafeMag;
					}
				}
				// counter-strafe: flip direction just before the swing is ready so their aim slides off
				if (!special && s.hitSelect && side != 0F && needTicks - ticksSinceAttack == 2 && reach < s.reach + 1.0) {
					stats.inc("counter_strafe");
					strafeDir = -strafeDir;
					side = -side;
				}
				ins.meleeReason(special ? (seesBlock && noAxe && s.utility >= 0.5F ? Instrument.MR.BACKSTAB : Instrument.MR.BOW_DODGE)
					: !s.learn ? Instrument.MR.LEARNING_OFF : sTap > 0 ? Instrument.MR.STAP : Instrument.MR.STAGE_RAN); // 2.8.6 measurement only
				// 2.8.4 experiment: the intent resumes after a suspension - check the health bands first
				if (!special && s.learn && sTap <= 0 && s.resumeMinGap > 0 && rvGapTicks > 0 && rvHadExec && episode.state >= 0) resumeCheck(self, s, t);
				// 2.7.0: the Learner's intent (see IntentMask) rules which radial direction the footwork may take
				Learner.Intent intent = crits ? Learner.Intent.MECH : episode.action;
				IntentMask mask = IntentMask.of(intent, ready || diveIn, reach, s.reach);
				double toX = t.getX() - self.getX(), toZ = t.getZ() - self.getZ();
				if (!special && s.learn && sTap <= 0) {
					float insF0 = forward, insS0 = side; // 2.6.4 measurement only
					// the coded techniques stay as they are; the coded footwork may not point where the intent forbids:
					// its radial part is taken out (what is left goes around the target)
					boolean projected = false;
					// 2.8.12: the intent steers in and out itself; walking in on a healing target stays as it is
					if (s.directIntent && s.spacing && !targetHealing && !crits) forward = s.dive > 0 ? IntentMask.dive(diveIn, reach, s.reach, strikeAt, s.dive) : IntentMask.steer(intent, ready, reach, s.reach, forward);
					if (mask.forbids(IntentMask.direction(forward, side, self.getYRot(), toX, toZ))) {
						float[] fs = IntentMask.withoutRadial(forward, side, self.getYRot(), toX, toZ);
						forward = fs[0];
						side = fs[1];
						projected = true;
					}
					ins.intentBlock(intent, mask, insF0, insS0, forward, side, projected);
					smBlock = true;
					smMask = mask;
				}
				if (!special && s.learn && sTap <= 0 && stillJump <= 0 && reach < 5 && s.ways == 0) { // 2.8.16: the two ways are the footwork
					// learned footwork (MoveLearner): in a share of the plain moments, more as it learns, only what the
					// intent allows
					ins.footBlock();
					MoveLearner.Episode me = moveEpisode;
					// 2.8.1: when the footwork option ends. A learned pick runs for 6 ticks it was actually applied
					// (OptionClock k, the SMDP time); it ends early when the intent above it changed (its reward under the
					// new intent is not the old state's), or after 6 footwork-block ticks in a row it was not executed
					// (2.8.2: held back by the mask, or applied and changed by later code; else a pick the mask forbids for
					// good would hold the slot). Not a penalty: k > 0 updates with the executed return, k = 0 skips. The coded footwork (no pick) gets its next chance
					// after 6 block ticks.
					boolean intentChanged = me.state >= 0 && me.intent != intent;
					String endWhy = me.state < 0 ? "decision" : intentChanged ? "intent_change"
						: me.action >= 0 ? clock.foot.k >= MoveLearner.DECIDE_EVERY ? "decision" : me.expiredRun >= MoveLearner.DECIDE_EVERY ? "expired" : null
						: --me.timer <= 0 ? "decision" : null;
					if (endWhy != null) {
						int st = MoveLearner.state(MoveLearner.situation(reach, ready, targetCharged), intent);
						// what the intent allows now (also the next state's options for the update below)
						boolean[] allowed = new boolean[MoveLearner.ACTIONS];
						for (int a = 0; a < MoveLearner.ACTIONS; a++) {
							float f = MoveLearner.MOVES[a][0], sd = MoveLearner.MOVES[a][1] * (side != 0F ? Math.abs(side) : 1F);
							allowed[a] = !mask.forbids(IntentMask.direction(f, sd, self.getYRot(), toX, toZ));
						}
						// 2.8.0, SMDP: the last pick is paid with its return over the ticks it was applied (OptionClock), and
						// bootstraps with 0.6^(k/6); a pick never applied (the mask expired it at once) is not learned from
						if (me.state >= 0 && me.action >= 0) {
							OptionClock.Ret o = clock.foot;
							if (o.k > 0) {
								float disc = o.bootstrap();
								boolean insApplied = MoveLearner.update(s.style, me.state, me.action, (float) o.r, disc, st, allowed);
								ins.moveUpdate((float) o.r, insApplied, o.k, disc, false);
							} else {
								ins.moveSkipped();
							}
						}
						me.state = st;
						me.timer = MoveLearner.DECIDE_EVERY;
						me.expiredRun = 0;
						// none at all while it is still watching (the 1.13 footwork as it was), then a growing share
						// 2.7.1: the share of learned picks is apart from the human prior: a style never watched still tries
						// its own footwork a little (bot against bot), so its own learning can start
						float human = MoveLearner.humanConfidence(s.style), own = MoveLearner.selfConfidence(s.style);
						float share = MoveLearner.share(human, own);
						boolean fallback = false;
						me.action = -1;
						if (random.nextFloat() < share) {
							me.action = MoveLearner.choose(s.style, st, s, allowed, PolicyRng.of(self.getUUID(), "footwork", footRng.next()));
							fallback = me.action < 0; // nothing allowed: the coded footwork stays
						}
						me.intent = intent;
						if (me.action >= 0) stats.inc("footwork_" + MoveLearner.NAMES[me.action]);
						clock.foot.start();
						ins.moveDecision(human, own, share, MoveLearner.priorWeight(s.style), me.action, st, self.level().getGameTime(), self, t,
							intent, allowed, fallback, endWhy);
					}
					if (me.action >= 0) {
						smFootPick = true; // counted at the end of the tick (endTick): executed or not
						float nf = MoveLearner.MOVES[me.action][0], ns = MoveLearner.MOVES[me.action][1] * (side != 0F ? Math.abs(side) : 1F);
						if (mask.forbids(IntentMask.direction(nf, ns, self.getYRot(), toX, toZ))) {
							ins.moveExpired(intent); // the mask changed since the pick (the swing got ready...): coded this tick
						} else {
							float insF0 = forward, insS0 = side; // 2.6.4 measurement only
							forward = nf;
							side = ns;
							ins.moveTick(insF0, insS0, forward, side);
							smMoveApplied = true;
							smMoveF = forward;
							smMoveS = side;
						}
					}
				}
				// 2.8.16: they stand still (half a second): steps in from the crit jump on, else the hit would only reach them after landing, and be no crit.
				// Not against one who moves: he comes in himself, and stepping in as well lost 0.13 against 0.74
				if (crits && stands >= 10 && !skipCrit && sTap <= 0 && !special && !targetHealing && needTicks - ticksSinceAttack <= critLead) forward = reach > 2.3 ? 1F : 0F;
				// 2.8.16: it has backed off far enough: around them instead (whatever wanted to go back: footwork, S-tap, shield step)
				if (backed && IntentMask.direction(forward, side, self.getYRot(), toX, toZ) == IntentMask.AWAY) {
					float[] fs = IntentMask.withoutRadial(forward, side, self.getYRot(), toX, toZ);
					forward = fs[0];
					side = Math.abs(fs[1]) < 0.4F ? strafeDir : fs[1];
				}
				self.zza = forward;
				self.xxa = side;
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				// 2.8.16 crit way: no sprint from the jump to the hit (a hit while sprinting is no crit)
				boolean critRun = (crits || s.ways == 5 && reach < s.reach + 0.8) && needTicks - ticksSinceAttack <= critLead;
				self.setSprinting(wantSprint && forward > 0.5F && !critRun);
				if (stillJump > 0) {
					stillJump--;
					if (!self.onGround()) {
						self.zza = Math.min(self.zza, 0F);
						self.setSprinting(false);
					}
				}
				// double crit: land from a crit and jump straight back up while they try to punish it
				if (doubleCritArm > 0 && self.onGround() && s.jumpCrits && reach < s.reach + 0.8 && (targetAirborne || targetCharged)
					&& clean(self, s, "double_crit", LV_DOUBLE_CRIT, false)) {
					doubleCritArm = 0;
					self.setJumping(true);
					self.setSprinting(false);
					stillJump = 10; // straight up: no drifting into them
					stats.inc("double_crit");
				}
				// standing crit: the sprint hit didn't send them away, so jump straight up and crit on the way down
				if (standingCritArm > 0 && --standingCritArm == 0 && self.onGround() && reach < s.reach + 0.4
					&& clean(self, s, "standing_crit", LV_STANDING_CRIT, false)) {
					self.setJumping(true);
					self.zza = 0F;
					self.setSprinting(false);
					stillJump = 10;
					stats.inc("standing_crit");
				}
			}
			// jump reset: jump the moment knockback lands to cancel most of it
			if (s.jumpReset && self.hurtTime >= 8 && self.hurtTime != lastHurtTime && self.onGround()
				&& self.getLastHurtByMob() == t && BotSettings.tech(random, 0.45F + 0.40F * s.utility)) {
				// 2.2: the timing is the hard part - about 30% at 300, 40% at 400, 70% at 650, nearly always at 900;
				// a missed one jumps a few ticks late, after the knockback has already landed
				if (random.nextFloat() < BotSettings.execution(s, 200, 900)) {
					stats.inc("jump_reset");
					self.setJumping(true);
					self.zza = 1F;
					self.setSprinting(s.sprint);
				} else {
					lateJump = 2 + random.nextInt(4);
					stats.inc("jump_reset_miss");
				}
			}
			if (lateJump > 0 && --lateJump == 0 && self.onGround()) self.setJumping(true);
			lastHurtTime = self.hurtTime;
			// jump crits timed to land as the sword finishes recharging
			// a jump peaks after ~6 ticks, so jump ~7 ticks early to be falling when the swing is ready
			int lead = needTicks - ticksSinceAttack;
			if (s.jumpCrits && !skipCrit && reach < s.reach + 0.8 && self.onGround() && lead <= critLead && lead >= critLead - 2) {
				self.setJumping(true);
				self.setSprinting(false); // sprinting cancels crits
			}
			sprintResetPending = false;
			// momentum break (shield guide): their shield just broke, so jump at once for a sword crit
			if (momentumBreak > 0 && self.onGround() && clean(self, s, "momentum_break", LV_MOMENTUM_BREAK, false)) {
				momentumBreak = 0;
				holdWeapon(self, s);
				self.setJumping(true);
				self.setSprinting(false);
				stats.inc("momentum_break");
			}
			// shield: only up while they hold a charged hit and we can't hit yet; never against a charged axe
			boolean hasShield = self.getOffhandItem().is(Items.SHIELD) || BotInventory.has(s.inventory, Items.SHIELD);
			boolean axeThreat = t.getMainHandItem().is(ItemTags.AXES) && targetCharged && s.utility >= 0.7F;
			boolean threat = targetCharged && reach < 4.0;
			// shield players drop the shield only for the swing and put it straight back (shield guide "insta shield")
			boolean flash = BotSettings.knows(self, s, "shield_flash", LV_SHIELD_FLASH, false) && "axe".equals(s.style) && reach < 4.5 && !targetBlocking;
			// a drawn bow at range: keep moving and put the shield up before the shot comes
			boolean bowThreat = t.isUsingItem() && (t.getUseItem().is(Items.BOW) || t.getUseItem().is(Items.CROSSBOW))
				&& dist > 4.5 && t.getTicksUsingItem() > 8 && self.hasLineOfSight(t);
			if (s.useShield && hasShield && bowThreat) {
				if (!self.isUsingItem() && raiseShield(self, s)) stats.inc("shield_vs_bow");
			} else if (s.useShield && hasShield && !ready && (threat || flash) && !axeThreat && needTicks - ticksSinceAttack > (flash ? 1 : 2)) {
				if (!self.isUsingItem() && raiseShield(self, s)) stats.inc(flash && !threat ? "shield_flash" : "shield");
			} else {
				stopShield(self);
			}
			if (blockOff(level, self, s, t)) return;
		}

		if (!los || yawError(self, t) > 30F) return;
		// punish a crit attempt: hit as soon as they leave the ground, even a little early
		boolean punish = s.hitSelect && targetAirborne && t.getDeltaMovement().y > 0 && ticksSinceAttack >= cooldown * 0.8F;
		// shield guide: they just swung into our shield and theirs needs 5 ticks to come back up - answer at once,
		// even a tick or two before full charge
		boolean counter = BotSettings.knows(self, s, "shield_counter", LV_SHIELD_WINDOW, false) && shieldWindow > 0 && self.isBlocking() && ticksSinceAttack >= needTicks - 2;
		if (!ready && !punish && !counter) return;
		if (s.hitDelay > 0) {
			hitDelayed = reach <= s.reach ? hitDelayed + 1 : 0;
			if (hitDelayed <= s.hitDelay) return;
		}
		// 2.8.15: in and out - it could hit already, but goes in to where this swing wants to be (at most diveWait ticks),
		// only while they can not hit yet (or it takes the risk this time) and it is still getting nearer: once they back off or are knocked away, it takes the hit it has
		if (s.dive > 0 && !((s.ways == 1 || s.ways == 2) && critWay) && ready && !punish && !counter && reach <= s.reach && reach > strikeAt && strikeWait < s.diveWait && (theirs > 1 || strikeRisk)) {
			Vec3 to = t.position().subtract(self.position()).multiply(1, 0, 1);
			Vec3 rel = self.getKnownMovement().subtract(t.getKnownMovement());
			double nearer = to.lengthSqr() > 1e-4 ? (rel.x * to.x + rel.z * to.z) / to.length() : 0;
			if (nearer > 0.08) {
				if (strikeRisk && holdHp < 0) holdHp = self.getHealth() + self.getAbsorptionAmount();
				if (strikeWait++ == 0) stats.inc("dive_hold");
				return;
			}
		}
		// golden rule of knockback (Theobald, sword guide): a hit on someone falling only pushes them into the ground,
		// so wait (a few ticks at most) until they land or jump, unless it is a crit
		boolean selfFalling = self.fallDistance > 0 && !self.onGround();
		if (BotSettings.knows(self, s, "kb_hold", LV_KB_HOLD, true) && !punish && targetAirborne && t.getKnownMovement().y < -0.15 && !selfFalling
				&& kbHoldTicks < 6 && t.getHealth() > 6F && (kbHoldTicks > 0 || clean(self, s, "kb_hold", LV_KB_HOLD, true))) {
			if (kbHoldTicks++ == 0) stats.inc("kb_hold");
			return;
		}
		// a target that jump-resets every hit: hold the swing two ticks so their jump comes first and the hit lands
		// on the way up (more knockback, sword guide "delaying a sprint hit")
		if (BotSettings.knows(self, s, "delay_hit", LV_DELAY_HIT, false) && !punish && !delayedThisSwing && targetJumpResets > 0.4F && t.onGround()
				&& reach < s.reach - 0.2 && !selfFalling && (delayLeft > 0 || clean(self, s, "delay_hit", LV_DELAY_HIT, false))) {
			if (delayLeft == 0) {
				delayLeft = 3; // this tick and the next one wait, the third swings
				stats.inc("delay_hit");
			}
			if (--delayLeft > 0) return;
			delayedThisSwing = true;
		}
		// 1.18 shield jump + axe (shield/UHC guides): our shield up, jump, and come down swinging the axe - a crit
		// that also takes their shield down
		if (shieldJumpCooldown > 0) shieldJumpCooldown--;
		if (s.axeSwap && seesBlock && self.onGround() && BotSettings.knows(self, s, "shield_jump_axe", 520, false) && s.jumpCrits && reach <= s.reach + 0.3 && shieldJumpCooldown <= 0
			&& (self.getOffhandItem().is(Items.SHIELD) || BotInventory.has(s.inventory, Items.SHIELD))
			&& !findInHandsOrInv(self, s, st -> st.is(ItemTags.AXES)).isEmpty() && clean(self, s, "shield_jump_axe", 520, false) && raiseShield(self, s)) {
			self.setJumping(true);
			shieldJumpCooldown = 50;
			stats.inc("shield_jump_axe");
			return;
		}
		// shield up? swap to an axe for this one hit (attribute swap): it disables the shield for 5 seconds
		if (s.axeSwap && seesBlock && reach <= s.reach && !findInHandsOrInv(self, s, st -> st.is(ItemTags.AXES)).isEmpty()
			&& (self.getMainHandItem().is(ItemTags.AXES) || clean(self, s, "axe_swap", 200, true))
			&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.AXES))) {
			stats.inc("axe_swap");
		}
		if (seesBlock && !self.getMainHandItem().is(ItemTags.AXES) && inFrontOf(t, self) && s.utility >= 0.5F) return;
		ItemStack weapon = self.getMainHandItem();
		PiercingWeapon piercing = weapon.get(DataComponents.PIERCING_WEAPON);
		//#if MC >= 26.1
		double weaponReach = piercing != null ? self.getAttackRangeWith(weapon).effectiveMaxRange(self) : s.reach;
		//#else
		//$$ double weaponReach = piercing != null
		//$$ 	? weapon.getOrDefault(DataComponents.ATTACK_RANGE, self.entityAttackRange()).effectiveMaxRange(self) : s.reach;
		//#endif
		// spear reach swap (spear guides): the sword's hit with the spear's 4.5-block reach, swapping on the click
		boolean reachSwap = false;
		if (piercing == null && BotSettings.knows(self, s, "reach_swap", 340, true) && ready && reach > s.reach && reach <= 4.4 && "spear_mace".equals(s.style)
			&& (BotInventory.has(s.inventory, Items.NETHERITE_SPEAR) || self.getOffhandItem().is(Items.NETHERITE_SPEAR))
			&& clean(self, s, "reach_swap", 340, true)) {
			weaponReach = 4.5;
			reachSwap = true;
		}
		double limit = piercing != null || weaponReach > s.reach ? weaponReach : s.reach;
		// 2.0 position desync combo (sword guides): a player coming at us is, on their own screen, a little further
		// on than the server has them - swing for where they are about to be (at most a quarter block early)
		double desync = 0;
		if (BotSettings.knows(self, s, "desync_hit", 600, false) && piercing == null && t instanceof Player) {
			Vec3 toSelf = self.position().subtract(t.position()).multiply(1, 0, 1);
			Vec3 km = t.getKnownMovement();
			double closing = toSelf.lengthSqr() > 1e-4 ? (km.x * toSelf.x + km.z * toSelf.z) / toSelf.length() : 0;
			if (closing > 0.05 && reach > limit && reach <= limit + Math.min(0.25, closing * 2) && clean(self, s, "desync_hit", 600, false)) {
				desync = Math.min(0.25, closing * 2);
			}
		}
		boolean desyncHit = reach > limit && reach <= limit + desync;
		if (reach > limit + desync) {
			// misjudged the distance: swings at a target just out of reach (wastes the charge, like players do)
			if (piercing == null && ready && reach < s.reach + 0.7
				&& random.nextFloat() < 0.006F + 0.03F * (1F - BotSettings.skill(s.power()))) {
				Compat.swing(self, InteractionHand.MAIN_HAND);
				ticksSinceAttack = 0;
				stats.inc("whiff");
				nextSwingNoise(self, s, cooldown);
			}
			return;
		}
		boolean falling = self.fallDistance > 0 && !self.onGround() && !self.isInWater() && !self.onClimbable() && !self.isPassenger();
		// still going up after a crit jump: wait for the fall (a rising hit is not a crit)
		boolean rising = !self.onGround() && !self.isInWater() && self.getDeltaMovement().y > 0.0;
		if (s.jumpCrits && rising && !punish && ticksSinceAttack < cooldown + 10 && reach < s.reach) return;
		boolean critWindow = !s.jumpCrits || !self.onGround() || reach > s.reach - 0.2 || ticksSinceAttack > cooldown + 6 || punish;
		if (!critWindow && !falling) return;
		stopShield(self);
		float charge = Compat.clamp((ticksSinceAttack + 0.5F) / cooldown, 0F, 1F);
		ticksSinceAttack = 0;
		hitDelayed = 0;
		stats.inc("swing");
		if (s.dive > 0) {
			strikeAt = Math.max(s.diveFloor, strikeReach(random.nextFloat()));
			if (holdHp >= 0) {
				boolean hit = self.getHealth() + self.getAbsorptionAmount() < holdHp - 0.01F;
				holds++;
				if (hit) holdsHit++;
				holdHit += 0.2F * ((hit ? 1F : 0F) - holdHit);
				holdHp = -1F;
			}
			strikeRisk = random.nextFloat() < (s.diveAdapt ? risk(theirDelay, holdHit) : s.diveRisk);
			strikeWait = 0;
		}
		if (reachSwap) stats.inc("reach_swap");
		if (counter && !ready) stats.inc("shield_counter");
		nextSwingNoise(self, s, cooldown);
		// the swing lands only if the crosshair is really on them (aim) and the click is clean (hit chance)
		boolean aimed = onTarget(self, t, limit + desync);
		if (desyncHit) stats.inc("desync_hit");
		if (!aimed) stats.inc("aim_miss");
		if (piercing != null) {
			if (aimed && random.nextFloat() < s.hitChance) {
				int lunge = s.food >= 7 ? Kits.enchLevel(weapon, net.minecraft.world.item.enchantment.Enchantments.LUNGE) : 0;
				piercing.attack(self, EquipmentSlot.MAINHAND);
				// a stab costs food like a player's (1.11): 0.1, plus Lunge's 4 per level when it dashes (more than 6 food)
				Hunger.exhaust(s, 0.1F + 4F * lunge);
				stats.inc("spear_jab");
			} else {
				Compat.swing(self, InteractionHand.MAIN_HAND);
			}
			return;
		}
		Compat.swing(self, InteractionHand.MAIN_HAND);
		kbHoldTicks = 0;
		delayedThisSwing = false;
		delayLeft = 0;
		if (aimed && random.nextFloat() < s.hitChance) {
			boolean crit = falling && charge > 0.9F && !self.isSprinting();
			// arm the follow-ups of the 1.9 study: double crit after a crit, standing crit after a sprint hit that
			// doesn't send them flying, a jump-reset check, and the sword crit after an axe broke their shield
			if (crit && BotSettings.knows(self, s, "double_crit", LV_DOUBLE_CRIT, false)) doubleCritArm = 14;
			if (!crit && self.isSprinting() && charge > 0.9F && BotSettings.knows(self, s, "standing_crit", LV_STANDING_CRIT, false)) standingCritArm = 3;
			jrCheck = 2;
			jrWasGround = t.onGround();
			if (seesBlock && weapon.is(ItemTags.AXES) && BotSettings.knows(self, s, "momentum_break", LV_MOMENTUM_BREAK, false)) momentumBreak = 1;
			// pot guide: "sprint hit A-D" - switch the strafe side with every sprint hit so their aim trails
			if (!crit && self.isSprinting() && BotSettings.knows(self, s, "ad_flip", LV_AD_FLIP, true) && s.strafe
				&& clean(self, s, "ad_flip", LV_AD_FLIP, true)) {
				strafeDir = -strafeDir;
				strafeTimer = 6 + random.nextInt(6);
				stats.inc("ad_flip");
			}
			stats.inc("hit");
			stats.add("hit_dist", reach);
			if (clock.trial != null) clock.trial.blow(level.getGameTime(), reach, crit, self.isSprinting() && charge > 0.9F, s.ways > 0 && s.ways < 4 ? critWay ? 1 : 0 : -1); // measurement only
			if (charge >= 0.848F) stats.inc("hit_charged");
			if (crit) stats.inc("crit");
			if (self.isSprinting() && charge > 0.9F) stats.inc("sprint_hit");
			if (weapon.is(Items.MACE) && self.fallDistance > 1.5) stats.inc("mace_smash");
			hit(level, self, t, weapon, charge, crit);
			// 2.0 crouch hitbox combo: crouch for a moment after the hit - 0.3 blocks less of us to hit back while
			// they are still flying from it
			if (BotSettings.knows(self, s, "crouch_combo", 560, false) && self.onGround() && !self.isFallFlying() && self.getPose() == net.minecraft.world.entity.Pose.STANDING
				&& BotSettings.tech(random, 0.2F + 0.5F * s.utility) && clean(self, s, "crouch_combo", 560, false)) {
				self.setPose(net.minecraft.world.entity.Pose.CROUCHING);
				crouchTicks = 4;
				stats.inc("crouch_combo");
			}
		}
		if (self.isSprinting()) {
			// alternate W-tap (release sprint) and S-tap (step back) like real players
			if (s.wTap && BotSettings.tech(random, 0.45F + 0.35F * s.utility)) {
				// 2.2: a W-tap is easy, but low levels still let go too late now and then
				if (clean(self, "w_tap", BotSettings.execution(s, 0, 600))) {
					sprintResetPending = true;
					stats.inc("w_tap");
				}
			} else if (s.spacing && clean(self, "s_tap", BotSettings.execution(s, 60, 700))) {
				sTap = 2 + random.nextInt(2);
				stats.inc("s_tap");
			}
		}
	}

	// ------------------------------------------------------------------ learning

	final Learner.Episode episode = new Learner.Episode();
	final MoveLearner.Episode moveEpisode = new MoveLearner.Episode();
	private int seenLoops;

	private static float hp(net.minecraft.world.entity.LivingEntity e) {
		return Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	/**
	 * 2.7.1: ticks this swing needs - the weapon's cooldown scaled by the bot's swing timing, plus this swing's jitter.
	 * The one test of "the bot's own swing is ready" (melee, the intents, the player watching).
	 */
	int needTicks(Mannequin self, BotSettings s) {
		return Math.max(1, Math.round(cooldownTicks(self) * s.swingTiming) + swingJitter);
	}

	boolean swingReady(Mannequin self, BotSettings s) {
		return ticksSinceAttack >= needTicks(self, s);
	}

	/**
	 * 2.7.1: the target changes (2.8.0: or the bot dies): the footwork decision in progress ends here, as a last step
	 * without a next state (no bootstrap from the new target), paid with its return over its executed ticks so far
	 * (2.8.0, OptionClock: never the new target's health); nothing of it - state, pick - carries over. A pick with no
	 * executed tick is not learned from.
	 */
	private void endFootwork(Mannequin self, BotSettings s, LivingEntity old) {
		MoveLearner.Episode me = moveEpisode;
		if (s.learn && old != null && me.state >= 0 && me.action >= 0) {
			OptionClock.Ret o = clock.foot;
			if (o.k > 0) ins.moveUpdate((float) o.r, MoveLearner.update(s.style, me.state, me.action, (float) o.r, 0F, 0, null), o.k, 0F, true);
			else ins.moveSkipped();
		}
		me.reset();
		clock.foot.close();
	}

	/** 2.8.0: the intent option in progress ends without a next state (target change, the bot's death). */
	private void endIntent(Mannequin self, BotSettings s, String why) {
		Learner.Episode ep = episode;
		if (s.learn && ep.state >= 0 && !fixedIntent(s)) { // 2.8.15: with dive the intent is fixed, so its table is left alone
			OptionClock.Ret o = clock.intent;
			if (o.k > 0) ins.learnUpdate((float) o.r, Learner.update(s.style, ep.state, ep.action, (float) o.r, 0F, -1), o.k, 0F, true);
			else ins.learnSkipped();
		}
		ep.reset();
		clock.intent.close();
		rvReset();
	}

	/**
	 * Every 10 executed ticks (2.8.1): the last intent is paid, then the next one is picked. 2.8.0, SMDP: paid with its
	 * return over the ticks it executed (OptionClock: the common reward, 0.7 per 10 executed ticks), bootstrapping
	 * with 0.7^(k/10); an intent that never executed (other controllers had every tick) is not learned from.
	 */
	private void learnTick(Mannequin self, BotSettings s, LivingEntity t) {
		Learner.Episode ep = episode;
		if (ep.target != t) {
			ep.reset();
			clock.intent.close();
			rvReset();
			ep.target = t;
		}
		// 2.8.1: the next intent after 10 ticks it actually executed (OptionClock k, the SMDP time): while a kit tactic,
		// healing... has the bot, the intent's time stands still (before: every 10 engaged ticks)
		if (ep.state >= 0 && clock.intent.k < Learner.DECIDE_EVERY) return;
		int state = Learner.state(self, t, reachTo(self, t));
		if (ep.state >= 0 && !fixedIntent(s)) {
			OptionClock.Ret o = clock.intent;
			if (o.k > 0) {
				float disc = o.bootstrap();
				boolean insApplied = Learner.update(s.style, ep.state, ep.action, (float) o.r, disc, state);
				ins.learnUpdate((float) o.r, insApplied, o.k, disc, false);
			} else {
				ins.learnSkipped();
			}
		}
		ep.state = state;
		ep.action = s.dive > 0 ? Learner.Intent.OPEN : s.ways > 0 ? Learner.Intent.MECH : Learner.choose(s.style, state, s, PolicyRng.of(self.getUUID(), "intent", intentRng.next()));
		clock.intent.start();
		rvReset();
		ins.learnDecision(ep.action, state, self.level().getGameTime(), self, t, "decision");
	}

	/**
	 * 2.8.4, experiment (BotSettings.resumeMinGap, off by default): the intent is about to run again after a suspension
	 * (other controllers had the bot). If the own or the target's health band (Learner.state) is not what it was at
	 * the intent's last executed tick, the option ends here - paid as usual with its executed ticks only (k &gt; 0;
	 * k = 0 skips) and bootstrapping from the state now - and a new intent is picked for the state now. Same bands:
	 * the intent goes on. Measured: intent_resume_checks / intent_resume_switches, end reason resume_hp_change.
	 */
	private void resumeCheck(Mannequin self, BotSettings s, LivingEntity t) {
		// 2.8.5: every resume is counted by its suspension's length (1-4, 5-9, 10-59, 60+ ticks); only those at least
		// resumeMinGap long are checked
		int gap = rvGapTicks, band = gap < 5 ? 0 : gap < 10 ? 1 : gap < 60 ? 2 : 3;
		rvGapTicks = 0; // one look per resume
		ins.resumeBand(band, 0);
		if (gap < s.resumeMinGap) return;
		ins.add(Instrument.C.INTENT_RESUME_CHECKS);
		ins.resumeBand(band, 1);
		int state = Learner.state(self, t, reachTo(self, t));
		if ((state / 12) % 3 == rvSelfBand && (state / 4) % 3 == rvTargetBand) return;
		ins.add(Instrument.C.INTENT_RESUME_SWITCHES);
		ins.resumeBand(band, 2);
		Learner.Episode ep = episode;
		OptionClock.Ret o = clock.intent;
		if (o.k > 0) {
			float disc = o.bootstrap();
			ins.learnUpdate((float) o.r, Learner.update(s.style, ep.state, ep.action, (float) o.r, disc, state), o.k, disc, false);
		} else {
			ins.learnSkipped();
		}
		ep.state = state;
		ep.action = s.dive > 0 ? Learner.Intent.OPEN : s.ways > 0 ? Learner.Intent.MECH : Learner.choose(s.style, state, s, PolicyRng.of(self.getUUID(), "intent", intentRng.next()));
		clock.intent.start();
		rvReset();
		ins.learnDecision(ep.action, state, self.level().getGameTime(), self, t, "resume_hp_change");
	}

	// ------------------------------------------------------------------ edge cases

	private int webTicks;
	private BlockPos clutchWater;
	private int clutchTicks;
	private Vec3 lastPos;
	private int stuckTicks, unstickTimer;
	private double lastDist;
	private boolean bumped;
	private long lastMobFight;

	private boolean fallDecided, fallClean;
	/** The last block it stood on with ground under it (where a pearl takes it back from the void). */
	private BlockPos lastSafe;
	private int voidRescueCooldown;
	/** Ticks left of a pearl back from the void in flight: once it lands, the outward momentum is dropped. */
	private int voidPearlPending;

	/**
	 * No jumping over pointed dripstone (1.13): landing on an upward tip hurts far more than the fall (vanilla adds
	 * 2.5 blocks to the fall and doubles it), so a jump - crits, sprint jumps, hops - is cancelled while there is
	 * a tip under it or where the jump would come down (its own spot and the two blocks it is heading for).
	 */
	private void dripstoneGuard(ServerLevel level, Mannequin self) {
		if (!self.onGround() || self.isInWater() || self.isInLava()) return;
		Vec3 v = self.getDeltaMovement();
		Vec3 dir = v.horizontalDistanceSqr() > 1e-4 ? v.horizontal().normalize() : Vec3.ZERO;
		BlockPos feet = self.blockPosition();
		for (double ahead : new double[]{0, 1, 2}) {
			for (int dy = 0; dy >= -1; dy--) {
				BlockPos p = BlockPos.containing(self.getX() + dir.x * ahead, feet.getY() + dy, self.getZ() + dir.z * ahead);
				BlockState st = level.getBlockState(p);
				if (st.is(net.minecraft.world.level.block.Blocks.POINTED_DRIPSTONE)
					&& st.getValue(net.minecraft.world.level.block.PointedDripstoneBlock.TIP_DIRECTION) == net.minecraft.core.Direction.UP) {
					self.setJumping(false);
					return;
				}
			}
		}
	}

	/** How far down the first thing to stand on (or water) is in this column (up to 16). */
	static int dropBelow(ServerLevel level, double x, double z, int fromY) {
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int bx = Mth.floor(x), bz = Mth.floor(z);
		for (int d = 0; d <= 16; d++) {
			p.set(bx, fromY - d, bz);
			if (!level.getFluidState(p).isEmpty()) return d;
			if (!level.getBlockState(p).getCollisionShape(level, p).isEmpty()) return d - 1 < 0 ? 0 : d;
		}
		return 99;
	}

	/** No block at all in this column from `fromY` down to the bottom of the world. */
	static boolean voidColumn(ServerLevel level, double x, double z, int fromY) {
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int bx = Mth.floor(x), bz = Mth.floor(z);
		for (int y = fromY; y >= level.getMinY(); y--) {
			p.set(bx, y, bz);
			if (!level.getBlockState(p).isAir() || !level.getFluidState(p).isEmpty()) return false;
		}
		return true;
	}

	/**
	 * Never walks off into the void (1.9): after everything else has decided how to move this tick, the ground half
	 * a block and a block and a half ahead (in the way it is about to go) is checked; over the void that move is
	 * dropped and it steps back. Remembers the last safe block for a pearl back if it gets knocked off anyway.
	 */
	private void voidGuard(ServerLevel level, Mannequin self) {
		if (voidRescueCooldown > 0) voidRescueCooldown--;
		if (voidPearlPending > 0) {
			voidPearlPending--;
			// the pearl teleport keeps the motion that was carrying us off the edge: stop it on the ground
			if (!voidColumn(level, self.getX(), self.getZ(), self.blockPosition().getY())) {
				Vec3 m = self.getDeltaMovement();
				self.setDeltaMovement(0, Math.min(0, m.y), 0);
				Compat.markVelocityChanged(self);
				voidPearlPending = 0;
				stats.inc("void_saved");
			}
		}
		if (!self.onGround()) return;
		BlockPos under = self.blockPosition().below();
		if (Nav.solid(level, under)) lastSafe = self.blockPosition();
		float fw = self.zza, side = self.xxa;
		if (Math.abs(fw) < 0.01F && Math.abs(side) < 0.01F) return;
		float yaw = self.getYRot() * Mth.DEG_TO_RAD;
		double dx = -Mth.sin(yaw) * fw + Mth.cos(yaw) * side, dz = Mth.cos(yaw) * fw + Mth.sin(yaw) * side;
		double len = Math.sqrt(dx * dx + dz * dz);
		if (len < 1e-3) return;
		dx /= len;
		dz /= len;
		int fromY = self.blockPosition().getY();
		// 1.12: fighting up on something (a tree, a pillar, a ledge) with them at its own height: no stepping off
		// into a fall deeper than 4 blocks either (the path, which may plan such a drop, isn't used up close)
		boolean sameLevel = target != null && target.isAlive() && Math.abs(target.getY() - self.getY()) < 1.5
			&& self.distanceTo(target) < 8 && walker.pathEnd() == null;
		for (double ahead : new double[]{0.6, 1.4}) {
			if (voidColumn(level, self.getX() + dx * ahead, self.getZ() + dz * ahead, fromY)
				|| sameLevel && dropBelow(level, self.getX() + dx * ahead, self.getZ() + dz * ahead, fromY) > 4) {
				self.zza = 0F;
				self.xxa = 0F;
				self.setSprinting(false);
				self.setJumping(false);
				// a little back, away from the edge
				Walker.steer(self, new Vec3(-dx, 0, -dz), 0.6F);
				stats.inc("void_edge");
				return;
			}
		}
	}

	/**
	 * Landing a fall that would hurt (more than 4 blocks in all). Like a player it reads the ground below and the
	 * speed it is falling at, then:
	 *  - water bucket: water on the block it is about to land on, once that block is within reach (4.5 blocks);
	 *  - wind charge (level 60+): a burst at the ground a tick or two before impact cancels the fall;
	 *  - pearl (level 100+): thrown straight down, the teleport resets the fall.
	 * Whether it gets the timing right is decided once per fall by its precision (60% at level 0, 98% at 400);
	 * a missed one simply hits the ground. Water is taken back after landing. A mace dive onto the enemy is left alone.
	 */
	private boolean landing(ServerLevel level, Mannequin self, BotSettings s) {
		if (self.onGround() || self.isInWater() || self.isPassenger() || self.isFallFlying()) {
			fallDecided = false;
			return false;
		}
		// knocked out over the void: throw at once (rising or falling), every tick lower makes it harder
		if (voidColumn(level, self.getX(), self.getZ(), self.blockPosition().getY())) return voidRescue(level, self, s);
		double vy = self.getDeltaMovement().y;
		if (vy > -0.25) return false;
		// the ground (or water) below, up to 48 blocks down
		BlockPos feet = self.blockPosition();
		int groundTop = Integer.MIN_VALUE;
		boolean water = false;
		for (int dy = 0; dy <= 48; dy++) {
			BlockPos p = feet.below(dy);
			if (level.getFluidState(p).is(net.minecraft.tags.FluidTags.WATER)) {
				water = true;
				break;
			}
			if (Nav.solid(level, p)) {
				groundTop = p.getY() + 1;
				break;
			}
		}
		if (groundTop == Integer.MIN_VALUE && !water) return voidRescue(level, self, s);
		if (water || groundTop == Integer.MIN_VALUE) return false;
		double h = self.getY() - groundTop;
		// fall damage counts from where a wind burst last caught us, if one did (vanilla's impulse rule)
		//#if MC >= 26.2
		double fallTotal = self.isIgnoringFallDamageFromCurrentImpulse() && self.currentImpulseImpactPos != null
			? self.currentImpulseImpactPos.y - groundTop : self.fallDistance + h;
		//#else
		//$$ double fallTotal = mobility.fallHeight(self, groundTop, h);
		//#endif
		if (fallTotal < 4.5) return false;
		// a mace smash or an elytra dive onto the enemy is the point of falling
		if (target != null && Math.hypot(target.getX() - self.getX(), target.getZ() - self.getZ()) < 4
			&& (self.getMainHandItem().is(Items.MACE) || tactic.inAir())) return false;
		if (!fallDecided) {
			fallDecided = true;
			fallClean = self.getRandom().nextFloat() < s.precision;
			if (!fallClean) stats.inc("landing_missed");
		}
		if (!fallClean) return false;
		double ticks = h / -vy;
		BlockPos spot = new BlockPos(feet.getX(), groundTop, feet.getZ());
		if (clutchWater == null && h <= 4.0 && BotInventory.has(s.inventory, Items.WATER_BUCKET)
			&& self.getEyePosition().distanceTo(Vec3.atCenterOf(spot.below())) <= 5.5) {
			lookAt(self, s, Vec3.atCenterOf(spot.below()).add(0, 0.5, 0), 0F, 0F);
			if (place(level, self, spot, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1);
				BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
				level.playSound(null, spot, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
				clutchWater = spot;
				clutchTicks = 0;
				stats.inc("water_landing");
				fallDecided = false;
				return true;
			}
		}
		if (BotSettings.knows(self, s, "wind_landing", 220, true) && ticks <= 2.5 && h <= 4.5 && mobility.windLanding(this, level, self, s, groundTop)) {
			fallDecided = false;
			return true;
		}
		if (BotSettings.knows(self, s, "pearl_landing", 300, true) && h <= 24 && h > 3 && pearlCooldown <= 0 && BotInventory.has(s.inventory, Items.ENDER_PEARL)
			&& !BotInventory.has(s.inventory, Items.WATER_BUCKET) && !BotInventory.has(s.inventory, Items.WIND_CHARGE)) {
			// a pearl thrown straight down lands at once; the teleport resets the fall
			ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.ENDER_PEARL));
			float op = self.getXRot();
			self.setXRot(90F);
			Projectile.spawnProjectileFromRotation(ThrownEnderpearl::new, level, one, self, 0F, 1.5F, 0F);
			self.setXRot(op);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ENDER_PEARL_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
			pearlCooldown = 20;
			stats.inc("pearl_clutch");
			fallDecided = false;
			return true;
		}
		return false;
	}

	/**
	 * Knocked off into the void: a pearl back to the last safe block it stood on, thrown along a traced path when
	 * one reaches it. Precision decides like other landings.
	 */
	private boolean voidRescue(ServerLevel level, Mannequin self, BotSettings s) {
		if (voidRescueCooldown > 0 || !voidColumn(level, self.getX(), self.getZ(), self.blockPosition().getY())) return false;
		if (!fallDecided) {
			fallDecided = true;
			fallClean = self.getRandom().nextFloat() < s.precision;
		}
		if (!fallClean) return false;
		voidRescueCooldown = 6;
		if (lastSafe != null && BotInventory.has(s.inventory, Items.ENDER_PEARL)) {
			// the last block it stood on, else any ground near it; the throw carries its own fall (traced)
			Vec3 inherit = self.getDeltaMovement();
			List<BlockPos> spots = new ArrayList<>();
			spots.add(lastSafe);
			for (BlockPos q : BlockPos.betweenClosed(lastSafe.offset(-3, -1, -3), lastSafe.offset(3, 1, 3))) {
				if (!q.equals(lastSafe) && Nav.standable(level, q)) spots.add(q.immutable());
			}
			// ground well inside first (all four sides standable: a little short or long still lands), nearest first
			spots.sort(java.util.Comparator.<BlockPos>comparingInt(q -> {
				int open = 0;
				for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) if (Nav.standable(level, q.relative(d))) open++;
				return -open;
			}).thenComparingDouble(q -> q.distToCenterSqr(self.position())));
			for (int i = 0; i < Math.min(10, spots.size()); i++) {
				Vec3 to = Vec3.atBottomCenterOf(spots.get(i)).add(0, 0.1, 0);
				Float pitch = clearPitch(level, self, to, 1.5F, inherit, true);
				if (pitch != null && pearlAt(level, self, s, to, pitch)) {
					stats.inc("void_pearl");
					voidRescueCooldown = 30; // let it fly
					voidPearlPending = 40;
					return true;
				}
			}
			stats.inc("void_no_throw");
		}
		return false; // (a wind charge has nothing to burst against over the void)
	}

	/** Lava, fire, water, cobwebs, suffocation, fall clutch. Returns true when it used this tick. */
	private boolean hazards(ServerLevel level, Mannequin self, BotSettings s) {
		// take back a clutch water once landed
		if (clutchWater != null && ++clutchTicks > clutchHold) {
			liquids.later(level, clutchWater, false, 0, "clutch_water"); // (2.3: clicked back with the bucket, from within reach)
			clutchWater = null;
			clutchHold = 15;
		}
		if (putOutFire(level, self, s)) return true;
		// lava: fire resistance, then get out to the nearest solid ground
		if (self.isInLava()) {
			if (!self.hasEffect(MobEffects.FIRE_RESISTANCE) && potionCooldown <= 0 && throwPotionAtFeet(level, self, s, MobEffects.FIRE_RESISTANCE)) {
				potionCooldown = 6;
			}
			BlockPos exit = nearestDryGround(level, self.blockPosition(), 4);
			if (exit == null) exit = nearestDryGround(level, self.blockPosition(), 9);
			if (fluidPearl(level, self, s, exit, true)) return true;
			if (exit != null) Walker.steer(self, Vec3.atBottomCenterOf(exit).subtract(self.position()), 1F);
			self.setJumping(true);
			self.setSprinting(false);
			return true;
		}
		// in water with no ground under: swim up
		if (self.isInWater() && !self.onGround() && self.getFluidHeight(net.minecraft.tags.FluidTags.WATER) > 0.6) self.setJumping(true);
		// in water (not our own landing water, not a trident fighter who wants it): head for the nearest dry land and
		// climb out - 1.16: the last thing it does. Shallow water (under 2 blocks) is no reason to leave while it can
		// get at the enemy; in deep water the fight still comes first while the enemy is in reach or in its sights.
		if (self.isInWater() && !"trident".equals(s.style) && (clutchWater == null || !self.blockPosition().closerThan(clutchWater, 2.0))
			&& !fightInWater(level, self, s)) {
			if (shoreTimer-- <= 0 || shore == null) {
				shore = nearestDryGround(level, self.blockPosition(), 10);
				shoreTimer = 10;
			}
			// 1.16: a pearl out of water only away from a fight (the pearls are for the fight)
			if ((target == null || self.distanceTo(target) > 16) && fluidPearl(level, self, s, shore, false)) return true;
			if (shore != null) {
				Vec3 to = Vec3.atBottomCenterOf(shore).subtract(self.position());
				face(self, Walker.yawTo(self.position(), Vec3.atBottomCenterOf(shore)), Math.max(30F, s.turnSpeed));
				Walker.steer(self, to, 1F);
				self.setSprinting(true);
				if (self.horizontalCollision || shore.getY() >= self.getY() - 0.2) self.setJumping(true);
				stats.inc("swim_to_shore_ticks");
				return true;
			}
		} else {
			shore = null;
		}
		if (!self.isInWater() && !self.isInLava()) fluidLimit = -1;
		// cobweb: cut it with the sword like a player would
		BlockPos feet = self.blockPosition();
		BlockPos web = level.getBlockState(feet).is(net.minecraft.world.level.block.Blocks.COBWEB) ? feet
			: level.getBlockState(feet.above()).is(net.minecraft.world.level.block.Blocks.COBWEB) ? feet.above() : null;
		if (web != null) {
			// 2.2: with an enemy about, water, a chorus fruit or a pearl first (Mobility.webEscape); cutting it with
			// the sword takes a moment in which they hit freely
			LivingEntity foe = target != null && target.isAlive() ? target : BotTargets.choose(level, self, s, null, true);
			if (foe != null && mobility.webEscape(this, level, self, s, foe, self.distanceTo(foe))) {
				webTicks = 0;
				return true;
			}
			holdWeapon(self, s);
			boolean sword = self.getMainHandItem().is(ItemTags.SWORDS);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			if (++webTicks >= (sword ? 2 : 12) + s.actionDelay) {
				level.destroyBlock(web, false, self);
				webTicks = 0;
			}
			if (target != null) aim(self, s, target);
			return true;
		}
		webTicks = 0;
		// stuck inside a block (suffocating): find the cheapest way out by breaking blocks (toward the target when
		// there is one), else break out of the head and feet blocks - with the time the best tool it has needs
		if (self.isInWall()) {
			if (breakCooldown <= 0 && planBreakout(level, self, s, target != null ? target.blockPosition() : feet)) return true;
			BlockPos head = BlockPos.containing(self.getEyePosition());
			List<ItemStack> tools = breakTools(self, s);
			for (BlockPos p : new BlockPos[]{head, feet}) {
				if (Breakout.breakTicks(level, p, tools) <= 0) continue;
				mineFor(level, self, s, p, tools);
				break;
			}
			self.setJumping(true);
			return true;
		}
		return false;
	}

	private BlockPos shore;
	private int shoreTimer;
	private int clutchHold = 15, fireWaterCooldown;

	/** Water blocks from the feet down to the floor (1 = it stands in it, 2+ = it has to swim), up to 4. */
	private static int waterDepth(ServerLevel level, BlockPos feet) {
		int d = 0;
		BlockPos p = feet;
		while (d < 4 && level.getFluidState(p).is(net.minecraft.tags.FluidTags.WATER)) {
			d++;
			p = p.below();
		}
		return d;
	}

	/** 1.16: stay in the water and fight - an enemy it can get at with something it carries. */
	private boolean fightInWater(ServerLevel level, Mannequin self, BotSettings s) {
		if (target == null || !target.isAlive()) return false;
		double dist = self.distanceTo(target);
		if (dist > s.followRange) return false;
		boolean seen = canSeeTarget(self, target);
		boolean ranged = seen && dist < 30 && (BotInventory.hasArrows(s.inventory)
			&& !findInHandsOrInv(self, s, st -> st.is(Items.BOW) || st.is(Items.CROSSBOW)).isEmpty()
			|| CrossbowUse.hasLoaded(self, s)
			|| !findInHandsOrInv(self, s, st -> st.is(Items.TRIDENT) && Kits.hasEnch(st, net.minecraft.world.item.enchantment.Enchantments.LOYALTY)).isEmpty());
		if (dist <= s.reach + 1.5 || ranged && dist > 6) return true;
		// they are up where it can't follow from the water: out first
		if (target.getY() - self.getY() >= 2.5) return false;
		// shallow: it can walk to them, so it stays; deep: it swims to them when they are close (in the water too)
		boolean shallow = waterDepth(level, self.blockPosition()) < 2;
		return shallow || dist <= 10 || target.isInWater();
	}

	/**
	 * 1.16: on fire with a water bucket: water at its own feet puts it out (like a player looking down and clicking),
	 * and the bucket is filled again a moment later. Not in the Nether (water boils), not with fire resistance.
	 */
	private boolean putOutFire(ServerLevel level, Mannequin self, BotSettings s) {
		if (fireWaterCooldown > 0) fireWaterCooldown--;
		if (!self.isOnFire() || self.getRemainingFireTicks() <= 10 || self.isInWater() || self.isInLava()
			|| self.hasEffect(MobEffects.FIRE_RESISTANCE) || fireWaterCooldown > 0 || clutchWater != null) return false;
		if (level.dimension() == net.minecraft.world.level.Level.NETHER) return false;
		if (!BotInventory.has(s.inventory, Items.WATER_BUCKET)) return false;
		BlockPos feet = self.blockPosition();
		net.minecraft.world.level.block.state.BlockState here = level.getBlockState(feet);
		if (!here.canBeReplaced() || !level.getFluidState(feet).isEmpty()) return false;
		if (!place(level, self, feet, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState())) return false;
		BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1);
		BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
		level.playSound(null, feet, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		self.setXRot(80F);
		clutchWater = feet;
		clutchTicks = 0;
		clutchHold = 5; // out in a tick or two, then the water comes back into the bucket
		fireWaterCooldown = 40;
		stats.inc("fire_water");
		return true;
	}
	private int fluidPearlCooldown, fluidLimit = -1;

	/**
	 * Out of water or lava with a pearl (1.10) when walking out would take longer than 0.2-0.4 s (picked once per
	 * dip): the time is the way to the nearest dry ground at swimming speed (water ~0.1 block/tick, lava ~0.04), plus
	 * a moment to climb out when the bank is higher. The pearl is aimed by tracing its flight (with the bot's own
	 * drift) onto the top of dry ground - the bank first, then other ground up to 12 blocks away, never next to lava.
	 */
	private boolean fluidPearl(ServerLevel level, Mannequin self, BotSettings s, BlockPos exit, boolean lava) {
		if (fluidPearlCooldown > 0) {
			fluidPearlCooldown--;
			return false;
		}
		// vanilla: 1 s between pearls. 1.16: lava is an emergency; water only with pearls to spare (Supplies)
		if (pearlCooldown > 20 || !Supplies.spare(self, s, Items.ENDER_PEARL, lava ? Supplies.Use.EMERGENCY : Supplies.Use.CONVENIENCE)) return false;
		// lava: out if walking takes longer than 0.2-0.4 s; 1.16 water: only when swimming out would take 3-5 s
		if (fluidLimit < 0) fluidLimit = lava ? 4 + self.getRandom().nextInt(5) : 60 + self.getRandom().nextInt(41);
		double est = Double.MAX_VALUE;
		if (exit != null) {
			Vec3 to = Vec3.atBottomCenterOf(exit);
			double speed = lava ? 0.04 : self.isSprinting() ? 0.15 : 0.1;
			est = to.subtract(self.position()).horizontalDistance() / speed + (exit.getY() > self.getY() + 0.5 ? 5 : 0);
		}
		if (est <= fluidLimit) return false;
		java.util.ArrayList<BlockPos> spots = new java.util.ArrayList<>();
		if (exit != null) spots.add(exit);
		BlockPos from = self.blockPosition();
		for (BlockPos p : BlockPos.betweenClosed(from.offset(-12, -2, -12), from.offset(12, 4, 12))) {
			if (!Nav.solid(level, p.below()) || !level.getFluidState(p).isEmpty() || !level.getBlockState(p).isAir()
				|| !level.getBlockState(p.above()).isAir() || Nav.danger(level.getBlockState(p.below()))) continue;
			boolean nearLava = false;
			for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
				if (level.getFluidState(p.relative(d)).is(net.minecraft.tags.FluidTags.LAVA)) nearLava = true;
			}
			if (!nearLava) spots.add(p.immutable());
		}
		spots.sort(java.util.Comparator.comparingDouble(q -> q.distToCenterSqr(self.position())));
		int tried = 0;
		for (BlockPos q : spots) {
			if (++tried > 10) break;
			Vec3 to = Vec3.atBottomCenterOf(q).add(0, 0.1, 0);
			Float pitch = clearPitch(level, self, to, 1.5F, self.getDeltaMovement(), true);
			if (pitch != null && pearlAt(level, self, s, to, pitch)) {
				stats.inc(lava ? "lava_pearl" : "water_pearl");
				fluidPearlCooldown = 40;
				return true;
			}
		}
		fluidPearlCooldown = 10;
		stats.inc("fluid_no_pearl");
		return false;
	}

	private static BlockPos nearestDryGround(ServerLevel level, BlockPos from, int r) {
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for (BlockPos p : BlockPos.betweenClosed(from.offset(-r, -1, -r), from.offset(r, 2, r))) {
			if (!Nav.solid(level, p.below()) || !level.getFluidState(p).isEmpty() || !level.getBlockState(p).isAir()
				|| !level.getBlockState(p.above()).isAir()) continue;
			double d = p.distSqr(from);
			if (d < bestD) {
				bestD = d;
				best = p.immutable();
			}
		}
		return best;
	}

	/** A mob (zombie, skeleton...) hit us and the player isn't close: deal with the mob first. */
	private net.minecraft.world.entity.monster.Creeper creeperSeen;
	private int creeperReact;

	/**
	 * Creepers near the bot. One coming for it (not swelling yet) is met with hits, like a player kills creepers.
	 * One swelling or lit next to it: the bot hits it away when it can (a lit one cannot be stopped, so not that one)
	 * and backs off out of the worst of the blast (creeper explosions hurt up to 6 blocks, most within 3).
	 * All of it after the usual reaction time. The player comes first unless the creeper is about to blow.
	 * The bot's own creepers are left to the creeper kit's tactic, which keeps clear of its lit ones.
	 */
	/**
	 * 1.15: lit TNT (the Creeper kit places it already burning, and so can the player) - get out of the blast
	 * (power 4: it hurts within about 8 blocks, badly within 4) before the fuse runs out.
	 */
	private boolean dodgeTnt(ServerLevel level, Mannequin self, BotSettings s) {
		if (BotSettings.knows(self, s, "blast_read", 300, true)) return false; // 2.3: blasts() reads it instead
		net.minecraft.world.entity.item.PrimedTnt threat = null;
		double best = 6.5;
		for (var tnt : level.getEntitiesOfClass(net.minecraft.world.entity.item.PrimedTnt.class, self.getBoundingBox().inflate(6.5))) {
			double d = self.distanceTo(tnt);
			if (tnt.getFuse() <= 45 && d < best) {
				best = d;
				threat = tnt;
			}
		}
		if (threat == null) return false;
		if (tntSeen != threat) {
			tntSeen = threat;
			tntReact = sampleReaction(s, self.getRandom());
			stats.inc("tnt_seen");
		}
		if (tntReact > 0) {
			tntReact--;
			return false;
		}
		if (eating) cancelEating(self, s);
		Vec3 away = self.position().subtract(threat.position());
		if (away.horizontalDistanceSqr() < 0.01) away = self.getLookAngle().scale(-1);
		Walker.steer(self, new Vec3(away.x, 0, away.z), 1F);
		self.setSprinting(true);
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		// hit the enemy into it on the way out when they are right there
		if (target != null) {
			double d = self.distanceTo(target);
			if (d < s.reach && ticksSinceAttack >= cooldownTicks(self) && canSeeTarget(self, target)) {
				holdWeapon(self, s);
				melee(level, self, s, target, d, false);
			}
		}
		return true;
	}

	private net.minecraft.world.entity.item.PrimedTnt tntSeen;
	private int tntReact;
	private net.minecraft.world.entity.Entity blastSeen;
	net.minecraft.world.entity.Entity blastIgnore; // the creeper the Creeper tactic is about to hit at them (launch)
	private int blastReact;

	/**
	 * 2.3: lit TNT and creepers about to go off (anyone's, its own too), read from how they move (BlastSense): where
	 * each comes down and when its fuse runs out. Then
	 * <ul>
	 * <li>out of the blast only as far as needed, to the spot with the least blast that keeps it near its target
	 * (a low level just runs away from where the thing is now);</li>
	 * <li>from level 520 or so (blast_patience) it doesn't walk into a blast that is about to go off to reach them -
	 * it waits at the edge - and it hits them only when the knockback keeps them in it (not out of it).</li>
	 * </ul>
	 * How well it reads the motion and the fuse grows with the level (blast_read, from ~0 to 750).
	 */
	private boolean blasts(ServerLevel level, Mannequin self, BotSettings s) {
		if (!BotSettings.knows(self, s, "blast_read", 300, true)) return false; // the old dodges (dodgeTnt, dodgeCreeper)
		float skill = (BotSettings.execution(s, 0, 900) - 0.2F) / 0.77F;
		List<BlastSense.Blast> all = BlastSense.read(level, self, 12, skill, self.getRandom(), PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID());
		all.removeIf(b -> b.src() == blastIgnore);
		if (all.isEmpty()) {
			blastSeen = null;
			return false;
		}
		// someone else's: noticed after the usual reaction time (its own it knows about at once)
		BlastSense.Blast news = null;
		for (BlastSense.Blast b : all) if (!b.own() && (news == null || b.ticks() < news.ticks())) news = b;
		if (news != null && news.src() != blastSeen) {
			blastSeen = news.src();
			blastReact = sampleReaction(s, self.getRandom());
			stats.inc("blast_seen");
		}
		if (blastReact > 0) {
			blastReact--;
			all.removeIf(b -> !b.own());
			if (all.isEmpty()) return false;
		}
		Vec3 here = self.position();
		int soonest = 100;
		for (BlastSense.Blast b : all) if (b.impact(here) > 0) soonest = Math.min(soonest, b.ticks());
		double danger = BlastSense.danger(all, here, 100);
		// 1. in a blast: out of it - as far as it can run before it goes off, to the least harmful spot near the target
		if (danger > 0.04) {
			double run = Math.max(1.5, 0.27 * Math.max(4, soonest));
			Vec3 best = null;
			double bestScore = danger + 0.5;
			for (int k = 0; k < 16; k++) {
				double a = k * Math.PI / 8;
				Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
				for (double step = 1.5; step <= Math.min(run, 9) + 0.01; step += 1.5) {
					Vec3 p = here.add(dir.scale(step));
					BlockPos q = BlockPos.containing(p);
					if (Nav.solid(level, q)) q = q.above();
					else if (!Nav.solid(level, q.below())) q = q.below();
					if (Nav.solid(level, q) || Nav.solid(level, q.above()) || !Nav.solid(level, q.below())) break;
					Vec3 spot = Vec3.atBottomCenterOf(q);
					double score = BlastSense.danger(all, spot, 100) + 0.01 * step
						+ (target != null && skill > 0.5F ? 0.015 * spot.distanceTo(target.position()) : 0);
					if (score < bestScore) {
						bestScore = score;
						best = spot;
					}
				}
			}
			Vec3 away = best != null ? best.subtract(here) : here.subtract(all.get(0).at());
			if (eating) cancelEating(self, s);
			Walker.steer(self, new Vec3(away.x, 0, away.z), 1F);
			self.setSprinting(true);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			stats.inc("blast_dodge_ticks");
			// hit them into it on the way out when they are right there
			if (target != null) {
				double d = self.distanceTo(target);
				if (d < s.reach && ticksSinceAttack >= cooldownTicks(self) && canSeeTarget(self, target)
					&& BlastSense.danger(all, target.position().add(target.position().subtract(here).multiply(1, 0, 1).normalize()), 100) > 0.2) {
					holdWeapon(self, s);
					melee(level, self, s, target, d, false);
					stats.inc("blast_hit_in");
				}
			}
			return true;
		}
		// 2. careful: they are in one that is about to go off and we are not
		if (target == null || !BotSettings.knows(self, s, "blast_patience", 520, false)) return false;
		double theirs = BlastSense.danger(all, target.position(), 25);
		if (theirs < 0.25) return false;
		double d = self.distanceTo(target);
		Vec3 to = target.position().subtract(here).multiply(1, 0, 1);
		aim(self, s, target);
		holdWeapon(self, s);
		if (d <= s.reach && canSeeTarget(self, target)) {
			// the hit's knockback (about a block, away from us) should keep them in it, not take them out
			Vec3 after = target.position().add(to.normalize().scale(1.2));
			if (ticksSinceAttack >= cooldownTicks(self)) {
				if (BlastSense.danger(all, after, 25) >= theirs * 0.8) {
					melee(level, self, s, target, d, false);
					stats.inc("blast_hit_in");
				} else stats.inc("blast_hold_hit");
			}
			if (BlastSense.danger(all, here.add(to.normalize().scale(0.5)), 30) > 0.02) self.zza = 0F;
			return true;
		}
		// not walking in to get them: wait at the edge, sideways
		Vec3 step = here.add(to.normalize().scale(1.2));
		if (BlastSense.danger(all, step, 30) > 0.03) {
			self.zza = 0F;
			self.xxa = strafeDir * 0.6F;
			stats.inc("blast_wait_ticks");
			return true;
		}
		return false;
	}

	private boolean dodgeCreeper(ServerLevel level, Mannequin self, BotSettings s) {
		String own = PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID();
		net.minecraft.world.entity.monster.Creeper threat = null;
		double best = 6.0;
		for (var c : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class, self.getBoundingBox().inflate(6.0),
			//#if MC >= 26.1
			c -> c.isAlive() && !c.entityTags().contains(own))) {
			//#else
			//$$ c -> c.isAlive() && !c.getTags().contains(own))) {
			//#endif
			double d = self.distanceTo(c);
			boolean danger = c.isIgnited() || (c.getSwellDir() > 0 && d < 6.0) || (c.getTarget() == self && d < 5.0);
			if (danger && d < best) {
				best = d;
				threat = c;
			}
		}
		if (threat == null) {
			// a creeper that stopped swelling for a moment (it was hit) is still the same one: no new reaction time
			if (creeperSeen != null && (!creeperSeen.isAlive() || self.distanceTo(creeperSeen) > 10)) creeperSeen = null;
			return false;
		}
		boolean lit = threat.isIgnited();
		boolean blowing = lit || threat.getSwellDir() > 0;
		if (blowing && BotSettings.knows(self, s, "blast_read", 300, true)) return false; // 2.3: blasts() reads it instead
		if (!blowing && target != null && self.distanceTo(target) < Math.min(best, 4.0)) return false; // the player first
		if (threat != creeperSeen) {
			creeperSeen = threat;
			creeperReact = sampleReaction(s, self.getRandom());
			stats.inc("creeper_seen");
		}
		if (creeperReact > 0) {
			creeperReact--;
			return false;
		}
		if (blowing && best > 5.0) return false; // far enough from the blast
		if (creeperReact == 0) {
			creeperReact = -1; // counted once per creeper
			stats.inc("creeper_react");
		}
		holdWeapon(self, s);
		aim(self, s, threat);
		double reachD = Math.sqrt(threat.getBoundingBox().distanceToSqr(self.getEyePosition()));
		if (!lit && ticksSinceAttack >= cooldownTicks(self) && reachD <= s.reach && yawError(self, threat) < 35F && self.hasLineOfSight(threat)) {
			self.setSprinting(true); // a sprint hit knocks it farther away
			Compat.swing(self, InteractionHand.MAIN_HAND);
			hit(level, self, threat, self.getMainHandItem(), 1F, false);
			ticksSinceAttack = 0;
			stats.inc("creeper_hit");
		}
		if (blowing) {
			Walker.steer(self, self.position().subtract(threat.position()), 1F); // back off out of the blast
			self.setSprinting(true);
			stats.inc("creeper_backoff_ticks");
		} else if (reachD > s.reach - 0.3) {
			Walker.steer(self, threat.position().subtract(self.position()), 1F); // meet it with a hit
			self.setSprinting(reachD > 2.5);
		}
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		return true;
	}

	private boolean retaliate(ServerLevel level, Mannequin self, BotSettings s) {
		net.minecraft.world.entity.LivingEntity attacker = self.getLastHurtByMob();
		if (!(attacker instanceof net.minecraft.world.entity.Mob mob) || !mob.isAlive()) return false;
		if (self.tickCount - self.getLastHurtByMobTimestamp() > 200 && level.getGameTime() - lastMobFight > 40) return false;
		double md = self.distanceTo(mob);
		if (md > 8) return false;
		if (target != null && self.distanceTo(target) < Math.max(6, md + 2)) return false; // the player comes first
		lastMobFight = level.getGameTime();
		holdWeapon(self, s);
		aim(self, s, mob);
		if (md > s.reach - 0.3) {
			Walker.steer(self, mob.position().subtract(self.position()), 1F);
			self.setSprinting(md > 3);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		}
		int cooldown = cooldownTicks(self);
		if (ticksSinceAttack >= cooldown && Math.sqrt(mob.getBoundingBox().distanceToSqr(self.getEyePosition())) <= s.reach
			&& yawError(self, mob) < 30F && self.hasLineOfSight(mob)) {
			Compat.swing(self, InteractionHand.MAIN_HAND);
			hit(level, self, mob, self.getMainHandItem(), 1F, self.fallDistance > 0 && !self.onGround());
			ticksSinceAttack = 0;
		}
		return true;
	}

	/**
	 * Not getting anywhere while trying to move (fences, holes, odd terrain): jump and sidestep, then dig
	 * through (if mining is allowed), then pearl. It never teleports or clips through blocks.
	 */
	private void unstick(ServerLevel level, Mannequin self, BotSettings s) {
		// "far" = farther than this style ever wants to stay (bow kits hold 8-18 blocks on purpose)
		double keep = switch (s.style) {
			case "bow" -> 19.0;
			case "classic" -> 12.0;
			case "crystal", "tnt_cart" -> 7.0;
			default -> s.reach + 1.5;
		};
		boolean wantsMove = !eating && (!self.isUsingItem() || self.getUseItem().is(Items.SHIELD));
		boolean far = target != null && self.distanceTo(target) > keep && self.distanceTo(target) <= s.followRange;
		if (self.horizontalCollision) bumped = true;
		if (lastPos == null || self.tickCount % 20 != 0) {
			if (lastPos == null) {
				lastPos = self.position();
				lastDist = target != null ? self.distanceTo(target) : 0;
			}
		} else {
			double moved = self.position().distanceTo(lastPos);
			double dist = target != null ? self.distanceTo(target) : 0;
			double progress = lastDist - dist;
			lastPos = self.position();
			lastDist = dist;
			// no progress toward the target although it is out of range: boxed in, behind a fence, in a hole...
			if (wantsMove && far && progress < 0.3 && (moved < 1.2 || bumped) && !walker.isMining()) stuckTicks += 20;
			else stuckTicks = Math.max(0, stuckTicks - 40);
			bumped = false;
		}
		if (stuckTicks < 60) return;
		self.setJumping(true);
		if (--unstickTimer <= 0) {
			strafeDir = -strafeDir;
			unstickTimer = 15;
		}
		self.xxa = strafeDir;
		// boxed in or walled off: is there a way out by breaking a few blocks? (sooner the higher the level)
		if (stuckTicks >= Math.round(160 - 60 * BotSettings.frac(s.power())) && target != null && breakPlan == null
			&& Farming.mayMine(level, s) && planBreakout(level, self, s, target.blockPosition())) return;
		if (stuckTicks >= 200 && target != null && pearl(level, self, s, target.position(), self.distanceTo(target), Supplies.Use.CONVENIENCE)) {
			stuckTicks = 100;
			return;
		}
		if (stuckTicks >= 300) stuckTicks = 200; // no way through: keep trying legit moves (never clip through blocks)
	}

	// ------------------------------------------------------------------ breaking out (1.9)

	private Breakout.Plan breakPlan;
	private int breakAge, breakCooldown, breakCell, breakFails;

	/** Tools it could break blocks with: its hands and every digging tool it carries. */
	private static List<ItemStack> breakTools(Mannequin self, BotSettings s) {
		List<ItemStack> tools = new ArrayList<>();
		tools.add(ItemStack.EMPTY);
		tools.add(self.getMainHandItem());
		boolean pick = false, axe = false, shovel = false;
		for (ItemStack st : s.inventory) {
			if (st.is(ItemTags.PICKAXES) || st.is(ItemTags.AXES) || st.is(ItemTags.SHOVELS) || st.is(ItemTags.SWORDS)) tools.add(st);
		}
		for (ItemStack st : tools) {
			pick |= st.is(ItemTags.PICKAXES);
			axe |= st.is(ItemTags.AXES);
			shovel |= st.is(ItemTags.SHOVELS);
		}
		// 1.11: no tool of a kind in the inventory: an iron one is taken out for it (see mineFor) - once per kit
		// and kind (1.12: items are finite; when that tool breaks, it's gone)
		if (!pick && (s.spareTools & 1) == 0) tools.add(SPARE_TOOLS.get(0));
		if (!axe && (s.spareTools & 2) == 0) tools.add(SPARE_TOOLS.get(1));
		if (!shovel && (s.spareTools & 4) == 0) tools.add(SPARE_TOOLS.get(2));
		return tools;
	}

	/** The iron tools a stuck bot falls back on when it carries none of that kind (1.11). Never handed out as is. */
	private static final List<ItemStack> SPARE_TOOLS = List.of(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_AXE),
		new ItemStack(Items.IRON_SHOVEL));

	/** Looks for a way out by breaking blocks; starts it when one is worth it. Low levels misjudge sometimes. */
	private boolean planBreakout(ServerLevel level, Mannequin self, BotSettings s, BlockPos goal) {
		if (breakCooldown > 0) return false;
		breakCooldown = 40;
		if (self.getRandom().nextFloat() > 0.5F + 0.5F * s.precision) {
			stats.inc("breakout_misjudged");
			return false;
		}
		List<ItemStack> tools = breakTools(self, s);
		BlockPos start = self.blockPosition();
		// willing to dig longer the more often it found nothing quick (stone by hand: 7.5 s a block, like a player)
		int budget = Math.min(800, Breakout.MAX_TICKS * (1 + breakFails) + (self.isInWall() ? 300 : 0));
		Breakout.Plan plan = Breakout.plan(level, start, goal, tools, cell -> {
			if (target == null) return true;
			List<BlockPos> path = Nav.find(level, cell, goal, 2.5);
			if (path.isEmpty()) return false;
			BlockPos end = path.get(path.size() - 1);
			return end.distSqr(goal) <= 3.5 * 3.5;
		}, budget);
		if (plan == null) {
			stats.inc("breakout_none");
			breakFails = Math.min(5, breakFails + 1);
			return false;
		}
		breakFails = 0;
		breakPlan = plan;
		breakAge = 0;
		breakCell = 0;
		walker.reset();
		stats.inc("breakout_plan");
		stats.add("breakout_blocks", plan.breaks().size());
		return true;
	}

	/**
	 * Breaks a block with the best tool it has: the tool comes out of the inventory into the right hand first
	 * (1.11: and when it has no tool of that kind, it takes out an iron one), and wears like a player's.
	 */
	private boolean mineFor(ServerLevel level, Mannequin self, BotSettings s, BlockPos p, List<ItemStack> tools) {
		ItemStack tool = Breakout.bestTool(level, p, tools);
		for (int i = 0; i < SPARE_TOOLS.size(); i++) {
			ItemStack w = SPARE_TOOLS.get(i);
			if (tool == w) {
				BotInventory.add(s.inventory, w.copy());
				s.spareTools |= 1 << i;
				stats.inc("spare_tool");
			}
		}
		if (!tool.isEmpty()) BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> ItemStack.isSameItemSameComponents(st, tool));
		Vec3 c = Vec3.atCenterOf(p);
		self.setYRot(Walker.yawTo(self.position(), c));
		self.setYHeadRot(self.getYRot());
		self.setXRot((float) -(Mth.atan2(c.y - self.getEyeY(), Math.sqrt(Mth.square(c.x - self.getX()) + Mth.square(c.z - self.getZ()))) * Mth.RAD_TO_DEG));
		if (walker.mineTick(level, self, p, self.getMainHandItem())) {
			stats.inc("breakout_broken");
			return true;
		}
		return false;
	}

	// ------------------------------------------------------------------ up and down (1.12)

	private int towerState, towerAge, towerCooldown, towerNeed;
	private BlockPos towerFrom;

	/** A block it can pillar with: a full, solid cube that doesn't fall (dirt, cobblestone, planks, logs...). */
	private static boolean pillarBlock(ItemStack st) {
		if (!(st.getItem() instanceof net.minecraft.world.item.BlockItem bi)) return false;
		BlockState b = bi.getBlock().defaultBlockState();
		return b.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
			&& !(bi.getBlock() instanceof net.minecraft.world.level.block.FallingBlock)
			&& !b.hasBlockEntity() && !b.is(net.minecraft.world.level.block.Blocks.TNT) && !b.is(net.minecraft.world.level.block.Blocks.OBSIDIAN)
			&& !b.is(net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR) && !b.is(net.minecraft.world.level.block.Blocks.GLOWSTONE);
	}

	private static int pillarBlocks(Mannequin self, BotSettings s) {
		int n = pillarBlock(self.getMainHandItem()) ? self.getMainHandItem().getCount() : 0;
		for (ItemStack st : s.inventory) if (pillarBlock(st)) n += st.getCount();
		return n;
	}

	/**
	 * Getting up to someone above it when no walk leads there - on a tree, a hill, the rim of a ravine (1.12, every
	 * level: getting around is not a skill). Once it stands where the path ends (as close below them as it can
	 * walk), it pillars up like a player: jump, place a block under its feet at the top of the jump, again, until it
	 * is level with them - breaking leaves or anything else over its head. Blocks come from its kit (cobblestone,
	 * planks...); when it has too few, it digs some nearby ground first (dirt, stone, logs) with its best tool, and
	 * keeps what drops. Pearls and wind charges (climb) go first at the levels that know them.
	 */
	private boolean tower(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (towerCooldown > 0) towerCooldown--;
		double dy = t.getY() - self.getY();
		if (towerState == 0) {
			if (towerCooldown > 0 || dy < 1.9 || dy > 24 || !self.onGround() || self.isInWater() || self.isInLava()) return false;
			// 2.2: blocks are the last resort - not for someone only jumping (a wind charge jump comes down again),
			// and not while wind charges, an elytra or pearls can still do it
			if (!t.onGround() || highTicks < 30 || canClimbWithoutBlocks(level, self, s, dy)) return false;
			boolean noPath = walker.pathGap > 2.5 && level.getGameTime() - walker.pathGapAt < 60 || stuckTicks >= 40;
			BlockPos end = walker.pathEnd();
			boolean atEnd = end == null || Vec3.atBottomCenterOf(end).distanceTo(self.position()) < 1.6;
			double hd = t.position().subtract(self.position()).horizontalDistance();
			if (!noPath || !atEnd || hd > 24) return false;
			towerNeed = (int) Math.ceil(dy - 0.2);
			if (pillarBlocks(self, s) >= towerNeed) towerState = 2;
			else if (Farming.mayMine(level, s)) towerState = 1;
			else {
				towerCooldown = 100;
				return false;
			}
			towerAge = 0;
			towerFrom = self.blockPosition();
			stats.inc("tower_start");
		}
		if (++towerAge > 600 || dy < 0.6 && self.onGround() || dy > 26 || self.isInWater()) {
			if (dy < 0.6) stats.inc("tower_done");
			towerState = 0;
			towerCooldown = 40;
			walker.reset();
			walker.stopMining(level, self);
			return false;
		}
		self.setSprinting(false);
		self.zza = 0F;
		self.xxa = 0F;
		BlockPos feet = self.blockPosition();
		if (towerState == 1) {
			// dig a few blocks of nearby ground (not the one under us, not the column we will climb)
			if (pillarBlocks(self, s) >= towerNeed) {
				towerState = 2;
				walker.stopMining(level, self);
				return true;
			}
			BlockPos best = null;
			double bestD = 99;
			for (BlockPos q : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 1, 2))) {
				if (q.getX() == feet.getX() && q.getZ() == feet.getZ()) continue;
				BlockState st = level.getBlockState(q);
				if (st.isAir() || !Walker.breakable(level, q) || st.getDestroySpeed(level, q) > 3F) continue;
				Item drop = st.getBlock().asItem();
				if (st.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || st.is(net.minecraft.tags.BlockTags.DIRT)) drop = Items.DIRT;
				if (st.is(net.minecraft.world.level.block.Blocks.STONE)) drop = Items.COBBLESTONE;
				if (!pillarBlock(new ItemStack(drop))) continue;
				// never dig the floor next to us that we stand on the edge of, nor open a hole into lava
				if (q.getY() < feet.getY() && Math.abs(q.getX() - feet.getX()) + Math.abs(q.getZ() - feet.getZ()) <= 1) continue;
				double d = self.getEyePosition().distanceTo(Vec3.atCenterOf(q));
				if (d < bestD && d <= 4.3) {
					bestD = d;
					best = q.immutable();
				}
			}
			if (best == null) {
				stats.inc("tower_no_blocks");
				towerState = 0;
				towerCooldown = 100;
				return false;
			}
			if (mineFor(level, self, s, best, breakTools(self, s))) {
				for (ItemStack d : walker.lastDrops) if (pillarBlock(d)) BotInventory.add(s.inventory, d.copy());
				stats.inc("tower_dug");
			}
			return true;
		}
		// pillar: something over the head first (leaves, a branch): break it - the jump needs two blocks above the
		// head (a jump peaks 1.25 up)
		BlockPos over = Nav.solid(level, feet.above(2)) ? feet.above(2) : feet.above(3);
		if (Nav.solid(level, over)) {
			if (!Walker.breakable(level, over)) {
				towerState = 0;
				towerCooldown = 100;
				return false;
			}
			mineFor(level, self, s, over, breakTools(self, s));
			return true;
		}
		walker.stopMining(level, self);
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, BotBrain::pillarBlock)) {
			towerState = Farming.mayMine(level, s) ? 1 : 0;
			towerNeed = Math.max(1, (int) Math.ceil(dy - 0.2));
			return true;
		}
		// stay on the middle of the block, look down, jump; place under the feet at the top of the jump
		Vec3 c = Vec3.atBottomCenterOf(feet);
		if (c.subtract(self.position()).horizontalDistanceSqr() > 0.02) Walker.steer(self, c.subtract(self.position()), 0.5F);
		self.setXRot(Mth.approachDegrees(self.getXRot(), 85F, 30F));
		if (self.onGround()) {
			self.setJumping(true);
			return true;
		}
		BlockPos spot = BlockPos.containing(self.getX(), self.getY() - 1.0, self.getZ());
		if (self.getY() - spot.getY() >= 1.0 && level.getBlockState(spot).canBeReplaced() && Nav.solid(level, spot.below())) {
			ItemStack held = self.getMainHandItem();
			if (held.getItem() instanceof net.minecraft.world.item.BlockItem bi
				&& place(level, self, spot, bi.getBlock().defaultBlockState())) {
				held.shrink(1);
				stats.inc("tower_block");
			}
		}
		return true;
	}

	/** One tick of a break-out plan: break the next block in reach, else walk on to the next cell. */
	private boolean breakoutTick(ServerLevel level, Mannequin self, BotSettings s) {
		if (breakCooldown > 0) breakCooldown--;
		if (breakPlan == null) return false;
		boolean closeFight = target != null && self.distanceTo(target) < s.reach + 0.8 && self.hasLineOfSight(target);
		if (target == null && !self.isInWall() || target != null && !target.isAlive() || closeFight
			|| ++breakAge > breakPlan.ticks() * 2 + 100) {
			stats.inc(closeFight || target == null ? "breakout_done" : "breakout_abort");
			endBreakout(level, self);
			return false;
		}
		List<ItemStack> tools = breakTools(self, s);
		self.zza = 0F;
		self.xxa = 0F;
		self.setSprinting(false);
		self.setJumping(false);
		for (BlockPos p : breakPlan.breaks()) {
			int t = Breakout.breakTicks(level, p, tools);
			if (t == 0) continue;
			if (t < 0) { // something changed (lava next to it now...): think again
				stats.inc("breakout_abort");
				endBreakout(level, self);
				return false;
			}
			if (self.getEyePosition().distanceTo(Vec3.atCenterOf(p)) > 4.3) break; // walk closer first
			mineFor(level, self, s, p, tools);
			return true;
		}
		walker.stopMining(level, self);
		// walk the cells (each one is open by now or will be once we're next to its blocks)
		List<BlockPos> cells = breakPlan.cells();
		Vec3 pos = self.position();
		while (breakCell < cells.size() - 1 && Vec3.atBottomCenterOf(cells.get(breakCell + 1)).distanceToSqr(pos) < 0.45 * 0.45 + 0.6) breakCell++;
		BlockPos last = cells.get(cells.size() - 1);
		if (Vec3.atBottomCenterOf(last).subtract(pos).horizontalDistance() < 0.4 && Math.abs(last.getY() - pos.y) < 0.6) {
			stats.inc("breakout_done");
			stuckTicks = 0;
			endBreakout(level, self);
			return false;
		}
		BlockPos next = cells.get(Math.min(breakCell + 1, cells.size() - 1));
		Vec3 c = Vec3.atBottomCenterOf(next);
		float yaw = Walker.yawTo(pos, c);
		self.setYRot(yaw);
		self.setYHeadRot(yaw);
		self.setXRot(Mth.approachDegrees(self.getXRot(), 0F, 15F));
		Walker.steer(self, c.subtract(pos), 1F);
		if (next.getY() > Mth.floor(pos.y + 0.01) && self.onGround()) self.setJumping(true);
		return true;
	}

	private void endBreakout(ServerLevel level, Mannequin self) {
		breakPlan = null;
		breakCooldown = 40;
		walker.stopMining(level, self);
	}

	/** True when `who` stands in the half-space the target is facing (where a raised shield blocks). */
	static boolean inFrontOf(LivingEntity t, Entity who) {
		Vec3 look = t.getViewVector(1F);
		Vec3 to = who.position().subtract(t.position());
		return new Vec3(look.x, 0, look.z).dot(new Vec3(to.x, 0, to.z)) > 0;
	}

	/** Counts hits taken from the target over the last two seconds (for block-off decisions). */
	private void trackHits(Mannequin self, LivingEntity t) {
		long now = self.level().getGameTime();
		if (self.hurtTime == 9 && self.getLastHurtByMob() == t) {
			stats.inc("taken");
			if (now - comboStart > 40) {
				comboStart = now;
				comboHits = 0;
			}
			comboHits++;
		}
	}

	/** Getting comboed and losing: put a block between us (UHC-style "block off"). */
	/** 2.2: techniques that just went wrong, and the game time until the bot tries them again. */
	private final java.util.Map<String, Long> botchedUntil = new java.util.HashMap<>();

	/**
	 * 2.2: the bot knows the technique, but does it come off this time? A lower level fumbles it more often
	 * ({@link BotSettings#execution}): a fumble does nothing (counted as "&lt;tech&gt;_miss") and the bot doesn't try
	 * it again for a second or two. Call it last, when everything else for the technique is in place.
	 */
	boolean clean(Mannequin self, BotSettings s, String tech, int center, boolean common) {
		return clean(self, tech, BotSettings.execution(s, center, common));
	}

	boolean clean(Mannequin self, String tech, float chance) {
		long now = self.level().getGameTime();
		Long until = botchedUntil.get(tech);
		if (until != null && now < until) return false;
		if (self.getRandom().nextFloat() < chance) return true;
		botchedUntil.put(tech, now + 20 + self.getRandom().nextInt(30));
		stats.inc(tech + "_miss");
		return false;
	}

	/** A plain block to build with out of the backpack (cobblestone, obsidian, planks, logs), or EMPTY. */
	static ItemStack wallBlock(BotSettings s) {
		for (ItemStack st : s.inventory) {
			if (st.is(Items.COBBLESTONE) || st.is(Items.OBSIDIAN) || st.is(Items.OAK_PLANKS) || st.is(Items.OAK_LOG)) return st;
		}
		return ItemStack.EMPTY;
	}

	/** Places one of those blocks at p (one taken out of the backpack). */
	static boolean placeWallBlock(ServerLevel level, Mannequin self, BotSettings s, BlockPos p) {
		ItemStack blocks = wallBlock(s);
		if (blocks.isEmpty()) return false;
		net.minecraft.world.item.Item item = blocks.getItem();
		BlockState state = ((net.minecraft.world.item.BlockItem) item).getBlock().defaultBlockState();
		if (!place(level, self, p, state)) return false;
		BotInventory.remove(s.inventory, item, 1);
		return true;
	}

	private boolean blockOff(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (!s.blockOff || comboHits < 3 || self.getHealth() > self.getMaxHealth() * 0.5F || actionCooldown > 0) return false;
		ItemStack blocks = ItemStack.EMPTY;
		for (ItemStack st : s.inventory) {
			if (st.is(Items.COBBLESTONE) || st.is(Items.OBSIDIAN) || st.is(Items.OAK_PLANKS) || st.is(Items.OAK_LOG)) {
				blocks = st;
				break;
			}
		}
		if (blocks.isEmpty()) return false;
		Vec3 dir = t.position().subtract(self.position());
		dir = new Vec3(dir.x, 0, dir.z).normalize();
		BlockPos front = BlockPos.containing(self.position().add(dir.scale(1.2)));
		BlockState state = ((net.minecraft.world.item.BlockItem) blocks.getItem()).getBlock().defaultBlockState();
		boolean placed = false;
		net.minecraft.world.item.Item item = blocks.getItem();
		for (BlockPos p : new BlockPos[]{front, front.above()}) {
			// one block out of the backpack for every block placed (1.15: never a free one)
			if (BotInventory.has(s.inventory, item) && place(level, self, p, state)) {
				BotInventory.remove(s.inventory, item, 1);
				placed = true;
			}
		}
		if (placed) {
			stats.inc("block_off");
			comboHits = 0;
			actionCooldown = 40;
			retreat(self);
		}
		return placed;
	}

	/** Damage exactly like a player swing: weapon attribute, charge scaling, enchantments, crits, mace bonus. */
	void hit(ServerLevel level, Mannequin self, Entity t, ItemStack weapon, float charge, boolean crit) {
		//#if MC >= 26.2
		DamageSource source = weapon.getDamageSource(self);
		//#elif MC >= 1.21.11
		//$$ DamageSource source = weapon.getDamageSource(self, () -> self.damageSources().mobAttack(self));
		//#else
		//$$ DamageSource source = weapon.getItem().getDamageSource(self);
		//$$ if (source == null) source = self.damageSources().mobAttack(self);
		//#endif
		float base = (float) self.getAttributeValue(Attributes.ATTACK_DAMAGE);
		float magic = EnchantmentHelper.modifyDamage(level, weapon, t, source, base) - base;
		base *= 0.2F + charge * charge * 0.8F;
		magic *= charge;
		float bonus = weapon.getItem().getAttackDamageBonus(t, base, source);
		if (crit) base *= 1.5F;
		float total = base + magic + bonus;
		boolean sprintHit = self.isSprinting() && charge > 0.9F;
		boolean hurt = t.hurtServer(level, source, total);
		if (((PracticeBotHolder) self).practicekit$getSettings() instanceof BotSettings bs) Hunger.exhaust(bs, 0.1F); // a swing costs food, like a player's
		if (!hurt) return;
		if (clock.trial != null && t instanceof LivingEntity le) clock.trial.hit(level.getGameTime(), reachTo(self, le)); // 2.8.14, measurement only
		float kb = EnchantmentHelper.modifyKnockback(level, weapon, t, source, (float) self.getAttributeValue(Attributes.ATTACK_KNOCKBACK)) / 2F;
		if (sprintHit) kb += 0.5F;
		if (kb > 0 && t instanceof net.minecraft.world.entity.LivingEntity living) {
			float yawRad = self.getYRot() * Mth.DEG_TO_RAD;
			//#if MC >= 26.2
			living.knockback(kb, Mth.sin(yawRad), -Mth.cos(yawRad), source, total);
			//#else
			//$$ living.knockback(kb, Mth.sin(yawRad), -Mth.cos(yawRad));
			//#endif
			self.setDeltaMovement(self.getDeltaMovement().multiply(0.6, 1.0, 0.6));
		}
		if (t instanceof net.minecraft.world.entity.LivingEntity living) {
			weapon.hurtEnemy(living, self);
			weapon.postHurtEnemy(living, self);
		}
		if (sprintHit) level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, self.getSoundSource(), 1F, 1F);
		if (crit) {
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.PLAYER_ATTACK_CRIT, self.getSoundSource(), 1F, 1F);
			level.getChunkSource().sendToTrackingPlayersAndSelf(t, new ClientboundAnimatePacket(t, ClientboundAnimatePacket.CRITICAL_HIT));
		} else if (!sprintHit) {
			level.playSound(null, self.getX(), self.getY(), self.getZ(),
				charge > 0.9F ? SoundEvents.PLAYER_ATTACK_STRONG : SoundEvents.PLAYER_ATTACK_WEAK, self.getSoundSource(), 1F, 1F);
		}
		if (magic > 0) {
			level.getChunkSource().sendToTrackingPlayersAndSelf(t, new ClientboundAnimatePacket(t, ClientboundAnimatePacket.MAGIC_CRITICAL_HIT));
		}
		EnchantmentHelper.doPostAttackEffectsWithItemSource(level, t, source, weapon);
		self.setLastHurtMob(t);
	}

	void retreat(Mannequin self) {
		self.zza = -0.7F;
		self.xxa = strafeDir * 0.6F;
		self.setSprinting(false);
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
	}

	// ------------------------------------------------------------------ healing, buffs, pearls, totems

	private boolean heal(ServerLevel level, Mannequin self, BotSettings s, double dist) {
		if (s.eatBelow <= 0 || self.isUsingItem()) return false;
		if ("crystal".equals(s.style)) {
			// crystal: totems are the safety net, so stay on the attack; eat only when absorption is gone and
			// there is a gap, or when really low without a totem in hand
			boolean totem = self.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
			float hp = self.getHealth();
			// right after a pop the spare totem is still on its way to the hand: that is not "no totem"
			boolean spare = BotInventory.has(s.inventory, Items.TOTEM_OF_UNDYING);
			boolean eat = (!totem && !spare && hp <= 8F) || (self.getAbsorptionAmount() <= 0F && hp <= 7F && dist > 4.5);
			if (eat && hasApple(self, s)) {
				startEating(self, s, Items.GOLDEN_APPLE);
				return true;
			}
			return false;
		}
		// a splash of Healing II is instant and restores 8 health, so pot players use it earlier than apples
		float potBelow = Math.min(16F, s.eatBelow + 4F);
		if (self.getHealth() > Math.max(s.eatBelow, potBelow)) return false;
		if (potionCooldown <= 0 && self.getHealth() <= potBelow && throwPotionAtFeet(level, self, s, MobEffects.INSTANT_HEALTH)) {
			potionCooldown = Math.max(4, s.actionDelay);
			retreat(self);
			return true;
		}
		// UHC golden head: eaten instantly, so it comes before a golden apple (10 s cooldown like the player's)
		if (self.getHealth() <= s.eatBelow && goldenHeadCooldown <= 0 && BotInventory.has(s.inventory, ModItems.GOLDEN_HEAD)) {
			BotInventory.remove(s.inventory, ModItems.GOLDEN_HEAD, 1);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			kr.hoyeon.practicekit.item.GoldenHeadItem.applyTo(self);
			goldenHeadCooldown = kr.hoyeon.practicekit.item.GoldenHeadItem.COOLDOWN_TICKS;
			stats.inc("golden_head");
			return true;
		}
		// golden apples and steak (1.9): get out of danger first, eat once clear (potions above don't wait)
		boolean apples = hasApple(self, s);
		// 1.10: as little time eating as it can - no apple while the last one is still working (regeneration or
		// absorption up) unless it is really low; steak only for the food bar (8 food fits, or regeneration needs it)
		float hp = self.getHealth();
		boolean lastApple = self.hasEffect(MobEffects.REGENERATION) || self.getAbsorptionAmount() >= 2F;
		// 1.15 Debuff: a drinkable Healing II takes as long as an apple but heals 8 at once - before the apple
		boolean drinkHeal = hp <= potBelow && hasDrink(s, MobEffects.INSTANT_HEALTH);
		// 1.16: fewer apples left, a little lower before the next one (half left: -1.5, a fifth left: -3, not under 6)
		float appleLeft = Supplies.left(self, s, Items.GOLDEN_APPLE) + Supplies.left(self, s, Items.ENCHANTED_GOLDEN_APPLE);
		float eatAt = Math.max(Math.min(6F, s.eatBelow), s.eatBelow - (appleLeft < 0.5F ? 1.5F : 0F) - (appleLeft < 0.2F ? 1.5F : 0F));
		boolean wantApple = drinkHeal || hp <= eatAt && apples && (!lastApple || hp <= 6F);
		// steak (pot guide: "eat your steak when you have distance")
		boolean wantSteak = !wantApple && hungry(s, hp <= self.getMaxHealth() - 6F) && hasSteak(self, s);
		if (!wantApple && !wantSteak) {
			disengageTicks = 0;
			return false;
		}
		if (giveUpTicks > 0) return false; // couldn't get away: fighting it out for a moment
		LivingEntity t = target;
		if (t != null && inDanger(self, s, t, dist)) {
			// very low with nowhere to go: eat anyway behind cobwebs (the old way)
			if (wantApple && (self.getHealth() <= 4F || ++disengageTicks > disengageLimit(s))) {
				if (self.getHealth() > 4F) {
					// out of time: fight back for two seconds, then try to get away again
					disengageTicks = 0;
					giveUpTicks = 40;
					stats.inc("disengage_failed");
					return false;
				}
				mobility.bubble(this, level, self, s, t);
				if (!drinkHeal || !startDrinking(self, s, MobEffects.INSTANT_HEALTH)) startEating(self, s, Items.GOLDEN_APPLE);
				retreat(self);
				return true;
			}
			if (wantSteak && ++disengageTicks > disengageLimit(s)) {
				disengageTicks = 0;
				giveUpTicks = 60;
				return false;
			}
			return disengage(level, self, s, t, dist);
		}
		if (disengageTicks > 0) stats.inc("disengaged");
		disengageTicks = 0;
		if (wantApple) {
			// nethpot guide: "right before you're about to gap you hit them, then immediately gap" - one swing first
			if (!healDeferred && BotSettings.knows(self, s, "hit_then_gap", LV_HIT_THEN_GAP, true) && t != null && reachTo(self, t) <= s.reach
				&& ticksSinceAttack >= cooldownTicks(self) && self.getHealth() > 4F) {
				healDeferred = true;
				stats.inc("hit_then_gap");
				return false;
			}
			healDeferred = false;
			if (!drinkHeal || !startDrinking(self, s, MobEffects.INSTANT_HEALTH)) startEating(self, s, Items.GOLDEN_APPLE);
		} else {
			startEating(self, s, foodFor(self, s));
		}
		retreat(self);
		return true;
	}

	// ------------------------------------------------------------------ climbing after the enemy (1.9)

	private int climbCooldown, climbAir, climbBack, climbBacks;
	// 2.2: how long the target has been well above us, failed climbs in a row, mid-air wind boosts left, an elytra
	// climb in progress (ticks left) and its rocket
	private int highTicks, climbFails, climbBoosts, elytraClimb;
	private boolean climbJumped; // a wind or elytra climb is in the air: judged when it lands
	// 2.2: arrows come in short volleys with a break between (BowUse) instead of a steady stream
	int bowVolley;
	long bowRestUntil, lastBowShot;
	private net.minecraft.world.entity.projectile.FireworkRocketEntity climbRocket;
	private ThrownEnderpearl climbPearl;
	private int climbPearlAge;

	/**
	 * The enemy stands on a cliff, a mountain step or the rim of a ravine that the bot can't walk up (no walking path
	 * ends near it, or it has been stuck): like players, it goes up with what the kit has.
	 *  - pearl onto their ledge (level 60+): the throw is simulated block by block, so it is only made when the
	 *    pearl would really land up there and not hit the cliff face;
	 *  - pearl catch (level 160+, a pearl and a wind charge): a pearl straight up, burst at the top, then glide
	 *    over to them - for high cliffs right above;
	 *  - wind jump (level 80+): a wind charge at its feet throws it 6-7 blocks up, then it steers onto the ledge.
	 * Mid-air it steers toward them; a long fall is landed by #landing.
	 */
	private boolean climb(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (climbCooldown > 0) climbCooldown--;
		Vec3 to = t.position().subtract(self.position());
		double hd = Math.sqrt(to.x * to.x + to.z * to.z);
		highTicks = t.getY() - self.getY() >= 1.9 ? highTicks + 1 : 0;
		if (t.getY() - self.getY() < 1 && self.onGround() && !climbJumped) climbFails = 0; // (standing on their level, not passing it mid-jump)
		// a climb that has come down again: on their level, or short of them (3 of those and it is blocks after all)
		if (climbJumped && elytraClimb <= 0 && (self.onGround() || self.isInWater())) {
			climbJumped = false;
			if (t.getY() - self.getY() > 1.9) climbFails++;
			else climbFails = 0;
		}
		// 2.2: an elytra climb on a rocket, up to their ledge
		if (elytraClimb > 0) {
			elytraClimb--;
			PracticeBotHolder h = (PracticeBotHolder) self;
			double dyE = t.getY() - self.getY();
			self.setYRot(Walker.yawTo(self.position(), t.position()));
			if (!self.onGround() && !self.isFallFlying() && self.getDeltaMovement().y < 0.3) h.practicekit$setGliding(true);
			if (self.isFallFlying()) {
				self.setXRot(dyE > 2 ? -45F : hd > 3 ? 5F : 25F);
				if (dyE > 1 && (climbRocket == null || climbRocket.isRemoved())) {
					ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.FIREWORK_ROCKET));
					if (!one.isEmpty()) {
						climbRocket = new net.minecraft.world.entity.projectile.FireworkRocketEntity(level, one, self);
						level.addFreshEntity(climbRocket);
						Compat.swing(self, InteractionHand.OFF_HAND);
					}
				}
			}
			boolean there = dyE < 0.8 && hd < 3.5 || self.onGround() && elytraClimb < 70;
			if (there || elytraClimb == 0) {
				h.practicekit$setGliding(false);
				BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(ItemTags.CHEST_ARMOR));
				elytraClimb = 0;
				climbRocket = null;
				climbAir = there ? 0 : 30;
				return false;
			}
			return true;
		}
		// a pearl catch on its way up
		if (climbPearl != null) {
			climbPearlAge++;
			if (climbPearl.isRemoved()) {
				climbPearl = null;
				return false;
			}
			if ((climbPearl.getDeltaMovement().y < 0.1 || climbPearlAge > 16) && BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
				Vec3 at = climbPearl.position();
				climbPearl.discard();
				climbPearl = null;
				ins.teleported("climb_pearl_catch"); // 2.8.9 measurement only
				self.teleportTo(at.x, at.y, at.z);
				if (Compat.PEARL_RESETS_MOMENTUM) self.setDeltaMovement(Vec3.ZERO); // 26.3+: a pearl teleport stops you
				self.resetFallDistance();
				level.playSound(null, at.x, at.y, at.z, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
				level.playSound(null, at.x, at.y, at.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.NEUTRAL, 0.6F, 1F);
				climbAir = 50;
				stats.inc("climb_pearl_catch");
			}
			return true;
		}
		// in the air after a climbing move: steer onto their ledge
		if (climbAir > 0) {
			climbAir--;
			if (!self.onGround() && !self.isInWater()) {
				Walker.steer(self, to, 1F);
				self.setSprinting(true);
				// 2.2: a second wind charge at the top of the jump when the ledge is still above (up to ~14 blocks)
				if (climbBoosts > 0 && self.getDeltaMovement().y < 0.15 && t.getY() - self.getY() > 1.2
					&& BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
					climbBoosts--;
					// as high as the rest of the way needs (vanilla gravity and drag: 1.0 is ~6 blocks, 1.2 ~8)
					double rest = t.getY() - self.getY() + 0.8;
					self.setDeltaMovement(self.getDeltaMovement().x, Compat.clamp(0.36 + 0.115 * rest, 0.8, 1.2), self.getDeltaMovement().z);
					Compat.markVelocityChanged(self);
					self.resetFallDistance();
					level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
					stats.inc("climb_wind2");
				}
				// above their ledge: carry over onto it (a player keeps the forward momentum of the jump)
				double hdNow = Math.sqrt(to.x * to.x + to.z * to.z);
				if (self.getY() > t.getY() - 0.3 && hdNow > 0.8) {
					Vec3 v = self.getDeltaMovement();
					double want = Math.min(0.32, 0.12 + hdNow * 0.05);
					Vec3 h = new Vec3(to.x, 0, to.z).normalize().scale(want);
					if (v.x * h.x + v.z * h.z < want * want) {
						self.setDeltaMovement(h.x, v.y, h.z);
						Compat.markVelocityChanged(self);
					}
				}
				return false; // aim and fighting go on (a hit on arrival)
			}
			if (self.onGround()) climbAir = 0;
		}
		if (dist < 6) climbBacks = 0;
		// backing off from the cliff foot to get a throwing angle
		if (climbBack > 0) {
			climbBack--;
			Walker.steer(self, to.scale(-1), 1F);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			if (climbBack > 0) return true;
			climbCooldown = 0;
		}
		double dy = t.getY() - self.getY();
		// (2.2: also when they stay up in the air for 2 s - not for a jump or a knock-up, which comes down by itself)
		if (climbCooldown > 0 || !BotSettings.knows(self, s, "climb", 220, true) || dy < 2.5 || hd > 28 || !self.onGround()
			|| !t.onGround()) return false; // (2.3: only onto something they stand on - one up in the air on wind charges comes down by itself; climbing or pearling at the sky did nothing)
		boolean noPath = walker.pathGap > 2.5 && level.getGameTime() - walker.pathGapAt < 60;
		if (!noPath && stuckTicks < 40 && t.onGround()) return false;
		climbCooldown = 30;
		// 2.2: wind charges and the elytra before anything else (blocks are the last resort: tower())
		// a. wind: one charge for ~7 blocks, a second one at the top of the jump for ~14, with open air above
		int winds = BotInventory.count(s.inventory, st -> st.is(Items.WIND_CHARGE));
		if (climbFails < 3 && BotSettings.knows(self, s, "climb_wind", 260, true) && hd <= 9 && (dy <= 7.5 || dy <= 13 && winds >= 2)
			&& openAbove(level, self, (int) Math.ceil(dy) + 2) && mobility.windJump(this, level, self, s)) {
			climbBoosts = dy > 7.5 ? 1 : 0;
			climbAir = 50;
			climbJumped = true;
			climbCooldown = 40;
			return true;
		}
		// b. elytra and a rocket, with open sky above (no ceiling up to their height)
		boolean elytra = self.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) || BotInventory.has(s.inventory, Items.ELYTRA);
		if (elytra && climbFails < 3 && BotSettings.knows(self, s, "climb_elytra", 400, true) && dy >= 3.5 && hd <= 40
			&& BotInventory.has(s.inventory, Items.FIREWORK_ROCKET) && openAbove(level, self, (int) Math.ceil(dy) + 4)
			&& BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(Items.ELYTRA))) {
			self.setJumping(true);
			elytraClimb = 90;
			climbRocket = null;
			climbJumped = true;
			climbCooldown = 100;
			stats.inc("climb_elytra");
			return true;
		}
		// 1. a pearl onto their ledge (or, failing an angle from the cliff foot, a few steps back first)
		if (s.usePearls && pearlCooldown <= 0 && Supplies.spare(self, s, Items.ENDER_PEARL, Supplies.Use.CONVENIENCE)) {
			Vec3 land = Vec3.atBottomCenterOf(t.blockPosition()).add(0, 0.1, 0);
			Float pitch = clearPitch(level, self, land, 1.5F);
			if (pitch != null && pearlAt(level, self, s, land, pitch)) {
				stats.inc("climb_pearl");
				climbCooldown = 60;
				return true;
			}
			// (1.12: no angle from here and a pearl catch would do it: that first, backing off only otherwise)
			if (pitch == null && hd < dy + 4 && !canPearlCatch(level, self, s, dy, hd) && climbBacks++ < 3) {
				climbBack = 12 + (int) Math.min(16, dy);
				return true;
			}
		}
		// 2. a pearl catch straight up when they are high above and close (1.12: from level 120, 5 blocks up)
		if (canPearlCatch(level, self, s, dy, hd)) {
			boolean open = true;
			for (int k = 2; k <= Math.min(24, dy + 8); k++) if (Nav.solid(level, self.blockPosition().above(k))) open = false;
			if (open) {
				ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.ENDER_PEARL));
				float oy = self.getYRot(), op = self.getXRot();
				self.setYRot(Walker.yawTo(self.position(), t.position()));
				self.setXRot(-84F);
				climbPearl = Projectile.spawnProjectileFromRotation(ThrownEnderpearl::new, level, one, self, 0F,
					(float) Math.min(1.5, 0.55 + dy * 0.05), 0.5F);
				self.setYRot(oy);
				self.setXRot(op);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ENDER_PEARL_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
				climbPearlAge = 0;
				pearlCooldown = 40;
				climbCooldown = 80;
				return true;
			}
		}
		climbFails++;
		return false;
	}

	/** No solid block in the column above the bot up to {@code h} blocks (room for a wind jump or a flight). */
	private static boolean openAbove(ServerLevel level, Mannequin self, int h) {
		for (int k = 2; k <= h; k++) if (Nav.solid(level, self.blockPosition().above(k))) return false;
		return true;
	}

	/** 2.2: something better than blocks to get up with: wind charges, an elytra with rockets, or pearls. */
	private boolean canClimbWithoutBlocks(ServerLevel level, Mannequin self, BotSettings s, double dy) {
		if (climbFails >= 3) return false; // tried and it didn't work from here: blocks after all
		boolean wind = BotInventory.count(s.inventory, st -> st.is(Items.WIND_CHARGE)) >= (dy > 7.5 ? 2 : 1) && dy <= 13
			&& openAbove(level, self, (int) Math.ceil(dy) + 2);
		boolean elytra = (self.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) || BotInventory.has(s.inventory, Items.ELYTRA))
			&& BotInventory.has(s.inventory, Items.FIREWORK_ROCKET) && openAbove(level, self, (int) Math.ceil(dy) + 4);
		boolean pearl = s.usePearls && Supplies.spare(self, s, Items.ENDER_PEARL, Supplies.Use.CONVENIENCE);
		return wind || elytra || pearl;
	}

	/** A pearl catch fits: level 120+, a pearl and a wind charge, them 5+ blocks up within 12, open sky above. */
	private boolean canPearlCatch(ServerLevel level, Mannequin self, BotSettings s, double dy, double hd) {
		if (!BotSettings.knows(self, s, "climb_pearl", 340, true) || dy < 5 || hd > 12 || !s.usePearls || pearlCooldown > 0 || !Supplies.spare(self, s, Items.ENDER_PEARL, Supplies.Use.CONVENIENCE)
			|| !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.CONVENIENCE)) return false;
		for (int k = 2; k <= Math.min(24, dy + 8); k++) if (Nav.solid(level, self.blockPosition().above(k))) return false;
		return true;
	}

	/**
	 * The pitch that really gets a thrown pearl (speed, gravity 0.03, drag 0.99) to `to`: every candidate flight is
	 * traced block by block, and only one that lands within 1.5 blocks of the spot (not on the cliff face, not short)
	 * is taken. Null when none does.
	 */
	private static Float clearPitch(ServerLevel level, Mannequin self, Vec3 to, float speed) {
		return clearPitch(level, self, to, speed, Vec3.ZERO, false);
	}

	/** Same, for a throw in the air: the pearl also carries the thrower's own motion (`inherit`). */
	private static Float clearPitch(ServerLevel level, Mannequin self, Vec3 to, float speed, Vec3 inherit, boolean rescue) {
		Vec3 from = self.getEyePosition().subtract(0, 0.1, 0);
		float yaw = Walker.yawTo(self.position(), to);
		double fx = -Mth.sin(yaw * Mth.DEG_TO_RAD), fz = Mth.cos(yaw * Mth.DEG_TO_RAD);
		Float best = null;
		double bestErr = 2.0;
		int bestTicks = Integer.MAX_VALUE;
		for (float p = -89F; p <= (rescue ? 89F : 20F); p += 1F) {
			double vy = -Mth.sin(p * Mth.DEG_TO_RAD) * speed + inherit.y, vh = Mth.cos(p * Mth.DEG_TO_RAD) * speed;
			double ix = inherit.x, iz = inherit.z;
			Vec3 pos = from;
			for (int tick = 0; tick < 100; tick++) {
				Vec3 next = pos.add(fx * vh + ix, vy, fz * vh + iz);
				// a pearl in water slows down hard (x0.8 a tick instead of x0.99): throws from a lake fall short
				double drag = level.getFluidState(BlockPos.containing(pos)).is(net.minecraft.tags.FluidTags.WATER) ? 0.8 : 0.99;
				ix *= drag;
				iz *= drag;
				var hit = level.clip(new net.minecraft.world.level.ClipContext(pos, next,
					net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
				if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
					double err = hit.getLocation().distanceTo(to);
					boolean onTop = !rescue || hit instanceof net.minecraft.world.phys.BlockHitResult bh && bh.getDirection() == net.minecraft.core.Direction.UP;
					if (rescue) {
						// falling: the quickest throw that lands on top (a high lob comes down too late)
						if (err < 1.2 && onTop && tick < bestTicks) {
							bestTicks = tick;
							best = p;
						}
					} else if (err < bestErr && hit.getLocation().y > to.y - 0.6) {
						bestErr = err;
						best = p;
					}
					break;
				}
				pos = next;
				vh *= drag;
				vy = vy * drag - 0.03;
				if (pos.y < to.y - 30) break;
			}
		}
		return best;
	}

	/** Throws a pearl at a solved pitch (with the level's throwing error, see #pearl). */
	private boolean pearlAt(ServerLevel level, Mannequin self, BotSettings s, Vec3 to, float pitch) {
		ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.ENDER_PEARL));
		if (one.isEmpty()) return false;
		float yaw = Walker.yawTo(self.position(), to);
		float oy = self.getYRot(), op = self.getXRot();
		float miss = 1F - s.precision;
		self.setYRot(yaw + (float) self.getRandom().nextGaussian() * 9F * miss);
		self.setXRot(pitch + (float) self.getRandom().nextGaussian() * 5F * miss);
		Projectile.spawnProjectileFromRotation(ThrownEnderpearl::new, level, one, self, 0F, 1.5F, 1.0F);
		self.setYRot(oy);
		self.setXRot(op);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ENDER_PEARL_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
		pearlCooldown = 40;
		stats.inc("pearl");
		return true;
	}

	// ------------------------------------------------------------------ getting out to heal (1.9)

	private int disengageTicks, giveUpTicks;
	/** Health still to come back from a steak: a mannequin has no hunger bar, so a player's saturation healing is copied. */
	/**
	 * Worth a steak (1.10): 12 food or less (all 8 points fit), or 14 or less when hurt (back to the 18 that heals),
	 * or 6 or less (no sprinting) - never a nearly full bar.
	 */
	static boolean hungry(BotSettings s, boolean hurt) {
		return s.food <= 12 || hurt && s.food <= 14;
	}

	private static boolean hasSteak(Mannequin self, BotSettings s) {
		return foodFor(self, s) != null;
	}

	/** Plain food for the food bar (1.15): steak first, then golden carrots (Debuff); null when there is none. */
	private static Item foodFor(Mannequin self, BotSettings s) {
		for (Item f : new Item[]{Items.COOKED_BEEF, Items.GOLDEN_CARROT}) {
			if (self.getOffhandItem().is(f) || BotInventory.has(s.inventory, f)) return f;
		}
		return null;
	}

	/** Golden apples in the backpack or the off hand (1.15: Netherite OP and OG Vanilla keep a stack there). */
	static boolean hasApple(Mannequin self, BotSettings s) {
		return BotInventory.has(s.inventory, Items.GOLDEN_APPLE) || BotInventory.has(s.inventory, Items.ENCHANTED_GOLDEN_APPLE)
			|| self.getOffhandItem().is(Items.GOLDEN_APPLE) || self.getOffhandItem().is(Items.ENCHANTED_GOLDEN_APPLE);
	}

	/**
	 * Is it too dangerous to stand still and eat? The enemy can see us and is close enough to reach us before an
	 * apple is down (1.6 s), unless it is stuck in a cobweb, busy healing itself, or far above or below.
	 */
	private boolean inDanger(Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!t.isAlive() || Math.abs(t.getY() - self.getY()) > 5) return false;
		if (!canSeeTarget(self, t)) return dist < 3.5;
		boolean webbed = t.level().getBlockState(t.blockPosition()).is(net.minecraft.world.level.block.Blocks.COBWEB);
		boolean healing = t.isUsingItem() && (t.getUseItem().has(DataComponents.FOOD) || t.getUseItem().is(Items.POTION));
		if ((webbed || healing) && dist > 3.0) return false;
		return dist < safeDistance(s);
	}

	/** How far away counts as clear to eat: 6 blocks at level 0 (beginners stop early), 10 at 400. */
	static double safeDistance(BotSettings s) {
		return 6.0 + 4.0 * BotSettings.frac(s.power());
	}

	/** Ticks spent trying to get clear before fighting it out instead: 3 s at 0, 6 s at 400 (better at running). */
	private static int disengageLimit(BotSettings s) {
		return Math.round(60 + 60 * BotSettings.frac(s.power()));
	}

	/**
	 * One tick of getting away from the enemy to heal. Close in, it keeps swinging back while it backs off (turning
	 * its back to a charged enemy is how players die); further out it turns and sprint-jumps away, zig-zagging, and
	 * uses its kit: a pearl away, a wind burst, cobwebs between us, a block in the way.
	 */
	private boolean disengage(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		stats.inc("disengage_ticks");
		if (dist < 6 && pearlAway(level, self, s, t)) return true;
		if (dist < 3.5 && mobility.escapeBurst(this, level, self, s, t)) return true;
		if (dist < 4.5 && actionCooldown <= 0 && BotSettings.knows(self, s, "web_bubble", 260, true) && mobility.bubble(this, level, self, s, t)) {
			actionCooldown = Math.max(4, s.actionDelay * 2);
			return true;
		}
		if (dist < 3.4) {
			// too close to turn round: back off and hit back when the swing is ready
			holdWeapon(self, s);
			if (reachTo(self, t) <= s.reach && ticksSinceAttack >= cooldownTicks(self)) melee(level, self, s, t, dist, false);
			retreat(self);
			return true;
		}
		stopShield(self);
		Vec3 away = self.position().subtract(t.position());
		away = new Vec3(away.x, 0, away.z).normalize();
		if (--strafeTimer <= 0) {
			strafeDir = -strafeDir;
			strafeTimer = 6 + self.getRandom().nextInt(8);
		}
		Vec3 dir = away.add(new Vec3(-away.z, 0, away.x).scale(0.35 * strafeDir));
		face(self, Walker.yawTo(self.position(), self.position().add(dir)), Math.max(30F, s.turnSpeed));
		self.zza = 1F;
		self.xxa = 0F;
		self.setSprinting(s.sprint);
		if (self.onGround() && (self.horizontalCollision || BotSettings.knows(self, s, "sprint_jump", 340, true))) self.setJumping(true); // sprint-jumping is faster
		return true;
	}

	/**
	 * Pearl out: low, the enemy is on top of it, and it can't heal this tick (potion on cooldown, eating would
	 * be interrupted). Throw a pearl away from the enemy to buy room to pot or eat — the standard nethpot reset.
	 */
	private boolean escape(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (!s.usePearls || s.utility < 0.6F || dist > 4.5 || self.getHealth() > self.getMaxHealth() * 0.3F) return false;
		boolean canHeal = BotInventory.count(s.inventory, st -> st.is(Items.SPLASH_POTION) || st.is(Items.POTION)) > 0 || hasApple(self, s);
		if (!canHeal) return false;
		return pearlAway(level, self, s, t);
	}

	/** Throws a pearl 14 blocks away from the enemy onto standable ground (straight back, or angled off). */
	boolean pearlAway(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		if (!s.usePearls || pearlCooldown > 0 && !Mobility.inWeb(level, self) || !Supplies.spare(self, s, Items.ENDER_PEARL, Supplies.Use.NEEDED)) return false;
		Vec3 away = self.position().subtract(t.position());
		away = new Vec3(away.x, 0, away.z).normalize();
		for (double[] tr : new double[][]{{0, 14}, {0.6, 14}, {-0.6, 14}, {1.1, 14}, {-1.1, 14}, {0, 9}, {0.8, 9}, {-0.8, 9}, {0, 19}, {1.6, 10}, {-1.6, 10}}) {
			Vec3 dir = away.yRot((float) tr[0]);
			Vec3 to = self.position().add(dir.scale(tr[1]));
			BlockPos land = BlockPos.containing(to);
			for (int dy = 3; dy >= -4; dy--) {
				BlockPos p = land.offset(0, dy, 0);
				if (net.minecraft.world.level.block.Block.isFaceFull(level.getBlockState(p.below()).getCollisionShape(level, p.below()), net.minecraft.core.Direction.UP)
					&& level.getBlockState(p).isAir() && level.getBlockState(p.above()).isAir()) {
					if (pearl(level, self, s, Vec3.atBottomCenterOf(p), tr[1])) {
						stats.inc("pearl_escape");
						pearlCooldown = 40;
						return true;
					}
					break;
				}
			}
		}
		return false;
	}

	/** Pot kits: keep speed and strength up by throwing those potions at its own feet. */
	private boolean buffs(ServerLevel level, Mannequin self, BotSettings s) {
		if (potionCooldown > 0 || self.isUsingItem()) return false;
		boolean explosive = "crystal".equals(s.style) || "tnt_cart".equals(s.style);
		// 1.16: burning with a water bucket - the water puts it out for free (putOutFire), no potion for that
		boolean waterOut = BotInventory.has(s.inventory, Items.WATER_BUCKET) || clutchWater != null || self.isInWater();
		if (!self.hasEffect(MobEffects.FIRE_RESISTANCE) && (self.getRemainingFireTicks() > 20 && !waterOut || explosive)
			&& throwPotionAtFeet(level, self, s, MobEffects.FIRE_RESISTANCE)) {
			potionCooldown = Math.max(6, s.actionDelay);
			return true;
		}
		if (!self.hasEffect(MobEffects.REGENERATION) && self.getHealth() < self.getMaxHealth() * 0.6F
			&& throwPotionAtFeet(level, self, s, MobEffects.REGENERATION)) {
			potionCooldown = Math.max(6, s.actionDelay);
			return true;
		}
		if (!self.hasEffect(MobEffects.SPEED) && throwPotionAtFeet(level, self, s, MobEffects.SPEED)) {
			potionCooldown = Math.max(6, s.actionDelay);
			return true;
		}
		if (!self.hasEffect(MobEffects.STRENGTH) && throwPotionAtFeet(level, self, s, MobEffects.STRENGTH)) {
			potionCooldown = Math.max(6, s.actionDelay);
			return true;
		}
		// 1.15 Debuff: drinkable Swiftness and Regeneration, only with room to stand still for 1.6 s
		boolean room = target == null || self.distanceTo(target) > 7.0 || !canSeeTarget(self, target);
		if (room && !self.hasEffect(MobEffects.SPEED) && hasDrink(s, MobEffects.SPEED) && startDrinking(self, s, MobEffects.SPEED)) return true;
		if (room && !self.hasEffect(MobEffects.REGENERATION) && self.getHealth() < self.getMaxHealth() * 0.7F
			&& hasDrink(s, MobEffects.REGENERATION) && startDrinking(self, s, MobEffects.REGENERATION)) return true;
		return false;
	}

	boolean throwPotionAtFeet(ServerLevel level, Mannequin self, BotSettings s, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
		ItemStack potion = BotInventory.takeOne(s.inventory, st -> st.is(Items.SPLASH_POTION)
			&& st.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects().iterator().hasNext()
			&& containsEffect(st, effect));
		if (potion.isEmpty()) return false;
		float oldPitch = self.getXRot();
		self.setXRot(88F);
		Projectile.spawnProjectileFromRotation(ThrownSplashPotion::new, level, potion, self, -20F, 0.5F, 1.0F);
		self.setXRot(oldPitch);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.SPLASH_POTION_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
		stats.inc("potion");
		return true;
	}

	private static boolean containsEffect(ItemStack st, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
		for (var inst : st.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
			if (inst.getEffect().equals(effect)) return true;
		}
		return false;
	}

	/** Throws an ender pearl so that it lands near `to`, if that brings it much closer. */
	boolean pearl(ServerLevel level, Mannequin self, BotSettings s, Vec3 to, double dist) {
		return pearl(level, self, s, to, dist, Supplies.Use.COMBAT);
	}

	/** 1.16: how much the throw is worth decides whether a pearl may go when few are left (Supplies). */
	boolean pearl(ServerLevel level, Mannequin self, BotSettings s, Vec3 to, double dist, Supplies.Use use) {
		boolean webbed = Mobility.inWeb((ServerLevel) self.level(), self); // 2.2: getting out of a web can't wait
		if (!s.usePearls || pearlCooldown > 0 && !webbed || !(self.onGround() || webbed)
			|| !Supplies.spare(self, s, Items.ENDER_PEARL, use)) return false;
		if (self.tickCount < pearlRetryAt) return false;
		// 2.3: where the pearl really comes down. A spot by the target moves with them over the flight (read from
		// their motion, better the higher the level); the pearl lands on a block top, so the spot is the floor
		// under it (they may be up in the air) - none within 6 blocks below and no throw; the throw carries our
		// own motion; and the flight is traced block by block (clearPitch), so nothing lands on a wall or in the air
		Vec3 aim = to;
		if (target != null && to.distanceTo(target.position()) < 4.5) {
			float read = (BotSettings.execution(s, 250, true) - 0.2F) / 0.77F;
			double flight = Math.min(40, Math.max(6, Math.sqrt(self.distanceToSqr(to.x, self.getY(), to.z)) / 1.25));
			aim = aim.add(target.getKnownMovement().multiply(1, 0, 1).scale(flight * read));
		}
		BlockPos ground = standableUnder(level, aim, 6);
		if (ground == null) {
			pearlRetryAt = self.tickCount + 10;
			stats.inc("pearl_no_ground");
			return false;
		}
		aim = Vec3.atBottomCenterOf(ground).add(0, 0.05, 0);
		Vec3 inherit = self.onGround() ? self.getDeltaMovement().multiply(1, 0, 1) : self.getDeltaMovement();
		Float pitch = clearPitch(level, self, aim, 1.5F, inherit, false);
		if (pitch == null) {
			pearlRetryAt = self.tickCount + 10; // (the trace is heavy: not every tick)
			return false;
		}
		to = aim;
		float yaw = Walker.yawTo(self.position(), to);
		ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.ENDER_PEARL));
		if (one.isEmpty()) return false;
		float oy = self.getYRot(), op = self.getXRot();
		// a throw is never perfect: the less precise, the wider it lands (about 1 block off per 10 blocks at level 0)
		float miss = 1F - s.precision;
		self.setYRot(yaw + (float) self.getRandom().nextGaussian() * 9F * miss);
		self.setXRot(pitch + (float) self.getRandom().nextGaussian() * 5F * miss);
		Projectile.spawnProjectileFromRotation(ThrownEnderpearl::new, level, one, self, 0F, 1.5F, 1.0F);
		self.setYRot(oy);
		self.setXRot(op);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ENDER_PEARL_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
		pearlCooldown = 60 + self.getRandom().nextInt(60);
		stats.inc("pearl");
		return true;
	}

	private int pearlRetryAt;
	private ThrownEnderpearl theirPearl;
	private int theirPearlReact;
	/** 2.6.2: ticks spent on this pearl; done: arrived (or gave up) - no going back and forth round the spot. */
	private int theirPearlTicks;
	private boolean theirPearlDone;

	/**
	 * 2.3: their pearl in the air - where it comes down is worked out from its flight (gravity 0.03, drag 0.99,
	 * traced through the blocks), and the bot heads there to meet them on landing; far off, a pearl of its own
	 * after it. Noticed after the usual reaction time; how true the read is grows with the level (pearl_read).
	 */
	private boolean readPearl(ServerLevel level, Mannequin self, BotSettings s) {
		if (target == null || !BotSettings.knows(self, s, "pearl_read", 360, true)) return false;
		if (theirPearl == null || theirPearl.isRemoved()) {
			theirPearl = null;
			for (ThrownEnderpearl p : level.getEntitiesOfClass(ThrownEnderpearl.class, self.getBoundingBox().inflate(48), p -> p.getOwner() == target)) {
				theirPearl = p;
				theirPearlReact = sampleReaction(s, self.getRandom());
				theirPearlTicks = 0;
				theirPearlDone = false;
				break;
			}
			if (theirPearl == null) return false;
		}
		if (theirPearlDone) return false;
		// 2.6.2: at most 3 seconds on one pearl (a long or stalled one is not followed for ever)
		if (++theirPearlTicks > 60) {
			theirPearlDone = true;
			return false;
		}
		if (theirPearlReact > 0) {
			theirPearlReact--;
			return false;
		}
		Vec3 land = pearlLanding(level, theirPearl);
		if (land == null) return false;
		float read = (BotSettings.execution(s, 360, true) - 0.2F) / 0.77F;
		land = target.position().add(land.subtract(target.position()).scale(read)); // a poor read stays nearer where they were
		if (theirPearlReact == 0) {
			theirPearlReact = -1; // counted once a pearl
			stats.inc("pearl_read");
		}
		// 2.6.2: a short pearl (lands near where they are) is not worth leaving the fight for
		if (land.distanceTo(target.position()) < 5) {
			theirPearlDone = true;
			return false;
		}
		double far = Math.sqrt(self.distanceToSqr(land.x, self.getY(), land.z));
		// 2.6.2: there (or close): done with this pearl. Before, it went back to the target here, saw the spot
		// again and turned round - circling the landing spot like a fly
		if (far < 3.5) {
			theirPearlDone = true;
			return false;
		}
		// a long way: a pearl after it (lands next to where they land)
		if (far > 16 && s.usePearls && pearl(level, self, s, land, far, Supplies.Use.CONVENIENCE)) {
			stats.inc("pearl_follow");
			return true;
		}
		stats.inc("pearl_read_ticks");
		walker.tick(level, self, land, 1.5, s.sprint, true, false, ItemStack.EMPTY, turner(self, s));
		return true;
	}

	/** Where a pearl in flight comes down (block hits traced tick by tick), or null when it doesn't within 5 s. */
	static Vec3 pearlLanding(ServerLevel level, ThrownEnderpearl p) {
		Vec3 pos = p.position(), v = p.getDeltaMovement();
		for (int i = 0; i < 100; i++) {
			Vec3 next = pos.add(v);
			var hit = level.clip(new net.minecraft.world.level.ClipContext(pos, next,
				net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, p));
			if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) return hit.getLocation();
			pos = next;
			v = v.scale(0.99).add(0, -0.03, 0);
			if (pos.y < level.getMinY()) return null;
		}
		return null;
	}

	/** 2.3: a spot to stand on at or below {@code p} (up to {@code down} blocks; 2 up for a step), or null. */
	static BlockPos standableUnder(ServerLevel level, Vec3 p, int down) {
		BlockPos b = BlockPos.containing(p);
		for (int dy = 2; dy >= -down; dy--) {
			BlockPos q = b.offset(0, dy, 0);
			if (Nav.solid(level, q.below()) && !Nav.solid(level, q) && !Nav.solid(level, q.above())
				&& level.getFluidState(q).isEmpty()) return q;
		}
		return null;
	}

	/**
	 * Pitch (degrees, MC convention: negative = up) that makes a projectile with this speed, gravity and drag
	 * land closest to `to`. Simulated, not a closed formula, so drag is handled exactly.
	 */
	static Float solvePitch(Vec3 from, Vec3 to, float yaw, float speed, double gravity, double drag) {
		double bestErr = Double.MAX_VALUE;
		Float best = null;
		double fx = -Mth.sin(yaw * Mth.DEG_TO_RAD), fz = Mth.cos(yaw * Mth.DEG_TO_RAD);
		double targetH = Math.sqrt((to.x - from.x) * (to.x - from.x) + (to.z - from.z) * (to.z - from.z));
		for (float p = -60F; p <= 30F; p += 1.5F) {
			double vy = -Mth.sin(p * Mth.DEG_TO_RAD) * speed, vh = Mth.cos(p * Mth.DEG_TO_RAD) * speed;
			double h = 0, y = from.y;
			for (int t = 0; t < 120; t++) {
				h += vh;
				y += vy;
				vh *= drag;
				vy = vy * drag - gravity;
				if (h >= targetH) {
					double err = Math.abs(y - to.y);
					if (err < bestErr) {
						bestErr = err;
						best = p;
					}
					break;
				}
				if (y < to.y - 4 && vy < 0) break;
			}
		}
		return bestErr < 2.5 ? best : null;
	}

	/**
	 * Offhand: totem or shield. Since 1.9 the totem is always in the offhand while the bot has totems (before,
	 * kits with a shield held the shield and only switched to a totem in danger, so a burst of damage from above
	 * 12 health killed the bot without a pop); the shield is raised from the main hand meanwhile, and moves to the
	 * offhand once the last totem is gone. The swap takes
	 * the 1.3 timing on the same skill curve: 5 ticks at level 0 down to 2 ticks from level 61.
	 */
	private void keepTotem(Mannequin self, BotSettings s) {
		ItemStack off = self.getOffhandItem();
		boolean inHand = off.is(Items.TOTEM_OF_UNDYING);
		if (lastOffTotem && !inHand && off.isEmpty()) {
			popTicks = 0;
			stats.inc("totem_pop");
		}
		lastOffTotem = inHand;
		if (popTicks < 1000) popTicks++;
		boolean spare = BotInventory.has(s.inventory, Items.TOTEM_OF_UNDYING);
		boolean shieldSpare = BotInventory.has(s.inventory, Items.SHIELD);
		boolean shieldKit = off.is(Items.SHIELD) || shieldSpare;
		// 1.9: a totem stays in the offhand as long as there are totems (the shield is used from the main hand
		// meanwhile); only once they are all gone does the shield take the offhand
		Item want;
		if (inHand || spare) want = Items.TOTEM_OF_UNDYING;
		else if (shieldKit) want = Items.SHIELD;
		else want = null;
		if (want == null || off.is(want)) {
			totemDelay = 0;
			return;
		}
		if (want == Items.SHIELD && !shieldSpare) {
			totemDelay = 0;
			return;
		}
		if (++totemDelay >= totemSwapTicks(s)) {
			stopShield(self);
			Item w = want;
			BotInventory.hold(self, s.inventory, EquipmentSlot.OFFHAND, st -> st.is(w));
			stats.inc(w == Items.TOTEM_OF_UNDYING ? "totem_reequip" : "shield_reequip");
			lastOffTotem = w == Items.TOTEM_OF_UNDYING;
			totemDelay = 0;
		}
	}

	/** Ticks to put a new totem in the off hand after a pop: the kit's players' re-equip time at 400 (KitProfile). */
	static int totemSwapTicks(BotSettings s) {
		return Math.max(1, s.totemTicks);
	}

	static boolean explosive(String style) {
		return "crystal".equals(style) || "tnt_cart".equals(style);
	}

	private void startEating(Mannequin self, BotSettings s) {
		startEating(self, s, Items.GOLDEN_APPLE);
	}

	/**
	 * Starts eating a golden apple (or an enchanted one), a steak or a golden carrot. Food in the off hand (Pot's
	 * steak, Debuff's carrots, OG Vanilla's apples once the hotbar ones are gone) is eaten from there.
	 */
	private void startEating(Mannequin self, BotSettings s, Item food) {
		if (food == null) return;
		stopUsing(self);
		InteractionHand hand = InteractionHand.MAIN_HAND;
		boolean ok;
		if (food == Items.GOLDEN_APPLE) {
			ok = BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.GOLDEN_APPLE))
				|| BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.ENCHANTED_GOLDEN_APPLE));
			if (!ok && (self.getOffhandItem().is(Items.GOLDEN_APPLE) || self.getOffhandItem().is(Items.ENCHANTED_GOLDEN_APPLE))) {
				hand = InteractionHand.OFF_HAND;
				ok = true;
			}
		} else if (self.getOffhandItem().is(food)) {
			hand = InteractionHand.OFF_HAND;
			ok = true;
		} else {
			ok = BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(food));
		}
		if (!ok) return;
		eatingHand = hand;
		eatingFood = food;
		eatingCount = self.getItemInHand(hand).getCount();
		eatStart = self.tickCount;
		self.startUsingItem(hand);
		eating = true;
		stats.inc(food == Items.GOLDEN_APPLE ? "gapple" : food == Items.COOKED_BEEF ? "steak" : "food");
	}

	/**
	 * 1.15: drinks a potion (Debuff: Healing II, Regeneration, Swiftness) - 1.6 s with the bottle up like eating; the
	 * bottle is used up the way a player's is.
	 */
	private boolean startDrinking(Mannequin self, BotSettings s, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
		stopUsing(self);
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.POTION) && containsEffect(st, effect))) return false;
		eatingHand = InteractionHand.MAIN_HAND;
		eatingFood = Items.POTION;
		eatingCount = 1;
		eatStart = self.tickCount;
		self.startUsingItem(InteractionHand.MAIN_HAND);
		eating = true;
		stats.inc("drink");
		return true;
	}

	static boolean hasDrink(BotSettings s, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
		return BotInventory.count(s.inventory, st -> st.is(Items.POTION) && containsEffect(st, effect)) > 0;
	}

	private InteractionHand eatingHand = InteractionHand.MAIN_HAND;
	private Item eatingFood = Items.GOLDEN_APPLE;
	private int eatingCount, eatStart;

	private void finishEating(Mannequin self, BotSettings s) {
		eating = false;
		ItemStack held = self.getItemInHand(eatingHand);
		boolean eaten = held.getCount() < eatingCount || held.isEmpty() || eatingFood == Items.POTION && held.is(Items.GLASS_BOTTLE);
		// eaten in full: the food's nutrition and saturation go on the food bar (Hunger heals from there)
		if (eaten) {
			if (eatingFood != Items.POTION) Hunger.eat(s, eatingFood);
			stats.add("eat_ticks", Math.max(0, self.tickCount - eatStart));
		}
		ItemStack main = self.getMainHandItem();
		// put leftover food (or an undrunk potion) back and pick the weapon up again; an empty bottle is dropped
		if (main.is(Items.GLASS_BOTTLE)) {
			self.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		} else if (!main.isEmpty() && (main.is(Items.GOLDEN_APPLE) || main.is(Items.ENCHANTED_GOLDEN_APPLE) || main.is(Items.COOKED_BEEF)
			|| main.is(Items.GOLDEN_CARROT) || main.is(Items.POTION))) {
			BotInventory.add(s.inventory, main.copy());
			self.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		}
		eatingHand = InteractionHand.MAIN_HAND;
		holdWeapon(self, s);
	}

	/** Stops eating half-way (the enemy is back on top of us): the food stays, the weapon comes back. */
	private void cancelEating(Mannequin self, BotSettings s) {
		self.stopUsingItem();
		eatingCount = Integer.MAX_VALUE; // nothing was eaten
		finishEating(self, s);
		stats.inc("eat_cancel");
	}

	// ------------------------------------------------------------------ block and item helpers

	static ItemStack findInHandsOrInv(Mannequin self, BotSettings s, java.util.function.Predicate<ItemStack> m) {
		if (m.test(self.getMainHandItem())) return self.getMainHandItem();
		if (m.test(self.getOffhandItem())) return self.getOffhandItem();
		for (ItemStack st : s.inventory) if (m.test(st)) return st;
		return ItemStack.EMPTY;
	}

	/** Places a block the way a player could: replaceable spot, within reach, not inside an entity. */
	static boolean place(ServerLevel level, Mannequin self, BlockPos pos, BlockState state) {
		if (self.getEyePosition().distanceTo(Vec3.atCenterOf(pos)) > 5.0) return false;
		if (!canPlaceAt(level, self, pos)) return false;
		BlockState there = level.getBlockState(pos);
		if (!there.canBeReplaced()) return false;
		if (!level.isUnobstructed(state, pos, CollisionContext.empty())) return false;
		if (!state.canSurvive(level, pos)) return false;
		level.setBlockAndUpdate(pos, state);
		//#if MC >= 26.4
		//$$ var sound = state.getSounds(level);
		//$$ sound.placeSound().ifPresent(h -> level.playSound(null, pos, h.value(), SoundSource.BLOCKS, (sound.volume() + 1F) / 2F, sound.pitch() * 0.8F));
		//#else
		var sound = state.getSoundType();
		level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1F) / 2F, sound.getPitch() * 0.8F);
		//#endif
		Compat.swing(self, InteractionHand.MAIN_HAND);
		return true;
	}

	/**
	 * A player places by clicking a face of a block next to the spot (or a replaceable block in the spot).
	 * The line from the eyes must reach that face without passing through anything else.
	 */
	static boolean canPlaceAt(ServerLevel level, Mannequin self, BlockPos pos) {
		Vec3 eye = self.getEyePosition();
		for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
			BlockPos support = pos.relative(d);
			BlockState st = level.getBlockState(support);
			if (st.getCollisionShape(level, support).isEmpty()) continue; // nothing solid to click on this side
			// the face of `support` that touches `pos`
			Vec3 face = Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(d.getUnitVec3i()).scale(0.499));
			var hit = level.clip(new net.minecraft.world.level.ClipContext(eye, face,
				net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
			if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS
				|| hit.getBlockPos().equals(support) && hit.getDirection() == d.getOpposite()) return true;
		}
		return false;
	}

	/** Clear line from the eyes to a point (blocks only); `allowed` may be the block being looked at. */
	static boolean canSee(ServerLevel level, Mannequin self, Vec3 point, BlockPos allowed) {
		var hit = level.clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), point,
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || allowed != null && hit.getBlockPos().equals(allowed);
	}

	static boolean noEntitiesIn(ServerLevel level, AABB box) {
		return level.getEntities((Entity) null, box, e -> !e.isSpectator()).isEmpty();
	}

	void stopUsing(Mannequin self) {
		if (self.isUsingItem() && !eating) self.stopUsingItem();
	}

	static void stopShield(Mannequin self) {
		if (self.isUsingItem() && self.getUseItem().is(Items.SHIELD)) self.stopUsingItem();
	}

	/**
	 * Puts the shield up. With a totem in the offhand (1.9: the totem stays there as long as there are totems) the
	 * shield comes from the hotbar into the main hand, like players who block with a main-hand shield; the weapon
	 * goes back in as soon as the shield is lowered. Without totems the shield lives in the offhand as before.
	 */
	boolean raiseShield(Mannequin self, BotSettings s) {
		if (shieldCooldown > 0) return false; // 1.18: disabled by an axe (BlocksAttacksMixin)
		if (self.getOffhandItem().is(Items.SHIELD)) {
			self.startUsingItem(InteractionHand.OFF_HAND);
			return true;
		}
		if (!self.getMainHandItem().is(Items.SHIELD)
			&& !BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.SHIELD))) return false;
		self.startUsingItem(InteractionHand.MAIN_HAND);
		stats.inc("shield_main_hand");
		return true;
	}

	public LivingEntity target() {
		return target;
	}

	/** Ticks the shield stays down after an axe hit (1.18; a player's shield uses the item cooldown). */
	private int shieldCooldown;
	private int shieldJumpCooldown, shieldStepCooldown, crouchTicks, lateJump;

	public void disableShield(int ticks) {
		shieldCooldown = Math.max(shieldCooldown, ticks);
	}

	/** True when the target's shield is disabled right now (player: item cooldown, bot: shieldCooldown). */
	static boolean shieldDisabled(LivingEntity t) {
		if (t instanceof Player p) return p.getCooldowns().isOnCooldown(new ItemStack(Items.SHIELD));
		if (t instanceof PracticeBotHolder h && h.practicekit$isBot()) return h.practicekit$getBrain().shieldCooldown > 0;
		return false;
	}

	/** How charged the target's next hit is, 0..1 (player: attack strength; bot: time since its last swing). */
	static float chargeOf(LivingEntity t) {
		if (t instanceof Player p) return p.getAttackStrengthScale(0F);
		if (t instanceof Mannequin m && m instanceof PracticeBotHolder h && h.practicekit$isBot()) {
			return Math.min(1F, h.practicekit$getBrain().ticksSinceAttack / (float) Math.max(1, cooldownTicks(m)));
		}
		return 1F;
	}

	KitTactics.Tactic tactic() {
		return tactic;
	}

	/** The camera tuner's state and targets, for /practicebot stats. */
	String tunerSummary(BotSettings s) {
		if (s.aimTargets == null) return "";
		return String.format(java.util.Locale.ROOT, " | 카메라 목표 p90 %.0f°/s, 방향전환 %.2f/s, 세로 p90 %.0f°/s, 플릭 %.1f/분 (보정 gain %.2f dead %.2f pitch %.2f, %d구간)",
			s.aimTargets[0], s.aimTargets[1], s.aimTargets[2], s.aimTargets.length > 3 ? s.aimTargets[3] : 0F, tuner.gain, tuner.dead, tuner.pitchGain, tuner.windows);
	}

	/** Ticks since the last totem pop (1000 = long ago). */
	int popTicks() {
		return popTicks;
	}

	/** Human-readable state for /practicebot list. */
	public String status(Mannequin self, BotSettings s) {
		if (!s.enabled) return "정지";
		if (target == null) return "대기";
		double d = self.distanceTo(target);
		if (d <= s.followRange) return s.learn ? "전투 [" + episode.action.name().toLowerCase(java.util.Locale.ROOT) + "]" : "전투";
		if (!Farming.hasTracker(s.inventory, self)) return "파밍(" + farming.status() + ")";
		return "추적 (" + Math.round(d) + "블록)";
	}

	/** Unused hook kept for compatibility with the 1.0 mixin. */
	public List<ItemStack> pendingItems() {
		return List.of();
	}
}
