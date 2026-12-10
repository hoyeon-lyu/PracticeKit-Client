package kr.hoyeon.practicekit.bot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 2.6.4: measurement only. Counts what the brain actually did each tick, so the learned layers (Learner, MoveLearner)
 * can be judged by how much of the play they really control. Nothing here is read by the bot: every method only
 * reads the bot's state and adds to counters (no random numbers drawn, no field of the brain written, never throws).
 * <p>
 * Kept per bot (in its BotBrain) and per kit (all bots of a kit added up, kept until /practicebot instrument reset or
 * a world change). Shown by /practicebot instrument, written as JSON by /practicebot instrument export.
 * <p>
 * Definitions:
 * <ul>
 * <li>tick: one BotBrain#tick. exit: the one path that ended it (every tick has exactly one; UNKNOWN would mean a
 * path was missed). engaged: target in follow range and the reaction delay over - the ticks where Learner runs;
 * the exits after that point add up to exactly the engaged ticks.</li>
 * <li>stance: active = engaged ticks with that stance current; block = ticks the stance switch in melee() ran;
 * intent = block ticks where the stance set the movement (every stance but MECH, and SPACE only while the swing is
 * not ready); kept = the final input of the tick is the stance's own; byMove = MoveLearner replaced it;
 * later = something after it changed it (crit jumps, jump reset, unstick, ...); opposite = the final forward input
 * points the other way.</li>
 * <li>realized: the tick after a stance intent, the bot's own horizontal velocity along the line to the target
 * (toward = +), compared with the intent's sign; ticks right after a hit taken (hurtTime &gt; 0: knockback) are
 * counted apart.</li>
 * </ul>
 */
public final class Instrument {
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

	static final int TICKS = 0, WITH_TARGET = 1, IN_RANGE = 2, ENGAGED = 3, TACTIC_DECLINED = 4, LEARN_DECISIONS = 5,
		LEARN_UPDATES = 6, MOVE_DECISIONS = 7, MOVE_WARMUP = 8, MOVE_NONE = 9, MOVE_PICK = 10, MOVE_TICKS = 11,
		MOVE_FWD_CHANGED = 12, MOVE_SIDE_CHANGED = 13, MOVE_AGAINST_STANCE = 14, MOVE_UPDATES = 15, REAL_AGREE = 16,
		REAL_OPPOSITE = 17, REAL_NEUTRAL = 18, REAL_HURT = 19, WATCH_CALLS = 20, WATCH_TICKS = 21, WATCH_MULTI = 22, N = 23;
	static final String[] NAMES = {"ticks", "with_target", "in_range", "engaged", "tactic_declined", "learn_decisions",
		"learn_updates", "move_decisions", "move_warmup", "move_none", "move_pick", "move_ticks", "move_forward_changed",
		"move_side_changed", "move_against_stance", "move_updates", "realized_agree", "realized_opposite",
		"realized_neutral", "realized_hurt", "watch_calls", "watch_ticks", "watch_multi"};

	static final int S_DECIDE = 0, S_ACTIVE = 1, S_BLOCK = 2, S_INTENT = 3, S_KEPT = 4, S_BY_MOVE = 5, S_LATER = 6,
		S_OPPOSITE = 7, SN = 8;
	static final String[] S_NAMES = {"decided", "active", "block", "intent", "kept", "by_move", "later", "opposite"};
	private static final int STANCES = Learner.Stance.values().length;

	final long[] c = new long[N];
	final long[][] st = new long[STANCES][SN];
	final long[] exits = new long[Exit.values().length];

	/** Every kit's totals (all bots of that kit). */
	private static final Map<String, Instrument> KITS = new TreeMap<>();

	// per bot: where its numbers are added up too
	private Instrument kit;
	private String kitKey;
	// this tick
	private Exit exit;
	private boolean intent, movedThisTick;
	private int intentStance, watchCalls;
	private float intentF, intentS;
	// the tick before: the intent to compare with what the bot really did
	private int pendingSign;
	private LivingEntity pendingTarget;

	// ------------------------------------------------------------------ recording (called from BotBrain)

	/** Start of BotBrain#tick. */
	void begin(Mannequin self, BotSettings s) {
		try {
			String k = s.kit == null ? "?" : s.kit;
			if (!k.equals(kitKey)) {
				kitKey = k;
				synchronized (KITS) {
					kit = KITS.computeIfAbsent(k, x -> new Instrument());
				}
			}
			exit = null;
			intent = false;
			movedThisTick = false;
			watchCalls = 0;
			add(TICKS);
			// what the last tick's stance intent did: the bot's own velocity along the line to the target
			if (pendingSign != 0 && pendingTarget != null && pendingTarget.isAlive() && pendingTarget.level() == self.level()) {
				if (self.hurtTime > 0) add(REAL_HURT);
				else {
					Vec3 to = pendingTarget.position().subtract(self.position());
					Vec3 flat = new Vec3(to.x, 0, to.z);
					if (flat.lengthSqr() > 1e-6) {
						Vec3 v = self.getDeltaMovement();
						double radial = (v.x * flat.x + v.z * flat.z) / Math.sqrt(flat.lengthSqr());
						int sign = radial > 0.02 ? 1 : radial < -0.02 ? -1 : 0;
						add(sign == 0 ? REAL_NEUTRAL : sign == pendingSign ? REAL_AGREE : REAL_OPPOSITE);
					}
				}
			}
			pendingSign = 0;
			pendingTarget = null;
		} catch (RuntimeException ignored) {
			// measurement must never stop a bot
		}
	}

	/** The path that ends this tick (the first one named wins). */
	void exit(Exit e) {
		if (exit == null) exit = e;
	}

	void add(int i) {
		c[i]++;
		if (kit != null) kit.c[i]++;
	}

	private void addStance(int a, int f) {
		st[a][f]++;
		if (kit != null) kit.st[a][f]++;
	}

	void learnDecision(Learner.Stance a) {
		add(LEARN_DECISIONS);
		addStance(a.ordinal(), S_DECIDE);
	}

	void stanceActive(Learner.Stance a) {
		addStance(a.ordinal(), S_ACTIVE);
	}

	/** The stance switch in melee() ran: the movement before and after it. */
	void stanceBlock(Learner.Stance a, boolean ready, float f0, float s0, float f1, float s1) {
		addStance(a.ordinal(), S_BLOCK);
		boolean sets = a != Learner.Stance.MECH && !(a == Learner.Stance.SPACE && ready);
		if (!sets) return;
		addStance(a.ordinal(), S_INTENT);
		intent = true;
		intentStance = a.ordinal();
		intentF = f1;
		intentS = s1;
	}

	/** A MoveLearner decision: confidence 0 (still watching), no pick this time (-1), or a pick. */
	void moveDecision(float confidence, int action) {
		add(MOVE_DECISIONS);
		add(confidence <= 0F ? MOVE_WARMUP : action < 0 ? MOVE_NONE : MOVE_PICK);
	}

	/** A tick MoveLearner set the movement: before and after. */
	void moveTick(float f0, float s0, float f1, float s1) {
		add(MOVE_TICKS);
		movedThisTick = true;
		if (Math.abs(f1 - f0) > 1e-3F) add(MOVE_FWD_CHANGED);
		if (Math.abs(s1 - s0) > 1e-3F) add(MOVE_SIDE_CHANGED);
		if (intent && sign(intentF) != 0 && sign(f1) != 0 && sign(f1) != sign(intentF)) add(MOVE_AGAINST_STANCE);
	}

	void watchCall() {
		add(WATCH_CALLS);
		watchCalls++;
	}

	/** End of BotBrain#tick: the final input of the tick (what vanilla movement uses) against the stance intent. */
	void end(Mannequin self, LivingEntity target) {
		try {
			Exit e = exit == null ? Exit.UNKNOWN : exit;
			exits[e.ordinal()]++;
			if (kit != null) kit.exits[e.ordinal()]++;
			if (watchCalls > 0) add(WATCH_TICKS);
			if (watchCalls > 1) add(WATCH_MULTI);
			if (intent) {
				boolean kept = Math.abs(self.zza - intentF) < 1e-3F && Math.abs(self.xxa - intentS) < 1e-3F;
				addStance(intentStance, kept ? S_KEPT : movedThisTick ? S_BY_MOVE : S_LATER);
				if (sign(intentF) != 0 && sign(self.zza) != 0 && sign(self.zza) != sign(intentF)) addStance(intentStance, S_OPPOSITE);
				pendingSign = sign(intentF);
				pendingTarget = target;
			}
		} catch (RuntimeException ignored) {
		}
	}

	private static int sign(float v) {
		return v > 0.05F ? 1 : v < -0.05F ? -1 : 0;
	}

	// ------------------------------------------------------------------ reading

	void reset() {
		java.util.Arrays.fill(c, 0);
		java.util.Arrays.fill(exits, 0);
		for (long[] r : st) java.util.Arrays.fill(r, 0);
	}

	/** All kit totals back to zero, in place: the bots keep adding to the same objects. */
	static void resetKits() {
		synchronized (KITS) {
			for (Instrument i : KITS.values()) i.reset();
		}
	}

	/** A new world: the kit totals start empty (its bots are new brains and look their kit up again). */
	static void clearKits() {
		synchronized (KITS) {
			KITS.clear();
		}
	}

	static Map<String, Instrument> kits() {
		synchronized (KITS) {
			return new TreeMap<>(KITS);
		}
	}

	/** Every tick has one exit, and the engaged exits add up to the engaged ticks. */
	boolean consistent() {
		long all = 0, eng = 0;
		for (Exit e : Exit.values()) {
			all += exits[e.ordinal()];
			if (e.engaged()) eng += exits[e.ordinal()];
		}
		return all == c[TICKS] && eng == c[ENGAGED] && exits[Exit.UNKNOWN.ordinal()] == 0;
	}

	private static String pct(long a, long b) {
		return b <= 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", 100.0 * a / b);
	}

	/** A few lines for the chat. */
	String summary() {
		StringBuilder b = new StringBuilder();
		long t = c[TICKS], eng = c[ENGAGED];
		b.append("틱 ").append(t).append(" · 타겟 ").append(c[WITH_TARGET]).append(" · 범위 안 ").append(c[IN_RANGE])
			.append(" · 교전 ").append(eng).append(consistent() ? "" : " · ⚠ 종료 경로 합계 불일치");
		b.append("\n   교전 틱 종료: ");
		appendTop(b, true, eng);
		b.append("\n   교전 전 종료(전체 대비): ");
		appendTop(b, false, t);
		b.append("\n   전술 사양(일반 근접으로 넘김) ").append(c[TACTIC_DECLINED]);
		for (Learner.Stance a : Learner.Stance.values()) {
			long[] r = st[a.ordinal()];
			if (r[S_DECIDE] == 0 && r[S_ACTIVE] == 0) continue;
			b.append("\n   ").append(a).append(": 결정 ").append(r[S_DECIDE]).append(" · 활성 ").append(r[S_ACTIVE])
				.append(" · 블록 ").append(r[S_BLOCK]).append(" (").append(pct(r[S_BLOCK], r[S_ACTIVE])).append(")")
				.append(" · 의도 ").append(r[S_INTENT]).append(" · 유지 ").append(r[S_KEPT]).append(" (").append(pct(r[S_KEPT], r[S_INTENT])).append(")")
				.append(" · 무브덮음 ").append(r[S_BY_MOVE]).append(" · 이후변경 ").append(r[S_LATER]).append(" · 반대 ").append(r[S_OPPOSITE]);
		}
		b.append("\n   MoveLearner: 결정 ").append(c[MOVE_DECISIONS]).append(" (워밍업 ").append(c[MOVE_WARMUP]).append(", 미선택 ")
			.append(c[MOVE_NONE]).append(", 선택 ").append(c[MOVE_PICK]).append(") · 덮은 틱 ").append(c[MOVE_TICKS])
			.append(" · 전진 변경 ").append(c[MOVE_FWD_CHANGED]).append(" · 스탠스와 반대 ").append(c[MOVE_AGAINST_STANCE])
			.append(" · 관측 틱 ").append(c[WATCH_TICKS]).append(" (중복 ").append(c[WATCH_MULTI]).append(")");
		b.append("\n   실제 반경 이동(다음 틱): 일치 ").append(c[REAL_AGREE]).append(" · 반대 ").append(c[REAL_OPPOSITE])
			.append(" · 중립 ").append(c[REAL_NEUTRAL]).append(" · 넉백 제외 ").append(c[REAL_HURT])
			.append(" · 학습 갱신 스탠스 ").append(c[LEARN_UPDATES]).append("/발놀림 ").append(c[MOVE_UPDATES]);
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
		for (int i = 0; i < N; i++) cs.addProperty(NAMES[i], c[i]);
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
			for (int f = 0; f < SN; f++) r.addProperty(S_NAMES[f], st[a.ordinal()][f]);
			ss.add(a.name(), r);
		}
		o.add("stances", ss);
		o.addProperty("consistent", consistent());
		return o;
	}
}
