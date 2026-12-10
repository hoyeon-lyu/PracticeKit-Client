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
 * /practicebot instrument reset        all counters to zero (kits and bots)
 * /practicebot instrument export [tag] practicekit/instrument/stats-&lt;time&gt;[-tag].json (per bot, per kit, model hash)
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
			.then(Commands.literal("reset").executes(InstrumentCommands::reset))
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

	private static int kits(CommandContext<CommandSourceStack> ctx) {
		Map<String, Instrument> kits = Instrument.kits();
		MutableComponent msg = Component.literal("계측 (키트별, 학습 고정 " + (Learner.frozen ? "켜짐" : "꺼짐") + ", 모델 " + modelHash().substring(0, 12) + ")");
		if (kits.isEmpty()) msg.append("\n - 아직 기록이 없습니다");
		kits.forEach((k, ins) -> msg.append(Component.literal("\n - " + k + ": " + ins.summary())));
		ctx.getSource().sendSuccess(() -> msg, false);
		return kits.size();
	}

	private static int bots(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = allBots(ctx.getSource().getServer());
		MutableComponent msg = Component.literal("계측 (봇별 " + list.size() + "개)");
		for (Mannequin m : list) {
			PracticeBotHolder h = (PracticeBotHolder) m;
			BotSettings s = h.practicekit$getSettings();
			msg.append(Component.literal("\n - " + m.getName().getString() + " (Lv" + s.level + " " + s.kit + "): " + h.practicekit$getBrain().ins.summary()));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return list.size();
	}

	private static int reset(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = allBots(ctx.getSource().getServer());
		for (Mannequin m : list) ((PracticeBotHolder) m).practicekit$getBrain().ins.reset();
		Instrument.resetKits();
		return say(ctx, "계측을 초기화했습니다 (봇 " + list.size() + "개, 키트 합계 전부).");
	}

	private static int freeze(CommandContext<CommandSourceStack> ctx, boolean on) {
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
		MinecraftServer server = ctx.getSource().getServer();
		try {
			List<String> lines = new ArrayList<>();
			String hash = modelHash();
			lines.add("# PracticeKit model snapshot " + LocalDateTime.now() + " sha256 " + hash + " frozen " + Learner.frozen);
			lines.addAll(Learner.modelLines());
			Path f = dir(server).resolve("model-" + stamp(tag) + ".txt");
			Files.write(f, lines, StandardCharsets.UTF_8);
			return say(ctx, "모델 스냅샷: " + server.getWorldPath(LevelResource.ROOT).relativize(f) + " (sha256 " + hash.substring(0, 12) + ")");
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal("스냅샷을 쓰지 못했습니다: " + e.getMessage()));
			return 0;
		}
	}

	private static int export(CommandContext<CommandSourceStack> ctx, String tag) {
		MinecraftServer server = ctx.getSource().getServer();
		JsonObject root = new JsonObject();
		root.addProperty("format", "practicekit-instrument-1");
		root.addProperty("time", LocalDateTime.now().toString());
		root.addProperty("tag", tag);
		root.addProperty("model_sha256", modelHash());
		root.addProperty("learning_frozen", Learner.frozen);
		JsonArray bots = new JsonArray();
		for (Mannequin m : allBots(server)) {
			PracticeBotHolder h = (PracticeBotHolder) m;
			BotSettings s = h.practicekit$getSettings();
			JsonObject o = h.practicekit$getBrain().ins.toJson();
			o.addProperty("name", m.getName().getString());
			o.addProperty("uuid", m.getStringUUID());
			o.addProperty("level", s.level);
			o.addProperty("power", s.power());
			o.addProperty("kit", s.kit);
			o.addProperty("style", s.style);
			o.addProperty("learn", s.learn);
			bots.add(o);
		}
		root.add("bots", bots);
		JsonObject kits = new JsonObject();
		Instrument.kits().forEach((k, ins) -> kits.add(k, ins.toJson()));
		root.add("kits", kits);
		try {
			Path f = dir(server).resolve("stats-" + stamp(tag) + ".json");
			Files.writeString(f, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
			return say(ctx, "계측 내보내기: " + server.getWorldPath(LevelResource.ROOT).relativize(f) + " (봇 " + bots.size() + ", 키트 " + kits.size() + ")");
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal("내보내지 못했습니다: " + e.getMessage()));
			return 0;
		}
	}
}
