package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.PracticeKit;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /practicebot spawn [count 1-100] [level 0-1000 | easy|normal|hard|veryhard|pro|max | lt5..ht1] [kit]
 *   [skin | as <Name>] [target <spec>] [name <botName>]
 *   (with "as <Name>" and no level, the character's own level: see Persona; target specs: BotTargets)
 * /practicebot spawn [count [level]] as <ParrotX2|Wemmbu|SpokeIsHere|FlameFrags>  (Unstable SMP, see Persona)
 * /bot ... is the same command.
 * /practicebot kits | list | clear [all] | remove <name> | target <name|all> <spec> | skins | stats [reset] | learning ...
 * 1.18: list, clear, remove and target only touch the bots you spawned (from the console: all of them).
 * Only available in singleplayer worlds (the integrated server).
 */
public final class BotCommands {
	private BotCommands() {
	}

	/** "as <Name>": an Unstable SMP character (Persona) after any part of the spawn arguments. */
	private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> as(int part) {
		return Commands.literal("as").then(Commands.argument("persona", StringArgumentType.word())
			.suggests((c, b) -> Compat.suggest(Persona.names(), b))
			.executes(ctx -> {
				int count = part >= 1 ? IntegerArgumentType.getInteger(ctx, "count") : 1;
				String level = part >= 2 ? StringArgumentType.getString(ctx, "level") : null; // none: the character's own
				String kit = part >= 3 ? StringArgumentType.getString(ctx, "kit") : null;
				return spawnAs(ctx, count, level, kit, StringArgumentType.getString(ctx, "persona"));
			}));
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		var node = dispatcher.register(Commands.literal("practicebot")
			.requires(src -> kr.hoyeon.practicekit.Perms.allowed(src, kr.hoyeon.practicekit.Perms.Feature.BOT)) // 2.6.2: ops and players given it (/pkperm)
			.then(Commands.literal("spawn")
				.executes(ctx -> spawn(ctx, 1, "normal", "diamond"))
				.then(as(0))
				.then(Commands.argument("count", IntegerArgumentType.integer(1, 100))
					.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), "normal", "diamond"))
					.then(as(1))
					.then(Commands.argument("level", StringArgumentType.word())
						.suggests((c, b) -> Compat.suggest(PracticeKit.LEVEL_SUGGESTIONS, b))
						.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), StringArgumentType.getString(ctx, "level"), "diamond"))
						.then(as(2))
						.then(Commands.argument("kit", StringArgumentType.word())
							.suggests((c, b) -> {
								List<String> all = new ArrayList<>(Kits.DESCRIPTIONS.keySet());
								all.addAll(kr.hoyeon.practicekit.kit.PlayerKits.list(c.getSource().getServer()));
								return Compat.suggest(all, b);
							})
							.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"),
								StringArgumentType.getString(ctx, "level"), StringArgumentType.getString(ctx, "kit")))
							// 1.18: [skin | as <Name>] [target <spec>] [name <botName>] in any order after the kit
							.then(Commands.argument("options", StringArgumentType.greedyString())
								.suggests(BotCommands::suggestOptions)
								.executes(ctx -> spawnOptions(ctx, IntegerArgumentType.getInteger(ctx, "count"),
									StringArgumentType.getString(ctx, "level"), StringArgumentType.getString(ctx, "kit"),
									StringArgumentType.getString(ctx, "options"))))))))
			.then(Commands.literal("skins").executes(ctx -> {
				ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.skin.list",
					String.join(", ", kr.hoyeon.practicekit.bot.Skins.names())), false);
				return kr.hoyeon.practicekit.bot.Skins.BUNDLED.size();
			}))
			.then(Commands.literal("kits").executes(BotCommands::kits))
			.then(Commands.literal("clear").executes(ctx -> clear(ctx, false))
				.then(Commands.literal("all").executes(ctx -> clear(ctx, true))))
			.then(Commands.literal("list").executes(BotCommands::list))
			.then(Commands.literal("remove").then(Commands.argument("name", StringArgumentType.word())
				.suggests((c, b) -> Compat.suggest(ownNames(c.getSource()), b))
				.executes(ctx -> remove(ctx, StringArgumentType.getString(ctx, "name")))))
			.then(Commands.literal("target").then(Commands.argument("bot", StringArgumentType.word())
				.suggests((c, b) -> {
					List<String> all = new ArrayList<>(ownNames(c.getSource()));
					all.add("all");
					return Compat.suggest(all, b);
				})
				.then(Commands.argument("spec", StringArgumentType.word())
					.suggests((c, b) -> Compat.suggest(BotTargets.suggestions(c.getSource().getServer()), b))
					.executes(ctx -> retarget(ctx, StringArgumentType.getString(ctx, "bot"), StringArgumentType.getString(ctx, "spec"))))))
			.then(Commands.literal("stats")
				.executes(ctx -> {
					List<Mannequin> list = bots(ctx.getSource().getLevel());
					long now = ctx.getSource().getLevel().getGameTime();
					MutableComponent msg = Component.translatable("command.practicekit.stats.header", list.size());
					for (Mannequin m : list) {
						PracticeBotHolder h = (PracticeBotHolder) m;
						msg.append(Component.literal("\n - Lv" + h.practicekit$getSettings().level + " " + h.practicekit$getSettings().kit + ": "
							+ h.practicekit$getBrain().stats.summary(now) + h.practicekit$getBrain().tunerSummary(h.practicekit$getSettings())));
					}
					ctx.getSource().sendSuccess(() -> msg, false);
					return list.size();
				})
				.then(Commands.literal("reset").executes(ctx -> {
					List<Mannequin> list = bots(ctx.getSource().getLevel());
					for (Mannequin m : list) ((PracticeBotHolder) m).practicekit$getBrain().stats.reset();
					ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.stats.reset", list.size()), false);
					return list.size();
				})))
			.then(InstrumentCommands.node()) // 2.6.4: measurement counters (no effect on play)
			.then(EvalRunner.node()) // 2.8.3: evaluation rounds and models (learning frozen only)
			.then(Commands.literal("learning")
				.then(Commands.literal("stats").executes(ctx -> {
					List<String> lines = kr.hoyeon.practicekit.bot.Learner.stats();
					MutableComponent msg = Component.translatable("command.practicekit.learning.header");
					if (lines.isEmpty()) msg.append(Component.literal("\n -"));
					lines.forEach(l -> msg.append(Component.literal("\n - " + l)));
					ctx.getSource().sendSuccess(() -> msg, false);
					return lines.size();
				}))
				.then(Commands.literal("reset")
					.executes(ctx -> {
						kr.hoyeon.practicekit.bot.Learner.reset(null);
						ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.learning.reset", "*"), false);
						return 1;
					})
					.then(Commands.argument("style", StringArgumentType.word())
						.suggests((c, b) -> Compat.suggest(Kits.DESCRIPTIONS.keySet(), b))
						.executes(ctx -> {
							String st = StringArgumentType.getString(ctx, "style").toLowerCase(Locale.ROOT);
							kr.hoyeon.practicekit.bot.Learner.reset(st);
							ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.learning.reset", st), false);
							return 1;
						})))));
		// /bot: the same command, shorter
		dispatcher.register(Commands.literal("bot")
			.requires(src -> kr.hoyeon.practicekit.Perms.allowed(src, kr.hoyeon.practicekit.Perms.Feature.BOT)) // 2.6.2: ops and players given it (/pkperm)
			.redirect(node));
	}

	private static int spawnAs(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText, String personaText)
			throws CommandSyntaxException {
		Persona.P p = Persona.find(personaText);
		if (p == null) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.unknown_persona", personaText, String.join(", ", Persona.names())));
			return 0;
		}
		return spawn(ctx, count, levelText != null ? levelText : Integer.toString(p.level()), kitText != null ? kitText : p.kit(), p.name(), p,
			BotTargets.DEFAULT, null);
	}

	private static final List<String> KEYWORDS = List.of("as", "target", "name");

	/** [skin | as <Name>] [target <spec>] [name <botName>] after the kit. */
	private static int spawnOptions(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText, String options)
			throws CommandSyntaxException {
		String[] tok = options.trim().split("\\s+");
		String skin = null, personaText = null, target = BotTargets.DEFAULT, name = null;
		int i = 0;
		if (tok.length > 0 && !tok[0].isEmpty() && !KEYWORDS.contains(tok[0].toLowerCase(Locale.ROOT))) skin = tok[i++];
		while (i < tok.length) {
			String key = tok[i].toLowerCase(Locale.ROOT);
			if (!KEYWORDS.contains(key) || i + 1 >= tok.length) {
				ctx.getSource().sendFailure(Component.translatable("command.practicekit.spawn.options", options));
				return 0;
			}
			String val = tok[i + 1];
			switch (key) {
				case "as" -> personaText = val;
				case "target" -> target = val;
				default -> name = val;
			}
			i += 2;
		}
		if (!BotTargets.validSpec(target)) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.target.invalid", target, String.join(", ", BotTargets.MODES)));
			return 0;
		}
		if (name != null && !name.matches("[A-Za-z0-9_]{1,16}")) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.botname.invalid", name));
			return 0;
		}
		Persona.P p = null;
		if (personaText != null) {
			p = Persona.find(personaText);
			if (p == null) {
				ctx.getSource().sendFailure(Component.translatable("command.practicekit.unknown_persona", personaText, String.join(", ", Persona.names())));
				return 0;
			}
			if (skin == null) skin = p.name();
		}
		return spawn(ctx, count, levelText, kitText, skin, p, BotTargets.normalize(target), name);
	}

	private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestOptions(
		CommandContext<CommandSourceStack> c, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
		String rem = b.getRemaining();
		int cut = rem.lastIndexOf(' ') + 1;
		String[] before = rem.substring(0, cut).trim().isEmpty() ? new String[0] : rem.substring(0, cut).trim().split("\\s+");
		String prev = before.length > 0 ? before[before.length - 1].toLowerCase(Locale.ROOT) : "";
		var sb = b.createOffset(b.getStart() + cut);
		List<String> options;
		if (prev.equals("as")) options = Persona.names();
		else if (prev.equals("target")) options = BotTargets.suggestions(c.getSource().getServer());
		else if (prev.equals("name")) options = List.of("Bot");
		else {
			options = new ArrayList<>(KEYWORDS);
			if (before.length == 0) options.addAll(Skins.names());
		}
		return Compat.suggest(options, sb);
	}

	private static List<Mannequin> bots(ServerLevel level) {
		List<Mannequin> out = new ArrayList<>();
		for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> ((PracticeBotHolder) m).practicekit$isBot())) out.add(m);
		return out;
	}

	private static int spawn(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText) throws CommandSyntaxException {
		return spawn(ctx, count, levelText, kitText, null);
	}

	private static int spawn(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText, String skin) throws CommandSyntaxException {
		return spawn(ctx, count, levelText, kitText, skin, null, BotTargets.DEFAULT, null);
	}

	private static int spawn(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText, String skin,
							 Persona.P persona, String targetSpec, String wantName) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		int lv = BotSettings.parseLevel(levelText);
		String kit = kitText.toLowerCase(Locale.ROOT);
		if (lv < 0) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_level", levelText));
			return 0;
		}
		boolean custom = !Kits.exists(kit) && kr.hoyeon.practicekit.kit.PlayerKits.exists(src.getServer(), kit);
		if (!Kits.exists(kit) && !custom) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_kit", kitText, String.join(", ", Kits.DESCRIPTIONS.keySet())));
			return 0;
		}
		ServerPlayer player = src.getPlayerOrException();
		ServerLevel level = src.getLevel();
		// 1.18: names are unique among living bots
		if (wantName != null && BotTargets.botByName(src.getServer(), wantName) != null) {
			src.sendFailure(Component.translatable("command.practicekit.botname.taken", wantName));
			return 0;
		}
		java.util.Set<String> taken = new java.util.HashSet<>();
		String base = wantName != null ? wantName : persona != null ? persona.name() : "Bot";
		float yaw = player.getYRot();
		Vec3 forward = new Vec3(-Mth.sin(yaw * Mth.DEG_TO_RAD), 0, Mth.cos(yaw * Mth.DEG_TO_RAD));
		Vec3 side = new Vec3(forward.z, 0, -forward.x);
		int made = 0;
		List<Mannequin> spawned = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			//#if MC >= 26.2
			Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
			//#else
			//$$ Mannequin bot = EntityType.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
			//#endif
			if (bot == null) continue;
			// rows of 10, 1.5 blocks apart, starting 5 blocks in front
			int perRow = Math.min(count, 10);
			double offset = (i % 10 - (perRow - 1) / 2.0) * 1.5;
			Vec3 pos = player.position().add(forward.scale(5 + (i / 10) * 1.5)).add(side.scale(offset));
			bot.snapTo(pos.x, player.getY(), pos.z, yaw + 180F, 0F);
			bot.setYHeadRot(yaw + 180F);
			bot.setYBodyRot(yaw + 180F);
			BotSettings settings = BotSettings.forLevel(lv);
			if (custom) {
				try {
					kr.hoyeon.practicekit.kit.PlayerKits.applyToBot(src.getServer(), bot, settings, kit);
				} catch (java.io.IOException e) {
					src.sendFailure(Component.literal(e.toString()));
					return made;
				}
			} else {
				Kits.apply(level, bot, settings, kit);
			}
			if (persona != null) settings.setPersona(persona.id());
			settings.owner = player.getUUID();
			settings.targetMode = targetSpec;
			settings.name = i == 0 && wantName != null ? wantName : BotTargets.freeName(src.getServer(), base, taken);
			taken.add(settings.name.toLowerCase(Locale.ROOT));
			((PracticeBotHolder) bot).practicekit$setSettings(settings);
			bot.setCustomName(Component.literal(settings.name + " [Lv" + lv + " " + kit + "]"));
			bot.setCustomNameVisible(true);
			if (level.addFreshEntity(bot)) {
				made++;
				spawned.add(bot);
			}
		}
		if (skin == null) {
			for (Mannequin bot : spawned) kr.hoyeon.practicekit.bot.Skins.apply(src.getServer(), src, List.of(bot), null); // random each
		} else {
			kr.hoyeon.practicekit.bot.Skins.apply(src.getServer(), src, spawned, skin);
		}
		int total = made;
		src.sendSuccess(() -> Component.translatable("command.practicekit.spawned", total, lv, kit), false);
		return made;
	}

	private static int kits(CommandContext<CommandSourceStack> ctx) {
		MutableComponent msg = Component.translatable("command.practicekit.kits_header");
		Kits.DESCRIPTIONS.forEach((id, desc) -> msg.append(Component.literal("\n - " + id + ": " + desc)));
		ctx.getSource().sendSuccess(() -> msg, false);
		return Kits.DESCRIPTIONS.size();
	}

	/** Your own bots (from the console: every bot), in every dimension. */
	private static List<Mannequin> own(CommandSourceStack src) {
		List<Mannequin> all = BotTargets.allBots(src.getServer());
		if (!(src.getEntity() instanceof ServerPlayer p)) return all;
		List<Mannequin> out = new ArrayList<>();
		for (Mannequin m : all) if (BotTargets.ownedBy(m, p.getUUID())) out.add(m);
		return out;
	}

	private static List<String> ownNames(CommandSourceStack src) {
		List<String> out = new ArrayList<>();
		for (Mannequin m : own(src)) {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			if (n != null) out.add(n);
		}
		return out;
	}

	private static int remove(CommandContext<CommandSourceStack> ctx, String name) {
		for (Mannequin m : own(ctx.getSource())) {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			if (name.equalsIgnoreCase(n)) {
				m.discard();
				ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.bot.removed_one", n), false);
				return 1;
			}
		}
		ctx.getSource().sendFailure(Component.translatable("command.practicekit.bot.not_yours", name));
		return 0;
	}

	private static int retarget(CommandContext<CommandSourceStack> ctx, String bot, String spec) {
		if (!BotTargets.validSpec(spec)) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.target.invalid", spec, String.join(", ", BotTargets.MODES)));
			return 0;
		}
		String norm = BotTargets.normalize(spec);
		int n = 0;
		for (Mannequin m : own(ctx.getSource())) {
			BotSettings s = ((PracticeBotHolder) m).practicekit$getSettings();
			if (bot.equalsIgnoreCase("all") || bot.equalsIgnoreCase(s.name)) {
				s.targetMode = norm;
				n++;
			}
		}
		if (n == 0) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.bot.not_yours", bot));
			return 0;
		}
		int total = n;
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.target.set", total, norm), false);
		return n;
	}

	private static int clear(CommandContext<CommandSourceStack> ctx, boolean all) {
		List<Mannequin> list = all ? BotTargets.allBots(ctx.getSource().getServer()) : own(ctx.getSource());
		list.forEach(Mannequin::discard);
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.removed", list.size()), false);
		return list.size();
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = own(ctx.getSource());
		MutableComponent msg = Component.translatable("command.practicekit.list_header", list.size());
		for (Mannequin m : list) {
			PracticeBotHolder h = (PracticeBotHolder) m;
			BotSettings s = h.practicekit$getSettings();
			msg.append(Component.literal("\n - "));
			msg.append(Component.translatable("command.practicekit.list_entry",
				(s.name != null ? s.name : m.getUUID().toString().substring(0, 8)) + " → " + s.targetMode,
				String.format(Locale.ROOT, "%.0f %.0f %.0f", m.getX(), m.getY(), m.getZ()),
				s.level, s.kit + (Persona.find(s.persona) != null ? " (" + Persona.find(s.persona).name() + ")" : ""),
				String.format(Locale.ROOT, "%.1f", m.getHealth()),
				s.food + "/20",
				h.practicekit$getBrain().status(m, s)));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return list.size();
	}
}
