package kr.hoyeon.practicekit.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Measurement only (2.6.4; definitions 2.7.0). Counts what the brain actually did each tick, so the learned layers
 * (Learner intents, MoveLearner footwork) can be judged by how much of the play they really control. Nothing here is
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
 * up to the ticks, the engaged exits to the engaged ticks, the four intent-block outcomes to the block ticks, and no
 * MoveLearner pick the intent forbids (mask_violations = 0).</li>
 * <li><b>Directions</b>: see IntentMask (an input turned by the yaw like vanilla, against the line to the target;
 * cosine +-0.3).</li>
 * <li><b>Intent</b> (per Learner intent, see IntentMask for the rules: CLOSE only forbids backing off, OPEN only
 * forbids going in while the own swing is not ready): decided; active = engaged ticks it was current; block = ticks
 * the intent stage of melee() ran; constrained = block ticks where it forbade something; coded_projected = the coded
 * footwork pointed where it forbids and had its radial part taken out; every block tick ends in exactly one of kept
 * (the final input is what the intent stage left), by_move (MoveLearner replaced it, nothing after), later_after_move,
 * later (other code changed it: crit jumps, jump reset, unstick...); final_violates = the tick's final input points
 * where the intent forbids (always after other code, never MoveLearner's own pick) - counted on block ticks only,
 * i.e. ticks where the intent stage ran (a tick a kit tactic or healing controlled has no intent stage and is in
 * neither count); executed = block ticks without final_violates (the intent held). These input-level counts are the
 * primary measure. Footwork under it: move_decisions, move_picks, move_masked (forbidden options,
 * summed over decisions), move_remaining (allowed options, summed), move_fallback_coded (nothing allowed),
 * move_mask_violations (a pick the mask forbids: must be 0), move_expired_ticks (a pick not applied in a later tick
 * because the mask changed - the coded footwork ran instead), and the picks themselves per option.</li>
 * <li><b>Realized</b> (auxiliary; 2.7.1): what the inputs of a tick did to the bot's motion 1, 2 and 3 ticks later
 * (velocity lags input). The bot's own horizontal velocity is classified like an input (IntentMask): slower than
 * 0.02 blocks/tick = slow, else by the cosine with the line to the target (above 0.3 toward, below -0.3 away, else
 * tangential). Per lag: against the mask of that tick (mask_ok / mask_violated: the motion is in a forbidden
 * direction) and against the final input's direction (final_agree / final_opposite / final_other: tangential or slow
 * motion / final_input_tangential / final_no_input). While the bot was just hit (hurtTime &gt; 0) apart (*_hurt).</li>
 * <li><b>Human watching by hurtTime band</b> (2.7.1): every watched tick with a direction (not eating or drawing),
 * by the player's hurtTime 10-8, 7-4, 3-1, 0: how many, and the sum of the radial speed and of its size.</li>
 * <li><b>Watching</b> (HumanWatch): valid / hurt / item_use / no_direction ticks; windows committed, discarded (under
 * 6 valid ticks), frozen (labelled but not learned), reset by a target change or by leaving the range; the labels
 * (CLOSE / HOLD_EDGE / OPEN) and the valid ticks the committed windows added.</li>
 * <li><b>Reward</b> (2.6.6, the common reward): H = max(0, health) + absorption;
 * r = max(0, H_target before - H_target now) - max(0, H_self before - H_self now) over one interval; no kill or totem
 * bonus (both counted as events), no scaling, no clamp. Intervals run from one bot tick's start to the next: what
 * happens after the bot's decision in tick T belongs to the option chosen in T and is credited before tick T+1 can
 * end it. A target change, death or disabling settles the interval up to that moment first; a removed bot's last
 * interval is not measured (intervals_unmeasured_at_removal). Skipped intervals are counted (no_baseline /
 * target_changed); reward total = sum over options + unassigned (checked at export; complete only without dropped
 * options).</li>
 * <li><b>Option</b> (SMDP record, one per decision of either layer, "intent" or "footwork"): start/end game tick,
 * state, action, the intent (footwork), the mask counts (footwork); active, executed, stalled (= active - executed),
 * wall ticks; rewards over wall, active and executed ticks and executed discounted gamma^(j/period) (intent 0.7 per
 * 10, footwork 0.6 per 6); the learner's own reward and whether its update applied; learnable (a footwork "coded"
 * option is the baseline), q_update_eligible; totem pops; arena at start and end; end reason (decision,
 * target_change, target_dead, self_dead, disabled, bot_removed, open; 2.8.1 footwork: intent_change, expired). 2.8.0: the learners are paid by OptionClock
 * (the same definitions, computed apart): each option records the learner's return, its executed ticks and bootstrap
 * discount (0 = terminal), or learner_skipped_not_executed (an option with no executed tick is not learned from);
 * the export compares them with the measured executed ticks and reward_executed_discounted (reward_check.learner_*).
 * Footwork options record prior_weight (the human prior's weight in the pick); move_no_human_prior counts decisions
 * with prior_weight 0, move_prior_weight_partial those between 0 and 1.</li>
 * <li><b>Intent option duration</b> (2.8.2): per intent option wall_per_executed, start and end state, reach,
 * both sides' H and their difference, the ticks of the option per exit path (controller_ticks) and the melee ticks
 * without an intent stage or with a violating final input; the export summarizes them per style (n, mean, median,
 * p90, p95, max: intent_option_duration). Footwork: move_pick_overwritten_ticks = a pick applied then changed by
 * later code (not executed); the "expired" end = 6 footwork-block ticks in a row with the pick not executed.</li>
 * <li><b>Intent suspensions</b> (2.8.3, measurement only): within an intent option, every run of not-executed
 * ticks after an executed one (another controller had the bot, melee without the intent stage, or a violating final
 * input) is a suspension; when the intent executes again it is recorded as a resume: gap ticks, the state, reach and
 * both sides' H at the last executed tick before and at the resuming tick, and the gap's ticks per exit path. An
 * option ending inside a suspension records it as "unresumed" with its end reason.</li>
 * <li><b>Watch windows</b> (2.8.0): every HumanWatch window with each tick (hurtTime, radial and lateral speed, item
 * use, the bot's readiness at the watch and at the end of the tick, main-hand swap), exported as windows-*.jsonl;
 * swap ticks and readiness changes counted.</li>
 * </ul>
 */
public final class Instrument {
	public static final String DEFINITIONS = "2.8.9";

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
		LEARN_DECISIONS, LEARN_UPDATE_ATTEMPTS, LEARN_UPDATES_APPLIED, LEARN_SKIPPED_NOT_EXECUTED, LEARN_TERMINAL_UPDATES,
		MOVE_DECISIONS, MOVE_NO_HUMAN_PRIOR, MOVE_NONE, MOVE_PICK, MOVE_ACTION_APPLIED_TICKS, MOVE_FORWARD_CHANGED, MOVE_SIDE_CHANGED,
		MOVE_UPDATE_ATTEMPTS, MOVE_UPDATES_APPLIED, MOVE_UPDATE_WITHOUT_OPEN_OPTION, MOVE_UPDATE_AFTER_TARGET_CHANGE,
		MOVE_SKIPPED_NOT_EXECUTED, MOVE_TERMINAL_UPDATES, MOVE_PRIOR_WEIGHT_PARTIAL, MOVE_END_INTENT_CHANGE, MOVE_END_EXPIRED,
		MOVE_PICK_OVERWRITTEN_TICKS, INTENT_RESUME_CHECKS, INTENT_RESUME_SWITCHES,
		WATCH_TICKS_VALID, WATCH_TICKS_HURT, WATCH_TICKS_ITEM_USE, WATCH_TICKS_NO_DIRECTION,
		WATCH_WINDOWS_COMMITTED, WATCH_WINDOWS_DISCARDED, WATCH_WINDOWS_FROZEN, WATCH_RESETS_TARGET, WATCH_RESETS_RANGE,
		WATCH_LABEL_CLOSE, WATCH_LABEL_HOLD_EDGE, WATCH_LABEL_OPEN, WATCH_SAMPLES_ADDED,
		WATCH_SWAP_TICKS, WATCH_SWAP_SAMPLES_EXCLUDED, WATCH_READY_CHANGED_SWAP, WATCH_READY_CHANGED_OTHER, WATCH_WINDOWS_RECORDED,
		REWARD_INTERVALS, REWARD_INTERVALS_NO_BASELINE, REWARD_INTERVALS_TARGET_CHANGED, INTERVALS_UNMEASURED_AT_REMOVAL,
		TOTEM_POPS_SELF, TOTEM_POPS_TARGET, TARGET_DEATHS, SELF_DEATHS,
		// 2.8.9: chase ticks spent gathering for a Player Tracker (Farming) instead of walking to the target
		CHASE_FARMING_TICKS
	}

	/**
	 * 2.8.6: why the intent stage of melee() did not run on a tick that ended in plain melee (exit MELEE): melee()
	 * called without movement (move = false), its movement by the path finder (no line of sight, farther than 7,
	 * or more than 1.5 up or down and farther than 3), circling to the back of a raised shield, zig-zag against a
	 * drawn bow, an S-tap in progress, learning off, or melee() not reaching its movement at all.
	 */
	public enum MR {
		NOT_REACHED, NO_MOVE, NAV_NO_LOS, NAV_FAR, NAV_HEIGHT, BACKSTAB, BOW_DODGE, STAP, LEARNING_OFF, STAGE_RAN
	}

	/** Realized motion, per lag 1-3 (JSON: lower case). */
	public enum RL {
		MASK_OK, MASK_VIOLATED, MASK_HURT, FINAL_AGREE, FINAL_OPPOSITE, FINAL_OTHER, FINAL_INPUT_TANGENTIAL, FINAL_NO_INPUT, FINAL_HURT
	}

	static final int LAGS = 3, SLOW = 3;
	static final String[] BANDS = {"hurt_10_8", "hurt_7_4", "hurt_3_1", "hurt_0"};

	/** Reward sums (JSON: lower case): every measured interval, and the part no open option took. */
	public enum R {
		TOTAL, UNASSIGNED_INTENT, UNASSIGNED_FOOTWORK
	}

	/** Per-intent counters (JSON: lower case). kept + by_move + later_after_move + later = block. */
	public enum S {
		DECIDED, ACTIVE, BLOCK, CONSTRAINED, CODED_PROJECTED, KEPT, BY_MOVE, LATER_AFTER_MOVE, LATER, FINAL_VIOLATES,
		EXECUTED, MOVE_DECISIONS, MOVE_PICKS, MOVE_MASKED, MOVE_REMAINING, MOVE_FALLBACK_CODED, MOVE_MASK_VIOLATIONS,
		MOVE_EXPIRED_TICKS
	}

	private static final int INTENTS = Learner.Intent.values().length;
	static final int TOWARD = IntentMask.TOWARD, AWAY = IntentMask.AWAY, TANGENTIAL = IntentMask.TANGENTIAL, NONE = IntentMask.NONE;

	final long[] c = new long[C.values().length];
	final long[][] st = new long[INTENTS][S.values().length];
	/** Footwork picks per intent and option. */
	final long[][] picks = new long[INTENTS][MoveLearner.ACTIONS];
	final long[] exits = new long[Exit.values().length];
	final double[] rs = new double[R.values().length];
	final long[][] real = new long[LAGS][RL.values().length];
	final long[] band = new long[4];
	/** 2.8.5, resume check experiment: per suspension length 1-4, 5-9, 10-59, 60+: resumes, checks, switches. */
	final long[][] rv = new long[4][3];
	/** 2.8.6: melee ticks without the intent stage, by reason (MR; STAGE_RAN is never counted here). */
	final long[] noStage = new long[MR.values().length];
	/** 2.8.8: ticks whose intent stage ran, by the tick's exit path (MELEE = this[MELEE] + noStage, exactly). */
	final long[] stageByExit = new long[Exit.values().length];
	/**
	 * 2.8.8, policy influence: intent decisions - n, with a non-zero Q row, total variation between the pick
	 * distribution with Q and with Q = 0, a greedy pick; footwork decisions - n, learned gate passed, TV over the
	 * allowed actions (gate passed), argmax with Q differs from argmax with Q = 0.
	 */
	final double[] polI = new double[4], polF = new double[5];
	BotSettings lastSettings;

	// 2.8.9, measurement only: teleports (kind -> where they landed: clear, or into a block) and ticks spent with the
	// body inside a collision block (by block, by exit path; how each such stay began and how long it lasted)
	final java.util.Map<String, Long> teleports = new java.util.TreeMap<>(), inBlockByBlock = new java.util.TreeMap<>(),
		inBlockEntries = new java.util.TreeMap<>(), inBlockStays = new java.util.TreeMap<>();
	final long[] inBlockByExit = new long[Exit.values().length];
	long inBlockTicks, inWallTicks;
	/** 2.8.9: the first entries into a block of this bot (up to 12): where, from what, how fast, on which path. */
	final List<JsonObject> inBlockCases = new ArrayList<>();
	private String pendingTeleport, lastTeleport;
	private long lastTeleportTick = Long.MIN_VALUE / 2, stayStart = -1;
	private net.minecraft.world.phys.Vec3 prevPos, prevVel, prevEntryPos;

	/** A teleport the bot makes itself this tick (pearl catch, chorus fruit...); vanilla pearl landings are found by the jump. */
	/** 2.8.9: teleports and stays inside blocks, as recorded by body(). A stay still going is not in in_block_stays. */
	JsonObject bodyJson() {
		JsonObject o = new JsonObject();
		JsonObject t = new JsonObject();
		teleports.forEach(t::addProperty);
		o.add("teleports", t);
		o.addProperty("in_block_ticks", inBlockTicks);
		o.addProperty("in_wall_ticks", inWallTicks); // the eye inside a block (vanilla isInWall: suffocation, BotBrain.hazards breakout)
		JsonObject b = new JsonObject();
		inBlockByBlock.forEach(b::addProperty);
		o.add("in_block_by_block", b);
		JsonObject x = new JsonObject();
		for (Exit e : Exit.values()) if (inBlockByExit[e.ordinal()] > 0) x.addProperty(e.name().toLowerCase(Locale.ROOT), inBlockByExit[e.ordinal()]);
		o.add("in_block_by_exit", x);
		JsonObject en = new JsonObject();
		inBlockEntries.forEach(en::addProperty);
		o.add("in_block_entries", en);
		JsonObject sl = new JsonObject();
		inBlockStays.forEach(sl::addProperty);
		o.add("in_block_stays_ended", sl);
		o.addProperty("in_block_now", stayStart >= 0);
		JsonArray cs = new JsonArray();
		for (JsonObject c : inBlockCases) cs.add(c);
		o.add("in_block_cases", cs);
		return o;
	}

	void teleported(String kind) {
		pendingTeleport = kind;
	}

	/** Keep evaluation wall recovery in its own event stream instead of classifying it as an unflagged jump. */
	void evalWallRecovered(Mannequin self) {
		pendingTeleport = null;
		lastTeleport = null;
		lastTeleportTick = Long.MIN_VALUE / 2;
		prevPos = self.position();
		prevVel = self.getDeltaMovement();
	}

	private static void inc(java.util.Map<String, Long> m, String k) {
		m.merge(k, 1L, Long::sum);
	}

	/** The block whose collision shape the bot's body is inside, or null; with where it is: "/above" (over the eye), "/below" (under the feet) or "/side". */
	static String insideBlock(Mannequin self) {
		var level = self.level();
		net.minecraft.world.phys.AABB box = self.getBoundingBox().deflate(0.01);
		for (BlockPos p : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
			var st = level.getBlockState(p);
			var shape = st.getCollisionShape(level, p);
			if (shape.isEmpty()) continue;
			for (net.minecraft.world.phys.AABB b : shape.toAabbs()) {
				net.minecraft.world.phys.AABB m = b.move(p);
				if (m.intersects(box)) {
					String where = m.minY >= self.getEyeY() ? "/above" : m.maxY <= self.getY() + 0.2 ? "/below" : "/side";
					return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath() + where;
				}
			}
		}
		return null;
	}

	private void body(Mannequin self, Exit e, long now) {
		net.minecraft.world.phys.Vec3 pos = self.position();
		String in = insideBlock(self);
		String kind = pendingTeleport;
		// a move the motion does not explain (vanilla pearl landings and other teleports the bot did not flag)
		if (kind == null && prevPos != null && prevVel != null && pos.subtract(prevPos).subtract(prevVel).length() > 1.0) kind = "unflagged_jump";
		if (kind != null) {
			for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) inc(i.teleports, kind + (in == null ? ":clear" : ":into_" + in));
			lastTeleport = kind;
			lastTeleportTick = now;
		}
		pendingTeleport = null;
		prevEntryPos = prevPos;
		prevPos = pos;
		prevVel = self.getDeltaMovement();
		if (in != null) {
			for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) {
				if (i == null) continue;
				i.inBlockTicks++;
				i.inBlockByExit[e.ordinal()]++;
				inc(i.inBlockByBlock, in);
				if (self.isInWall()) i.inWallTicks++;
				if (stayStart < 0) inc(i.inBlockEntries, (now - lastTeleportTick <= 3 ? "after_" + lastTeleport : "no_teleport") + ">" + in);
			}
			if (stayStart < 0) {
				stayStart = now;
				if (inBlockCases.size() < 12) {
					JsonObject c = new JsonObject();
					c.addProperty("tick", now);
					c.addProperty("block", in);
					c.addProperty("pos", String.format(Locale.ROOT, "%.2f %.2f %.2f", pos.x, pos.y, pos.z));
					c.addProperty("prev_pos", prevEntryPos == null ? null : String.format(Locale.ROOT, "%.2f %.2f %.2f", prevEntryPos.x, prevEntryPos.y, prevEntryPos.z));
					net.minecraft.world.phys.Vec3 v = self.getDeltaMovement();
					c.addProperty("velocity", String.format(Locale.ROOT, "%.2f %.2f %.2f", v.x, v.y, v.z));
					c.addProperty("last_teleport", lastTeleport);
					c.addProperty("ticks_since_teleport", lastTeleport == null ? null : now - lastTeleportTick);
					c.addProperty("exit", e.name().toLowerCase(Locale.ROOT));
					c.addProperty("eye_in_block", self.isInWall());
					c.addProperty("on_ground", self.onGround());
					c.addProperty("fall_flying", self.isFallFlying());
					inBlockCases.add(c);
				}
			}
		} else if (stayStart >= 0) {
			long len = now - stayStart;
			String band = len <= 5 ? "1-5" : len <= 20 ? "6-20" : len <= 100 ? "21-100" : len <= 600 ? "101-600" : "601+";
			for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) inc(i.inBlockStays, band);
			stayStart = -1;
		}
	}
	/** 2.8.8: on NAV_NO_LOS ticks, what the eye-to-eye ray hit first (block id; "eye_inside:" when it starts in it). */
	final java.util.Map<String, Long> noLosHits = new java.util.TreeMap<>();

	void noLosHit(String what) {
		for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) i.noLosHits.merge(what, 1L, Long::sum);
	}
	static final String[] RV_BANDS = {"gap_1_4", "gap_5_9", "gap_10_59", "gap_60_plus"};
	final double[] bandRadial = new double[4], bandAbs = new double[4];

	// ------------------------------------------------------------------ registries (static, one world)

	private static final Map<String, Instrument> KITS = new TreeMap<>(), STYLES = new TreeMap<>();
	/** Every bot seen since the last reset (also those gone since): uuid -> its record. */
	private static final Map<UUID, Bot> BOTS = new LinkedHashMap<>();
	/** Finished options of every bot, oldest first; capped. */
	private static final ArrayDeque<Opt> OPTIONS = new ArrayDeque<>();
	static final int OPTION_CAP = 200_000;
	private static long optionsDropped;
	/** 2.8.0: HumanWatch windows, every tick of them (for relabelling offline); capped. */
	private static final ArrayDeque<JsonObject> WINDOWS = new ArrayDeque<>();
	static final int WINDOW_CAP = 50_000;
	private static long windowsDropped;
	// the experiment: from a reset (or the world load) to an export
	static String experimentId = newId();
	static long experimentStart = System.currentTimeMillis(), experimentStartTick = -1;
	static int freezeChanges;
	static String modelAtStart;
	static boolean frozenAtStart;

	static {
		PolicyRng.newExperiment(experimentId);
	}

	static final class Bot {
		final UUID id;
		String name = "?", kit = "?", style = "?";
		int level;
		final Instrument ins;
		Mannequin entity;
		long lastTick;
		boolean removalCounted;

		Bot(UUID id, Instrument ins) {
			this.id = id;
			this.ins = ins;
		}
	}

	/** One decision of a layer, followed until the next decision (or the target / the bot is gone). */
	static final class Opt {
		final String layer;     // "intent" or "footwork"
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
		Float learnerReward, learnerDiscount;
		Integer learnerK;
		Boolean updateApplied, learnerTerminal;
		boolean learnerSkipped;
		String reason;
		boolean selfAliveEnd = true, targetAliveEnd = true;
		// footwork only
		int intent = -1, masked = -1, remaining = -1;
		boolean fallback;
		float human = -1, own = -1, share = -1, priorWeight = -1;
		// intent only (2.8.2): what changed over the option, and who had the bot in its ticks
		Integer endState;
		double reachStart = Double.NaN, reachEnd = Double.NaN;
		float selfStart = Float.NaN, targetStart = Float.NaN, selfEnd = Float.NaN, targetEnd = Float.NaN;
		final long[] exitTicks = new long[Exit.values().length];
		long meleeNoStage, meleeViolates;
		// intent only (2.8.3): suspensions - runs of not-executed ticks between executed ones - and what changed
		boolean hadExec;
		int lastExecState = -1, gapTicks, gapNoStage, gapViolates;
		long lastExecTick;
		double lastExecReach = Double.NaN;
		float lastExecSelf = Float.NaN, lastExecTarget = Float.NaN;
		final long[] gapExits = new long[Exit.values().length];
		final long[] noStageBy = new long[MR.values().length];
		JsonObject policy; // 2.8.8: the decision's policy with and without Q
		final JsonArray resumes = new JsonArray();
		JsonObject unresumed;

		/** A suspension and what the bot looked like when the intent stopped and when it ran again. */
		JsonObject gap(int stateNow, double reachNow, float selfNow, float targetNow, long tick) {
			JsonObject g = new JsonObject();
			g.addProperty("suspended_at", lastExecTick);
			g.addProperty("resumed_at", tick);
			g.addProperty("gap_ticks", gapTicks);
			g.addProperty("state_suspend", lastExecState);
			g.addProperty("state_resume", stateNow < 0 ? null : stateNow);
			g.addProperty("reach_suspend", num(lastExecReach));
			g.addProperty("reach_resume", num(reachNow));
			g.addProperty("hp_self_suspend", num(lastExecSelf));
			g.addProperty("hp_target_suspend", num(lastExecTarget));
			g.addProperty("hp_self_resume", num(selfNow));
			g.addProperty("hp_target_resume", num(targetNow));
			JsonObject ct = new JsonObject();
			for (Exit e : Exit.values()) if (gapExits[e.ordinal()] > 0) ct.addProperty(e.name().toLowerCase(Locale.ROOT), gapExits[e.ordinal()]);
			g.add("controller_ticks", ct);
			g.addProperty("melee_no_intent_stage", gapNoStage);
			g.addProperty("melee_final_violates", gapViolates);
			return g;
		}

		void clearGap() {
			gapTicks = gapNoStage = gapViolates = 0;
			java.util.Arrays.fill(gapExits, 0);
		}

		Opt(String layer, UUID bot, long start, int state, int action, String target, String arena) {
			this.layer = layer;
			this.bot = bot;
			this.start = start;
			this.state = state;
			this.action = action;
			this.target = target;
			this.arena = arena;
		}

		boolean isIntent() {
			return layer.equals("intent");
		}

		JsonObject toJson() {
			JsonObject o = new JsonObject();
			o.addProperty("layer", layer);
			o.addProperty("bot", bot.toString());
			o.addProperty("start_tick", start);
			o.addProperty("end_tick", end);
			o.addProperty("state", state);
			o.addProperty("action", isIntent() ? Learner.Intent.values()[action].name() : action < 0 ? "coded" : MoveLearner.NAMES[action]);
			if (!isIntent()) {
				o.addProperty("intent", intent < 0 ? null : Learner.Intent.values()[intent].name());
				o.addProperty("masked_options", masked);
				o.addProperty("allowed_options", remaining);
				o.addProperty("fallback_coded", fallback);
				o.addProperty("human_confidence", human);
				o.addProperty("self_confidence", own);
				o.addProperty("learned_share", share);
				o.addProperty("prior_weight", priorWeight);
				if (policy != null) o.add("policy", policy); // 2.8.8
			}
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
			int period = isIntent() ? 10 : 6;
			o.addProperty("discount_gamma", isIntent() ? 0.7 : 0.6);
			o.addProperty("discount_period", period);
			o.addProperty("discount_steps", executed / (double) period);
			if (learnerReward != null) o.addProperty("learner_reward", learnerReward);
			if (learnerK != null) o.addProperty("learner_executed_ticks", learnerK);
			if (learnerDiscount != null) o.addProperty("learner_bootstrap_discount", learnerDiscount);
			if (learnerTerminal != null) o.addProperty("learner_terminal", learnerTerminal);
			if (updateApplied != null) o.addProperty("update_applied", updateApplied);
			o.addProperty("learner_skipped_not_executed", learnerSkipped);
			boolean learnable = isIntent() || action >= 0;
			o.addProperty("learnable", learnable);
			o.addProperty("q_update_eligible", learnable && executed > 0);
			o.addProperty("totem_pops_self", totemSelf);
			o.addProperty("totem_pops_target", totemTarget);
			if (arenaEnd != null) o.addProperty("arena_end", arenaEnd);
			if (isIntent()) {
				o.addProperty("wall_per_executed", executed > 0 ? wallTicks / (double) executed : null);
				o.addProperty("state_end", endState);
				o.addProperty("state_changed", endState == null ? null : endState != state);
				o.addProperty("reach_start", num(reachStart));
				o.addProperty("reach_end", num(reachEnd));
				o.addProperty("reach_change", num(reachEnd - reachStart));
				o.addProperty("hp_self_start", num(selfStart));
				o.addProperty("hp_target_start", num(targetStart));
				o.addProperty("hp_self_end", num(selfEnd));
				o.addProperty("hp_target_end", num(targetEnd));
				o.addProperty("hp_diff_start", num(selfStart - targetStart));
				o.addProperty("hp_diff_end", num(selfEnd - targetEnd));
				o.addProperty("hp_diff_change", num((selfEnd - targetEnd) - (selfStart - targetStart)));
				JsonObject ct = new JsonObject();
				for (Exit e : Exit.values()) if (exitTicks[e.ordinal()] > 0) ct.addProperty(e.name().toLowerCase(Locale.ROOT), exitTicks[e.ordinal()]);
				o.add("controller_ticks", ct);
				o.addProperty("melee_no_intent_stage", meleeNoStage);
				o.addProperty("melee_final_violates", meleeViolates);
				JsonObject nb = new JsonObject();
				for (MR m : MR.values()) if (noStageBy[m.ordinal()] > 0) nb.addProperty(m.name().toLowerCase(Locale.ROOT), noStageBy[m.ordinal()]);
				o.add("melee_no_intent_stage_by_reason", nb); // 2.8.6
				o.add("resumes", resumes);
				if (policy != null) o.add("policy", policy);
				o.addProperty("suspensions", resumes.size() + (unresumed != null ? 1 : 0));
				if (unresumed != null) o.add("unresumed", unresumed);
			}
			o.addProperty("end_reason", reason == null ? "open" : reason);
			o.addProperty("self_alive_end", selfAliveEnd);
			o.addProperty("target_alive_end", targetAliveEnd);
			return o;
		}
	}

	private static Double num(double v) {
		return Double.isNaN(v) || Double.isInfinite(v) ? null : Math.round(v * 1000) / 1000.0;
	}

	// ------------------------------------------------------------------ this bot

	private Instrument kitAgg, styleAgg;
	private String kitKey, styleKey;
	private UUID self;
	private Bot record;
	// this tick
	private Exit exit;
	private boolean block, moveApplied, footBlock, engagedThisTick;
	private MR meleeReason = MR.NOT_REACHED;
	private int blockIntent, watchedThisTick;
	private IntentMask blockMask = IntentMask.FREE;
	private float postIntentF, postIntentS, postMoveF, postMoveS;
	// the last ticks (ring of 4): mask, final input direction, engaged, target - for the realized check at lags 1-3
	private long tickNo;
	private final IntentMask[] ringMask = new IntentMask[4];
	private final int[] ringFinal = new int[4];
	private final boolean[] ringEngaged = new boolean[4], ringUsed = new boolean[4];
	@SuppressWarnings("unchecked")
	private final LivingEntity[] ringTarget = new LivingEntity[4];
	// the reward interval: what was measured at its start, and the last tick's control flags (2.6.6)
	private LivingEntity hpTarget;
	private float hpTargetLast, hpSelfLast;
	private boolean hasBaseline, prevIntentActive, prevIntentExec, prevFootActive, prevFootExec;
	private boolean footTargetChanged, deadCounted;
	/** The bot's target as last seen (for events about it). */
	private LivingEntity lastTarget;
	// open options
	private Opt intentOpt, footOpt;

	private static String newId() {
		return "exp-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
	}

	/** Start of BotBrain#tick. */
	void begin(Mannequin selfEntity, BotSettings s, long gameTime, LivingEntity target) {
		lastSettings = s;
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
			settle(selfEntity, target, true, prevIntentActive, prevIntentExec, prevFootActive, prevFootExec);
			prevIntentActive = prevIntentExec = prevFootActive = prevFootExec = false;
			lastTarget = target;
			if (selfEntity.isAlive()) deadCounted = false;
			exit = null;
			block = moveApplied = footBlock = engagedThisTick = false;
			meleeReason = MR.NOT_REACHED;
			blockMask = IntentMask.FREE;
			watchedThisTick = 0;
			add(C.TICKS);
			// what the inputs of the last 3 ticks did: the bot's own motion now, against each tick's mask and input
			boolean hurt = selfEntity.hurtTime > 0;
			for (int lag = 1; lag <= LAGS; lag++) {
				if (tickNo - lag < 0) break;
				int slot = (int) ((tickNo - lag) & 3);
				LivingEntity t = ringTarget[slot];
				if (!ringUsed[slot] || t == null || !t.isAlive() || t.level() != selfEntity.level()) continue;
				int motion = motion(selfEntity, t);
				if (ringMask[slot] != null) {
					addReal(lag, hurt ? RL.MASK_HURT : ringMask[slot].forbids(motion) ? RL.MASK_VIOLATED : RL.MASK_OK);
				}
				if (ringEngaged[slot]) {
					int in = ringFinal[slot];
					addReal(lag, hurt ? RL.FINAL_HURT : in == NONE ? RL.FINAL_NO_INPUT : in == TANGENTIAL ? RL.FINAL_INPUT_TANGENTIAL
						: motion == in ? RL.FINAL_AGREE : motion == -in ? RL.FINAL_OPPOSITE : RL.FINAL_OTHER);
				}
			}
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
	private void settle(Mannequin selfEntity, LivingEntity target, boolean wholeTick, boolean iAct, boolean iExe, boolean fAct, boolean fExe) {
		if (intentOpt != null && wholeTick) intentOpt.wallTicks++;
		if (footOpt != null && wholeTick) footOpt.wallTicks++;
		if (target != null) {
			if (!hasBaseline) add(C.REWARD_INTERVALS_NO_BASELINE);
			else if (target != hpTarget) add(C.REWARD_INTERVALS_TARGET_CHANGED);
			else {
				double r = Math.max(0F, hpTargetLast - effective(target)) - Math.max(0F, hpSelfLast - effective(selfEntity));
				add(C.REWARD_INTERVALS);
				addR(R.TOTAL, r);
				if (intentOpt != null) credit(intentOpt, r, iAct, iExe, 0.7, 10);
				else addR(R.UNASSIGNED_INTENT, r);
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

	/**
	 * 2.7.1: the bot's own horizontal motion classified like an input (IntentMask: cosine +-0.3 with the line to the
	 * target) once it is faster than 0.02 blocks/tick; SLOW below that.
	 */
	private static int motion(Mannequin self, LivingEntity t) {
		double tx = t.getX() - self.getX(), tz = t.getZ() - self.getZ();
		double tl = Math.sqrt(tx * tx + tz * tz);
		Vec3 v = self.getDeltaMovement();
		double speed = Math.sqrt(v.x * v.x + v.z * v.z);
		if (speed <= 0.02 || tl < 1e-3) return SLOW;
		double cos = (v.x * tx + v.z * tz) / (speed * tl);
		return cos > IntentMask.COS ? TOWARD : cos < -IntentMask.COS ? AWAY : TANGENTIAL;
	}

	private void addReal(int lag, RL k) {
		real[lag - 1][k.ordinal()]++;
		if (kitAgg != null) kitAgg.real[lag - 1][k.ordinal()]++;
		if (styleAgg != null) styleAgg.real[lag - 1][k.ordinal()]++;
	}

	void resumeBand(int b, int kind) {
		for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) i.rv[b][kind]++;
	}

	/** 2.7.1: one watched tick by the player's hurtTime band, with its radial speed. */
	void watchHurtBand(int hurtTime, double radial) {
		int b = hurtTime >= 8 ? 0 : hurtTime >= 4 ? 1 : hurtTime >= 1 ? 2 : 3;
		for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) {
			if (i == null) continue;
			i.band[b]++;
			i.bandRadial[b] += radial;
			i.bandAbs[b] += Math.abs(radial);
		}
	}

	/** 2.8.6: where melee()'s movement went this tick (the last call wins). */
	void meleeReason(MR r) {
		meleeReason = r;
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

	private void addIntent(int a, S f) {
		addIntent(a, f, 1);
	}

	private void addIntent(int a, S f, long n) {
		st[a][f.ordinal()] += n;
		if (kitAgg != null) kitAgg.st[a][f.ordinal()] += n;
		if (styleAgg != null) styleAgg.st[a][f.ordinal()] += n;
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
			close(intentOpt, reason, gameTime, selfEntity, old);
			close(footOpt, reason, gameTime, selfEntity, old);
			intentOpt = footOpt = null;
			footTargetChanged = true;
			lastTarget = next;
			rebaseline(selfEntity, next); // the next interval measures the new target from here
		} catch (RuntimeException ignored) {
		}
	}

	/** 2.8.0: the SMDP update of the open intent option: its return, executed ticks, bootstrap discount (0 = terminal). */
	void learnUpdate(float reward, boolean applied, int k, float discount, boolean terminal) {
		add(C.LEARN_UPDATE_ATTEMPTS);
		if (applied) add(C.LEARN_UPDATES_APPLIED);
		if (terminal) add(C.LEARN_TERMINAL_UPDATES);
		if (intentOpt != null) {
			intentOpt.learnerReward = reward;
			intentOpt.learnerK = k;
			intentOpt.learnerDiscount = discount;
			intentOpt.learnerTerminal = terminal;
			intentOpt.updateApplied = applied;
		}
	}

	/** 2.8.0: the open intent option ends with no executed tick: not learned from. */
	void learnSkipped() {
		add(C.LEARN_SKIPPED_NOT_EXECUTED);
		if (intentOpt != null) intentOpt.learnerSkipped = true;
	}

	/** 2.8.0: the open footwork option (a pick) ends with no executed tick: not learned from. */
	void moveSkipped() {
		add(C.MOVE_SKIPPED_NOT_EXECUTED);
		if (footOpt != null) footOpt.learnerSkipped = true;
	}

	/** A Learner decision: the open intent option ends, the new one starts. */
	void learnDecision(Learner.Intent a, int state, long gameTime, Mannequin selfEntity, LivingEntity target, String endWhy) {
		add(C.LEARN_DECISIONS);
		addIntent(a.ordinal(), S.DECIDED);
		close(intentOpt, endWhy, gameTime, selfEntity, target);
		intentOpt = new Opt("intent", self, gameTime, state, a.ordinal(), target == null ? "-" : target.getStringUUID(), arena());
		try {
			intentPolicy(intentOpt, state, a.ordinal());
		} catch (RuntimeException ignored) {
		}
		if (target != null) {
			intentOpt.reachStart = BotBrain.reachTo(selfEntity, target);
			intentOpt.selfStart = effective(selfEntity);
			intentOpt.targetStart = effective(target);
		}
	}

	void intentActive(Learner.Intent a) {
		addIntent(a.ordinal(), S.ACTIVE);
		if (intentOpt != null && intentOpt.action == a.ordinal()) intentOpt.active++;
	}

	/** The intent stage of melee() ran: its mask, the movement before and after it, and whether it was projected. */
	void intentBlock(Learner.Intent a, IntentMask mask, float f0, float s0, float f1, float s1, boolean projected) {
		int i = a.ordinal();
		addIntent(i, S.BLOCK);
		if (mask.any()) addIntent(i, S.CONSTRAINED);
		if (projected) addIntent(i, S.CODED_PROJECTED);
		block = true;
		blockIntent = i;
		blockMask = mask;
		postIntentF = f1;
		postIntentS = s1;
	}

	/** The MoveLearner block of melee() ran this tick (a plain moment it may fill). */
	void footBlock() {
		footBlock = true;
		if (footOpt != null) footOpt.active++;
	}

	void moveUpdate(float reward, boolean applied, int k, float discount, boolean terminal) {
		add(C.MOVE_UPDATE_ATTEMPTS);
		if (applied) add(C.MOVE_UPDATES_APPLIED);
		if (terminal) add(C.MOVE_TERMINAL_UPDATES);
		if (footTargetChanged) add(C.MOVE_UPDATE_AFTER_TARGET_CHANGE);
		if (footOpt == null) add(C.MOVE_UPDATE_WITHOUT_OPEN_OPTION);
		else {
			footOpt.learnerReward = reward;
			footOpt.learnerK = k;
			footOpt.learnerDiscount = discount;
			footOpt.learnerTerminal = terminal;
			footOpt.updateApplied = applied;
		}
	}

	/**
	 * A MoveLearner decision under an intent: confidence 0 (warmup), no pick this time (-1), or a pick; how many
	 * options the mask left out and allowed; whether nothing was allowed (coded fallback). The open footwork option
	 * ends, the new one starts.
	 */
	void moveDecision(float human, float own, float share, float priorWeight, int action, int state, long gameTime, Mannequin selfEntity,
		LivingEntity target, Learner.Intent intent, boolean[] allowed, boolean fallback, String endWhy) {
		add(C.MOVE_DECISIONS);
		// 2.8.0: no human prior at all = its weight in the pick is 0 (before: the human confidence, 0 until the warm-up)
		if (priorWeight <= 0F) add(C.MOVE_NO_HUMAN_PRIOR);
		else if (priorWeight < 1F) add(C.MOVE_PRIOR_WEIGHT_PARTIAL);
		add(action < 0 ? C.MOVE_NONE : C.MOVE_PICK);
		int i = intent.ordinal(), allowedN = 0;
		for (boolean b : allowed) if (b) allowedN++;
		addIntent(i, S.MOVE_DECISIONS);
		addIntent(i, S.MOVE_MASKED, allowed.length - allowedN);
		addIntent(i, S.MOVE_REMAINING, allowedN);
		if (fallback) addIntent(i, S.MOVE_FALLBACK_CODED);
		if (action >= 0) {
			addIntent(i, S.MOVE_PICKS);
			picks[i][action]++;
			if (kitAgg != null) kitAgg.picks[i][action]++;
			if (styleAgg != null) styleAgg.picks[i][action]++;
			if (!allowed[action]) addIntent(i, S.MOVE_MASK_VIOLATIONS);
		}
		footTargetChanged = false;
		if (footOpt != null && "intent_change".equals(endWhy)) add(C.MOVE_END_INTENT_CHANGE);
		if (footOpt != null && "expired".equals(endWhy)) add(C.MOVE_END_EXPIRED);
		close(footOpt, endWhy == null ? "decision" : endWhy, gameTime, selfEntity, target);
		footOpt = new Opt("footwork", self, gameTime, state, action, target == null ? "-" : target.getStringUUID(), arena());
		footOpt.intent = i;
		footOpt.masked = allowed.length - allowedN;
		footOpt.remaining = allowedN;
		footOpt.fallback = fallback;
		footOpt.human = human;
		footOpt.own = own;
		footOpt.share = share;
		footOpt.priorWeight = priorWeight;
		try {
			footPolicy(footOpt, state, allowed, action, fallback);
		} catch (RuntimeException ignored) {
		}
	}

	private static double tv(double[] a, double[] b) {
		double d = 0;
		for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
		return d / 2;
	}

	private static JsonArray arr(double[] v) {
		JsonArray a = new JsonArray();
		for (double x : v) a.add(Math.round(x * 10000) / 10000.0);
		return a;
	}

	private static int argmax(double[] v) {
		int k = 0;
		for (int i = 1; i < v.length; i++) if (v[i] > v[k]) k = i;
		return k;
	}

	/**
	 * 2.8.8: what the intent pick would have been drawn from with this Q row and with Q = 0 (Learner.choose: with
	 * probability eps uniform, else uniform over the actions within 1e-4 of the best; with Q = 0 every action ties, so
	 * uniform). TV = how much of the pick distribution Q moves; greedy = the pick is one of Q's best.
	 */
	private void intentPolicy(Opt o, int state, int chosen) {
		if (lastSettings == null || styleKey == null) return;
		float[] e = Learner.explain(lastSettings.style, state, lastSettings);
		int n = Learner.ACTIONS;
		double best = e[0];
		for (int a = 1; a < n; a++) best = Math.max(best, e[a]);
		int ties = 0;
		boolean nonzero = false;
		for (int a = 0; a < n; a++) {
			if (e[a] >= best - 1e-4) ties++;
			if (e[a] != 0F) nonzero = true;
		}
		double eps = e[n];
		double[] pq = new double[n], p0 = new double[n], q = new double[n];
		boolean greedy = false;
		for (int a = 0; a < n; a++) {
			q[a] = e[a];
			boolean t = e[a] >= best - 1e-4;
			pq[a] = eps / n + (t ? (1 - eps) / ties : 0);
			p0[a] = 1.0 / n;
			if (a == chosen && t) greedy = true;
		}
		double d = tv(pq, p0);
		JsonObject j = new JsonObject();
		j.add("q", arr(q));
		j.addProperty("eps", Math.round(eps * 10000) / 10000.0);
		j.add("pi_q", arr(pq));
		j.add("pi_q0", arr(p0));
		j.addProperty("tv_q_vs_q0", Math.round(d * 10000) / 10000.0);
		j.addProperty("chosen_greedy", greedy);
		j.addProperty("q_row_nonzero", nonzero);
		o.policy = j;
		for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) {
			if (i == null) continue;
			i.polI[0]++;
			if (nonzero) i.polI[1]++;
			i.polI[2] += d;
			if (greedy) i.polI[3]++;
		}
	}

	/**
	 * 2.8.8: the footwork decision with Q and with Q = 0 over the allowed actions (MoveLearner.choose: masked softmax of
	 * q / temp + lambda log prior). The learned-or-coded gate (share) does not depend on Q, so Q can change the pick
	 * only when the gate passed: expected changed share = TV on gate-passed decisions, 0 otherwise.
	 */
	private void footPolicy(Opt o, int state, boolean[] allowed, int action, boolean fallback) {
		if (lastSettings == null || styleKey == null) return;
		boolean gate = action >= 0 || fallback;
		double[][] x = MoveLearner.explain(lastSettings.style, state, lastSettings, allowed);
		JsonObject j = new JsonObject();
		j.addProperty("gate_passed", gate);
		double d = 0;
		boolean argDiff = false;
		if (x != null) {
			d = tv(x[2], x[3]);
			argDiff = argmax(x[2]) != argmax(x[3]);
			j.add("q", arr(x[0]));
			j.add("prior_share", arr(x[1]));
			j.add("pi_q", arr(x[2]));
			j.add("pi_q0", arr(x[3]));
			j.addProperty("tv_q_vs_q0", Math.round(d * 10000) / 10000.0);
			j.addProperty("argmax_q", MoveLearner.NAMES[argmax(x[2])]);
			j.addProperty("argmax_q0", MoveLearner.NAMES[argmax(x[3])]);
		}
		j.addProperty("chosen", action >= 0 ? MoveLearner.NAMES[action] : "coded");
		o.policy = j;
		for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) {
			if (i == null) continue;
			i.polF[0]++;
			if (gate) {
				i.polF[1]++;
				i.polF[2] += d;
				if (argDiff) i.polF[3]++;
			}
		}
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

	/** A tick the pick was not applied: the mask changed since the decision and now forbids it. */
	void moveExpired(Learner.Intent intent) {
		addIntent(intent.ordinal(), S.MOVE_EXPIRED_TICKS);
	}

	void watchTick(HumanWatch.Tick t) {
		watchedThisTick++;
		add(switch (t) {
			case VALID -> C.WATCH_TICKS_VALID;
			case HURT -> C.WATCH_TICKS_HURT;
			case ITEM_USE -> C.WATCH_TICKS_ITEM_USE;
			case NO_DIRECTION -> C.WATCH_TICKS_NO_DIRECTION;
		});
	}

	void watchEnd(HumanWatch.End e, Learner.Intent label, int samples) {
		add(switch (e) {
			case COMMITTED -> C.WATCH_WINDOWS_COMMITTED;
			case DISCARDED -> C.WATCH_WINDOWS_DISCARDED;
			case FROZEN -> C.WATCH_WINDOWS_FROZEN;
			case RESET_TARGET -> C.WATCH_RESETS_TARGET;
			case RESET_RANGE -> C.WATCH_RESETS_RANGE;
		});
		if (label != null) {
			add(label == Learner.Intent.CLOSE ? C.WATCH_LABEL_CLOSE : label == Learner.Intent.OPEN ? C.WATCH_LABEL_OPEN : C.WATCH_LABEL_HOLD_EDGE);
		}
		if (e == HumanWatch.End.COMMITTED) for (int i = 0; i < samples; i++) add(C.WATCH_SAMPLES_ADDED);
	}

	private static boolean same(float a, float b) {
		return Math.abs(a - b) < 1e-3F;
	}

	/** End of BotBrain#tick: the final input of the tick (what vanilla movement uses this tick). */
	void end(Mannequin selfEntity, LivingEntity target, long gameTime) {
		try {
			Exit e = exit == null ? Exit.UNKNOWN : exit;
			exits[e.ordinal()]++;
			try {
				body(selfEntity, e, gameTime);
			} catch (RuntimeException ignored) {
			}
			if (kitAgg != null) kitAgg.exits[e.ordinal()]++;
			if (styleAgg != null) styleAgg.exits[e.ordinal()]++;
			float fz = selfEntity.zza, fx = selfEntity.xxa, yaw = selfEntity.getYRot();
			double tx = target == null ? 0 : target.getX() - selfEntity.getX(), tz = target == null ? 0 : target.getZ() - selfEntity.getZ();
			int finalDir = target == null ? NONE : IntentMask.direction(fz, fx, yaw, tx, tz);
			boolean intentExecuted = false, footExecuted = false;
			if (block) {
				boolean kept = same(fz, postIntentF) && same(fx, postIntentS);
				S out = kept ? S.KEPT : moveApplied ? (same(fz, postMoveF) && same(fx, postMoveS) ? S.BY_MOVE : S.LATER_AFTER_MOVE) : S.LATER;
				addIntent(blockIntent, out);
				boolean violates = blockMask.forbids(finalDir);
				if (violates) addIntent(blockIntent, S.FINAL_VIOLATES);
				else addIntent(blockIntent, S.EXECUTED);
				intentExecuted = !violates;
			}
			if (moveApplied) footExecuted = same(fz, postMoveF) && same(fx, postMoveS);
			if (e == Exit.MELEE && !block) {
				for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) i.noStage[meleeReason.ordinal()]++;
			}
			if (block) {
				for (Instrument i : new Instrument[]{this, kitAgg, styleAgg}) if (i != null) i.stageByExit[e.ordinal()]++;
			}
			if (intentOpt != null) {
				Opt io = intentOpt;
				io.exitTicks[e.ordinal()]++;
				if (e == Exit.MELEE) {
					if (!block) {
						io.meleeNoStage++;
						io.noStageBy[meleeReason.ordinal()]++;
					} else if (!intentExecuted) io.meleeViolates++;
				}
				// 2.8.3: suspensions of the intent (measurement only)
				if (intentExecuted) {
					boolean same = target != null && target.isAlive() && target.level() == selfEntity.level();
					double reachNow = same ? BotBrain.reachTo(selfEntity, target) : Double.NaN;
					int stateNow = same && selfEntity.isAlive() ? Learner.state(selfEntity, target, reachNow) : -1;
					float selfNow = effective(selfEntity), targetNow = target == null ? Float.NaN : effective(target);
					if (io.hadExec && io.gapTicks > 0) io.resumes.add(io.gap(stateNow, reachNow, selfNow, targetNow, gameTime));
					io.hadExec = true;
					io.lastExecState = stateNow;
					io.lastExecReach = reachNow;
					io.lastExecSelf = selfNow;
					io.lastExecTarget = targetNow;
					io.lastExecTick = gameTime;
					io.clearGap();
				} else if (io.hadExec) {
					io.gapTicks++;
					io.gapExits[e.ordinal()]++;
					if (e == Exit.MELEE) {
						if (!block) io.gapNoStage++;
						else io.gapViolates++;
					}
				}
			}
			int slot = (int) (tickNo & 3);
			ringUsed[slot] = true;
			ringMask[slot] = block && blockMask.any() ? blockMask : null;
			ringEngaged[slot] = engagedThisTick;
			ringFinal[slot] = finalDir;
			ringTarget[slot] = target;
			tickNo++;
			lastTarget = target;
			// what controlled the bot this tick: the interval it starts is credited by these at the next begin()
			prevIntentActive = engagedThisTick && intentOpt != null;
			prevIntentExec = intentExecuted;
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
			if (intentOpt == null && footOpt == null) return;
			settle(selfEntity, target, false, false, false, false, false);
			close(intentOpt, "disabled", gameTime, selfEntity, target);
			close(footOpt, "disabled", gameTime, selfEntity, target);
			intentOpt = footOpt = null;
		} catch (RuntimeException ignored) {
		}
	}

	/** 2.8.0: LivingEntity#die of the bot (it is removed after, never ticking dead): its options end as self_dead. */
	void deathHook(Mannequin selfEntity, LivingEntity target, long gameTime) {
		try {
			died(selfEntity, target, gameTime);
		} catch (RuntimeException ignored) {
		}
	}

	private void died(Mannequin selfEntity, LivingEntity target, long gameTime) {
		if (!deadCounted) {
			deadCounted = true;
			add(C.SELF_DEATHS);
		}
		if (intentOpt == null && footOpt == null) return;
		settle(selfEntity, target, false, prevIntentActive, prevIntentExec, prevFootActive, prevFootExec);
		prevIntentActive = prevIntentExec = prevFootActive = prevFootExec = false;
		close(intentOpt, "self_dead", gameTime, selfEntity, target);
		close(footOpt, "self_dead", gameTime, selfEntity, target);
		intentOpt = footOpt = null;
	}

	/** 2.6.6: a totem was used (LivingEntity#checkTotemDeathProtection returned true). Counted, never rewarded. */
	public static void totemPopped(LivingEntity e) {
		try {
			for (Bot b : bots()) {
				Instrument i = b.ins;
				if (b.id.equals(e.getUUID())) {
					i.add(C.TOTEM_POPS_SELF);
					if (i.intentOpt != null) i.intentOpt.totemSelf++;
					if (i.footOpt != null) i.footOpt.totemSelf++;
				} else if (i.lastTarget == e) {
					i.add(C.TOTEM_POPS_TARGET);
					if (i.intentOpt != null) i.intentOpt.totemTarget++;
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
		if (o.isIntent()) {
			try {
				if (o.hadExec && o.gapTicks > 0) {
					o.unresumed = o.gap(-1, Double.NaN, Float.NaN, Float.NaN, gameTime);
					o.unresumed.addProperty("ended_by", reason);
				}
				if (selfEntity != null) o.selfEnd = effective(selfEntity);
				if (target != null) {
					o.targetEnd = effective(target);
					if (selfEntity != null && target.level() == selfEntity.level()) {
						o.reachEnd = BotBrain.reachTo(selfEntity, target);
						if (target.isAlive() && selfEntity.isAlive()) o.endState = Learner.state(selfEntity, target, o.reachEnd);
					}
				}
			} catch (RuntimeException ignored) {
			}
		}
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
		for (long[] r : picks) java.util.Arrays.fill(r, 0);
		for (long[] r : real) java.util.Arrays.fill(r, 0);
		java.util.Arrays.fill(band, 0);
		java.util.Arrays.fill(bandRadial, 0);
		java.util.Arrays.fill(bandAbs, 0);
		for (long[] r : rv) java.util.Arrays.fill(r, 0);
		java.util.Arrays.fill(noStage, 0);
		java.util.Arrays.fill(stageByExit, 0);
		noLosHits.clear();
		teleports.clear();
		inBlockByBlock.clear();
		inBlockEntries.clear();
		inBlockStays.clear();
		java.util.Arrays.fill(inBlockByExit, 0);
		inBlockTicks = inWallTicks = 0;
		inBlockCases.clear();
		java.util.Arrays.fill(polI, 0);
		java.util.Arrays.fill(polF, 0);
	}

	/** 2.6.6: nothing measured before a reset reaches the next experiment (intervals, flags, pending checks, target). */
	private void resetBot() {
		reset();
		intentOpt = footOpt = null;
		hasBaseline = false;
		hpTarget = null;
		hpTargetLast = hpSelfLast = 0F;
		prevIntentActive = prevIntentExec = prevFootActive = prevFootExec = false;
		footTargetChanged = false;
		java.util.Arrays.fill(ringUsed, false);
		java.util.Arrays.fill(ringTarget, null);
		java.util.Arrays.fill(ringMask, null);
		lastTarget = null;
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
		synchronized (WINDOWS) {
			WINDOWS.clear();
			windowsDropped = 0;
		}
		experimentId = id == null || id.isBlank() ? newId() : id;
		experimentStart = System.currentTimeMillis();
		experimentStartTick = -1;
		freezeChanges = 0;
		modelAtStart = modelNow;
		frozenAtStart = Learner.frozen;
		PolicyRng.newExperiment(experimentId);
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
		synchronized (WINDOWS) {
			WINDOWS.clear();
			windowsDropped = 0;
		}
		experimentId = newId();
		experimentStart = System.currentTimeMillis();
		experimentStartTick = -1;
		freezeChanges = 0;
		modelAtStart = null; // measured at the first bot tick, once the world's tables are loaded
		PolicyRng.newExperiment(experimentId);
	}

	/** 2.8.0: one HumanWatch window, with every tick of it (HumanWatch builds it). */
	void watchWindow(JsonObject w) {
		try {
			w.addProperty("bot", self == null ? null : self.toString());
			w.addProperty("style", styleKey);
			add(C.WATCH_WINDOWS_RECORDED);
			synchronized (WINDOWS) {
				WINDOWS.addLast(w);
				while (WINDOWS.size() > WINDOW_CAP) {
					WINDOWS.removeFirst();
					windowsDropped++;
				}
			}
		} catch (RuntimeException ignored) {
		}
	}

	static List<JsonObject> windows() {
		synchronized (WINDOWS) {
			return new ArrayList<>(WINDOWS);
		}
	}

	static long windowsDropped() {
		return windowsDropped;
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

	/** Finished options, then the ones still open (end_reason "open", or "bot_removed" for a bot gone from the world). */
	static List<Opt> options() {
		List<Opt> out;
		synchronized (OPTIONS) {
			out = new ArrayList<>(OPTIONS);
		}
		for (Bot b : bots()) {
			boolean gone = b.entity == null || b.entity.isRemoved();
			for (Opt o : new Opt[]{b.ins.intentOpt, b.ins.footOpt}) {
				if (o == null) continue;
				if (gone && o.reason == null) {
					o.reason = "bot_removed"; // left the world without dying here (a round over, /practicebot clear)
					o.end = b.lastTick;
				}
				out.add(o);
			}
			if (gone && !b.removalCounted && (b.ins.intentOpt != null || b.ins.footOpt != null)) {
				b.removalCounted = true;
				b.ins.add(C.INTERVALS_UNMEASURED_AT_REMOVAL); // the interval after its last tick was never measured
			}
		}
		return out;
	}

	static long optionsDropped() {
		synchronized (OPTIONS) {
			return optionsDropped;
		}
	}

	long mask() {
		long v = 0;
		for (long[] r : st) v += r[S.MOVE_MASK_VIOLATIONS.ordinal()];
		return v;
	}

	/**
	 * Every tick has one exit, the engaged exits add up to the engaged ticks, every intent block has one outcome,
	 * and no MoveLearner pick broke its intent's mask.
	 */
	boolean consistent() {
		long all = 0, eng = 0;
		for (Exit e : Exit.values()) {
			all += exits[e.ordinal()];
			if (e.engaged()) eng += exits[e.ordinal()];
		}
		boolean intents = true;
		for (long[] r : st) {
			intents &= r[S.KEPT.ordinal()] + r[S.BY_MOVE.ordinal()] + r[S.LATER_AFTER_MOVE.ordinal()] + r[S.LATER.ordinal()] == r[S.BLOCK.ordinal()];
			intents &= r[S.EXECUTED.ordinal()] + r[S.FINAL_VIOLATES.ordinal()] == r[S.BLOCK.ordinal()];
		}
		return all == c[C.TICKS.ordinal()] && eng == c[C.ENGAGED.ordinal()] && exits[Exit.UNKNOWN.ordinal()] == 0 && intents && mask() == 0;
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
			.append(" · 교전 ").append(eng).append(consistent() ? "" : " · ⚠ 불변식 위반");
		b.append("\n   교전 틱 종료: ");
		appendTop(b, true, eng);
		b.append("\n   교전 전 종료(전체 대비): ");
		appendTop(b, false, t);
		for (Learner.Intent a : Learner.Intent.values()) {
			long[] r = st[a.ordinal()];
			if (r[S.DECIDED.ordinal()] == 0 && r[S.ACTIVE.ordinal()] == 0) continue;
			b.append("\n   ").append(a).append(": 결정 ").append(r[S.DECIDED.ordinal()]).append(" · 활성 ").append(r[S.ACTIVE.ordinal()])
				.append(" · 블록 ").append(r[S.BLOCK.ordinal()]).append(" (제약 ").append(r[S.CONSTRAINED.ordinal()])
				.append(", 코딩 사영 ").append(r[S.CODED_PROJECTED.ordinal()]).append(") · 실행 ").append(r[S.EXECUTED.ordinal()])
				.append(" · 최종 위반 ").append(r[S.FINAL_VIOLATES.ordinal()]).append(" · 발놀림 결정 ").append(r[S.MOVE_DECISIONS.ordinal()])
				.append(" (선택 ").append(r[S.MOVE_PICKS.ordinal()]).append(", 막힘 ").append(r[S.MOVE_MASKED.ordinal()])
				.append(", 허용 ").append(r[S.MOVE_REMAINING.ordinal()]).append(", 대체 ").append(r[S.MOVE_FALLBACK_CODED.ordinal()])
				.append(", 위반 ").append(r[S.MOVE_MASK_VIOLATIONS.ordinal()]).append(", 만료 ").append(r[S.MOVE_EXPIRED_TICKS.ordinal()]).append(")");
		}
		b.append("\n   MoveLearner: 결정 ").append(get(C.MOVE_DECISIONS)).append(" (사람 관측 없음 ").append(get(C.MOVE_NO_HUMAN_PRIOR))
			.append(", 미선택 ").append(get(C.MOVE_NONE)).append(", 선택 ").append(get(C.MOVE_PICK)).append(") · 적용 틱 ")
			.append(get(C.MOVE_ACTION_APPLIED_TICKS)).append(" · 갱신 ").append(get(C.MOVE_UPDATES_APPLIED)).append("/")
			.append(get(C.MOVE_UPDATE_ATTEMPTS)).append(" (미실행 생략 ").append(get(C.MOVE_SKIPPED_NOT_EXECUTED)).append(", 종료 ")
			.append(get(C.MOVE_TERMINAL_UPDATES)).append(") · 의도 갱신 ").append(get(C.LEARN_UPDATES_APPLIED)).append("/")
			.append(get(C.LEARN_UPDATE_ATTEMPTS)).append(" (미실행 생략 ").append(get(C.LEARN_SKIPPED_NOT_EXECUTED)).append(", 종료 ")
			.append(get(C.LEARN_TERMINAL_UPDATES)).append(")");
		b.append("\n   사람 관측: 유효 ").append(get(C.WATCH_TICKS_VALID)).append(" (넉백 ").append(get(C.WATCH_TICKS_HURT))
			.append(", 아이템 ").append(get(C.WATCH_TICKS_ITEM_USE)).append(") · 창 반영 ").append(get(C.WATCH_WINDOWS_COMMITTED))
			.append(" / 폐기 ").append(get(C.WATCH_WINDOWS_DISCARDED)).append(" / 고정 ").append(get(C.WATCH_WINDOWS_FROZEN))
			.append(" · 라벨 CLOSE ").append(get(C.WATCH_LABEL_CLOSE)).append(" HOLD ").append(get(C.WATCH_LABEL_HOLD_EDGE))
			.append(" OPEN ").append(get(C.WATCH_LABEL_OPEN)).append(" · 무기 교체 틱 ").append(get(C.WATCH_SWAP_TICKS))
			.append(" (표본 제외 ").append(get(C.WATCH_SWAP_SAMPLES_EXCLUDED)).append(", 준비 변화 ").append(get(C.WATCH_READY_CHANGED_SWAP))
			.append(") · 교체 없이 준비 변화 ").append(get(C.WATCH_READY_CHANGED_OTHER));
		b.append("\n   사람 관측 hurtTime 구간(수 / 평균 반경 속도):");
		for (int i = 0; i < 4; i++) {
			b.append(' ').append(BANDS[i].substring(5)).append(' ').append(band[i]).append('/')
				.append(band[i] == 0 ? "-" : String.format(Locale.ROOT, "%+.3f", bandRadial[i] / band[i]));
		}
		b.append("\n   (보조) 실제 이동, 지연 1/2/3틱: 마스크 어김");
		for (int lag = 0; lag < LAGS; lag++) {
			long ok = real[lag][RL.MASK_OK.ordinal()], bad = real[lag][RL.MASK_VIOLATED.ordinal()];
			b.append(' ').append(bad).append('/').append(ok + bad);
		}
		b.append(" · 최종 입력과 반대");
		for (int lag = 0; lag < LAGS; lag++) {
			long ag = real[lag][RL.FINAL_AGREE.ordinal()], op = real[lag][RL.FINAL_OPPOSITE.ordinal()], ot = real[lag][RL.FINAL_OTHER.ordinal()];
			b.append(' ').append(op).append('/').append(ag + op + ot);
		}
		b.append(String.format(Locale.ROOT, "\n   보상 구간 %d (기준 없음 %d, 타겟 바뀜 %d) · 합 %.1f · 토템 자신 %d/타겟 %d · 처치 %d · 사망 %d",
			get(C.REWARD_INTERVALS), get(C.REWARD_INTERVALS_NO_BASELINE), get(C.REWARD_INTERVALS_TARGET_CHANGED), rs[R.TOTAL.ordinal()],
			get(C.TOTEM_POPS_SELF), get(C.TOTEM_POPS_TARGET), get(C.TARGET_DEATHS), get(C.SELF_DEATHS)));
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
		JsonObject is = new JsonObject();
		for (Learner.Intent a : Learner.Intent.values()) {
			JsonObject r = new JsonObject();
			for (S f : S.values()) r.addProperty(f.name().toLowerCase(Locale.ROOT), st[a.ordinal()][f.ordinal()]);
			JsonObject p = new JsonObject();
			for (int m = 0; m < MoveLearner.ACTIONS; m++) p.addProperty(MoveLearner.NAMES[m], picks[a.ordinal()][m]);
			r.add("footwork_picks", p);
			is.add(a.name(), r);
		}
		o.add("intents", is);
		JsonObject rw = new JsonObject();
		for (R k : R.values()) rw.addProperty(k.name().toLowerCase(Locale.ROOT), rs[k.ordinal()]);
		o.add("reward", rw);
		JsonObject rl = new JsonObject();
		for (int lag = 0; lag < LAGS; lag++) {
			JsonObject r = new JsonObject();
			for (RL k : RL.values()) r.addProperty(k.name().toLowerCase(Locale.ROOT), real[lag][k.ordinal()]);
			rl.add(String.valueOf(lag + 1), r);
		}
		o.add("realized_by_lag", rl);
		JsonObject hb = new JsonObject();
		for (int i = 0; i < 4; i++) {
			JsonObject r = new JsonObject();
			r.addProperty("ticks", band[i]);
			r.addProperty("radial_sum", bandRadial[i]);
			r.addProperty("radial_abs_sum", bandAbs[i]);
			r.addProperty("radial_mean", band[i] == 0 ? 0 : bandRadial[i] / band[i]);
			hb.add(BANDS[i], r);
		}
		o.add("watch_by_hurt_time", hb);
		JsonObject rvj = new JsonObject();
		for (int i = 0; i < 4; i++) {
			JsonObject r = new JsonObject();
			r.addProperty("resumes", rv[i][0]);
			r.addProperty("checks", rv[i][1]);
			r.addProperty("switches", rv[i][2]);
			rvj.add(RV_BANDS[i], r);
		}
		o.add("resume_check_by_gap", rvj); // 2.8.5
		JsonObject ns = new JsonObject();
		for (MR m : MR.values()) ns.addProperty(m.name().toLowerCase(Locale.ROOT), noStage[m.ordinal()]);
		o.add("melee_no_intent_stage_by_reason", ns); // 2.8.6
		JsonObject sbe = new JsonObject();
		for (Exit x : Exit.values()) if (stageByExit[x.ordinal()] > 0) sbe.addProperty(x.name().toLowerCase(Locale.ROOT), stageByExit[x.ordinal()]);
		o.add("intent_stage_by_exit", sbe); // 2.8.8
		JsonObject nl = new JsonObject();
		noLosHits.forEach(nl::addProperty);
		o.add("nav_no_los_ray_hit", nl); // 2.8.8
		o.add("body", bodyJson()); // 2.8.9
		JsonObject pol = new JsonObject();
		pol.addProperty("intent_decisions", (long) polI[0]);
		pol.addProperty("intent_q_row_nonzero", (long) polI[1]);
		pol.addProperty("intent_mean_tv_q_vs_q0", polI[0] > 0 ? polI[2] / polI[0] : null);
		pol.addProperty("intent_greedy_picks", (long) polI[3]);
		pol.addProperty("footwork_decisions", (long) polF[0]);
		pol.addProperty("footwork_gate_passed", (long) polF[1]);
		pol.addProperty("footwork_mean_tv_q_vs_q0_gate_passed", polF[1] > 0 ? polF[2] / polF[1] : null);
		pol.addProperty("footwork_expected_q_changed_share", polF[0] > 0 ? polF[2] / polF[0] : null);
		pol.addProperty("footwork_argmax_differs_gate_passed", (long) polF[3]);
		o.add("policy_influence", pol); // 2.8.8
		JsonObject inv = new JsonObject();
		inv.addProperty("mask_violations", mask());
		inv.addProperty("unknown_exits", exits[Exit.UNKNOWN.ordinal()]);
		o.add("invariants", inv);
		o.addProperty("consistent", consistent());
		return o;
	}
}
