package kr.hoyeon.practicekit.bot;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 2.8.3: evaluating what the learning is worth. Evaluation only runs with the learning frozen.
 * <ul>
 * <li>/practicebot eval model zero | snapshot &lt;file&gt; | restore: the tables the bots use - initial values (intent and
 * footwork Q 0, own decision counts 0, the human prior kept), the current tables of a model snapshot
 * (instrument/model-*.txt), or the world's own files again. An evaluation model is never saved over the world's.</li>
 * <li>2.8.4: /practicebot eval model zero-of &lt;file&gt;: a snapshot's tables with Q and own decision counts 0 - the Q = 0
 * control with exactly that snapshot's human prior and rhythm.</li>
 * <li>/practicebot eval run &lt;kit&gt; &lt;rounds&gt; &lt;learned|learned_rv|nolearn&gt; [seconds] [tag]: rounds of bot A (the policy;
 * learned_rv = learned with the resume check experiment, BotSettings.resumeCheck) against
 * bot B (the reference: same kit and level, learning off = the coded play) where the player stands, sides
 * alternating; a round ends when one dies or after the time limit. Per round: winner, length, both sides' H, A's
 * intent decisions and executed ticks per intent, footwork decisions and picks; written to
 * instrument/eval-&lt;time&gt;-&lt;tag&gt;.jsonl with the model hash and source, then a summary.</li>
 * <li>/practicebot eval stop (every run)</li>
 * <li>2.8.5: eval model zero-q-of &lt;file&gt; (only the Q 0: own decision counts, prior, rhythm stay - the pure Q control);
 * policy learned_rv5 (the resume check only after suspensions of 5+ ticks; learned_rv checks from 1 tick); the two
 * bots of a round target each other by unique names (Ev&lt;run&gt;A&lt;round&gt; / ...B...) and never fall back to another
 * target; several runs at once in arenas apart; freeze off is refused while any run goes. The arena reset puts back
 * block states only: block entity contents (chests...) and anything outside the box are not reset.</li>
 * </ul>
 * The three policies to compare: nolearn; zero + learned; a trained snapshot + learned. 2.8.4: before every round
 * the arena (the blocks within 24 blocks of the start point, 3 below to 12 above) is put back as it was when the run
 * started, and items, projectiles, crystals, TNT, minecarts... in it are removed (counted per round).
 */
public final class EvalRunner {
	private EvalRunner() {
	}

	/** 2.8.5: several runs may go at once (separate arenas); each pair fights only by name. */
	private static final List<Run> RUNS = new ArrayList<>();
	private static final int WALL_RECOVERY_TRIGGER_TICKS = 5, WALL_RECOVERY_COOLDOWN_TICKS = 20;
	private static final int WALL_RECOVERY_MAX_ATTEMPTS = 3, WALL_RECOVERY_MAX_CANDIDATES = 16;
	private static final class WallCandidateDiagnostics {
		final JsonArray candidates = new JsonArray();
		final Map<net.minecraft.core.BlockPos, JsonObject> byPosition = new HashMap<>();
		int enumerated, oppositeHalfFiltered, sideFilterPassed, checked;
		int rejectedOriginHalfOrBounds, rejectedArenaBounds, rejectedChunkUnloaded, rejectedNotStandable, rejectedCollision;
		int safeObserved;
		int columnScanChecked, columnScanFound;
	}
	/** Evaluation bots carry this: they never fall back to another target (BotTargets). */
	public static final String TAG = "practicekit.eval_bot";
	/** 2.8.6: trainer bots carry this one: they too never fall back to another target. */
	public static final String TRAIN_TAG = "practicekit.train_bot";
	private static int nextId;

	/** Whether any evaluation runs (the learning stays frozen and the model stays as it is meanwhile). */
	public static boolean running() {
		return !RUNS.isEmpty();
	}

	private static final class Run {
		private static final class RecoveryState {
			int overlapTicks;
			Vec3 lastClear;
			long nextAttemptTick;
			boolean exhaustedLogged;
		}
		final RecoveryState recoveryA = new RecoveryState(), recoveryB = new RecoveryState();
		int recoveryAttempts, recoveryAttemptsA, recoveryAttemptsB, recoverySuccesses, recoveryFailures;
		double recoveryDistance;
		int id;
		int resumeMinGap;
		MinecraftServer server;
		ServerLevel level;
		Vec3 center;
		String kit, policy, tag, model, source;
		int level900 = 900, rounds, round, timeoutTicks, wait;
		Mannequin a, b;
		long start;
		// 2.8.4: the arena as it was at the start
		net.minecraft.core.BlockPos min;
		net.minecraft.world.level.block.state.BlockState[] arena;
		int sx, sy, sz, restoredBlocks, removedEntities;
		// 2.8.6: per round, the wall clock, and progress (health of either, or A's executed intent ticks)
		long wallStart, lastProgress, longestStall;
		boolean stallLogged; // 2.8.7: the round's first 60 s stall written as an event
		JsonObject stallFirst;
		// 2.8.8: the three kinds of progress apart - either health, A's executed intent ticks, movement (either bot 0.5
		// blocks from where it was, or their distance 0.5 different) - with the counters at the last health change and
		// at the last combined progress, so a stall reports what happened during it only
		long lastHp, lastExec, lastMove, longestHp, longestExec, longestMove;
		long farTicks, farRun, longestFar; // 2.8.9: ticks with the bots more than 32 blocks apart
		boolean hpLogged, moveLogged;
		JsonObject hpStallFirst, moveStallFirst;
		Vec3 refA, refB;
		double refDist;
		long[][] nsAtHp = new long[2][], exAtHp = new long[2][], nsAtProg = new long[2][], exAtProg = new long[2][], nsAtMove = new long[2][], exAtMove = new long[2][];
		float pa = -1, pb = -1;
		long pe = -1;
		Path file;
		int winsA, winsB, draws, stalled;
		double hpDiffSum, lengthSum;
		final long[] intentDecided = new long[Learner.ACTIONS];
		final long[] picks = new long[MoveLearner.ACTIONS];
		long footDecisions, footCoded;
		final long[][] rv = new long[4][3];
	}

	/** 2.8.13: whether experiment bots spawned from now on use the steering intents. Off at every game start. */
	private static volatile boolean directIntent;
	/**
	 * 2.8.15: what the experiment bots get on top of their level: BotSettings' dive numbers and a factor on the aim wobble.
	 * DIVE[0] is for the bots that learn (eval A, every trainer bot), DIVE[1] for the opponent of an eval. null: nothing.
	 */
	private record Dive(float out, int lead, float risk, int hold, boolean adapt, float wobble, int delay) {
		void apply(BotSettings s) {
			s.dive = out;
			s.diveLead = lead;
			s.diveRisk = risk;
			s.diveWait = hold;
			s.diveAdapt = adapt;
			s.aimError *= wobble;
			s.hitDelay = delay;
		}

		@Override
		public String toString() {
			return String.format(java.util.Locale.ROOT, "out %.1f lead %d risk %.2f%s wait %d wobble %.2f delay %d", out, lead, risk, adapt ? " adaptive" : "", hold, wobble, delay);
		}
	}

	private static final Dive[] DIVE = new Dive[2];

	/** 2.8.16: the same for BotSettings.retreatMax, diveFloor and ways (/practicebot eval ways). null: nothing. */
	private record Ways(float retreat, float floor, int mode) {
		@Override
		public String toString() {
			return String.format(java.util.Locale.ROOT, "retreat %.1f floor %.1f mode %d", retreat, floor, mode);
		}
	}

	private static final Ways[] WAYS = new Ways[2];

	private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> waysCommand(String name, int side) {
		return Commands.literal(name).then(Commands.literal("off").executes(ctx -> {
			if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
			WAYS[side] = null;
			return say(ctx, "키트별 방식 " + (side == 0 ? "A" : "B") + ": 꺼짐");
		})).then(Commands.argument("retreat", IntegerArgumentType.integer(0, 640)).then(Commands.argument("floor", IntegerArgumentType.integer(0, 30))
			.then(Commands.argument("mode", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 5)).executes(ctx -> {
				if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
				WAYS[side] = new Ways(IntegerArgumentType.getInteger(ctx, "retreat") / 10F, IntegerArgumentType.getInteger(ctx, "floor") / 10F,
					com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "mode"));
				return say(ctx, "키트별 방식 " + (side == 0 ? "A" : "B") + ": " + WAYS[side]);
			}))));
	}

	private static int dive(CommandContext<CommandSourceStack> ctx, int side, boolean adapt) {
		if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
		DIVE[side] = new Dive(IntegerArgumentType.getInteger(ctx, "out") / 10F, IntegerArgumentType.getInteger(ctx, "lead"),
			IntegerArgumentType.getInteger(ctx, "risk") / 100F, IntegerArgumentType.getInteger(ctx, "wait"), adapt, IntegerArgumentType.getInteger(ctx, "wobble") / 100F, 0);
		return say(ctx, "파고들기 " + (side == 0 ? "A" : "B") + ": " + DIVE[side]);
	}

	private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> diveCommand(String name, int side) {
		return Commands.literal(name).then(Commands.literal("off").executes(ctx -> {
			if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
			DIVE[side] = null;
			return say(ctx, "파고들기 " + (side == 0 ? "A" : "B") + ": 꺼짐");
		})).then(Commands.literal("delay").then(Commands.argument("ticks", IntegerArgumentType.integer(0, 20)).executes(ctx -> {
			if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
			DIVE[side] = new Dive(0F, 0, 0F, 0, false, 1F, IntegerArgumentType.getInteger(ctx, "ticks"));
			return say(ctx, "파고들기 " + (side == 0 ? "A" : "B") + ": " + DIVE[side]);
		}))).then(Commands.argument("out", IntegerArgumentType.integer(0, 40)).then(Commands.argument("lead", IntegerArgumentType.integer(0, 20))
			.then(Commands.argument("risk", IntegerArgumentType.integer(0, 100)).then(Commands.argument("wait", IntegerArgumentType.integer(0, 10))
				.then(Commands.argument("wobble", IntegerArgumentType.integer(0, 400)).executes(ctx -> dive(ctx, side, false))
					.then(Commands.literal("adapt").executes(ctx -> dive(ctx, side, true))))))));
	}

	private static int direct(CommandContext<CommandSourceStack> ctx, boolean on) {
		if (trainer != null || running()) {
			ctx.getSource().sendFailure(Component.literal("학습이나 평가 중에는 바꿀 수 없습니다."));
			return 0;
		}
		directIntent = on;
		return say(ctx, "실험 봇의 의도 직접 조종: " + (on ? "켜짐" : "꺼짐"));
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("eval")
			.then(Commands.literal("direct")
				.executes(ctx -> say(ctx, "실험 봇의 의도 직접 조종: " + (directIntent ? "켜짐" : "꺼짐")))
				.then(Commands.literal("on").executes(ctx -> direct(ctx, true)))
				.then(Commands.literal("off").executes(ctx -> direct(ctx, false))))
			.then(Commands.literal("spacing").then(Commands.literal("off").executes(ctx -> spacing(ctx, null)))
				.then(Commands.literal("on").then(Commands.argument("tag", StringArgumentType.word()).executes(ctx -> spacing(ctx, StringArgumentType.getString(ctx, "tag"))))))
			.then(diveCommand("dive", 0)).then(diveCommand("diveb", 1)).then(waysCommand("ways", 0)).then(waysCommand("waysb", 1))
			.then(Commands.literal("model")
				.executes(ctx -> say(ctx, "평가 모델: " + (Learner.evalModel ? Learner.evalSource : "월드 저장 모델") + " · 학습 고정 "
					+ (Learner.frozen ? "켜짐" : "꺼짐") + " · 모델 " + InstrumentCommands.modelHash().substring(0, 12)))
				.then(Commands.literal("zero").executes(ctx -> model(ctx, "zero", null)))
				.then(Commands.literal("restore").executes(ctx -> model(ctx, "restore", null)))
				.then(Commands.literal("snapshot").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "snapshot", StringArgumentType.getString(ctx, "file")))))
				.then(Commands.literal("zero-of").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "zero-of", StringArgumentType.getString(ctx, "file")))))
				.then(Commands.literal("zero-q-of").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "zero-q-of", StringArgumentType.getString(ctx, "file")))))
				.then(Commands.literal("zero-q-intent-of").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "zero-q-intent-of", StringArgumentType.getString(ctx, "file")))))
				.then(Commands.literal("zero-q-foot-of").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "zero-q-foot-of", StringArgumentType.getString(ctx, "file"))))))
			.then(Commands.literal("run").then(Commands.argument("kit", StringArgumentType.word())
				.then(Commands.argument("rounds", IntegerArgumentType.integer(1, 1000))
					.then(Commands.argument("policy", StringArgumentType.word())
						.executes(ctx -> start(ctx, 90, ""))
						.then(Commands.argument("seconds", IntegerArgumentType.integer(10, 600))
							.executes(ctx -> start(ctx, IntegerArgumentType.getInteger(ctx, "seconds"), ""))
							.then(Commands.argument("tag", StringArgumentType.word())
								.executes(ctx -> start(ctx, IntegerArgumentType.getInteger(ctx, "seconds"), StringArgumentType.getString(ctx, "tag")))))))))
			.then(Commands.literal("train")
				.then(Commands.literal("stop").executes(ctx -> {
					if (trainer == null) return say(ctx, "진행 중인 학습이 없습니다.");
					trainerEnd(trainer, "중지");
					return 1;
				}))
				.then(Commands.argument("kit", StringArgumentType.word())
					.then(Commands.argument("pairs", IntegerArgumentType.integer(1, 8))
						.then(Commands.argument("minutes", IntegerArgumentType.integer(1, 600))
							.then(Commands.argument("checkpoint", IntegerArgumentType.integer(1, 120))
								.then(Commands.argument("tag", StringArgumentType.word()).executes(EvalRunner::train)))))))
			.then(Commands.literal("tactics").then(Commands.argument("kit", StringArgumentType.word())
				.then(Commands.argument("pairs", IntegerArgumentType.integer(1, 8))
					.then(Commands.argument("minutes", IntegerArgumentType.integer(1, 600))
						.then(Commands.argument("checkpoint", IntegerArgumentType.integer(1, 120))
							.then(Commands.argument("tag", StringArgumentType.word()).executes(EvalRunner::tactics)))))))
			.then(Commands.literal("stop").executes(ctx -> {
				if (RUNS.isEmpty()) return say(ctx, "진행 중인 평가가 없습니다.");
				for (Run r : new ArrayList<>(RUNS)) finish(r, "중지");
				return 1;
			}));
	}

	private static int say(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	private static Path dir(MinecraftServer server) throws IOException {
		Path p = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("instrument");
		Files.createDirectories(p);
		return p;
	}

	private static int model(CommandContext<CommandSourceStack> ctx, String what, String file) {
		if (running()) {
			ctx.getSource().sendFailure(Component.literal("평가가 진행 중입니다 (/practicebot eval stop)."));
			return 0;
		}
		MinecraftServer server = ctx.getSource().getServer();
		if (what.equals("restore")) {
			Learner.evalRestore(server);
			return say(ctx, "월드 저장 모델로 돌아왔습니다. 모델 " + InstrumentCommands.modelHash().substring(0, 12) + " (학습 고정은 그대로: "
				+ (Learner.frozen ? "켜짐" : "꺼짐") + ")");
		}
		if (!Learner.frozen) {
			ctx.getSource().sendFailure(Component.literal("평가 모델은 학습 고정 중에만 씁니다: /practicebot instrument freeze on"));
			return 0;
		}
		if (what.equals("zero")) {
			Learner.evalZero();
		} else {
			try {
				Path base = dir(server).toAbsolutePath().normalize();
				Path f = base.resolve(file).normalize();
				if (!f.startsWith(base) || !Files.isRegularFile(f)) {
					ctx.getSource().sendFailure(Component.literal("스냅샷 파일이 없습니다: practicekit/instrument/" + file));
					return 0;
				}
				Learner.evalLoad(Files.readAllLines(f, StandardCharsets.UTF_8), "snapshot " + file);
				if (what.equals("zero-of")) Learner.evalZero("zero-of " + file);
				if (what.equals("zero-q-of")) Learner.evalZeroQ("zero-q-of " + file);
				if (what.equals("zero-q-intent-of")) Learner.evalZeroIntentQ("zero-q-intent-of " + file);
				if (what.equals("zero-q-foot-of")) Learner.evalZeroFootQ("zero-q-foot-of " + file);
			} catch (IOException | RuntimeException e) {
				ctx.getSource().sendFailure(Component.literal("스냅샷을 읽지 못했습니다: " + e.getMessage()));
				return 0;
			}
		}
		return say(ctx, "평가 모델: " + Learner.evalSource + " · 모델 " + InstrumentCommands.modelHash().substring(0, 12)
			+ " (월드 파일에는 저장되지 않습니다. 끝나면 /practicebot eval model restore)");
	}

	private static int start(CommandContext<CommandSourceStack> ctx, int seconds, String tag) {
		CommandSourceStack src = ctx.getSource();
		if (!Learner.frozen) {
			src.sendFailure(Component.literal("평가는 학습 고정 중에만 합니다: /practicebot instrument freeze on"));
			return 0;
		}
		String kit = StringArgumentType.getString(ctx, "kit").toLowerCase(Locale.ROOT);
		String policy = StringArgumentType.getString(ctx, "policy").toLowerCase(Locale.ROOT);
		if (!Kits.exists(kit)) {
			src.sendFailure(Component.literal("기본 키트만 평가합니다: " + kit));
			return 0;
		}
		if (!policy.equals("learned") && !policy.equals("learned_rv") && !policy.equals("learned_rv5") && !policy.equals("nolearn")) {
			src.sendFailure(Component.literal("정책은 learned, learned_rv, learned_rv5 또는 nolearn"));
			return 0;
		}
		Run r = new Run();
		r.id = ++nextId;
		r.resumeMinGap = policy.equals("learned_rv") ? 1 : policy.equals("learned_rv5") ? 5 : 0;
		r.server = src.getServer();
		r.level = src.getLevel();
		r.center = src.getPosition();
		r.kit = kit;
		r.policy = policy;
		r.rounds = IntegerArgumentType.getInteger(ctx, "rounds");
		r.timeoutTicks = seconds * 20;
		r.tag = tag.replaceAll("[^A-Za-z0-9_.-]", "");
		r.model = InstrumentCommands.modelHash();
		r.source = Learner.evalModel ? Learner.evalSource : "world";
		try {
			String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			r.file = dir(r.server).resolve("eval-" + stamp + (r.tag.isEmpty() ? "" : "-" + r.tag) + ".jsonl");
		} catch (IOException e) {
			src.sendFailure(Component.literal(e.toString()));
			return 0;
		}
		for (Run o : RUNS) {
			if (o.level == r.level && o.center.distanceTo(r.center) < 2 * ARENA_R + 16) {
				src.sendFailure(Component.literal("다른 평가의 경기장과 너무 가깝습니다 (" + (int) o.center.distanceTo(r.center) + "칸)."));
				return 0;
			}
		}
		captureArena(r);
		RUNS.add(r);
		r.wait = 20;
		return say(ctx, "평가 #" + r.id + " 시작: " + kit + " " + r.rounds + "판, 정책 " + policy + " (상대: 학습 끔), 판당 최대 " + seconds + "초, 모델 "
			+ r.model.substring(0, 12) + " (" + r.source + ")");
	}

	private static Mannequin spawn(Run r, String name, String opponent, boolean learn, Vec3 pos, float yaw) {
		Mannequin m = spawnBot(r.level, r.kit, r.level900, name, opponent, learn, pos, yaw, "eval " + (learn ? r.policy : "nolearn"), TAG);
		// 2.8.15, measurement only: distances, aim and hits of both bots (not for the mace, whose tactics read the same field)
		if (spacing && m != null && !r.kit.contains("mace")) ((PracticeBotHolder) m).practicekit$getBrain().clock.trial = new TacticTrial(r.tag, r.tag + "/" + r.round + (learn ? "/A" : "/B"));
		return m;
	}

	/** 2.8.15: whether eval bots write their distances, aim and hits (TacticTrial's lines) to instrument/tactics-&lt;tag&gt;.txt. */
	private static boolean spacing;

	private static int spacing(CommandContext<CommandSourceStack> ctx, String tag) {
		if (trainer != null || running()) return say(ctx, "진행 중인 학습이나 평가가 끝난 뒤에 바꿀 수 있습니다.");
		TacticTrial.close();
		spacing = false;
		if (tag == null) return say(ctx, "평가의 거리·조준 기록: 꺼짐");
		try {
			TacticTrial.open(dir(ctx.getSource().getServer()).resolve("tactics-" + tag + ".txt"));
		} catch (IOException e) {
			return say(ctx, "기록 파일을 만들지 못했습니다: " + e.getMessage());
		}
		spacing = true;
		return say(ctx, "평가의 거리·조준 기록: tactics-" + tag + ".txt");
	}

	private static Mannequin spawnBot(ServerLevel level, String kit, int lv, String name, String opponent, boolean learn, Vec3 pos, float yaw, String label,
		String tag) {
		//#if MC >= 26.2
		Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		//#else
		//$$ Mannequin bot = EntityType.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		//#endif
		if (bot == null) return null;
		bot.snapTo(pos.x, pos.y, pos.z, yaw, 0F);
		bot.setYHeadRot(yaw);
		bot.setYBodyRot(yaw);
		BotSettings settings = BotSettings.forLevel(lv);
		Kits.apply(level, bot, settings, kit);
		// 2.8.9: experiment bots (eval A and B, every trainer bot) start with a Player Tracker, so a target beyond
		// followRange is chased, not gathered for (Farming). Checked: a full backpack would drop it.
		if (!Farming.hasTracker(settings.inventory, bot)) BotInventory.add(settings.inventory, new net.minecraft.world.item.ItemStack(kr.hoyeon.practicekit.item.ModItems.PLAYER_TRACKER));
		bot.addTag(Farming.hasTracker(settings.inventory, bot) ? TRACKER_OK : TRACKER_MISSING);
		settings.learn = learn;
		settings.directIntent = directIntent; // 2.8.12: off unless /practicebot eval direct on
		settings.dive = 0F; // 2.8.15: experiment bots get it only from /practicebot eval dive, so earlier results stay comparable
		settings.diveAdapt = false;
		Dive extra = DIVE[learn ? 0 : 1];
		if (extra != null) extra.apply(settings);
		Ways ways = WAYS[learn ? 0 : 1]; // 2.8.16: off for experiment bots as well unless asked for
		settings.retreatMax = ways == null ? 0F : ways.retreat;
		settings.diveFloor = ways == null ? 0F : ways.floor;
		settings.ways = ways == null ? 0 : ways.mode;
		settings.targetMode = opponent; // 2.8.5: the other bot of this round by its name, nobody else
		bot.addTag(tag);
		settings.name = name;
		((PracticeBotHolder) bot).practicekit$setSettings(settings);
		bot.setCustomName(Component.literal(name + " [" + label + "]"));
		bot.setCustomNameVisible(true);
		return level.addFreshEntity(bot) ? bot : null;
	}

	static final String TRACKER_OK = "practicekit.tracker_preloaded", TRACKER_MISSING = "practicekit.tracker_missing";

	private static Boolean trackerPreloaded(Mannequin m) {
		//#if MC >= 26.1
		return m == null ? null : m.entityTags().contains(TRACKER_OK);
		//#else
		//$$ return m == null ? null : m.getTags().contains(TRACKER_OK);
		//#endif
	}

	private static void clearBots(Run r) {
		for (Mannequin m : new Mannequin[]{r.a, r.b}) if (m != null && !m.isRemoved()) m.discard();
		r.a = r.b = null;
	}

	private static void resetRecovery(Run r) {
		for (Run.RecoveryState state : new Run.RecoveryState[]{r.recoveryA, r.recoveryB}) {
			state.overlapTicks = 0;
			state.lastClear = null;
			state.nextAttemptTick = 0;
			state.exhaustedLogged = false;
		}
		r.recoveryAttempts = r.recoveryAttemptsA = r.recoveryAttemptsB = 0;
		r.recoverySuccesses = r.recoveryFailures = 0;
		r.recoveryDistance = 0;
	}

	/** Evaluation-run-only wall recovery. Trainer and regular PracticeBot paths never call this. */
	private static void wallRecovery(Run r, Mannequin bot, Run.RecoveryState state, String side, long now) {
		//#if MC >= 26.1
		if (bot == null || bot.isRemoved() || !bot.entityTags().contains(TAG)) return;
		//#else
		//$$ if (bot == null || bot.isRemoved() || !bot.getTags().contains(TAG)) return;
		//#endif
		String overlap = Instrument.insideBlock(bot);
		if (overlap == null) {
			state.overlapTicks = 0;
			state.lastClear = bot.position();
			return;
		}
		state.overlapTicks++;
		if (state.overlapTicks < WALL_RECOVERY_TRIGGER_TICKS || now < state.nextAttemptTick) return;
		if (r.recoveryAttempts >= WALL_RECOVERY_MAX_ATTEMPTS) {
			if (!state.exhaustedLogged) {
				state.exhaustedLogged = true;
				wallRecoveryEvent(r, bot, side, now, "recovery_limit", overlap, null, 0, 0, bot.position(), bot.getDeltaMovement(), bot.fallDistance);
			}
			return;
		}

		r.recoveryAttempts++;
		if (side.equals("a")) r.recoveryAttemptsA++;
		else r.recoveryAttemptsB++;
		state.nextAttemptTick = now + WALL_RECOVERY_COOLDOWN_TICKS;
		int originSide = sideOf(r, state.lastClear);
		if (originSide == 0) {
			r.recoveryFailures++;
			wallRecoveryAttemptEvent(r, bot, side, now, "unknown_last_clear_side", overlap, null, 0, 0, bot.position(), bot.getDeltaMovement(), bot.fallDistance,
				r.recoveryAttempts, null);
			return;
		}

		List<net.minecraft.core.BlockPos> candidates = new ArrayList<>();
		WallCandidateDiagnostics diagnostics = new WallCandidateDiagnostics();
		net.minecraft.core.BlockPos feet = bot.blockPosition();
		for (net.minecraft.core.BlockPos p : net.minecraft.core.BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 1, 2))) {
			diagnostics.enumerated++;
			JsonObject candidateDiagnostic = new JsonObject();
			candidateDiagnostic.add("block", blockPosJson(p));
			candidateDiagnostic.addProperty("result", "not_checked");
			diagnostics.candidates.add(candidateDiagnostic);
			if (sideOf(r, Vec3.atBottomCenterOf(p)) == originSide) {
				diagnostics.sideFilterPassed++;
				diagnostics.byPosition.put(p.immutable(), candidateDiagnostic);
				candidates.add(p.immutable());
			} else {
				diagnostics.oppositeHalfFiltered++;
				candidateDiagnostic.addProperty("result", "opposite_last_clear_half");
			}
		}
		candidates.sort(java.util.Comparator.comparingDouble(p -> Vec3.atBottomCenterOf(p).distanceToSqr(state.lastClear)));

		int checked = 0;
		Vec3 from = bot.position(), velocityBefore = bot.getDeltaMovement(), destination = null;
		double fallBefore = bot.fallDistance;
		for (net.minecraft.core.BlockPos p : candidates) {
			if (checked >= WALL_RECOVERY_MAX_CANDIDATES) break;
			Vec3 to = Vec3.atBottomCenterOf(p);
			AABB box = bot.getBoundingBox().move(to.subtract(from));
			checked++;
			diagnostics.checked++;
			JsonObject candidateDiagnostic = diagnostics.byPosition.get(p);
			candidateDiagnostic.addProperty("scan_order", checked);
			double midX = r.min.getX() + r.sx / 2.0;
			boolean onOriginSide = originSide < 0 ? box.maxX <= midX : box.minX >= midX;
			if (!onOriginSide) {
				diagnostics.rejectedOriginHalfOrBounds++;
				candidateDiagnostic.addProperty("result", "origin_half_or_bounds");
				continue;
			}
			boolean withinArena = insideArena(r, box);
			if (!withinArena) {
				diagnostics.rejectedArenaBounds++;
				candidateDiagnostic.addProperty("result", "arena_bounds");
				continue;
			}
			boolean chunksLoaded = boxChunksLoaded(r.level, box);
			if (!chunksLoaded) {
				diagnostics.rejectedChunkUnloaded++;
				candidateDiagnostic.addProperty("result", "chunk_unloaded");
				continue;
			}
			boolean standable = kr.hoyeon.practicekit.bot.nav.Nav.standable(r.level, p);
			if (!standable) {
				diagnostics.rejectedNotStandable++;
				candidateDiagnostic.addProperty("result", "not_standable");
				continue;
			}
			boolean noCollision = r.level.noCollision(bot, box);
			if (!noCollision) {
				diagnostics.rejectedCollision++;
				candidateDiagnostic.addProperty("result", "collision");
				continue;
			}
			diagnostics.safeObserved++;
			candidateDiagnostic.addProperty("result", "safe");
			candidateDiagnostic.add("destination", posJson(to));
			destination = to;
			break;
		}
		if (destination == null) {
			// 2.8.10: a bot wedged in the arena's barrier wall well above the floor (mace launches) has no standable block
			// within the 5x3x5 box around its feet. Scan the same 5x5 columns downward to the arena floor, nearest column to
			// the last clear position first, and take the first standable, collision-free spot on the origin half.
			destination = columnScan(r, bot, feet, from, originSide, state.lastClear, diagnostics);
			checked += diagnostics.columnScanChecked; // counted whether or not the scan found a spot (GPT review)
		}
		if (destination == null) {
			r.recoveryFailures++;
			wallRecoveryAttemptEvent(r, bot, side, now, "no_safe_candidate", overlap, null, checked, 0, from, velocityBefore, fallBefore,
				r.recoveryAttempts, diagnostics);
			return;
		}

		bot.teleportTo(destination.x, destination.y, destination.z);
		bot.setDeltaMovement(Vec3.ZERO);
		bot.resetFallDistance();
		Instrument.Bot recoveryRecord = record(bot);
		if (recoveryRecord != null) recoveryRecord.ins.evalWallRecovered(bot);
		double moved = from.distanceTo(destination);
		String after = Instrument.insideBlock(bot);
		if (after != null || !r.level.noCollision(bot)) {
			r.recoveryFailures++;
			wallRecoveryAttemptEvent(r, bot, side, now, "post_move_collision", overlap, destination, checked, moved, from, velocityBefore, fallBefore,
				r.recoveryAttempts, diagnostics);
			return;
		}
		state.overlapTicks = 0;
		r.recoverySuccesses++;
		r.recoveryDistance += moved;
		wallRecoveryAttemptEvent(r, bot, side, now, "success", overlap, destination, checked, moved, from, velocityBefore, fallBefore,
			r.recoveryAttempts, diagnostics);
	}

	private static final int WALL_RECOVERY_MAX_COLUMN_CHECKS = 400;

	/** Eval-only (2.8.10): downward scan of the 5x5 columns around the feet; same safety checks as the box candidates. */
	private static Vec3 columnScan(Run r, Mannequin bot, net.minecraft.core.BlockPos feet, Vec3 from, int originSide, Vec3 lastClear,
		WallCandidateDiagnostics diagnostics) {
		if (r.min == null || lastClear == null) return null;
		List<int[]> columns = new ArrayList<>();
		for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) columns.add(new int[]{dx, dz});
		columns.sort(java.util.Comparator.comparingDouble(c -> {
			double x = feet.getX() + c[0] + 0.5 - lastClear.x, z = feet.getZ() + c[1] + 0.5 - lastClear.z;
			return x * x + z * z;
		}));
		double midX = r.min.getX() + r.sx / 2.0;
		int floorY = r.min.getY();
		for (int[] c : columns) {
			for (int y = feet.getY() - 2; y >= floorY; y--) {
				if (diagnostics.columnScanChecked >= WALL_RECOVERY_MAX_COLUMN_CHECKS) return null;
				net.minecraft.core.BlockPos p = new net.minecraft.core.BlockPos(feet.getX() + c[0], y, feet.getZ() + c[1]);
				Vec3 to = Vec3.atBottomCenterOf(p);
				if (sideOf(r, to) != originSide) break;
				diagnostics.columnScanChecked++;
				AABB box = bot.getBoundingBox().move(to.subtract(from));
				boolean onOriginSide = originSide < 0 ? box.maxX <= midX : box.minX >= midX;
				if (!onOriginSide || !insideArena(r, box) || !boxChunksLoaded(r.level, box)) continue;
				if (!kr.hoyeon.practicekit.bot.nav.Nav.standable(r.level, p) || !r.level.noCollision(bot, box)) continue;
				diagnostics.columnScanFound++;
				diagnostics.safeObserved++;
				return to;
			}
		}
		return null;
	}

	private static int sideOf(Run r, Vec3 pos) {
		if (pos == null || r.min == null) return 0;
		double midX = r.min.getX() + r.sx / 2.0;
		if (Math.abs(pos.x - midX) < 0.25) return 0;
		return pos.x < midX ? -1 : 1;
	}

	private static boolean insideArena(Run r, AABB box) {
		return r.min != null && box.minX >= r.min.getX() && box.maxX <= r.min.getX() + r.sx
			&& box.minY >= r.min.getY() && box.maxY <= r.min.getY() + r.sy
			&& box.minZ >= r.min.getZ() && box.maxZ <= r.min.getZ() + r.sz;
	}

	private static boolean boxChunksLoaded(ServerLevel level, AABB box) {
		int minX = net.minecraft.util.Mth.floor(box.minX), minY = net.minecraft.util.Mth.floor(box.minY), minZ = net.minecraft.util.Mth.floor(box.minZ);
		int maxX = net.minecraft.util.Mth.floor(box.maxX - 1.0e-6), maxY = net.minecraft.util.Mth.floor(box.maxY - 1.0e-6), maxZ = net.minecraft.util.Mth.floor(box.maxZ - 1.0e-6);
		for (int x = minX; x <= maxX; x++) for (int y = minY; y <= maxY; y++) for (int z = minZ; z <= maxZ; z++) {
			if (!level.hasChunkAt(new net.minecraft.core.BlockPos(x, y, z))) return false;
		}
		return true;
	}

	private static void wallRecoveryEvent(Run r, Mannequin bot, String side, long now, String result, String overlap,
		Vec3 destination, int candidatesChecked, double distance, Vec3 posBefore, Vec3 velocityBefore, double fallBefore) {
		wallRecoveryEvent(r, bot, side, now, result, overlap, destination, candidatesChecked, distance, posBefore, velocityBefore, fallBefore, 0, null);
	}

	private static void wallRecoveryAttemptEvent(Run r, Mannequin bot, String side, long now, String result, String overlap,
		Vec3 destination, int candidatesChecked, double distance, Vec3 posBefore, Vec3 velocityBefore, double fallBefore,
		int attemptNumber, WallCandidateDiagnostics diagnostics) {
		wallRecoveryEvent(r, bot, side, now, result, overlap, destination, candidatesChecked, distance, posBefore, velocityBefore, fallBefore,
			attemptNumber, diagnostics);
	}

	private static void wallRecoveryEvent(Run r, Mannequin bot, String side, long now, String result, String overlap,
		Vec3 destination, int candidatesChecked, double distance, Vec3 posBefore, Vec3 velocityBefore, double fallBefore,
		int attemptNumber, WallCandidateDiagnostics diagnostics) {
		JsonObject ev = new JsonObject();
		ev.addProperty("event", "eval_wall_recovery");
		ev.addProperty("run", r.id);
		ev.addProperty("round", r.round + 1);
		ev.addProperty("game_tick", now);
		ev.addProperty("bot", side);
		ev.addProperty("result", result);
		ev.addProperty("overlap_block", overlap);
		ev.addProperty("overlap_ticks", (side.equals("a") ? r.recoveryA : r.recoveryB).overlapTicks);
		ev.add("pos_before", posJson(posBefore));
		ev.add("pos_after", posJson(bot.position()));
		ev.add("last_clear_pos", posJson((side.equals("a") ? r.recoveryA : r.recoveryB).lastClear));
		ev.add("destination", posJson(destination));
		ev.addProperty("velocity_before", String.format(Locale.ROOT, "%.3f %.3f %.3f", velocityBefore.x, velocityBefore.y, velocityBefore.z));
		ev.addProperty("velocity_after", String.format(Locale.ROOT, "%.3f %.3f %.3f", bot.getDeltaMovement().x, bot.getDeltaMovement().y, bot.getDeltaMovement().z));
		ev.addProperty("fall_distance_before", fallBefore);
		ev.addProperty("fall_distance_after", bot.fallDistance);
		ev.addProperty("candidates_checked", candidatesChecked);
		ev.addProperty("distance", distance);
		if (attemptNumber > 0) {
			int currentSide = sideOf(r, posBefore);
			int lastClearSide = sideOf(r, (side.equals("a") ? r.recoveryA : r.recoveryB).lastClear);
			ev.addProperty("attempt_number", attemptNumber);
			ev.addProperty("bot_side", side);
			ev.addProperty("current_side", sideName(currentSide));
			ev.addProperty("last_clear_side", sideName(lastClearSide));
			ev.add("current_pos", posJson(posBefore));
			ev.add("last_clear_pos", posJson((side.equals("a") ? r.recoveryA : r.recoveryB).lastClear));
			ev.add("selected_destination", posJson(destination));
			if (diagnostics == null) diagnostics = new WallCandidateDiagnostics();
			ev.addProperty("candidates_enumerated", diagnostics.enumerated);
			ev.addProperty("candidates_opposite_last_clear_half", diagnostics.oppositeHalfFiltered);
			ev.addProperty("candidates_side_filter_passed", diagnostics.sideFilterPassed);
			ev.addProperty("candidate_count_checked", diagnostics.checked);
			ev.addProperty("candidates_rejected_origin_half_or_bounds", diagnostics.rejectedOriginHalfOrBounds);
			ev.addProperty("candidates_rejected_arena_bounds", diagnostics.rejectedArenaBounds);
			ev.addProperty("candidates_rejected_chunk_unloaded", diagnostics.rejectedChunkUnloaded);
			ev.addProperty("candidates_rejected_not_standable", diagnostics.rejectedNotStandable);
			ev.addProperty("candidates_rejected_collision", diagnostics.rejectedCollision);
			ev.addProperty("safe_candidates_observed", diagnostics.safeObserved);
			ev.addProperty("column_scan_checked", diagnostics.columnScanChecked);
			ev.addProperty("column_scan_found", diagnostics.columnScanFound);
			ev.add("candidate_diagnostics", diagnostics.candidates);
		}
		writeEvent(r, ev);
	}

	private static String sideName(int side) {
		return side < 0 ? "west" : side > 0 ? "east" : "unknown";
	}

	private static JsonObject blockPosJson(net.minecraft.core.BlockPos p) {
		JsonObject o = new JsonObject();
		o.addProperty("x", p.getX());
		o.addProperty("y", p.getY());
		o.addProperty("z", p.getZ());
		return o;
	}

	private static com.google.gson.JsonElement posJson(Vec3 p) {
		if (p == null) return com.google.gson.JsonNull.INSTANCE;
		JsonObject o = new JsonObject();
		o.addProperty("x", p.x);
		o.addProperty("y", p.y);
		o.addProperty("z", p.z);
		return o;
	}

	private static float h(LivingEntity e) {
		return e == null ? 0F : Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	private static boolean down(Mannequin m) {
		return m == null || m.isRemoved() || !m.isAlive();
	}

	// ------------------------------------------------------------------ 2.8.5: the trainer

	/**
	 * /practicebot eval train &lt;kit&gt; &lt;pairs&gt; &lt;minutes&gt; &lt;checkpoint minutes&gt; &lt;tag&gt;: self-play with the learning on,
	 * run by the server instead of typed commands. Pairs on platforms 90 blocks apart from where the player stands
	 * (pair i at +90*(i%2), +90*(i/2)); the two bots of a pair target each other by name (no fallback); a pair with
	 * a bot down is replaced 2 s later, and a pair more than 32 blocks apart (or 16 up or down) for 30 s at once. Every checkpoint (game minutes): instrument export and model snapshot
	 * &lt;tag&gt;-segN, then a new experiment &lt;tag&gt;-segN+1. Minutes are game minutes (1200 ticks); the exports record the
	 * wall time and the server's tick time.
	 * <p>
	 * Only for a world kept for experiments: the platforms replace the blocks where they stand and are left there
	 * (nothing is put back, block entities included). 2.8.6: trainer bots never fall back to another target; a pair
	 * whose health did not change for 60 s while neither bot executed an intent tick is replaced (stalemate_replacement,
	 * with why the intent stage did not run - Instrument.MR - written to instrument/train-&lt;tag&gt;-events.jsonl). 2.8.7: a pair
	 * with a bot outside the entity-ticking area whose brain has not run for 40 ticks is replaced at once
	 * (out_of_range_replacement: positions, ticking, ticks since the brain ran).</p>
	 */
	private static final class Trainer {
		MinecraftServer server;
		ServerLevel level;
		Vec3 origin;
		String kit, tag;
		int pairs, seg = 1;
		long end, nextCheckpoint, checkpointTicks;
		Mannequin[][] bots;
		int[] wait, spawned, apart, separated;
		// 2.8.6, the stalemate watchdog: per pair the last health change and the last executed intent tick, and the
		// counters at the last progress (for what happened during a stall)
		long[] progressTick, hpChangeTick, execTick;
		float[][] progressHp;
		long[][] progressExec;
		long[][][] noStageAt, exitsAt;
		int[] stalemates, outOfRange;
		int trackerOk, trackerMissing; // 2.8.9
		long[] stalemateTicks;
		Path events;
		boolean tactics; // 2.8.14: a tactic trial (random openers, learning frozen), not a training
	}

	/**
	 * 2.8.7/2.8.8: where both bots are, whether their chunks tick, how long their brains have not run; the time since
	 * each kind of progress; and the melee reasons and exit paths counted since the given reference (2.8.8: the
	 * stall's own ticks, not the whole round).
	 */
	private static JsonObject stallState(Run r, long now, long since, long[][] ns, long[][] ex) {
		JsonObject o = new JsonObject();
		o.addProperty("game_tick", now);
		o.addProperty("round_tick", now - r.start);
		o.addProperty("stall_ticks", now - since);
		o.addProperty("since_hp_change_ticks", now - r.lastHp);
		o.addProperty("since_a_intent_executed_ticks", r.policy.equals("nolearn") ? null : now - r.lastExec);
		o.addProperty("since_movement_ticks", now - r.lastMove);
		int k = 0;
		for (Mannequin m : new Mannequin[]{r.a, r.b}) {
			int idx = k++;
			String x = idx == 0 ? "a" : "b";
			Instrument.Bot rec = record(m);
			o.addProperty("pos_" + x, String.format(Locale.ROOT, "%.1f %.1f %.1f", m.getX(), m.getY(), m.getZ()));
			o.addProperty("entity_ticking_" + x, r.level.isPositionEntityTicking(m.blockPosition()));
			o.addProperty("ticks_since_brain_" + x, rec == null ? null : now - rec.lastTick);
			o.addProperty("hp_" + x, h(m));
			if (rec != null) {
				o.add("no_stage_by_reason_" + x, delta(rec.ins.noStage, ns[idx], Instrument.MR.values()));
				o.add("exits_" + x, delta(rec.ins.exits, ex[idx], Instrument.Exit.values()));
				BotSettings bs = rec.ins.lastSettings;
				if (bs != null) {
					// 2.8.8: beyond followRange a bot without a Player Tracker gathers for one (Farming) instead of chasing
					o.addProperty("follow_range_" + x, bs.followRange);
					o.addProperty("has_tracker_" + x, Farming.hasTracker(bs.inventory, m));
				}
			}
		}
		o.addProperty("distance", r.a.distanceTo(r.b));
		return o;
	}

	private static void snap(Run r, long[][] ns, long[][] ex) {
		int k = 0;
		for (Mannequin m : new Mannequin[]{r.a, r.b}) {
			Instrument.Bot rec = record(m);
			ns[k] = rec == null ? null : rec.ins.noStage.clone();
			ex[k] = rec == null ? null : rec.ins.exits.clone();
			k++;
		}
	}

	private static void writeEvent(Run r, JsonObject ev) {
		try {
			Files.writeString(Path.of(r.file.toString().replace(".jsonl", "-events.jsonl")),
				new GsonBuilder().serializeNulls().create().toJson(ev) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
				StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
	}

	/** 2.8.6: the instrument record of a bot (null until its first tick). */
	private static Instrument.Bot record(Mannequin m) {
		if (m == null) return null;
		for (Instrument.Bot b : Instrument.bots()) if (b.id.equals(m.getUUID())) return b;
		return null;
	}

	private static long executedIntentTicks(Instrument.Bot b) {
		long n = 0;
		if (b != null) for (int i = 0; i < Learner.ACTIONS; i++) n += b.ins.st[i][Instrument.S.EXECUTED.ordinal()];
		return n;
	}

	private static void trainEvent(Trainer t, JsonObject o) {
		try {
			Files.writeString(t.events, new GsonBuilder().serializeNulls().create().toJson(o) + "\n", StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
	}

	private static JsonObject delta(long[] now, long[] then, Enum<?>[] names) {
		JsonObject o = new JsonObject();
		for (int k = 0; k < now.length; k++) {
			long d = now[k] - (then == null ? 0 : then[k]);
			if (d != 0) o.addProperty(names[k].name().toLowerCase(Locale.ROOT), d);
		}
		return o;
	}

	private static void snapshotProgress(Trainer t, int i) {
		for (int k = 0; k < 2; k++) {
			Instrument.Bot r = record(t.bots[i][k]);
			t.noStageAt[i][k] = r == null ? null : r.ins.noStage.clone();
			t.exitsAt[i][k] = r == null ? null : r.ins.exits.clone();
		}
	}

	private static Trainer trainer;

	public static boolean training() {
		return trainer != null;
	}

	/** 2.8.14: /practicebot eval tactics - the trainer's pairs with the learning frozen and TacticTrial's random openers. */
	private static int tactics(CommandContext<CommandSourceStack> ctx) {
		return train(ctx, true);
	}

	private static int train(CommandContext<CommandSourceStack> ctx) {
		return train(ctx, false);
	}

	private static int train(CommandContext<CommandSourceStack> ctx, boolean tactics) {
		CommandSourceStack src = ctx.getSource();
		if (trainer != null || running()) {
			src.sendFailure(Component.literal("이미 학습이나 평가가 진행 중입니다."));
			return 0;
		}
		if (tactics && !Learner.frozen) {
			src.sendFailure(Component.literal("전술 시험은 학습을 고정하고 합니다 (/practicebot instrument freeze on)."));
			return 0;
		}
		if (!tactics && (Learner.frozen || Learner.evalModel)) {
			src.sendFailure(Component.literal("학습은 학습 고정을 끄고 월드 저장 모델로 합니다 (/practicebot eval model restore, freeze off)."));
			return 0;
		}
		String kit = StringArgumentType.getString(ctx, "kit").toLowerCase(Locale.ROOT);
		if (!Kits.exists(kit)) {
			src.sendFailure(Component.literal("기본 키트만: " + kit));
			return 0;
		}
		Trainer t = new Trainer();
		t.server = src.getServer();
		t.level = src.getLevel();
		t.origin = src.getPosition();
		t.kit = kit;
		t.tactics = tactics;
		t.tag = StringArgumentType.getString(ctx, "tag").replaceAll("[^A-Za-z0-9_.-]", "");
		t.pairs = IntegerArgumentType.getInteger(ctx, "pairs");
		long now = t.level.getGameTime();
		t.end = now + IntegerArgumentType.getInteger(ctx, "minutes") * 1200L;
		t.checkpointTicks = IntegerArgumentType.getInteger(ctx, "checkpoint") * 1200L;
		t.nextCheckpoint = now + t.checkpointTicks;
		t.bots = new Mannequin[t.pairs][2];
		t.wait = new int[t.pairs];
		t.spawned = new int[t.pairs];
		t.apart = new int[t.pairs];
		t.separated = new int[t.pairs];
		t.progressTick = new long[t.pairs];
		t.hpChangeTick = new long[t.pairs];
		t.execTick = new long[t.pairs];
		t.progressHp = new float[t.pairs][2];
		t.progressExec = new long[t.pairs][2];
		t.noStageAt = new long[t.pairs][2][];
		t.exitsAt = new long[t.pairs][2][];
		t.stalemates = new int[t.pairs];
		t.outOfRange = new int[t.pairs];
		t.stalemateTicks = new long[t.pairs];
		try {
			t.events = dir(t.server).resolve("train-" + t.tag + "-events.jsonl");
			if (tactics) TacticTrial.open(dir(t.server).resolve("tactics-" + t.tag + ".txt"));
		} catch (IOException e) {
			src.sendFailure(Component.literal(e.toString()));
			return 0;
		}
		for (int i = 0; i < t.pairs; i++) platform(t, i);
		Instrument.resetAll(t.tag + "-seg1", InstrumentCommands.modelHash());
		trainer = t;
		JsonObject start = new JsonObject();
		start.addProperty("event", "trainer_start");
		start.addProperty("kit", t.kit);
		start.addProperty("pairs", t.pairs);
		start.addProperty("direct_intent", directIntent);
		start.addProperty("dive", String.valueOf(DIVE[0]));
		start.addProperty("ways", String.valueOf(WAYS[0]));
		if (tactics) start.addProperty("tactic_trial", true);
		start.addProperty("tracker_preloaded", true); // 2.8.9: every trainer bot is given a Player Tracker at spawn
		trainEvent(t, start);
		return say(ctx, "주의: 학습 실행은 플랫폼 자리의 블록을 바꾸고 되돌리지 않습니다. 건축물이 없는 실험 전용 월드에서만 쓰세요.\n" + (tactics ? "전술 시험" : "학습") + " 시작: " + kit + " " + t.pairs + "쌍, " + IntegerArgumentType.getInteger(ctx, "minutes") + "분(게임 시간), 체크포인트 "
			+ IntegerArgumentType.getInteger(ctx, "checkpoint") + "분, 태그 " + t.tag + ", 모델 " + InstrumentCommands.modelHash().substring(0, 12));
	}

	private static Vec3 pairCenter(Trainer t, int i) {
		return t.origin.add((i % 2) * 90, 0, (i / 2) * 90);
	}

	/** A 51 x 51 smooth stone floor under the pair's spot, with 6 blocks of air above it. */
	private static void platform(Trainer t, int i) {
		net.minecraft.core.BlockPos c = net.minecraft.core.BlockPos.containing(pairCenter(t, i));
		var stone = net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState();
		var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
		for (int x = -25; x <= 25; x++) for (int z = -25; z <= 25; z++) {
			t.level.setBlock(c.offset(x, -1, z), stone, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
			for (int y = 0; y < 6; y++) {
				net.minecraft.core.BlockPos p = c.offset(x, y, z);
				if (!t.level.getBlockState(p).isAir()) t.level.setBlock(p, air, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
			}
		}
	}

	private static void trainerTick(Trainer t) {
		long now = t.level.getGameTime();
		for (int i = 0; i < t.pairs; i++) {
			Mannequin a = t.bots[i][0], b = t.bots[i][1];
			boolean alive = a != null && b != null && !down(a) && !down(b);
			if (alive) {
				// a pair that lost each other (one fell off the platform, flew away...) for 30 s is replaced too
				double dy = Math.abs(a.getY() - b.getY()), dxz = Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
				t.apart[i] = dxz > 32 || dy > 16 ? t.apart[i] + 1 : 0;
				// 2.8.6 stalemate watchdog: neither health changed for 60 s and neither bot executed an intent tick for
				// 60 s. A fight where the intents still run is never replaced (learning goes on there).
				float ha = h(a), hb = h(b);
				Instrument.Bot ra = record(a), rb = record(b);
				// 2.8.7: a bot outside the entity-ticking area whose brain has not run for 40 ticks: the pair is replaced
				if (ra != null && rb != null) {
					boolean tickA = t.level.isPositionEntityTicking(a.blockPosition()), tickB = t.level.isPositionEntityTicking(b.blockPosition());
					long sa = now - ra.lastTick, sb = now - rb.lastTick;
					if ((!tickA && sa >= 40) || (!tickB && sb >= 40)) {
						JsonObject ev = new JsonObject();
						ev.addProperty("event", "out_of_range_replacement");
						ev.addProperty("pair", String.valueOf((char) ('A' + i)));
						ev.addProperty("game_tick", now);
						ev.addProperty("bot_a", BotTargets.nameOf(a));
						ev.addProperty("bot_b", BotTargets.nameOf(b));
						ev.addProperty("pos_a", String.format(Locale.ROOT, "%.1f %.1f %.1f", a.getX(), a.getY(), a.getZ()));
						ev.addProperty("pos_b", String.format(Locale.ROOT, "%.1f %.1f %.1f", b.getX(), b.getY(), b.getZ()));
						ev.addProperty("entity_ticking_a", tickA);
						ev.addProperty("entity_ticking_b", tickB);
						ev.addProperty("ticks_since_brain_a", sa);
						ev.addProperty("ticks_since_brain_b", sb);
						ev.addProperty("hp_a", ha);
						ev.addProperty("hp_b", hb);
						ev.addProperty("alive_ticks", now - t.progressTick[i]);
						trainEvent(t, ev);
						t.outOfRange[i]++;
						if (t.tactics) TacticTrial.pairEnd(now, BotTargets.nameOf(a), BotTargets.nameOf(b), "out_of_range");
						a.discard();
						b.discard();
						t.bots[i][0] = t.bots[i][1] = null;
						continue;
					}
				}
				long ea = executedIntentTicks(ra), eb = executedIntentTicks(rb);
				boolean hpCh = t.progressHp[i][0] < 0 || Math.abs(ha - t.progressHp[i][0]) > 0.01F || Math.abs(hb - t.progressHp[i][1]) > 0.01F;
				boolean exCh = ea != t.progressExec[i][0] || eb != t.progressExec[i][1];
				if (hpCh) t.hpChangeTick[i] = now;
				if (exCh) t.execTick[i] = now;
				if (hpCh || exCh) {
					t.progressHp[i][0] = ha;
					t.progressHp[i][1] = hb;
					t.progressExec[i][0] = ea;
					t.progressExec[i][1] = eb;
					snapshotProgress(t, i);
				}
				if (now - t.hpChangeTick[i] >= 1200 && now - t.execTick[i] >= 1200 && ra != null && rb != null) {
					JsonObject ev = new JsonObject();
					ev.addProperty("event", "stalemate_replacement");
					ev.addProperty("pair", String.valueOf((char) ('A' + i)));
					ev.addProperty("game_tick", now);
					ev.addProperty("bot_a", BotTargets.nameOf(a));
					ev.addProperty("bot_b", BotTargets.nameOf(b));
					ev.addProperty("since_hp_change_ticks", now - t.hpChangeTick[i]);
					ev.addProperty("since_intent_executed_ticks", now - t.execTick[i]);
					ev.addProperty("alive_ticks", now - t.progressTick[i]);
					ev.addProperty("hp_a", ha);
					ev.addProperty("hp_b", hb);
					ev.addProperty("distance", a.distanceTo(b));
					ev.addProperty("horizontal", dxz);
					ev.addProperty("dy", dy);
					// 2.8.6: was it a fight at all - where they are, whether their chunks tick, when the brains last ran
					ev.addProperty("pos_a", String.format(Locale.ROOT, "%.1f %.1f %.1f", a.getX(), a.getY(), a.getZ()));
					ev.addProperty("pos_b", String.format(Locale.ROOT, "%.1f %.1f %.1f", b.getX(), b.getY(), b.getZ()));
					ev.addProperty("entity_ticking_a", t.level.isPositionEntityTicking(a.blockPosition()));
					ev.addProperty("entity_ticking_b", t.level.isPositionEntityTicking(b.blockPosition()));
					ev.addProperty("ticks_since_brain_a", now - ra.lastTick);
					ev.addProperty("ticks_since_brain_b", now - rb.lastTick);
					ev.addProperty("intent_executed_total_a", ea);
					ev.addProperty("intent_executed_total_b", eb);
					ev.add("no_stage_by_reason_a", delta(ra.ins.noStage, t.noStageAt[i][0], Instrument.MR.values()));
					ev.add("no_stage_by_reason_b", delta(rb.ins.noStage, t.noStageAt[i][1], Instrument.MR.values()));
					ev.add("exits_a", delta(ra.ins.exits, t.exitsAt[i][0], Instrument.Exit.values()));
					ev.add("exits_b", delta(rb.ins.exits, t.exitsAt[i][1], Instrument.Exit.values()));
					trainEvent(t, ev);
					t.stalemates[i]++;
					t.stalemateTicks[i] += now - Math.max(t.hpChangeTick[i], t.execTick[i]);
					if (t.tactics) TacticTrial.pairEnd(now, BotTargets.nameOf(a), BotTargets.nameOf(b), "stalemate");
					a.discard();
					b.discard();
					t.bots[i][0] = t.bots[i][1] = null;
					continue;
				}
				if (t.apart[i] < 600) continue;
				JsonObject ev = new JsonObject();
				ev.addProperty("event", "separation_replacement");
				ev.addProperty("pair", String.valueOf((char) ('A' + i)));
				ev.addProperty("game_tick", now);
				ev.addProperty("horizontal", dxz);
				ev.addProperty("dy", dy);
				trainEvent(t, ev);
				t.separated[i]++;
				if (t.tactics) TacticTrial.pairEnd(now, BotTargets.nameOf(a), BotTargets.nameOf(b), "separated");
				t.apart[i] = 0;
				a.discard();
				b.discard();
				t.bots[i][0] = t.bots[i][1] = null;
			}
			if (a != null || b != null) {
				if (t.wait[i] == 0) {
					t.wait[i] = 40; // 2 s after a bot is down
					if (t.tactics) {
						String n = "Tr" + (char) ('A' + i);
						TacticTrial.pairEnd(now, n + "a" + t.spawned[i], n + "b" + t.spawned[i], "down_" + (a == null || down(a) ? "a" : "") + (b == null || down(b) ? "b" : ""));
					}
				}
				if (--t.wait[i] > 0) continue;
				for (Mannequin m : t.bots[i]) if (m != null && !m.isRemoved()) m.discard();
			}
			t.spawned[i]++;
			String na = "Tr" + (char) ('A' + i) + "a" + t.spawned[i], nb = "Tr" + (char) ('A' + i) + "b" + t.spawned[i];
			Vec3 c = pairCenter(t, i);
			t.bots[i][0] = spawnBot(t.level, t.kit, 900, na, nb, true, c.add(3, 0, 0), 90F, "train " + (char) ('A' + i), TRAIN_TAG);
			t.bots[i][1] = spawnBot(t.level, t.kit, 900, nb, na, true, c.add(-3, 0, 0), -90F, "train " + (char) ('A' + i), TRAIN_TAG);
			if (t.tactics) for (Mannequin m : t.bots[i]) if (m != null) ((PracticeBotHolder) m).practicekit$getBrain().clock.trial = new TacticTrial(t.tag, m == t.bots[i][0] ? na : nb);
			for (Mannequin m : t.bots[i]) {
				if (m == null) continue;
				if (Boolean.TRUE.equals(trackerPreloaded(m))) t.trackerOk++;
				else {
					t.trackerMissing++;
					JsonObject ev = new JsonObject();
					ev.addProperty("event", "tracker_missing");
					ev.addProperty("bot", m.getStringUUID());
					trainEvent(t, ev);
				}
			}
			t.progressTick[i] = now;
			t.progressHp[i][0] = t.progressHp[i][1] = -1F;
			t.wait[i] = 0;
			t.apart[i] = 0;
			t.hpChangeTick[i] = t.execTick[i] = now;
		}
		if (now >= t.nextCheckpoint || now >= t.end) {
			checkpoint(t);
			if (now >= t.end) {
				trainerEnd(t, "완료");
				return;
			}
			t.nextCheckpoint = now + t.checkpointTicks;
		}
	}

	private static void checkpoint(Trainer t) {
		String seg = t.tag + "-seg" + t.seg;
		if (t.tactics) TacticTrial.flush();
		try {
			String e = InstrumentCommands.exportTo(t.server, seg);
			String m = InstrumentCommands.snapshotTo(t.server, seg);
			t.server.getPlayerList().broadcastSystemMessage(Component.literal("학습 체크포인트 " + seg + ": " + e + " · " + m), false);
		} catch (IOException ex) {
			t.server.getPlayerList().broadcastSystemMessage(Component.literal("체크포인트 실패: " + ex.getMessage()), false);
		}
		t.seg++;
		Instrument.resetAll(t.tag + "-seg" + t.seg, InstrumentCommands.modelHash());
		// the counters just went back to 0: the watchdog's reference counts start again too
		for (int i = 0; i < t.pairs; i++) {
			snapshotProgress(t, i);
			t.progressExec[i][0] = executedIntentTicks(record(t.bots[i][0]));
			t.progressExec[i][1] = executedIntentTicks(record(t.bots[i][1]));
		}
	}

	private static void trainerEnd(Trainer t, String why) {
		trainer = null;
		TacticTrial.close();
		for (Mannequin[] p : t.bots) for (Mannequin m : p) if (m != null && !m.isRemoved()) m.discard();
		StringBuilder b = new StringBuilder("학습 " + why + ": " + t.kit + " " + t.pairs + "쌍, 추적기 지급 " + t.trackerOk + "봇 (실패 "
			+ t.trackerMissing + "), 쌍별 소환 횟수");
		JsonObject end = new JsonObject();
		end.addProperty("event", "trainer_end");
		end.addProperty("why", why);
		end.addProperty("tracker_preloaded", t.trackerOk);
		end.addProperty("tracker_missing", t.trackerMissing);
		trainEvent(t, end);
		for (int i = 0; i < t.pairs; i++) b.append(' ').append((char) ('A' + i)).append('=').append(t.spawned[i]).append(" (떨어져서 교체 ")
			.append(t.separated[i]).append(", 교착 교체 ").append(t.stalemates[i]).append(", 범위 이탈 교체 ").append(t.outOfRange[i]).append(')');
		t.server.getPlayerList().broadcastSystemMessage(Component.literal(b.toString()), false);
	}

	/** Every server tick. */
	public static void tick(MinecraftServer server) {
		Trainer tr = trainer;
		if (tr != null && tr.server == server) {
			try {
				trainerTick(tr);
			} catch (RuntimeException e) {
				kr.hoyeon.practicekit.PracticeKit.LOGGER.error("Training stopped", e);
				trainerEnd(tr, "오류: " + e);
			}
		}
		for (Run r : new ArrayList<>(RUNS)) if (r.server == server) tick(r);
	}

	private static void tick(Run r) {
		try {
			if (r.a == null) {
				if (--r.wait > 0) return;
				if (r.round >= r.rounds) {
					finish(r, "완료");
					return;
				}
				boolean flip = r.round % 2 == 1;
				Vec3 pa = r.center.add(flip ? 3 : -3, 0, 0), pb = r.center.add(flip ? -3 : 3, 0, 0);
				restoreArena(r);
				// 2.8.5: names unique to this run and round; each targets the other by name
				String na = "Ev" + r.id + "A" + (r.round + 1), nb = "Ev" + r.id + "B" + (r.round + 1);
				r.a = spawn(r, na, nb, !r.policy.equals("nolearn"), pa, flip ? 90F : -90F);
				if (r.a != null) ((PracticeBotHolder) r.a).practicekit$getSettings().resumeMinGap = r.resumeMinGap;
				r.b = spawn(r, nb, na, false, pb, flip ? -90F : 90F);
				r.start = r.level.getGameTime();
				resetRecovery(r);
				r.wallStart = System.currentTimeMillis();
				r.lastProgress = r.start;
				r.longestStall = 0;
				r.stallLogged = false;
				r.stallFirst = null;
				r.pa = r.pb = -1;
				r.pe = -1;
				r.lastHp = r.lastExec = r.lastMove = r.start;
				r.longestHp = r.longestExec = r.longestMove = 0;
				r.farTicks = r.farRun = r.longestFar = 0;
				r.hpLogged = r.moveLogged = false;
				r.hpStallFirst = r.moveStallFirst = null;
				r.nsAtMove = new long[2][];
				r.exAtMove = new long[2][];
				r.refA = r.refB = null;
				r.nsAtHp = new long[2][];
				r.exAtHp = new long[2][];
				r.nsAtProg = new long[2][];
				r.exAtProg = new long[2][];
				if (r.a == null || r.b == null) {
					finish(r, "봇을 만들지 못함");
				}
				return;
			}
			long len = r.level.getGameTime() - r.start;
			boolean aDown = down(r.a), bDown = down(r.b);
			if (!aDown && !bDown) {
				long now = r.level.getGameTime();
				// 2.8.10: a 4-round cycle (A,A,B,B first) so that neither bot identity nor arena side always goes first
				// (with round % 2 the west-side bot was always first; the attempt cap is shared). Cross-checked with GPT.
				if ((r.round & 3) < 2) {
					wallRecovery(r, r.a, r.recoveryA, "a", now);
					wallRecovery(r, r.b, r.recoveryB, "b", now);
				} else {
					wallRecovery(r, r.b, r.recoveryB, "b", now);
					wallRecovery(r, r.a, r.recoveryA, "a", now);
				}
				// 2.8.6: no progress = neither health changed and A executed no intent tick (B never learns)
				float ha = h(r.a), hb = h(r.b);
				long ea = executedIntentTicks(record(r.a));
				boolean hpCh = r.pa < 0 || Math.abs(ha - r.pa) > 0.01F || Math.abs(hb - r.pb) > 0.01F, exCh = ea != r.pe;
				if (hpCh) {
					r.lastHp = now;
					snap(r, r.nsAtHp, r.exAtHp);
				}
				if (exCh) r.lastExec = now;
				Vec3 pa = r.a.position(), pb = r.b.position();
				double dist = pa.distanceTo(pb);
				if (dist > 32) {
					r.farTicks++;
					r.longestFar = Math.max(r.longestFar, ++r.farRun);
				} else r.farRun = 0;
				if (r.refA == null || pa.distanceTo(r.refA) >= 0.5 || pb.distanceTo(r.refB) >= 0.5 || Math.abs(dist - r.refDist) >= 0.5) {
					r.refA = pa;
					r.refB = pb;
					r.refDist = dist;
					r.lastMove = now;
					snap(r, r.nsAtMove, r.exAtMove);
				}
				if (hpCh || exCh) {
					r.pa = ha;
					r.pb = hb;
					r.pe = ea;
					r.lastProgress = now;
					snap(r, r.nsAtProg, r.exAtProg);
				}
				r.longestStall = Math.max(r.longestStall, now - r.lastProgress);
				r.longestHp = Math.max(r.longestHp, now - r.lastHp);
				r.longestExec = Math.max(r.longestExec, now - r.lastExec);
				r.longestMove = Math.max(r.longestMove, now - r.lastMove);
				if (!r.stallLogged && now - r.lastProgress >= 1200) {
					r.stallLogged = true;
					r.stallFirst = stallState(r, now, r.lastProgress, r.nsAtProg, r.exAtProg);
					JsonObject ev = r.stallFirst.deepCopy();
					ev.addProperty("event", "stall_60s");
					ev.addProperty("run", r.id);
					ev.addProperty("round", r.round + 1);
					writeEvent(r, ev);
				}
				// 2.8.8: the policy-free stall: neither health changed for 60 s
				if (!r.hpLogged && now - r.lastHp >= 1200) {
					r.hpLogged = true;
					r.hpStallFirst = stallState(r, now, r.lastHp, r.nsAtHp, r.exAtHp);
					JsonObject ev = r.hpStallFirst.deepCopy();
					ev.addProperty("event", "no_hp_change_60s");
					ev.addProperty("run", r.id);
					ev.addProperty("round", r.round + 1);
					writeEvent(r, ev);
				}
				// 2.8.8: neither bot moved (0.5 blocks) and their distance stayed for 60 s - health may still change
				// (regeneration), so this is told apart from the health stall
				if (!r.moveLogged && now - r.lastMove >= 1200) {
					r.moveLogged = true;
					r.moveStallFirst = stallState(r, now, r.lastMove, r.nsAtMove, r.exAtMove);
					JsonObject ev = r.moveStallFirst.deepCopy();
					ev.addProperty("event", "no_movement_60s");
					ev.addProperty("run", r.id);
					ev.addProperty("round", r.round + 1);
					writeEvent(r, ev);
				}
			}
			if (!aDown && !bDown && len < r.timeoutTicks) return;
			roundEnd(r, aDown, bDown, len);
		} catch (RuntimeException e) {
			kr.hoyeon.practicekit.PracticeKit.LOGGER.error("Evaluation stopped", e);
			finish(r, "오류: " + e);
		}
	}

	private static void roundEnd(Run r, boolean aDown, boolean bDown, long len) {
		String winner = aDown == bDown ? "draw" : aDown ? "B" : "A";
		if (r.longestStall >= 1200) r.stalled++;
		if (winner.equals("A")) r.winsA++;
		else if (winner.equals("B")) r.winsB++;
		else r.draws++;
		float ha = aDown ? 0F : h(r.a), hb = bDown ? 0F : h(r.b);
		r.hpDiffSum += ha - hb;
		r.lengthSum += len;
		JsonObject o = new JsonObject();
		o.addProperty("run", r.id);
		o.addProperty("round", r.round + 1);
		o.addProperty("resume_min_gap", r.resumeMinGap);
		o.addProperty("direct_intent", directIntent);
		o.addProperty("dive_a", String.valueOf(DIVE[0]));
		o.addProperty("dive_b", String.valueOf(DIVE[1]));
		o.addProperty("ways_a", String.valueOf(WAYS[0]));
		o.addProperty("ways_b", String.valueOf(WAYS[1]));
		if (r.a != null && DIVE[0] != null) {
			float[] h = ((PracticeBotHolder) r.a).practicekit$getBrain().diveState();
			o.addProperty("dive_their_delay_a", h[2]);
			o.addProperty("dive_holds_a", h[0]);
			o.addProperty("dive_holds_hit_a", h[1]);
		}
		o.addProperty("avg_tick_ms_last_100", r.server.getAverageTickTimeNanos() / 1e6);
		double wallS = (System.currentTimeMillis() - r.wallStart) / 1000.0;
		o.addProperty("round_wall_seconds", wallS);
		o.addProperty("round_effective_tps", wallS > 0 ? len / wallS : null);
		o.addProperty("longest_no_progress_ticks", r.longestStall);
		o.addProperty("stalled_60s", r.longestStall >= 1200);
		if (r.stallFirst != null) o.add("stall_first", r.stallFirst); // 2.8.7
		// 2.8.8: the kinds of no progress apart
		o.addProperty("longest_no_hp_change_ticks", r.longestHp);
		o.addProperty("longest_no_a_intent_executed_ticks", r.policy.equals("nolearn") ? null : r.longestExec);
		o.addProperty("longest_no_movement_ticks", r.longestMove);
		o.addProperty("no_hp_change_60s", r.longestHp >= 1200);
		o.addProperty("no_movement_60s", r.longestMove >= 1200);
		if (r.hpStallFirst != null) o.add("no_hp_change_first", r.hpStallFirst);
		if (r.moveStallFirst != null) o.add("no_movement_first", r.moveStallFirst);
		o.addProperty("kit", r.kit);
		o.addProperty("policy", r.policy);
		o.addProperty("reference", "nolearn");
		o.addProperty("level", r.level900);
		o.addProperty("model_sha256", r.model);
		o.addProperty("model_source", r.source);
		o.addProperty("learning_frozen", Learner.frozen);
		o.addProperty("wall_recovery_enabled", true);
		o.addProperty("wall_recovery_attempts", r.recoveryAttempts);
		o.addProperty("wall_recovery_attempts_a", r.recoveryAttemptsA);
		o.addProperty("wall_recovery_attempts_b", r.recoveryAttemptsB);
		o.addProperty("wall_recovery_successes", r.recoverySuccesses);
		o.addProperty("wall_recovery_failures", r.recoveryFailures);
		o.addProperty("wall_recovery_distance_total", r.recoveryDistance);
		o.addProperty("a_side", r.round % 2 == 1 ? "east" : "west");
		// 2.8.9: tracker at spawn, ticks apart beyond 32 blocks, chase and gathering ticks, teleports and stays in blocks
		o.addProperty("tracker_preloaded_a", trackerPreloaded(r.a));
		o.addProperty("tracker_preloaded_b", trackerPreloaded(r.b));
		o.addProperty("ticks_beyond_32", r.farTicks);
		o.addProperty("longest_beyond_32_ticks", r.longestFar);
		int side = 0;
		for (Mannequin m : new Mannequin[]{r.a, r.b}) {
			String x = side++ == 0 ? "a" : "b";
			Instrument.Bot rec = record(m);
			if (rec == null) continue;
			o.addProperty("chase_ticks_" + x, rec.ins.exits[Instrument.Exit.CHASE.ordinal()]);
			o.addProperty("farming_ticks_" + x, rec.ins.c[Instrument.C.CHASE_FARMING_TICKS.ordinal()]);
			o.add("body_" + x, rec.ins.bodyJson());
		}
		o.addProperty("winner", winner);
		o.addProperty("timeout", !aDown && !bDown);
		o.addProperty("length_ticks", len);
		o.addProperty("hp_a_end", ha);
		o.addProperty("hp_b_end", hb);
		o.addProperty("hp_diff_end", ha - hb);
		o.addProperty("arena_blocks_restored_before", r.restoredBlocks);
		o.addProperty("arena_entities_removed_before", r.removedEntities);
		Instrument.Bot rec = r.a == null ? null : Instrument.bots().stream().filter(x -> x.id.equals(r.a.getUUID())).findFirst().orElse(null);
		JsonObject intents = new JsonObject(), executed = new JsonObject(), picks = new JsonObject();
		if (rec != null) {
			for (Learner.Intent i : Learner.Intent.values()) {
				long d = rec.ins.st[i.ordinal()][Instrument.S.DECIDED.ordinal()];
				intents.addProperty(i.name(), d);
				executed.addProperty(i.name(), rec.ins.st[i.ordinal()][Instrument.S.EXECUTED.ordinal()]);
				r.intentDecided[i.ordinal()] += d;
			}
			for (int a = 0; a < MoveLearner.ACTIONS; a++) {
				long n = 0;
				for (int i = 0; i < Learner.ACTIONS; i++) n += rec.ins.picks[i][a];
				picks.addProperty(MoveLearner.NAMES[a], n);
				r.picks[a] += n;
			}
			long fd = rec.ins.c[Instrument.C.MOVE_DECISIONS.ordinal()], fc = rec.ins.c[Instrument.C.MOVE_NONE.ordinal()];
			o.addProperty("intent_resume_checks", rec.ins.c[Instrument.C.INTENT_RESUME_CHECKS.ordinal()]);
			o.addProperty("intent_resume_switches", rec.ins.c[Instrument.C.INTENT_RESUME_SWITCHES.ordinal()]);
			JsonObject rvj = new JsonObject();
			for (int i = 0; i < 4; i++) {
				JsonObject x = new JsonObject();
				x.addProperty("resumes", rec.ins.rv[i][0]);
				x.addProperty("checks", rec.ins.rv[i][1]);
				x.addProperty("switches", rec.ins.rv[i][2]);
				rvj.add(Instrument.RV_BANDS[i], x);
				for (int k = 0; k < 3; k++) r.rv[i][k] += rec.ins.rv[i][k];
			}
			o.add("resume_check_by_gap", rvj);
			o.add("a_melee_no_intent_stage_by_reason", delta(rec.ins.noStage, null, Instrument.MR.values()));
			// 2.8.8: how far A's Q moved its picks from the Q = 0 picks this round (behaviour unchanged)
			JsonObject pol = new JsonObject();
			pol.addProperty("intent_decisions", (long) rec.ins.polI[0]);
			pol.addProperty("intent_q_row_nonzero", (long) rec.ins.polI[1]);
			pol.addProperty("intent_tv_sum", rec.ins.polI[2]);
			pol.addProperty("intent_greedy_picks", (long) rec.ins.polI[3]);
			pol.addProperty("footwork_decisions", (long) rec.ins.polF[0]);
			pol.addProperty("footwork_gate_passed", (long) rec.ins.polF[1]);
			pol.addProperty("footwork_tv_sum_gate_passed", rec.ins.polF[2]);
			pol.addProperty("footwork_argmax_differs_gate_passed", (long) rec.ins.polF[3]);
			o.add("a_policy_influence", pol);
			JsonObject nl = new JsonObject();
			rec.ins.noLosHits.forEach(nl::addProperty);
			o.add("a_nav_no_los_ray_hit", nl);
			o.addProperty("footwork_decisions", fd);
			o.addProperty("footwork_coded", fc);
			r.footDecisions += fd;
			r.footCoded += fc;
		}
		o.add("intent_decisions", intents);
		o.add("intent_executed_ticks", executed);
		o.add("footwork_picks", picks);
		try {
			Files.writeString(r.file, new GsonBuilder().serializeNulls().create().toJson(o) + "\n", StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
		clearBots(r);
		r.round++;
		r.wait = 40;
	}

	private static void finish(Run r, String why) {
		RUNS.remove(r);
		clearBots(r);
		int n = r.winsA + r.winsB + r.draws;
		JsonObject s = new JsonObject();
		s.addProperty("summary", true);
		s.addProperty("run", r.id);
		s.addProperty("resume_min_gap", r.resumeMinGap);
		s.addProperty("direct_intent", directIntent);
		s.addProperty("end", why);
		s.addProperty("kit", r.kit);
		s.addProperty("policy", r.policy);
		s.addProperty("model_sha256", r.model);
		s.addProperty("model_source", r.source);
		s.addProperty("rounds", n);
		s.addProperty("wins_a", r.winsA);
		s.addProperty("wins_b", r.winsB);
		s.addProperty("draws", r.draws);
		s.addProperty("win_rate_a", n == 0 ? null : (r.winsA + 0.5 * r.draws) / n);
		s.addProperty("mean_hp_diff_end", n == 0 ? null : r.hpDiffSum / n);
		s.addProperty("mean_length_ticks", n == 0 ? null : r.lengthSum / n);
		s.addProperty("rounds_stalled_60s", r.stalled);
		JsonObject intents = new JsonObject(), picks = new JsonObject();
		for (Learner.Intent i : Learner.Intent.values()) intents.addProperty(i.name(), r.intentDecided[i.ordinal()]);
		for (int a = 0; a < MoveLearner.ACTIONS; a++) picks.addProperty(MoveLearner.NAMES[a], r.picks[a]);
		s.add("intent_decisions", intents);
		s.addProperty("footwork_decisions", r.footDecisions);
		s.addProperty("footwork_coded", r.footCoded);
		s.add("footwork_picks", picks);
		JsonObject rvj = new JsonObject();
		for (int i = 0; i < 4; i++) {
			JsonObject x = new JsonObject();
			x.addProperty("resumes", r.rv[i][0]);
			x.addProperty("checks", r.rv[i][1]);
			x.addProperty("switches", r.rv[i][2]);
			rvj.add(Instrument.RV_BANDS[i], x);
		}
		s.add("resume_check_by_gap", rvj);
		try {
			Files.writeString(r.file, new GsonBuilder().serializeNulls().create().toJson(s) + "\n", StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
		String msg = String.format(Locale.ROOT, "평가 #" + r.id + " %s: %s %s %d판 · A %d승 B %d승 무 %d · 승률(무=0.5) %s · 끝 체력차 평균 %s · 평균 %s틱 · %s",
			why, r.kit, r.policy, n, r.winsA, r.winsB, r.draws,
			n == 0 ? "-" : String.format(Locale.ROOT, "%.2f", (r.winsA + 0.5 * r.draws) / n),
			n == 0 ? "-" : String.format(Locale.ROOT, "%.2f", r.hpDiffSum / n),
			n == 0 ? "-" : String.format(Locale.ROOT, "%.0f", r.lengthSum / n),
			r.server.getWorldPath(LevelResource.ROOT).relativize(r.file));
		r.server.getPlayerList().broadcastSystemMessage(Component.literal(msg), false);
	}

	static final int ARENA_R = 24, ARENA_DOWN = 3, ARENA_UP = 12;

	private static void captureArena(Run r) {
		net.minecraft.core.BlockPos c = net.minecraft.core.BlockPos.containing(r.center);
		r.min = c.offset(-ARENA_R, -ARENA_DOWN, -ARENA_R);
		r.sx = 2 * ARENA_R + 1;
		r.sy = ARENA_DOWN + ARENA_UP + 1;
		r.sz = 2 * ARENA_R + 1;
		r.arena = new net.minecraft.world.level.block.state.BlockState[r.sx * r.sy * r.sz];
		int i = 0;
		for (int x = 0; x < r.sx; x++) for (int y = 0; y < r.sy; y++) for (int z = 0; z < r.sz; z++) {
			r.arena[i++] = r.level.getBlockState(r.min.offset(x, y, z));
		}
	}

	/** The blocks back as they were at the start, and what lies about in the arena removed (not players or mannequins). */
	private static void restoreArena(Run r) {
		r.restoredBlocks = r.removedEntities = 0;
		if (r.arena == null) return;
		var aabb = new net.minecraft.world.phys.AABB(r.min.getX(), r.min.getY(), r.min.getZ(), r.min.getX() + r.sx, r.min.getY() + r.sy, r.min.getZ() + r.sz);
		for (Entity e : r.level.getEntities((Entity) null, aabb, e -> !(e instanceof net.minecraft.world.entity.player.Player) && !(e instanceof Mannequin))) {
			e.discard();
			r.removedEntities++;
		}
		int i = 0;
		for (int x = 0; x < r.sx; x++) for (int y = 0; y < r.sy; y++) for (int z = 0; z < r.sz; z++) {
			net.minecraft.core.BlockPos p = r.min.offset(x, y, z);
			var want = r.arena[i++];
			if (r.level.getBlockState(p) != want) {
				r.level.setBlock(p, want, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
				r.restoredBlocks++;
			}
		}
	}

	/** The world goes away: nothing of a run carries over. */
	public static void clear() {
		RUNS.clear();
		trainer = null;
		spacing = false;
		TacticTrial.close();
	}
}
