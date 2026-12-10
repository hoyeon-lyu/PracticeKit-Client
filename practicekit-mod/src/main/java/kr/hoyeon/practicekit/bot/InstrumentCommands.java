package kr.hoyeon.practicekit.bot;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * 2.6.4: /practicebot instrument - the measurement counters of Instrument.
 * <pre>
 * /practicebot instrument              per kit (all bots of a kit added up)
 * /practicebot instrument bots         per bot
 * /practicebot instrument styles       per style
 * /practicebot instrument reset [id]   a new experiment: all counters and options to zero (2.6.5: id names it)
 * /practicebot instrument export [tag] practicekit/instrument/stats-&lt;time&gt;[-tag].json (experiment, build, per bot,
 *                                      per kit, per style) and options-&lt;time&gt;[-tag].jsonl (one line per option)
 * /practicebot instrument snapshot [tag]  practicekit/instrument/model-&lt;time&gt;[-tag].txt (the learned tables now)
 * /practicebot instrument freeze on|off   while on, no learned table changes (for runs that must start alike)
 * </pre>
 */
final class InstrumentCommands {
	private InstrumentCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("instrument")
			.executes(InstrumentCommands::kits)
			.then(Commands.literal("bots").executes(InstrumentCommands::bots))
			.then(Commands.literal("styles").executes(InstrumentCommands::styles))
			.then(Commands.literal("reset").executes(ctx -> reset(ctx, ""))
				.then(Commands.argument("experiment", StringArgumentType.word()).executes(ctx -> reset(ctx, StringArgumentType.getString(ctx, "experiment")))))
			.then(Commands.literal("export").executes(ctx -> export(ctx, ""))
				.then(Commands.argument("tag", StringArgumentType.word()).executes(ctx -> export(ctx, StringArgumentType.getString(ctx, "tag")))))
			.then(Commands.literal("snapshot").executes(ctx -> snapshot(ctx, ""))
				.then(Commands.argument("tag", StringArgumentType.word()).executes(ctx -> snapshot(ctx, StringArgumentType.getString(ctx, "tag")))))
			.then(Commands.literal("freeze")
				.executes(ctx -> say(ctx, "학습 고정: " + (Learner.frozen ? "켜짐" : "꺼짐")))
				.then(Commands.literal("on").executes(ctx -> freeze(ctx, true)))
				.then(Commands.literal("off").executes(ctx -> freeze(ctx, false))));
	}

	private static List<Mannequin> allBots(MinecraftServer server) {
		List<Mannequin> out = new ArrayList<>();
		for (ServerLevel level : server.getAllLevels()) {
			for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> ((PracticeBotHolder) m).practicekit$isBot())) out.add(m);
		}
		return out;
	}

	private static int say(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	private static String header(String what) {
		return "계측 " + what + " · 실험 " + Instrument.experimentId + " · 학습 고정 " + (Learner.frozen ? "켜짐" : "꺼짐")
			+ " · 모델 " + modelHash().substring(0, 12) + " · 정의 " + Instrument.DEFINITIONS;
	}

	private static int kits(CommandContext<CommandSourceStack> ctx) {
		return groups(ctx, "(키트별)", Instrument.kits());
	}

	private static int styles(CommandContext<CommandSourceStack> ctx) {
		return groups(ctx, "(스타일별)", Instrument.styles());
	}

	private static int groups(CommandContext<CommandSourceStack> ctx, String what, Map<String, Instrument> map) {
		MutableComponent msg = Component.literal(header(what));
		if (map.isEmpty()) msg.append("\n - 아직 기록이 없습니다");
		map.forEach((k, ins) -> msg.append(Component.literal("\n - " + k + ": " + ins.summary())));
		ctx.getSource().sendSuccess(() -> msg, false);
		return map.size();
	}

	private static int bots(CommandContext<CommandSourceStack> ctx) {
		List<Instrument.Bot> list = Instrument.bots();
		MutableComponent msg = Component.literal(header("(봇별 " + list.size() + "개, 사라진 봇 포함)"));
		for (Instrument.Bot b : list) {
			boolean alive = b.entity != null && b.entity.isAlive() && !b.entity.isRemoved();
			msg.append(Component.literal("\n - " + b.name + (alive ? "" : " (사라짐)") + " (Lv" + b.level + " " + b.kit + "): " + b.ins.summary()));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return list.size();
	}

	private static int reset(CommandContext<CommandSourceStack> ctx, String id) {
		Instrument.resetAll(id.replaceAll("[^A-Za-z0-9_.-]", ""), modelHash());
		return say(ctx, "계측을 초기화했습니다. 새 실험: " + Instrument.experimentId + " (모델 " + modelHash().substring(0, 12) + ")");
	}

	private static int freeze(CommandContext<CommandSourceStack> ctx, boolean on) {
		if (on && EvalRunner.training()) {
			ctx.getSource().sendFailure(Component.literal("학습 실행 중에는 고정할 수 없습니다: /practicebot eval train stop"));
			return 0;
		}
		if (!on && EvalRunner.running()) {
			ctx.getSource().sendFailure(Component.literal("평가가 진행 중에는 학습 고정을 끌 수 없습니다: /practicebot eval stop"));
			return 0;
		}
		if (!on && Learner.evalModel) {
			ctx.getSource().sendFailure(Component.literal("평가 모델을 쓰는 중에는 학습 고정을 끌 수 없습니다: 먼저 /practicebot eval model restore"));
			return 0;
		}
		if (Learner.frozen != on) Instrument.freezeChanges++;
		Learner.frozen = on;
		return say(ctx, on ? "학습 고정 켜짐: 스탠스·발놀림 표와 관측 기록이 바뀌지 않습니다 (봇의 선택 방식은 그대로). 모델 " + modelHash().substring(0, 12)
			: "학습 고정 꺼짐: 다시 학습합니다.");
	}

	/** SHA-256 of the learned tables as they are in memory. */
	static String modelHash() {
		try {
			MessageDigest d = MessageDigest.getInstance("SHA-256");
			for (String line : Learner.modelLines()) {
				d.update(line.getBytes(StandardCharsets.UTF_8));
				d.update((byte) '\n');
			}
			return HexFormat.of().formatHex(d.digest());
		} catch (NoSuchAlgorithmException e) {
			return "unavailable-unavailable";
		}
	}

	private static Path dir(MinecraftServer server) throws IOException {
		Path p = server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("instrument");
		Files.createDirectories(p);
		return p;
	}

	private static String stamp(String tag) {
		String t = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
		String clean = tag.replaceAll("[^A-Za-z0-9_.-]", "");
		return clean.isEmpty() ? t : t + "-" + clean;
	}

	private static int snapshot(CommandContext<CommandSourceStack> ctx, String tag) {
		try {
			return say(ctx, snapshotTo(ctx.getSource().getServer(), tag));
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal("스냅샷을 쓰지 못했습니다: " + e.getMessage()));
			return 0;
		}
	}

	/** 2.8.5: also for the trainer's checkpoints. */
	static String snapshotTo(MinecraftServer server, String tag) throws IOException {
		List<String> lines = new ArrayList<>();
		String hash = modelHash();
		lines.add("# PracticeKit model snapshot " + LocalDateTime.now() + " sha256 " + hash + " frozen " + Learner.frozen);
		lines.addAll(Learner.modelLines());
		Path f = dir(server).resolve("model-" + stamp(tag) + ".txt");
		Files.write(f, lines, StandardCharsets.UTF_8);
		return "모델 스냅샷: " + server.getWorldPath(LevelResource.ROOT).relativize(f) + " (sha256 " + hash.substring(0, 12) + ")";
	}

	// ------------------------------------------------------------------ build identity (computed once)

	private static JsonObject build;

	/**
	 * The mod and game versions and the mod jar itself: its SHA-256, and its git blob id - the committed jar in the
	 * repository has the same blob id, so "git log --find-object=&lt;blob&gt;" names the commit it came with (a jar
	 * can't carry the id of the commit it is committed in).
	 */
	static synchronized JsonObject build() {
		if (build != null) return build.deepCopy();
		JsonObject o = new JsonObject();
		try {
			var loader = net.fabricmc.loader.api.FabricLoader.getInstance();
			loader.getModContainer("practicekit").ifPresent(m -> {
				o.addProperty("mod_version", m.getMetadata().getVersion().getFriendlyString());
				try {
					for (Path p : m.getOrigin().getPaths()) {
						if (!Files.isRegularFile(p)) continue;
						byte[] bytes = Files.readAllBytes(p);
						o.addProperty("jar_file", p.getFileName().toString());
						o.addProperty("jar_sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
						MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
						sha1.update(("blob " + bytes.length + "\0").getBytes(StandardCharsets.US_ASCII));
						sha1.update(bytes);
						o.addProperty("jar_git_blob", HexFormat.of().formatHex(sha1.digest()));
					}
				} catch (Exception e) {
					o.addProperty("jar_error", e.toString());
				}
			});
			loader.getModContainer("minecraft").ifPresent(m -> o.addProperty("minecraft_version", m.getMetadata().getVersion().getFriendlyString()));
			loader.getModContainer("fabricloader").ifPresent(m -> o.addProperty("fabric_loader", m.getMetadata().getVersion().getFriendlyString()));
		} catch (RuntimeException e) {
			o.addProperty("error", e.toString());
		}
		o.addProperty("commit_note", "find the commit with: git log --all --find-object=<jar_git_blob>");
		build = o;
		return o.deepCopy();
	}

	private static int export(CommandContext<CommandSourceStack> ctx, String tag) {
		try {
			return say(ctx, exportTo(ctx.getSource().getServer(), tag));
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal("내보내지 못했습니다: " + e.getMessage()));
			return 0;
		}
	}

	/** 2.8.5: also for the trainer's checkpoints. */
	static String exportTo(MinecraftServer server, String tag) throws IOException {
		long now = server.overworld().getGameTime();
		String stamp = stamp(tag);
		JsonObject root = new JsonObject();
		root.addProperty("format", "practicekit-instrument-4"); // 2.8.0: SMDP learner fields, watch windows (3: 2.7.0 intents)
		root.addProperty("definitions", Instrument.DEFINITIONS);
		JsonObject exp = new JsonObject();
		exp.addProperty("id", Instrument.experimentId);
		exp.addProperty("tag", tag);
		exp.addProperty("start_time", java.time.Instant.ofEpochMilli(Instrument.experimentStart).toString());
		exp.addProperty("end_time", java.time.Instant.now().toString());
		exp.addProperty("start_game_tick", Instrument.experimentStartTick);
		exp.addProperty("end_game_tick", now);
		exp.addProperty("learning_frozen_at_start", Instrument.frozenAtStart);
		exp.addProperty("model_sha256_at_start", Instrument.modelAtStart);
		exp.addProperty("learning_frozen_at_end", Learner.frozen);
		exp.addProperty("freeze_changes_during", Instrument.freezeChanges);
		exp.addProperty("model_sha256_at_end", modelHash());
		root.add("experiment", exp);
		root.add("build", build());
		// 2.8.5: how fast the server ran: the last 100 ticks, and game ticks per wall second over the experiment
		JsonObject srv = new JsonObject();
		srv.addProperty("avg_tick_ms_last_100", server.getAverageTickTimeNanos() / 1e6);
		srv.addProperty("smoothed_tick_ms", server.getCurrentSmoothedTickTime());
		long ticks = Instrument.experimentStartTick < 0 ? 0 : server.overworld().getGameTime() - Instrument.experimentStartTick;
		double secs = (System.currentTimeMillis() - Instrument.experimentStart) / 1000.0;
		srv.addProperty("experiment_game_ticks", ticks);
		srv.addProperty("experiment_wall_seconds", secs);
		srv.addProperty("effective_tps", secs > 0 ? ticks / secs : null);
		root.add("server", srv);
		JsonObject mig = new JsonObject();
		MoveLearner.migrations().forEach(mig::addProperty);
		root.add("prior_migration", mig); // 2.8.1
		List<Instrument.Opt> options = Instrument.options();
		JsonArray bots = new JsonArray();
		for (Instrument.Bot b : Instrument.bots()) {
			JsonObject o = b.ins.toJson();
			// 2.6.6: every measured interval went to exactly one option per layer or to "unassigned"
			double intentSum = 0, footSum = 0;
			for (Instrument.Opt op : options) {
				if (!op.bot.equals(b.id)) continue;
				if (op.isIntent()) intentSum += op.rWall;
				else footSum += op.rWall;
			}
			double total = b.ins.rs[Instrument.R.TOTAL.ordinal()];
			JsonObject check = new JsonObject();
			// 2.7.0: only complete when no option was dropped (the cap); otherwise the sums miss the dropped ones
			check.addProperty("complete", Instrument.optionsDropped() == 0);
			check.addProperty("total", total);
			check.addProperty("intent_options", intentSum);
			check.addProperty("intent_unassigned", b.ins.rs[Instrument.R.UNASSIGNED_INTENT.ordinal()]);
			check.addProperty("intent_diff", total - intentSum - b.ins.rs[Instrument.R.UNASSIGNED_INTENT.ordinal()]);
			check.addProperty("footwork_options", footSum);
			check.addProperty("footwork_unassigned", b.ins.rs[Instrument.R.UNASSIGNED_FOOTWORK.ordinal()]);
			check.addProperty("footwork_diff", total - footSum - b.ins.rs[Instrument.R.UNASSIGNED_FOOTWORK.ordinal()]);
			check.addProperty("options_dropped", Instrument.optionsDropped());
			// 2.8.0: the learners' own SMDP returns (OptionClock) against the measured ones, option by option
			int learned = 0, kMismatch = 0, rMismatch = 0, dMismatch = 0, skipped = 0, skippedWithExec = 0;
			for (Instrument.Opt op : options) {
				if (!op.bot.equals(b.id)) continue;
				if (op.learnerSkipped) {
					skipped++;
					if (op.executed > 0) skippedWithExec++;
				}
				if (op.learnerReward == null || op.learnerK == null) continue;
				learned++;
				if (op.learnerK != op.executed) kMismatch++;
				if (Math.abs(op.learnerReward - op.rExecDisc) > 1e-3 * Math.max(1.0, Math.abs(op.rExecDisc))) rMismatch++;
				int period = op.isIntent() ? 10 : 6;
				double disc = Boolean.TRUE.equals(op.learnerTerminal) ? 0.0 : Math.pow(op.isIntent() ? 0.7 : 0.6, op.executed / (double) period);
				if (op.learnerDiscount != null && Math.abs(op.learnerDiscount - disc) > 1e-4) dMismatch++;
			}
			check.addProperty("learner_updates", learned);
			check.addProperty("learner_k_mismatch", kMismatch);
			check.addProperty("learner_return_mismatch", rMismatch);
			check.addProperty("learner_discount_mismatch", dMismatch);
			check.addProperty("learner_skipped_not_executed", skipped);
			check.addProperty("learner_skipped_but_executed", skippedWithExec);
			o.add("reward_check", check);
			o.addProperty("name", b.name);
			o.addProperty("uuid", b.id.toString());
			boolean alive = b.entity != null && b.entity.isAlive() && !b.entity.isRemoved();
			o.addProperty("alive_at_export", alive);
			o.addProperty("level", b.level);
			o.addProperty("kit", b.kit);
			o.addProperty("style", b.style);
			if (b.entity instanceof PracticeBotHolder h && h.practicekit$getSettings() != null) {
				BotSettings s = h.practicekit$getSettings();
				o.addProperty("power", s.power());
				o.addProperty("learn", s.learn);
				o.addProperty("target_mode", s.targetMode);
				o.addProperty("reach", s.reach);
				o.addProperty("follow_range", s.followRange);
				var t = h.practicekit$getBrain().target();
				o.addProperty("target_uuid", t == null ? null : t.getStringUUID());
				JsonObject arena = kr.hoyeon.practicekit.battlefield.Battlefields.describeFor(b.id);
				if (arena != null) o.add("battlefield", arena);
			}
			bots.add(o);
		}
		root.add("bots", bots);
		JsonObject kits = new JsonObject();
		Instrument.kits().forEach((k, ins) -> kits.add(k, ins.toJson()));
		root.add("kits", kits);
		JsonObject styles = new JsonObject();
		Instrument.styles().forEach((k, ins) -> styles.add(k, ins.toJson()));
		root.add("styles", styles);
		JsonObject opt = new JsonObject();
		opt.addProperty("file", "options-" + stamp + ".jsonl");
		opt.addProperty("count", options.size());
		opt.addProperty("dropped_oldest", Instrument.optionsDropped());
		root.add("options", opt);
		root.add("intent_option_duration", intentDurations(options)); // 2.8.2
		List<JsonObject> windows = Instrument.windows();
		JsonObject win = new JsonObject();
		win.addProperty("file", "windows-" + stamp + ".jsonl");
		win.addProperty("count", windows.size());
		win.addProperty("dropped_oldest", Instrument.windowsDropped());
		root.add("watch_windows", win);
		try {
			Path d = dir(server);
			Path f = d.resolve("stats-" + stamp + ".json");
			Files.writeString(f, new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(root), StandardCharsets.UTF_8);
			StringBuilder lines = new StringBuilder();
			var gson = new GsonBuilder().create();
			for (Instrument.Opt o : options) lines.append(gson.toJson(o.toJson())).append('\n');
			Files.writeString(d.resolve("options-" + stamp + ".jsonl"), lines.toString(), StandardCharsets.UTF_8);
			StringBuilder wl = new StringBuilder();
			for (JsonObject w : windows) wl.append(gson.toJson(w)).append('\n');
			Files.writeString(d.resolve("windows-" + stamp + ".jsonl"), wl.toString(), StandardCharsets.UTF_8);
			return ("계측 내보내기: " + server.getWorldPath(LevelResource.ROOT).relativize(f) + " (봇 " + bots.size() + ", 키트 "
				+ kits.size() + ", 스타일 " + styles.size() + ", 옵션 " + options.size() + ")");
		} finally {
		}
	}

	/** 2.8.2: n, mean, median, p90, p95, max (nearest rank). */
	private static JsonObject dist(List<Double> v) {
		JsonObject o = new JsonObject();
		List<Double> x = new ArrayList<>(v);
		x.removeIf(d -> d == null || d.isNaN());
		java.util.Collections.sort(x);
		o.addProperty("n", x.size());
		if (x.isEmpty()) return o;
		double sum = 0;
		for (double d : x) sum += d;
		o.addProperty("mean", sum / x.size());
		o.addProperty("median", rank(x, 0.5));
		o.addProperty("p90", rank(x, 0.9));
		o.addProperty("p95", rank(x, 0.95));
		o.addProperty("max", x.get(x.size() - 1));
		return o;
	}

	private static double rank(List<Double> sorted, double q) {
		int i = (int) Math.ceil(q * sorted.size()) - 1;
		return sorted.get(Math.max(0, Math.min(sorted.size() - 1, i)));
	}

	/**
	 * 2.8.2: how long intent options last on the wall clock against their executed ticks, and what changed meanwhile,
	 * per style over the finished intent options (open / removed ones left out): wall ticks, wall per executed tick,
	 * |reach change|, |change of (own H - target H)|, the share whose state changed, and the ticks per controller.
	 */
	private static JsonObject intentDurations(List<Instrument.Opt> options) {
		Map<String, List<Instrument.Opt>> byStyle = new java.util.TreeMap<>();
		Map<java.util.UUID, String> styleOf = new java.util.HashMap<>();
		for (Instrument.Bot b : Instrument.bots()) styleOf.put(b.id, b.style);
		for (Instrument.Opt o : options) {
			if (!o.isIntent() || o.reason == null || o.reason.equals("bot_removed")) continue;
			byStyle.computeIfAbsent(styleOf.getOrDefault(o.bot, "?"), k -> new ArrayList<>()).add(o);
		}
		JsonObject out = new JsonObject();
		byStyle.forEach((style, list) -> {
			List<Double> wall = new ArrayList<>(), ratio = new ArrayList<>(), exec = new ArrayList<>(), reach = new ArrayList<>(),
				hp = new ArrayList<>(), notExec = new ArrayList<>();
			int changed = 0, known = 0;
			long[] exits = new long[Instrument.Exit.values().length];
			long noStage = 0, violates = 0;
			for (Instrument.Opt o : list) {
				wall.add((double) o.wallTicks);
				exec.add((double) o.executed);
				if (o.executed > 0) ratio.add(o.wallTicks / (double) o.executed);
				notExec.add((double) (o.wallTicks - o.executed));
				if (!Double.isNaN(o.reachStart) && !Double.isNaN(o.reachEnd)) reach.add(Math.abs(o.reachEnd - o.reachStart));
				if (!Float.isNaN(o.selfStart) && !Float.isNaN(o.selfEnd) && !Float.isNaN(o.targetStart) && !Float.isNaN(o.targetEnd)) {
					hp.add((double) Math.abs((o.selfEnd - o.targetEnd) - (o.selfStart - o.targetStart)));
				}
				if (o.endState != null) {
					known++;
					if (o.endState != o.state) changed++;
				}
				for (int i = 0; i < exits.length; i++) exits[i] += o.exitTicks[i];
				noStage += o.meleeNoStage;
				violates += o.meleeViolates;
			}
			JsonObject st = new JsonObject();
			st.addProperty("options", list.size());
			st.add("wall_ticks", dist(wall));
			st.add("executed_ticks", dist(exec));
			st.add("wall_per_executed", dist(ratio));
			st.add("not_executed_ticks", dist(notExec));
			st.add("abs_reach_change", dist(reach));
			st.add("abs_hp_diff_change", dist(hp));
			st.addProperty("state_changed", changed);
			st.addProperty("state_known", known);
			JsonObject ct = new JsonObject();
			for (Instrument.Exit e : Instrument.Exit.values()) if (exits[e.ordinal()] > 0) ct.addProperty(e.name().toLowerCase(java.util.Locale.ROOT), exits[e.ordinal()]);
			st.add("controller_ticks", ct);
			st.addProperty("melee_no_intent_stage", noStage);
			st.addProperty("melee_final_violates", violates);
			out.add(style, st);
		});
		return out;
	}
}
