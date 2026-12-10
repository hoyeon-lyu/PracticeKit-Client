package kr.hoyeon.practicekit.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Measurement only (2.6.4, definitions reworked in 2.6.5). Counts what the brain actually did each tick, so the
 * learned layers (Learner, MoveLearner) can be judged by how much of the play they really control. Nothing here is
 * read by the bot: every method only reads the bot's state and writes its own counters (no random numbers drawn, no
 * field of the brain written, never throws).
 * <p>
 * Kept per bot (also after the bot is gone, until reset), per kit and per style. Shown by /practicebot instrument,
 * written as JSON (and the options as JSON Lines) by /practicebot instrument export.
 *
 * <h2>Definitions (DEFINITIONS)</h2>
 * <ul>
 * <li><b>tick</b>: one BotBrain#tick. <b>exit</b>: the one path that ended it (UNKNOWN would mean a missed path).
 * <b>engaged</b>: target in follow range and the reaction delay over (where Learner runs). Invariants: the exits add
 * up to the ticks, the engaged exits to the engaged ticks, the four stance outcomes to the stance block ticks.</li>
 * <li><b>Input direction</b>: an input (forward = zza, side = xxa) becomes a world direction the way vanilla does
 * (Entity#getInputVector with the yaw at the end of the tick), and is compared with the line to the target:
 * cosine above 0.3 = toward, below -0.3 = away, between = tangential, no input = none.</li>
 * <li><b>Stance</b> (per Learner stance): decided; active = engaged ticks it was current; block = ticks the stance
 * switch in melee() ran; every block tick ends in exactly one of kept (the tick's final input is what the switch
 * left = the stance was executed), by_move (MoveLearner replaced it and nothing after), later_after_move (MoveLearner
 * replaced it, then other code changed it again), later (other code changed it, no MoveLearner). intent = block ticks
 * where the stance itself set the movement (all but MECH, SPACE only while the swing is not ready); intent_kept,
 * intent_tangential (the intent has no radial direction), opposite_forward (final forward sign against the intent's),
 * opposite_radial (final input's radial direction against the intent's).</li>
 * <li><b>MoveLearner</b>: decisions (warmup = confidence 0, none = no pick this time, pick); action_applied_ticks =
 * ticks its pick was written to the movement (whether or not the values changed); forward/side_changed; the update
 * and watch attempts apart from what really changed the model (applied, samples, and why a watch added nothing).
 * update_after_target_change = an update made after the target changed (its reward mixes two targets' health).</li>
 * <li><b>Realized</b>: on the next tick, the bot's own horizontal velocity along the line to the target (|v| above
 * 0.02 blocks/tick = toward or away, else neutral) against the expected radial direction, for the stance intent
 * and for the final input of every engaged tick. Ticks right after a hit taken (hurtTime &gt; 0, knockback) apart.</li>
 * <li><b>Reward</b> (2.6.6, the common SMDP reward agreed for both layers): H = max(0, health) + absorption;
 * r = max(0, H_target before - H_target now) - max(0, H_self before - H_self now) over one measured interval; no kill
 * or totem bonus (both counted as events), no scaling, no clamp. Intervals run from the start of one bot tick to the
 * start of the next (begin): everything that happens after the bot's decision in tick T - its own swing, the bots
 * that tick after it, the player's packets before T+1 - belongs to the option chosen in T, and is credited before
 * tick T+1 can end that option. A target change or the bot's death settles the interval up to that moment first
 * (to the options it ends). An interval whose target is not the one measured before is skipped and counted
 * (no_baseline / target_changed); reward_total = sum over options + unassigned (checked at export).</li>
 * <li><b>Option</b> (SMDP record, one per decision of either layer): start/end game tick, state, action; active
 * ticks (stance: engaged ticks current; footwork: ticks its block ran), executed ticks (final input = the layer's
 * own), stalled = active - executed; rewards summed over all ticks open (wall), active ticks, executed ticks, and
 * executed ticks discounted gamma^(j/period) with j the executed tick's index (stance gamma 0.7 per 10, footwork 0.6
 * per 6); the reward the learner itself used and whether its update applied; end reason (decision, target_change,
 * target_dead, self_dead, disabled, bot_removed, open); learnable (a footwork "coded" option is the coded baseline, not
 * a learned action) and q_update_eligible (learnable with executed ticks); totem pops of the bot and its target
 * while open; the arena at the start and the end.</li>
 * </ul>
 */
public final class Instrument {
	public static final String DEFINITIONS = "2.6.6";

	public enum Exit {
		BREAKOUT, NOT_SERVER, DISABLED, LANDING, EATING, HAZARDS, BLASTS, DODGE_CREEPER, DODGE_TNT, RETALIATE, LIQUIDS,
		IDLE_EAT, IDLE_MEND, IDLE, FAR_PEARL, CHASE, REACTION,
		// engaged (after the reaction delay):
		GLIDING, HEAL, PEARL_READ, MENDING, ESCAPE, CLIMB, TOWER, BUFFS, MOBILITY, CROSSBOW_LOADING, CROSSBOW_FIRE,
		TACTIC, CROSSBOW_RELOAD, MELEE,
		UNKNOWN;

		boolean engaged() {
			return ordinal() >= GLIDING.ordinal() && this != UNKNOWN;
		}
	}

	/** Counters (JSON: lower case). */
	public enum C {
		TICKS, WITH_TARGET, IN_RANGE, ENGAGED, TACTIC_DECLINED,
		LEARN_DECISIONS, LEARN_UPDATE_ATTEMPTS, LEARN_UPDATES_APPLIED,
		MOVE_DECISIONS, MOVE_WARMUP, MOVE_NONE, MOVE_PICK, MOVE_ACTION_APPLIED_TICKS, MOVE_FORWARD_CHANGED, MOVE_SIDE_CHANGED,
		MOVE_AGAINST_STANCE_RADIAL, MOVE_UPDATE_ATTEMPTS, MOVE_UPDATES_APPLIED, MOVE_UPDATE_WITHOUT_OPEN_OPTION,
		MOVE_UPDATE_AFTER_TARGET_CHANGE,
		WATCH_ATTEMPTS, WATCH_SAMPLES, WATCH_REJECT_FROZEN, WATCH_REJECT_FAR, WATCH_REJECT_NO_DIRECTION,
		WATCH_ATTEMPT_TICKS, WATCH_MULTI_ATTEMPT_TICKS,
		REAL_INTENT_AGREE, REAL_INTENT_OPPOSITE, REAL_INTENT_NEUTRAL, REAL_INTENT_TANGENTIAL, REAL_INTENT_HURT,
		REAL_FINAL_AGREE, REAL_FINAL_OPPOSITE, REAL_FINAL_NEUTRAL, REAL_FINAL_TANGENTIAL, REAL_FINAL_NO_INPUT, REAL_FINAL_HURT,
		REWARD_INTERVALS, REWARD_INTERVALS_NO_BASELINE, REWARD_INTERVALS_TARGET_CHANGED,
		TOTEM_POPS_SELF, TOTEM_POPS_TARGET, TARGET_DEATHS, SELF_DEATHS
	}

	/** Reward sums (JSON: lower case): every measured interval, and the part no open option took. */
	public enum R {
		TOTAL, UNASSIGNED_STANCE, UNASSIGNED_FOOTWORK
	}

	/** Per-stance counters (JSON: lower case). kept + by_move + later_after_move + later = block. */
	public enum S {
		DECIDED, ACTIVE, BLOCK, KEPT, BY_MOVE, LATER_AFTER_MOVE, LATER, INTENT, INTENT_KEPT, INTENT_TANGENTIAL,
		OPPOSITE_FORWARD, OPPOSITE_RADIAL
	}

	private static final int STANCES = Learner.Stance.values().length;
	static final int TOWARD = 1, AWAY = -1, TANGENTIAL = 0, NONE = 2;

	final long[] c = new long[C.values().length];
	final long[][] st = new long[STANCES][S.values().length];
	final long[] exits = new long[Exit.values().length];
	final double[] rs = new double[R.values().length];

	// ------------------------------------------------------------------ registries (static, one world)

	private static final Map<String, Instrument> KITS = new TreeMap<>(), STYLES = new TreeMap<>();
	/** Every bot seen since the last reset (also those gone since): uuid -> its record. */
	private static final Map<UUID, Bot> BOTS = new LinkedHashMap<>();
	/** Finished options of every bot, oldest first; capped. */
	private static final ArrayDeque<Opt> OPTIONS = new ArrayDeque<>();
	static final int OPTION_CAP = 200_000;
	private static long optionsDropped;
	// the experiment: from a reset (or the world load) to an export
	static String experimentId = newId();
	static long experimentStart = System.currentTimeMillis(), experimentStartTick = -1;
	static int freezeChanges;
	static String modelAtStart;
	static boolean frozenAtStart;

	static final class Bot {
		final UUID id;
		String name = "?", kit = "?", style = "?";
		int level;
		final Instrument ins;
		Mannequin entity;
		long lastTick;

		Bot(UUID id, Instrument ins) {
			this.id = id;
			this.ins = ins;
		}
	}

	/** One decision of a layer, followed until the next decision (or the target / the bot is gone). */
	static final class Opt {
		final String layer;     // "stance" or "footwork"
		final UUID bot;
		final long start;
		long end = -1;
		final int state, action;
		final String target, arena;
		String arenaEnd;
		long active, executed, wallTicks;
		int totemSelf, totemTarget;
		double rWall, rActive, rExec, rExecDisc;
		int execIndex;
		Float learnerReward;
		Boolean updateApplied;
		String reason;
		boolean selfAliveEnd = true, targetAliveEnd = true;

		Opt(String layer, UUID bot, long start, int state, int action, String target, String arena) {
			this.layer = layer;
			this.bot = bot;
			this.start = start;
			this.state = state;
			this.action = action;
			this.target = target;
			this.arena = arena;
		}

		JsonObject toJson() {
			JsonObject o = new JsonObject();
			o.addProperty("layer", layer);
			o.addProperty("bot", bot.toString());
			o.addProperty("start_tick", start);
			o.addProperty("end_tick", end);
			o.addProperty("state", state);
			o.addProperty("action", layer.equals("stance") ? Learner.Stance.values()[action].name()
				: action < 0 ? "coded" : MoveLearner.NAMES[action]);
			o.addProperty("target", target);
			if (arena != null) o.addProperty("arena", arena);
			o.addProperty("wall_ticks", wallTicks);
			o.addProperty("active_ticks", active);
			o.addProperty("executed_ticks", executed);
			o.addProperty("stalled_ticks", active - executed);
			o.addProperty("reward_wall", rWall);
			o.addProperty("reward_active", rActive);
			o.addProperty("reward_executed", rExec);
			o.addProperty("reward_executed_discounted", rExecDisc);
			int period = layer.equals("stance") ? 10 : 6;
			o.addProperty("discount_gamma", layer.equals("stance") ? 0.7 : 0.6);
			o.addProperty("discount_period", period);
			o.addProperty("discount_steps", executed / (double) period);
			if (learnerReward != null) o.addProperty("learner_reward", learnerReward);
			if (updateApplied != null) o.addProperty("update_applied", updateApplied);
			boolean learnable = layer.equals("stance") || action >= 0;
			o.addProperty("learnable", learnable);
			o.addProperty("q_update_eligible", learnable && executed > 0);
			o.addProperty("totem_pops_self", totemSelf);
			o.addProperty("totem_pops_target", totemTarget);
			if (arenaEnd != null) o.addProperty("arena_end", arenaEnd);
			o.addProperty("end_reason", reason == null ? "open" : reason);
			o.addProperty("self_alive_end", selfAliveEnd);
			o.addProperty("target_alive_end", targetAliveEnd);
			return o;
		}
	}

	// ------------------------------------------------------------------ this bot

	private Instrument kitAgg, styleAgg;
	private String kitKey, styleKey;
	private UUID self;
	private Bot record;
	// this tick
	private Exit exit;
	private boolean block, moveApplied, footBlock;
	private int blockStance, watchAttempts;
	private boolean intent;
	private float postStanceF, postStanceS, postMoveF, postMoveS;
	// the tick before
	private int pendingIntent = NONE, pendingFinal = NONE;
	private boolean pendingEngaged;
	private LivingEntity pendingTarget;
	// the reward interval: what was measured at its start, and the last tick's control flags (2.6.6)
	private LivingEntity hpTarget;
	private float hpTargetLast, hpSelfLast;
	private boolean hasBaseline, prevStanceActive, prevStanceExec, prevFootActive, prevFootExec;
	private boolean footTargetChanged, deadCounted;
	/** The bot's target as last seen (for events about it). */
	private LivingEntity lastTarget;
	// open options
	private Opt stanceOpt, footOpt;
	private boolean engagedThisTick;

	private static String newId() {
		return "exp-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
	}

	/** Start of BotBrain#tick. */
	void begin(Mannequin selfEntity, BotSettings s, long gameTime, LivingEntity target) {
		try {
			if (experimentStartTick < 0) experimentStartTick = gameTime;
			if (modelAtStart == null) {
				modelAtStart = InstrumentCommands.modelHash();
				frozenAtStart = Learner.frozen;
			}
			if (self == null) self = selfEntity.getUUID();
			String k = s.kit == null ? "?" : s.kit, y = s.style == null ? "?" : s.style;
			synchronized (KITS) {
				if (!k.equals(kitKey) || kitAgg == null) {
					kitKey = k;
					kitAgg = KITS.computeIfAbsent(k, x -> new Instrument());
				}
				if (!y.equals(styleKey) || styleAgg == null) {
					styleKey = y;
					styleAgg = STYLES.computeIfAbsent(y, x -> new Instrument());
				}
				if (record == null || BOTS.get(self) != record) {
					Bot old = BOTS.get(self);
					// a bot loaded again gets a new brain: its record starts over (the kit and style totals keep all)
					record = old != null && old.ins == this ? old : new Bot(self, this);
					BOTS.put(self, record);
				}
			}
			record.name = selfEntity.getName().getString();
			record.kit = k;
			record.style = y;
			record.level = s.level;
			record.entity = selfEntity;
			record.lastTick = gameTime;
			// the interval since the last tick's start: to the options still open, by what controlled the bot then
			settle(selfEntity, target, true, prevStanceActive, prevStanceExec, prevFootActive, prevFootExec);
			prevStanceActive = prevStanceExec = prevFootActive = prevFootExec = false;
			lastTarget = target;
			if (selfEntity.isAlive()) deadCounted = false;
			exit = null;
			block = moveApplied = footBlock = intent = engagedThisTick = false;
			watchAttempts = 0;
			add(C.TICKS);
			// what last tick's inputs did: the bot's own velocity along the line to the target
			if (pendingTarget != null && pendingTarget.isAlive() && pendingTarget.level() == selfEntity.level()
				&& (pendingIntent != NONE || pendingEngaged)) {
				boolean hurt = selfEntity.hurtTime > 0;
				int real = realized(selfEntity, pendingTarget);
				if (pendingIntent != NONE) {
					if (hurt) add(C.REAL_INTENT_HURT);
					else if (pendingIntent == TANGENTIAL) add(C.REAL_INTENT_TANGENTIAL);
					else add(real == 0 ? C.REAL_INTENT_NEUTRAL : real == pendingIntent ? C.REAL_INTENT_AGREE : C.REAL_INTENT_OPPOSITE);
				}
				if (pendingEngaged) {
					if (hurt) add(C.REAL_FINAL_HURT);
					else if (pendingFinal == NONE) add(C.REAL_FINAL_NO_INPUT);
					else if (pendingFinal == TANGENTIAL) add(C.REAL_FINAL_TANGENTIAL);
					else add(real == 0 ? C.REAL_FINAL_NEUTRAL : real == pendingFinal ? C.REAL_FINAL_AGREE : C.REAL_FINAL_OPPOSITE);
				}
			}
			pendingIntent = pendingFinal = NONE;
			pendingEngaged = false;
			pendingTarget = null;
		} catch (RuntimeException ignored) {
			// measurement must never stop a bot
		}
	}

	private static float effective(LivingEntity e) {
		return Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	/**
	 * Measures the interval since the last measurement and credits it to the open options (by the given control
	 * flags), then starts the next interval. wholeTick: this closes a whole tick (counts toward wall ticks).
	 */
	private void settle(Mannequin selfEntity, LivingEntity target, boolean wholeTick, boolean sAct, boolean sExe, boolean fAct, boolean fExe) {
		if (stanceOpt != null && wholeTick) stanceOpt.wallTicks++;
		if (footOpt != null && wholeTick) footOpt.wallTicks++;
		if (target != null) {
			if (!hasBaseline) add(C.REWARD_INTERVALS_NO_BASELINE);
			else if (target != hpTarget) add(C.REWARD_INTERVALS_TARGET_CHANGED);
			else {
				double r = Math.max(0F, hpTargetLast - effective(target)) - Math.max(0F, hpSelfLast - effective(selfEntity));
				add(C.REWARD_INTERVALS);
				addR(R.TOTAL, r);
				if (stanceOpt != null) credit(stanceOpt, r, sAct, sExe, 0.7, 10);
				else addR(R.UNASSIGNED_STANCE, r);
				if (footOpt != null) credit(footOpt, r, fAct, fExe, 0.6, 6);
				else addR(R.UNASSIGNED_FOOTWORK, r);
			}
		}
		rebaseline(selfEntity, target);
	}

	private void rebaseline(Mannequin selfEntity, LivingEntity target) {
		hasBaseline = true;
		hpTarget = target;
		hpTargetLast = target == null ? 0F : effective(target);
		hpSelfLast = effective(selfEntity);
	}

	private void addR(R k, double v) {
		rs[k.ordinal()] += v;
		if (kitAgg != null) kitAgg.rs[k.ordinal()] += v;
		if (styleAgg != null) styleAgg.rs[k.ordinal()] += v;
	}

	/** Sign of the bot's own horizontal velocity along the line to the target: 1 toward, -1 away, 0 neither. */
	private static int realized(Mannequin self, LivingEntity t) {
		double tx = t.getX() - self.getX(), tz = t.getZ() - self.getZ();
		double len = Math.sqrt(tx * tx + tz * tz);
		if (len < 1e-3) return 0;
		Vec3 v = self.getDeltaMovement();
		double radial = (v.x * tx + v.z * tz) / len;
		return radial > 0.02 ? TOWARD : radial < -0.02 ? AWAY : 0;
	}

	/**
	 * Radial class of an input: the input turned into a world direction like vanilla's Entity#getInputVector
	 * (x = side, z = forward, normalized above length 1, rotated by the yaw), against the line to the target.
	 */
	static int inputDirection(float forward, float side, float yRot, double tx, double tz) {
		double len2 = forward * forward + side * side, tl = Math.sqrt(tx * tx + tz * tz);
		if (len2 < 1e-4 || tl < 1e-3) return NONE;
		double x = side, z = forward;
		if (len2 > 1) {
			double l = Math.sqrt(len2);
			x /= l;
			z /= l;
		}
		float sin = Mth.sin(yRot * Mth.DEG_TO_RAD), cos = Mth.cos(yRot * Mth.DEG_TO_RAD);
		double wx = x * cos - z * sin, wz = z * cos + x * sin;
		double cosAngle = (wx * tx + wz * tz) / (Math.sqrt(wx * wx + wz * wz) * tl);
		return cosAngle > 0.3 ? TOWARD : cosAngle < -0.3 ? AWAY : TANGENTIAL;
	}

	/** The path that ends this tick (the first one named wins). */
	void exit(Exit e) {
		if (exit == null) exit = e;
	}

	void add(C i) {
		int k = i.ordinal();
		c[k]++;
		if (kitAgg != null) kitAgg.c[k]++;
		if (styleAgg != null) styleAgg.c[k]++;
	}

	private void addStance(int a, S f) {
		st[a][f.ordinal()]++;
		if (kitAgg != null) kitAgg.st[a][f.ordinal()]++;
		if (styleAgg != null) styleAgg.st[a][f.ordinal()]++;
	}

	void engaged() {
		add(C.ENGAGED);
		engagedThisTick = true;
	}

	/** The target is about to change (BotBrain sets the new one right after): open options end here. */
	void targetChange(LivingEntity old, LivingEntity next, long gameTime, Mannequin selfEntity) {
		try {
			// the part of this tick before the change belongs to the options it ends (nothing controlled the bot yet)
			settle(selfEntity, old, false, false, false, false, false);
			boolean dead = old != null && !old.isAlive();
			if (dead) add(C.TARGET_DEATHS);
			String reason = dead ? "target_dead" : "target_change";
			close(stanceOpt, reason, gameTime, selfEntity, old);
			close(footOpt, reason, gameTime, selfEntity, old);
			stanceOpt = footOpt = null;
			footTargetChanged = true;
			lastTarget = next;
			rebaseline(selfEntity, next); // the next interval measures the new target from here
		} catch (RuntimeException ignored) {
		}
	}

	void learnUpdate(float reward, boolean applied) {
		add(C.LEARN_UPDATE_ATTEMPTS);
		if (applied) add(C.LEARN_UPDATES_APPLIED);
		if (stanceOpt != null) {
			stanceOpt.learnerReward = reward;
			stanceOpt.updateApplied = applied;
		}
	}

	/** A Learner decision: the open stance option ends, the new one starts. */
	void learnDecision(Learner.Stance a, int state, long gameTime, Mannequin selfEntity, LivingEntity target) {
		add(C.LEARN_DECISIONS);
		addStance(a.ordinal(), S.DECIDED);
		close(stanceOpt, "decision", gameTime, selfEntity, target);
		stanceOpt = new Opt("stance", self, gameTime, state, a.ordinal(), target == null ? "-" : target.getStringUUID(), arena());
	}

	void stanceActive(Learner.Stance a) {
		addStance(a.ordinal(), S.ACTIVE);
		if (stanceOpt != null && stanceOpt.action == a.ordinal()) stanceOpt.active++;
	}

	/** The stance switch in melee() ran: the movement before and after it. */
	void stanceBlock(Learner.Stance a, boolean ready, float f0, float s0, float f1, float s1) {
		addStance(a.ordinal(), S.BLOCK);
		block = true;
		blockStance = a.ordinal();
		postStanceF = f1;
		postStanceS = s1;
		intent = a != Learner.Stance.MECH && !(a == Learner.Stance.SPACE && ready);
		if (intent) addStance(a.ordinal(), S.INTENT);
	}

	/** The MoveLearner block of melee() ran this tick (a plain moment it may fill). */
	void footBlock() {
		footBlock = true;
		if (footOpt != null) footOpt.active++;
	}

	void moveUpdate(float reward, boolean applied) {
		add(C.MOVE_UPDATE_ATTEMPTS);
		if (applied) add(C.MOVE_UPDATES_APPLIED);
		if (footTargetChanged) add(C.MOVE_UPDATE_AFTER_TARGET_CHANGE);
		if (footOpt == null) add(C.MOVE_UPDATE_WITHOUT_OPEN_OPTION);
		else {
			footOpt.learnerReward = reward;
			footOpt.updateApplied = applied;
		}
	}

	/** A MoveLearner decision; the open footwork option ends, the new one starts. */
	void moveDecision(float confidence, int action, int state, long gameTime, Mannequin selfEntity, LivingEntity target) {
		add(C.MOVE_DECISIONS);
		add(confidence <= 0F ? C.MOVE_WARMUP : action < 0 ? C.MOVE_NONE : C.MOVE_PICK);
		footTargetChanged = false;
		close(footOpt, "decision", gameTime, selfEntity, target);
		footOpt = new Opt("footwork", self, gameTime, state, action, target == null ? "-" : target.getStringUUID(), arena());
	}

	/** A tick MoveLearner wrote its pick to the movement: before and after. */
	void moveTick(float f0, float s0, float f1, float s1) {
		add(C.MOVE_ACTION_APPLIED_TICKS);
		moveApplied = true;
		postMoveF = f1;
		postMoveS = s1;
		if (Math.abs(f1 - f0) > 1e-3F) add(C.MOVE_FORWARD_CHANGED);
		if (Math.abs(s1 - s0) > 1e-3F) add(C.MOVE_SIDE_CHANGED);
	}

	/** One watch() call and what it did (MoveLearner.WATCH_*). */
	void watch(int result) {
		add(C.WATCH_ATTEMPTS);
		watchAttempts++;
		add(switch (result) {
			case MoveLearner.WATCH_SAMPLE -> C.WATCH_SAMPLES;
			case MoveLearner.WATCH_FROZEN -> C.WATCH_REJECT_FROZEN;
			case MoveLearner.WATCH_FAR -> C.WATCH_REJECT_FAR;
			default -> C.WATCH_REJECT_NO_DIRECTION;
		});
	}

	private static boolean same(float a, float b) {
		return Math.abs(a - b) < 1e-3F;
	}

	private static int sign(float v) {
		return v > 0.05F ? 1 : v < -0.05F ? -1 : 0;
	}

	/** End of BotBrain#tick: the final input of the tick (what vanilla movement uses this tick). */
	void end(Mannequin selfEntity, LivingEntity target, long gameTime) {
		try {
			Exit e = exit == null ? Exit.UNKNOWN : exit;
			exits[e.ordinal()]++;
			if (kitAgg != null) kitAgg.exits[e.ordinal()]++;
			if (styleAgg != null) styleAgg.exits[e.ordinal()]++;
			if (watchAttempts > 0) add(C.WATCH_ATTEMPT_TICKS);
			if (watchAttempts > 1) add(C.WATCH_MULTI_ATTEMPT_TICKS);
			float fz = selfEntity.zza, fx = selfEntity.xxa, yaw = selfEntity.getYRot();
			double tx = target == null ? 0 : target.getX() - selfEntity.getX(), tz = target == null ? 0 : target.getZ() - selfEntity.getZ();
			int finalDir = target == null ? NONE : inputDirection(fz, fx, yaw, tx, tz);
			boolean stanceExecuted = false, footExecuted = false;
			if (block) {
				boolean kept = same(fz, postStanceF) && same(fx, postStanceS);
				stanceExecuted = kept;
				S out = kept ? S.KEPT : moveApplied ? (same(fz, postMoveF) && same(fx, postMoveS) ? S.BY_MOVE : S.LATER_AFTER_MOVE) : S.LATER;
				addStance(blockStance, out);
				if (intent) {
					int intentDir = inputDirection(postStanceF, postStanceS, yaw, tx, tz);
					if (kept) addStance(blockStance, S.INTENT_KEPT);
					if (intentDir == TANGENTIAL) addStance(blockStance, S.INTENT_TANGENTIAL);
					if (sign(postStanceF) != 0 && sign(fz) != 0 && sign(fz) != sign(postStanceF)) addStance(blockStance, S.OPPOSITE_FORWARD);
					if ((intentDir == TOWARD || intentDir == AWAY) && (finalDir == TOWARD || finalDir == AWAY) && finalDir != intentDir) {
						addStance(blockStance, S.OPPOSITE_RADIAL);
					}
					if (moveApplied) {
						int moveDir = inputDirection(postMoveF, postMoveS, yaw, tx, tz);
						if ((intentDir == TOWARD || intentDir == AWAY) && (moveDir == TOWARD || moveDir == AWAY) && moveDir != intentDir) {
							add(C.MOVE_AGAINST_STANCE_RADIAL);
						}
					}
					pendingIntent = intentDir;
				}
			}
			if (moveApplied) footExecuted = same(fz, postMoveF) && same(fx, postMoveS);
			if (engagedThisTick) {
				pendingEngaged = true;
				pendingFinal = finalDir;
			}
			pendingTarget = target;
			lastTarget = target;
			// what controlled the bot this tick: the interval it starts is credited by these at the next begin()
			prevStanceActive = engagedThisTick && stanceOpt != null;
			prevStanceExec = stanceExecuted;
			prevFootActive = footBlock;
			prevFootExec = footExecuted;
			if (!selfEntity.isAlive()) died(selfEntity, target, gameTime);
		} catch (RuntimeException ignored) {
		}
	}

	/** The bot does not fight this tick: dead (self_dead) or switched off (disabled). Open options end. */
	void disabled(Mannequin selfEntity, LivingEntity target, long gameTime) {
		try {
			if (!selfEntity.isAlive()) {
				died(selfEntity, target, gameTime);
				return;
			}
			if (stanceOpt == null && footOpt == null) return;
			settle(selfEntity, target, false, false, false, false, false);
			close(stanceOpt, "disabled", gameTime, selfEntity, target);
			close(footOpt, "disabled", gameTime, selfEntity, target);
			stanceOpt = footOpt = null;
		} catch (RuntimeException ignored) {
		}
	}

	private void died(Mannequin selfEntity, LivingEntity target, long gameTime) {
		if (!deadCounted) {
			deadCounted = true;
			add(C.SELF_DEATHS);
		}
		if (stanceOpt == null && footOpt == null) return;
		settle(selfEntity, target, false, prevStanceActive, prevStanceExec, prevFootActive, prevFootExec);
		prevStanceActive = prevStanceExec = prevFootActive = prevFootExec = false;
		close(stanceOpt, "self_dead", gameTime, selfEntity, target);
		close(footOpt, "self_dead", gameTime, selfEntity, target);
		stanceOpt = footOpt = null;
	}

	/** 2.6.6: a totem was used (LivingEntity#checkTotemDeathProtection returned true). Counted, never rewarded. */
	public static void totemPopped(LivingEntity e) {
		try {
			for (Bot b : bots()) {
				Instrument i = b.ins;
				if (b.id.equals(e.getUUID())) {
					i.add(C.TOTEM_POPS_SELF);
					if (i.stanceOpt != null) i.stanceOpt.totemSelf++;
					if (i.footOpt != null) i.footOpt.totemSelf++;
				} else if (i.lastTarget == e) {
					i.add(C.TOTEM_POPS_TARGET);
					if (i.stanceOpt != null) i.stanceOpt.totemTarget++;
					if (i.footOpt != null) i.footOpt.totemTarget++;
				}
			}
		} catch (RuntimeException ignored) {
		}
	}

	private static void credit(Opt o, double r, boolean active, boolean executed, double gamma, int period) {
		if (o == null) return;
		o.rWall += r;
		if (active) o.rActive += r;
		if (executed) {
			o.rExec += r;
			o.rExecDisc += Math.pow(gamma, o.execIndex / (double) period) * r;
			o.execIndex++;
			o.executed++;
		}
	}

	private void close(Opt o, String reason, long gameTime, Mannequin selfEntity, LivingEntity target) {
		if (o == null) return;
		o.end = gameTime;
		o.reason = reason;
		o.selfAliveEnd = selfEntity == null || selfEntity.isAlive();
		o.targetAliveEnd = target == null || target.isAlive();
		o.arenaEnd = arena();
		synchronized (OPTIONS) {
			OPTIONS.addLast(o);
			while (OPTIONS.size() > OPTION_CAP) {
				OPTIONS.removeFirst();
				optionsDropped++;
			}
		}
	}

	private String arena() {
		try {
			JsonObject a = kr.hoyeon.practicekit.battlefield.Battlefields.describeFor(self);
			return a == null ? null : a.get("name").getAsString() + "#" + a.get("round").getAsInt();
		} catch (RuntimeException e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ reading

	void reset() {
		java.util.Arrays.fill(c, 0);
		java.util.Arrays.fill(exits, 0);
		java.util.Arrays.fill(rs, 0);
		for (long[] r : st) java.util.Arrays.fill(r, 0);
	}

	/** 2.6.6: nothing measured before a reset reaches the next experiment (intervals, flags, pending checks). */
	private void resetBot() {
		reset();
		stanceOpt = footOpt = null;
		hasBaseline = false;
		hpTarget = null;
		hpTargetLast = hpSelfLast = 0F;
		prevStanceActive = prevStanceExec = prevFootActive = prevFootExec = false;
		footTargetChanged = false;
		pendingIntent = pendingFinal = NONE;
		pendingEngaged = false;
		pendingTarget = null;
	}

	/** A new experiment: every counter to zero in place (bots keep their objects), options and gone bots dropped. */
	static void resetAll(String id, String modelNow) {
		synchronized (KITS) {
			for (Instrument i : KITS.values()) i.reset();
			for (Instrument i : STYLES.values()) i.reset();
			BOTS.values().removeIf(b -> b.entity == null || !b.entity.isAlive() || b.entity.isRemoved());
			for (Bot b : BOTS.values()) b.ins.resetBot();
		}
		synchronized (OPTIONS) {
			OPTIONS.clear();
			optionsDropped = 0;
		}
		experimentId = id == null || id.isBlank() ? newId() : id;
		experimentStart = System.currentTimeMillis();
		experimentStartTick = -1;
		freezeChanges = 0;
		modelAtStart = modelNow;
		frozenAtStart = Learner.frozen;
	}

	/** A new world: everything starts empty (its bots are new brains and register again). */
	static void clearAll() {
		synchronized (KITS) {
			KITS.clear();
			STYLES.clear();
			BOTS.clear();
		}
		synchronized (OPTIONS) {
			OPTIONS.clear();
			optionsDropped = 0;
		}
		experimentId = newId();
		experimentStart = System.currentTimeMillis();
		experimentStartTick = -1;
		freezeChanges = 0;
		modelAtStart = null; // measured at the first bot tick, once the world's tables are loaded
	}

	static Map<String, Instrument> kits() {
		synchronized (KITS) {
			return new TreeMap<>(KITS);
		}
	}

	static Map<String, Instrument> styles() {
		synchronized (KITS) {
			return new TreeMap<>(STYLES);
		}
	}

	static List<Bot> bots() {
		synchronized (KITS) {
			return new ArrayList<>(BOTS.values());
		}
	}

	/** Finished options, then the ones still open (end_reason "open"). */
	static List<Opt> options() {
		List<Opt> out;
		synchronized (OPTIONS) {
			out = new ArrayList<>(OPTIONS);
		}
		for (Bot b : bots()) {
			boolean gone = b.entity == null || b.entity.isRemoved();
			for (Opt o : new Opt[]{b.ins.stanceOpt, b.ins.footOpt}) {
				if (o == null) continue;
				if (gone && o.reason == null) {
					o.reason = "bot_removed"; // left the world without dying here (a round over, /practicebot clear)
					o.end = b.lastTick;
				}
				out.add(o);
			}
		}
		return out;
	}

	static long optionsDropped() {
		synchronized (OPTIONS) {
			return optionsDropped;
		}
	}

	/** Every tick has one exit, the engaged exits add up to the engaged ticks, and every stance block one outcome. */
	boolean consistent() {
		long all = 0, eng = 0;
		for (Exit e : Exit.values()) {
			all += exits[e.ordinal()];
			if (e.engaged()) eng += exits[e.ordinal()];
		}
		boolean stances = true;
		for (long[] r : st) {
			stances &= r[S.KEPT.ordinal()] + r[S.BY_MOVE.ordinal()] + r[S.LATER_AFTER_MOVE.ordinal()] + r[S.LATER.ordinal()] == r[S.BLOCK.ordinal()];
		}
		return all == c[C.TICKS.ordinal()] && eng == c[C.ENGAGED.ordinal()] && exits[Exit.UNKNOWN.ordinal()] == 0 && stances;
	}

	long get(C k) {
		return c[k.ordinal()];
	}

	private static String pct(long a, long b) {
		return b <= 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", 100.0 * a / b);
	}

	/** A few lines for the chat. */
	String summary() {
		StringBuilder b = new StringBuilder();
		long t = get(C.TICKS), eng = get(C.ENGAGED);
		b.append("틱 ").append(t).append(" · 타겟 ").append(get(C.WITH_TARGET)).append(" · 범위 안 ").append(get(C.IN_RANGE))
			.append(" · 교전 ").append(eng).append(consistent() ? "" : " · ⚠ 합계 불일치");
		b.append("\n   교전 틱 종료: ");
		appendTop(b, true, eng);
		b.append("\n   교전 전 종료(전체 대비): ");
		appendTop(b, false, t);
		for (Learner.Stance a : Learner.Stance.values()) {
			long[] r = st[a.ordinal()];
			if (r[S.DECIDED.ordinal()] == 0 && r[S.ACTIVE.ordinal()] == 0) continue;
			b.append("\n   ").append(a).append(": 결정 ").append(r[S.DECIDED.ordinal()]).append(" · 활성 ").append(r[S.ACTIVE.ordinal()])
				.append(" · 블록 ").append(r[S.BLOCK.ordinal()]).append(" · 실행(유지) ").append(r[S.KEPT.ordinal()])
				.append(" (활성 대비 ").append(pct(r[S.KEPT.ordinal()], r[S.ACTIVE.ordinal()])).append(")")
				.append(" · 무브 ").append(r[S.BY_MOVE.ordinal()]).append(" · 무브후변경 ").append(r[S.LATER_AFTER_MOVE.ordinal()])
				.append(" · 이후변경 ").append(r[S.LATER.ordinal()]).append(" · 의도 ").append(r[S.INTENT.ordinal()])
				.append(" (접선 ").append(r[S.INTENT_TANGENTIAL.ordinal()]).append(", 반경 반대 ").append(r[S.OPPOSITE_RADIAL.ordinal()]).append(")");
		}
		b.append("\n   MoveLearner: 결정 ").append(get(C.MOVE_DECISIONS)).append(" (워밍업 ").append(get(C.MOVE_WARMUP))
			.append(", 미선택 ").append(get(C.MOVE_NONE)).append(", 선택 ").append(get(C.MOVE_PICK)).append(") · 적용 틱 ")
			.append(get(C.MOVE_ACTION_APPLIED_TICKS)).append(" · 전진 변경 ").append(get(C.MOVE_FORWARD_CHANGED))
			.append(" · 스탠스와 반경 반대 ").append(get(C.MOVE_AGAINST_STANCE_RADIAL))
			.append(" · 갱신 ").append(get(C.MOVE_UPDATES_APPLIED)).append("/").append(get(C.MOVE_UPDATE_ATTEMPTS))
			.append(" (열린 옵션 없이 ").append(get(C.MOVE_UPDATE_WITHOUT_OPEN_OPTION)).append(", 타겟 변경 뒤 ")
			.append(get(C.MOVE_UPDATE_AFTER_TARGET_CHANGE)).append(")");
		b.append("\n   관측: 시도 ").append(get(C.WATCH_ATTEMPTS)).append(" · 표본 ").append(get(C.WATCH_SAMPLES))
			.append(" · 거절(고정 ").append(get(C.WATCH_REJECT_FROZEN)).append(", 거리 ").append(get(C.WATCH_REJECT_FAR))
			.append(", 방향 ").append(get(C.WATCH_REJECT_NO_DIRECTION)).append(") · 스탠스 갱신 ")
			.append(get(C.LEARN_UPDATES_APPLIED)).append("/").append(get(C.LEARN_UPDATE_ATTEMPTS));
		b.append("\n   실제 반경 이동 — 의도: 일치 ").append(get(C.REAL_INTENT_AGREE)).append(" · 반대 ").append(get(C.REAL_INTENT_OPPOSITE))
			.append(" · 중립 ").append(get(C.REAL_INTENT_NEUTRAL)).append(" · 접선 ").append(get(C.REAL_INTENT_TANGENTIAL))
			.append(" · 넉백 ").append(get(C.REAL_INTENT_HURT)).append(" / 최종 입력: 일치 ").append(get(C.REAL_FINAL_AGREE))
			.append(" · 반대 ").append(get(C.REAL_FINAL_OPPOSITE)).append(" · 중립 ").append(get(C.REAL_FINAL_NEUTRAL))
			.append(" · 접선 ").append(get(C.REAL_FINAL_TANGENTIAL)).append(" · 입력 없음 ").append(get(C.REAL_FINAL_NO_INPUT))
			.append(" · 넉백 ").append(get(C.REAL_FINAL_HURT));
		b.append(String.format(Locale.ROOT, "\n   보상 구간 %d (기준 없음 %d, 타겟 바뀜 %d) · 합 %.1f (옵션 없음: 스탠스 %.1f, 발놀림 %.1f) · 토템 자신 %d/타겟 %d · 처치 %d · 사망 %d",
			get(C.REWARD_INTERVALS), get(C.REWARD_INTERVALS_NO_BASELINE), get(C.REWARD_INTERVALS_TARGET_CHANGED), rs[R.TOTAL.ordinal()],
			rs[R.UNASSIGNED_STANCE.ordinal()], rs[R.UNASSIGNED_FOOTWORK.ordinal()], get(C.TOTEM_POPS_SELF), get(C.TOTEM_POPS_TARGET),
			get(C.TARGET_DEATHS), get(C.SELF_DEATHS)));
		return b.toString();
	}

	private void appendTop(StringBuilder b, boolean engaged, long of) {
		Exit[] all = Exit.values();
		Integer[] idx = new Integer[all.length];
		for (int i = 0; i < idx.length; i++) idx[i] = i;
		java.util.Arrays.sort(idx, (x, y) -> Long.compare(exits[y], exits[x]));
		int shown = 0;
		for (int i : idx) {
			if (exits[i] == 0 || all[i].engaged() != engaged && all[i] != Exit.UNKNOWN) continue;
			if (shown++ > 0) b.append(", ");
			b.append(all[i].name().toLowerCase(Locale.ROOT)).append(' ').append(pct(exits[i], of));
			if (shown >= 8) break;
		}
		if (shown == 0) b.append('-');
	}

	JsonObject toJson() {
		JsonObject o = new JsonObject();
		JsonObject cs = new JsonObject();
		for (C k : C.values()) cs.addProperty(k.name().toLowerCase(Locale.ROOT), c[k.ordinal()]);
		o.add("counters", cs);
		JsonObject ex = new JsonObject();
		for (Exit e : Exit.values()) ex.addProperty(e.name().toLowerCase(Locale.ROOT), exits[e.ordinal()]);
		o.add("exits", ex);
		JsonArray engaged = new JsonArray();
		for (Exit e : Exit.values()) if (e.engaged()) engaged.add(e.name().toLowerCase(Locale.ROOT));
		o.add("engaged_exits", engaged);
		JsonObject ss = new JsonObject();
		for (Learner.Stance a : Learner.Stance.values()) {
			JsonObject r = new JsonObject();
			for (S f : S.values()) r.addProperty(f.name().toLowerCase(Locale.ROOT), st[a.ordinal()][f.ordinal()]);
			ss.add(a.name(), r);
		}
		o.add("stances", ss);
		JsonObject rw = new JsonObject();
		for (R k : R.values()) rw.addProperty(k.name().toLowerCase(Locale.ROOT), rs[k.ordinal()]);
		o.add("reward", rw);
		o.addProperty("consistent", consistent());
		return o;
	}
}
