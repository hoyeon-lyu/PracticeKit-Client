package kr.hoyeon.practicekit.bot;

import com.google.gson.GsonBuilder;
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
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
 * <li>/practicebot eval stop</li>
 * </ul>
 * The three policies to compare: nolearn; zero + learned; a trained snapshot + learned. 2.8.4: before every round
 * the arena (the blocks within 24 blocks of the start point, 3 below to 12 above) is put back as it was when the run
 * started, and items, projectiles, crystals, TNT, minecarts... in it are removed (counted per round).
 */
public final class EvalRunner {
	private EvalRunner() {
	}

	private static Run run;

	private static final class Run {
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
		Path file;
		int winsA, winsB, draws;
		double hpDiffSum, lengthSum;
		final long[] intentDecided = new long[Learner.ACTIONS];
		final long[] picks = new long[MoveLearner.ACTIONS];
		long footDecisions, footCoded;
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("eval")
			.then(Commands.literal("model")
				.executes(ctx -> say(ctx, "평가 모델: " + (Learner.evalModel ? Learner.evalSource : "월드 저장 모델") + " · 학습 고정 "
					+ (Learner.frozen ? "켜짐" : "꺼짐") + " · 모델 " + InstrumentCommands.modelHash().substring(0, 12)))
				.then(Commands.literal("zero").executes(ctx -> model(ctx, "zero", null)))
				.then(Commands.literal("restore").executes(ctx -> model(ctx, "restore", null)))
				.then(Commands.literal("snapshot").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "snapshot", StringArgumentType.getString(ctx, "file")))))
				.then(Commands.literal("zero-of").then(Commands.argument("file", StringArgumentType.greedyString())
					.executes(ctx -> model(ctx, "zero-of", StringArgumentType.getString(ctx, "file"))))))
			.then(Commands.literal("run").then(Commands.argument("kit", StringArgumentType.word())
				.then(Commands.argument("rounds", IntegerArgumentType.integer(1, 1000))
					.then(Commands.argument("policy", StringArgumentType.word())
						.executes(ctx -> start(ctx, 90, ""))
						.then(Commands.argument("seconds", IntegerArgumentType.integer(10, 600))
							.executes(ctx -> start(ctx, IntegerArgumentType.getInteger(ctx, "seconds"), ""))
							.then(Commands.argument("tag", StringArgumentType.word())
								.executes(ctx -> start(ctx, IntegerArgumentType.getInteger(ctx, "seconds"), StringArgumentType.getString(ctx, "tag")))))))))
			.then(Commands.literal("stop").executes(ctx -> {
				if (run == null) return say(ctx, "진행 중인 평가가 없습니다.");
				finish("중지");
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
		if (run != null) {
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
		if (run != null) {
			src.sendFailure(Component.literal("이미 평가가 진행 중입니다."));
			return 0;
		}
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
		if (!policy.equals("learned") && !policy.equals("learned_rv") && !policy.equals("nolearn")) {
			src.sendFailure(Component.literal("정책은 learned, learned_rv 또는 nolearn"));
			return 0;
		}
		Run r = new Run();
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
		captureArena(r);
		run = r;
		r.wait = 20;
		return say(ctx, "평가 시작: " + kit + " " + r.rounds + "판, 정책 " + policy + " (상대: 학습 끔), 판당 최대 " + seconds + "초, 모델 "
			+ r.model.substring(0, 12) + " (" + r.source + ")");
	}

	private static Mannequin spawn(Run r, String name, boolean learn, Vec3 pos, float yaw) {
		Mannequin bot = EntityTypes.MANNEQUIN.create(r.level, EntitySpawnReason.COMMAND);
		if (bot == null) return null;
		bot.snapTo(pos.x, pos.y, pos.z, yaw, 0F);
		bot.setYHeadRot(yaw);
		bot.setYBodyRot(yaw);
		BotSettings settings = BotSettings.forLevel(r.level900);
		Kits.apply(r.level, bot, settings, r.kit);
		settings.learn = learn;
		settings.targetMode = "nearest_bot";
		settings.name = name;
		((PracticeBotHolder) bot).practicekit$setSettings(settings);
		bot.setCustomName(Component.literal(name + " [eval " + (learn ? r.policy : "nolearn") + "]"));
		bot.setCustomNameVisible(true);
		return r.level.addFreshEntity(bot) ? bot : null;
	}

	private static void clearBots(Run r) {
		for (Mannequin m : new Mannequin[]{r.a, r.b}) if (m != null && !m.isRemoved()) m.discard();
		r.a = r.b = null;
	}

	private static float h(LivingEntity e) {
		return e == null ? 0F : Math.max(0F, e.getHealth()) + e.getAbsorptionAmount();
	}

	private static boolean down(Mannequin m) {
		return m == null || m.isRemoved() || !m.isAlive();
	}

	/** Every server tick. */
	public static void tick(MinecraftServer server) {
		Run r = run;
		if (r == null || r.server != server) return;
		try {
			if (r.a == null) {
				if (--r.wait > 0) return;
				if (r.round >= r.rounds) {
					finish("완료");
					return;
				}
				boolean flip = r.round % 2 == 1;
				Vec3 pa = r.center.add(flip ? 3 : -3, 0, 0), pb = r.center.add(flip ? -3 : 3, 0, 0);
				restoreArena(r);
				r.a = spawn(r, "EvalA", !r.policy.equals("nolearn"), pa, flip ? 90F : -90F);
				if (r.a != null && r.policy.equals("learned_rv")) ((PracticeBotHolder) r.a).practicekit$getSettings().resumeCheck = true;
				r.b = spawn(r, "EvalB", false, pb, flip ? -90F : 90F);
				r.start = r.level.getGameTime();
				if (r.a == null || r.b == null) {
					finish("봇을 만들지 못함");
				}
				return;
			}
			long len = r.level.getGameTime() - r.start;
			boolean aDown = down(r.a), bDown = down(r.b);
			if (!aDown && !bDown && len < r.timeoutTicks) return;
			roundEnd(r, aDown, bDown, len);
		} catch (RuntimeException e) {
			kr.hoyeon.practicekit.PracticeKit.LOGGER.error("Evaluation stopped", e);
			finish("오류: " + e);
		}
	}

	private static void roundEnd(Run r, boolean aDown, boolean bDown, long len) {
		String winner = aDown == bDown ? "draw" : aDown ? "B" : "A";
		if (winner.equals("A")) r.winsA++;
		else if (winner.equals("B")) r.winsB++;
		else r.draws++;
		float ha = aDown ? 0F : h(r.a), hb = bDown ? 0F : h(r.b);
		r.hpDiffSum += ha - hb;
		r.lengthSum += len;
		JsonObject o = new JsonObject();
		o.addProperty("round", r.round + 1);
		o.addProperty("kit", r.kit);
		o.addProperty("policy", r.policy);
		o.addProperty("reference", "nolearn");
		o.addProperty("level", r.level900);
		o.addProperty("model_sha256", r.model);
		o.addProperty("model_source", r.source);
		o.addProperty("learning_frozen", Learner.frozen);
		o.addProperty("a_side", r.round % 2 == 1 ? "east" : "west");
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

	private static void finish(String why) {
		Run r = run;
		run = null;
		if (r == null) return;
		clearBots(r);
		int n = r.winsA + r.winsB + r.draws;
		JsonObject s = new JsonObject();
		s.addProperty("summary", true);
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
		JsonObject intents = new JsonObject(), picks = new JsonObject();
		for (Learner.Intent i : Learner.Intent.values()) intents.addProperty(i.name(), r.intentDecided[i.ordinal()]);
		for (int a = 0; a < MoveLearner.ACTIONS; a++) picks.addProperty(MoveLearner.NAMES[a], r.picks[a]);
		s.add("intent_decisions", intents);
		s.addProperty("footwork_decisions", r.footDecisions);
		s.addProperty("footwork_coded", r.footCoded);
		s.add("footwork_picks", picks);
		try {
			Files.writeString(r.file, new GsonBuilder().serializeNulls().create().toJson(s) + "\n", StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
		String msg = String.format(Locale.ROOT, "평가 %s: %s %s %d판 · A %d승 B %d승 무 %d · 승률(무=0.5) %s · 끝 체력차 평균 %s · 평균 %s틱 · %s",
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
		run = null;
	}
}
