package kr.hoyeon.practicekit.battlefield;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import kr.hoyeon.practicekit.PracticeKit;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Persona;
import kr.hoyeon.practicekit.bot.BotTargets;
import kr.hoyeon.practicekit.bot.Kits;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * /battlefield new &lt;type&gt; &lt;bot [as &lt;Name&gt;] | player&gt; &lt;name&gt; [rounds wins [customkit [bot level|- [seed]]]]  - makes an arena in a new dimension
 *                                  (1.9: a series of up to `rounds` rounds, first to `wins` takes it)
 * /battlefield join &lt;name&gt; [saved kit]  - 1.9: bring a kit saved with /kit save (when the arena allows it)
 * /battlefield modify &lt;name&gt; &lt;rounds&gt; &lt;wins&gt; | customkit &lt;true|false&gt; | level &lt;bot level&gt; | map &lt;map&gt; | seed &lt;number|word|random&gt;
 * /battlefield join &lt;name&gt;    - get ready; a player battle starts once both players have joined
 *                                  (hidden and refused while you have already joined one)
 * /battlefield leave           - stop waiting, or give up the running match
 * /battlefield del &lt;name&gt;     - the owner (or an operator) deletes the arena and its dimension
 * /battlefield list
 * Works in singleplayer, on LAN and on servers; anybody may make up to {@value Battlefields#MAX_PER_OWNER} arenas.
 */
public final class BattlefieldCommands {
	private BattlefieldCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("battlefield")
			.then(Commands.literal("new")
				.then(Commands.argument("type", StringArgumentType.word())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(Kits.DESCRIPTIONS.keySet(), b))
					.then(Commands.argument("opponent", StringArgumentType.word())
						.suggests((c, b) -> {
							List<String> names = new ArrayList<>(List.of("bot", "none"));
							for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) {
								if (p != c.getSource().getEntity()) names.add(p.getName().getString());
							}
							return SharedSuggestionProvider.suggest(names, b);
						})
						// bot battles: "as <Name>" makes the bot an Unstable SMP character (Persona)
						.then(Commands.literal("as")
							.then(Commands.argument("persona", StringArgumentType.word())
								.suggests((c, b) -> SharedSuggestionProvider.suggest(Persona.names(), b))
								.then(nameChain())))
						.then(nameChain()))))
			.then(Commands.literal("modify")
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests(BattlefieldCommands::suggestOwned)
					.then(Commands.argument("rounds", IntegerArgumentType.integer(1, 99))
						.then(Commands.argument("wins", IntegerArgumentType.integer(1, 99))
							.executes(ctx -> modify(ctx, "rounds", null))))
					.then(Commands.literal("customkit")
						.then(Commands.argument("allow", BoolArgumentType.bool())
							.executes(ctx -> modify(ctx, "customkit", null))))
					.then(Commands.literal("level")
						.then(Commands.argument("level", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(PracticeKit.LEVEL_SUGGESTIONS, b))
							.executes(ctx -> modify(ctx, "level", StringArgumentType.getString(ctx, "level")))))
					.then(Commands.literal("map")
						.then(Commands.argument("map", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(Wilds.allNames(), b))
							.executes(ctx -> modify(ctx, "map", StringArgumentType.getString(ctx, "map")))))
					// the terrain's seed: a number, any word (hashed like the world creation screen does) or random
					.then(Commands.literal("seed")
						.then(Commands.argument("seed", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(List.of("random"), b))
							.executes(ctx -> modify(ctx, "seed", StringArgumentType.getString(ctx, "seed")))))
					// 1.18: seconds before a round starts
					.then(Commands.literal("countdown")
						.then(Commands.argument("seconds", IntegerArgumentType.integer(0, 60))
							.executes(ctx -> modify(ctx, "countdown", null))))
					// 1.18: several bots, each with its own kit, level, character and target
					.then(Commands.literal("bots")
						.then(Commands.argument("count", IntegerArgumentType.integer(0, Battlefield.MAX_BOTS))
							.executes(ctx -> modify(ctx, "bots", null))))
					// 2.6: who may join: everybody, only the listed players, or everybody but them
					.then(Commands.literal("access")
						.then(Commands.literal("all").executes(ctx -> modify(ctx, "access.mode", "all")))
						.then(Commands.literal("allow").executes(ctx -> modify(ctx, "access.mode", "allow")))
						.then(Commands.literal("deny").executes(ctx -> modify(ctx, "access.mode", "deny")))
						.then(Commands.literal("add")
							.then(Commands.argument("player", StringArgumentType.word())
								.suggests((c, b) -> {
									List<String> names = new ArrayList<>();
									for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) names.add(p.getName().getString());
									return SharedSuggestionProvider.suggest(names, b);
								})
								.executes(ctx -> modify(ctx, "access.add", StringArgumentType.getString(ctx, "player")))))
						.then(Commands.literal("remove")
							.then(Commands.argument("player", StringArgumentType.word())
								.suggests((c, b) -> {
									Battlefield bf = Battlefields.get(StringArgumentType.getString(c, "name").toLowerCase(Locale.ROOT));
									return SharedSuggestionProvider.suggest(bf == null ? List.of() : new ArrayList<>(bf.accessList.values()), b);
								})
								.executes(ctx -> modify(ctx, "access.remove", StringArgumentType.getString(ctx, "player")))))
						.then(Commands.literal("clear").executes(ctx -> modify(ctx, "access.clear", null))))
					.then(Commands.literal("target")
						.then(Commands.argument("spec", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(BotTargets.suggestions(c.getSource().getServer()), b))
							.executes(ctx -> modify(ctx, "target", StringArgumentType.getString(ctx, "spec")))))
					.then(Commands.literal("kit")
						.then(Commands.argument("kit", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(kitChoices(), b))
							.executes(ctx -> modify(ctx, "kit", StringArgumentType.getString(ctx, "kit")))))
					.then(Commands.literal("bot")
						.then(Commands.argument("index", IntegerArgumentType.integer(1, Battlefield.MAX_BOTS))
							.then(Commands.literal("kit")
								.then(Commands.argument("value", StringArgumentType.word())
									.suggests((c, b) -> SharedSuggestionProvider.suggest(kitChoices(), b))
									.executes(ctx -> modify(ctx, "bot.kit", StringArgumentType.getString(ctx, "value")))))
							.then(Commands.literal("level")
								.then(Commands.argument("value", StringArgumentType.word())
									.suggests((c, b) -> SharedSuggestionProvider.suggest(PracticeKit.LEVEL_SUGGESTIONS, b))
									.executes(ctx -> modify(ctx, "bot.level", StringArgumentType.getString(ctx, "value")))))
							.then(Commands.literal("persona")
								.then(Commands.argument("value", StringArgumentType.word())
									.suggests((c, b) -> {
										List<String> n = new ArrayList<>(Persona.names());
										n.add("none");
										return SharedSuggestionProvider.suggest(n, b);
									})
									.executes(ctx -> modify(ctx, "bot.persona", StringArgumentType.getString(ctx, "value")))))
							.then(Commands.literal("target")
								.then(Commands.argument("value", StringArgumentType.word())
									.suggests((c, b) -> SharedSuggestionProvider.suggest(BotTargets.suggestions(c.getSource().getServer()), b))
									.executes(ctx -> modify(ctx, "bot.target", StringArgumentType.getString(ctx, "value")))))
							// 2.5: the bot's skin (a saved or bundled skin, a player's name, or random)
							.then(Commands.literal("skin")
								.then(Commands.argument("value", StringArgumentType.word())
									.suggests((c, b) -> {
										List<String> n = new ArrayList<>();
										n.add("random");
										for (kr.hoyeon.practicekit.bot.SkinLibrary.Entry e : kr.hoyeon.practicekit.bot.SkinLibrary.all(c.getSource().getServer())) n.add(e.name());
										return SharedSuggestionProvider.suggest(n, b);
									})
									.executes(ctx -> modify(ctx, "bot.skin", StringArgumentType.getString(ctx, "value")))))))))
			.then(Commands.literal("join")
				// gone from the command list (and refused) while the player has already joined an arena
				.requires(src -> !(src.getEntity() instanceof ServerPlayer p) || !Battlefields.isJoined(p))
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests((c, b) -> {
						List<String> names = new ArrayList<>();
						if (c.getSource().getEntity() instanceof ServerPlayer p) {
							for (Battlefield bf : Battlefields.all()) if (bf.canJoin(p.getUUID()) && !bf.inMatch()) names.add(bf.name);
						}
						return SharedSuggestionProvider.suggest(names, b);
					})
					.executes(ctx -> join(ctx, null))
					// a kit saved with /kit save, instead of the type's built-in kit
					.then(Commands.argument("kit", StringArgumentType.word())
						.suggests(BattlefieldCommands::suggestKits)
						.executes(ctx -> join(ctx, StringArgumentType.getString(ctx, "kit"))))))
			.then(Commands.literal("leave").executes(BattlefieldCommands::leave))
			// 2.6: change the kit you bring while waiting (a kit saved with /kit save, or "default")
			.then(Commands.literal("kit")
				.requires(src -> !(src.getEntity() instanceof ServerPlayer p) || Battlefields.isJoined(p))
				.then(Commands.argument("kit", StringArgumentType.word())
					.suggests((c, b) -> {
						List<String> n = new ArrayList<>(List.of("default"));
						n.addAll(kr.hoyeon.practicekit.kit.PlayerKits.list(c.getSource().getServer()));
						return SharedSuggestionProvider.suggest(n, b);
					})
					.executes(BattlefieldCommands::kit)))
			// 2.6: start the match with everybody waiting in the arena (and its bots)
			.then(Commands.literal("play")
				.requires(src -> !(src.getEntity() instanceof ServerPlayer p) || Battlefields.isJoined(p))
				.executes(BattlefieldCommands::play))
			// 2.6.2: the same button under the name it has with others waiting (ready / not ready)
			.then(Commands.literal("ready")
				.requires(src -> !(src.getEntity() instanceof ServerPlayer p) || Battlefields.isJoined(p))
				.executes(BattlefieldCommands::play))
			.then(Commands.literal("del")
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests(BattlefieldCommands::suggestOwned)
					.executes(BattlefieldCommands::delete)))
			.then(Commands.literal("list").executes(BattlefieldCommands::list)));
	}

	/** name [rounds wins [customkit [botlevel]]], the same after "bot" and after "bot as <Name>". */
	private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> nameChain() {
		// optional series rule: up to <rounds> rounds, first to <wins> takes it
		return Commands.argument("name", StringArgumentType.word())
			.executes(ctx -> create(ctx, 1, 1, true, null))
			.then(Commands.argument("rounds", IntegerArgumentType.integer(1, 99))
				.then(Commands.argument("wins", IntegerArgumentType.integer(1, 99))
					.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"), true, null))
					// whether players may bring a kit saved with /kit save (default true)
					.then(Commands.argument("customkit", BoolArgumentType.bool())
						.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"),
							BoolArgumentType.getBool(ctx, "customkit"), null))
						// the bot's level (bot battles): 0-1000 or a tier name
						.then(Commands.argument("botlevel", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(PracticeKit.LEVEL_SUGGESTIONS, b))
							.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"),
								BoolArgumentType.getBool(ctx, "customkit"), StringArgumentType.getString(ctx, "botlevel")))
							// the terrain's seed (a number, a word or random); "-" in place of the level for player battles
							.then(Commands.argument("seed", StringArgumentType.word())
								.suggests((c, b) -> SharedSuggestionProvider.suggest(List.of("random"), b))
								.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"),
									BoolArgumentType.getBool(ctx, "customkit"), StringArgumentType.getString(ctx, "botlevel")))
								// 1.18: seconds of countdown before each round (default 5)
								.then(Commands.argument("countdown", IntegerArgumentType.integer(0, 60))
									.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"),
										BoolArgumentType.getBool(ctx, "customkit"), StringArgumentType.getString(ctx, "botlevel")))
									// 1.18: the map to start with (instead of the kit's default)
									.then(Commands.argument("map", StringArgumentType.word())
										.suggests((c, b) -> SharedSuggestionProvider.suggest(Wilds.allNames(), b))
										.executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "rounds"), IntegerArgumentType.getInteger(ctx, "wins"),
											BoolArgumentType.getBool(ctx, "customkit"), StringArgumentType.getString(ctx, "botlevel"))))))))));
	}

	/**
	 * A seed the way the world creation screen reads one: a whole number as it is, "random" (or nothing) a new
	 * random one, any other text its hash code.
	 */
	static long parseSeed(String text) {
		if (text == null || text.isBlank() || text.equalsIgnoreCase("random")) return new java.util.Random().nextLong();
		try {
			return Long.parseLong(text);
		} catch (NumberFormatException e) {
			return text.hashCode();
		}
	}

	/** The "seed" argument of /battlefield new, or null. */
	private static String seedArg(CommandContext<CommandSourceStack> ctx) {
		try {
			return StringArgumentType.getString(ctx, "seed");
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** The "countdown" argument of /battlefield new, or 5. */
	private static int countdownArg(CommandContext<CommandSourceStack> ctx) {
		try {
			return IntegerArgumentType.getInteger(ctx, "countdown");
		} catch (IllegalArgumentException e) {
			return 5;
		}
	}

	/** The "map" argument of /battlefield new, or null. */
	private static String mapArg(CommandContext<CommandSourceStack> ctx) {
		try {
			return StringArgumentType.getString(ctx, "map").toLowerCase(Locale.ROOT);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** Kits a bot of an arena can be given: "default" (the arena's own) or any built-in kit. */
	private static List<String> kitChoices() {
		List<String> n = new ArrayList<>(List.of("default"));
		n.addAll(Kits.DESCRIPTIONS.keySet());
		return n;
	}

	/** The "as <Name>" argument, or null when the command had none. */
	private static String personaArg(CommandContext<CommandSourceStack> ctx) {
		try {
			return StringArgumentType.getString(ctx, "persona");
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestKits(
			CommandContext<CommandSourceStack> c, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
		return SharedSuggestionProvider.suggest(kr.hoyeon.practicekit.kit.PlayerKits.list(c.getSource().getServer()), b);
	}

	/** Arenas the sender may change or delete: their own, or all of them for an operator. */
	private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestOwned(
			CommandContext<CommandSourceStack> c, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
		List<String> names = new ArrayList<>();
		boolean admin = isAdmin(c.getSource());
		UUID me = c.getSource().getEntity() instanceof ServerPlayer p ? p.getUUID() : null;
		for (Battlefield bf : Battlefields.all()) if (admin || bf.owner.equals(me)) names.add(bf.name);
		return SharedSuggestionProvider.suggest(names, b);
	}

	private static boolean isAdmin(CommandSourceStack src) {
		return Commands.LEVEL_GAMEMASTERS.check(src.permissions());
	}

	private static int create(CommandContext<CommandSourceStack> ctx, int rounds, int wins, boolean customKits, String levelText)
			throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer owner = src.getPlayerOrException();
		String type = StringArgumentType.getString(ctx, "type").toLowerCase(Locale.ROOT);
		String opp = StringArgumentType.getString(ctx, "opponent");
		String name = StringArgumentType.getString(ctx, "name").toLowerCase(Locale.ROOT);
		if (!Kits.exists(type)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.unknown_type", type, String.join(", ", Kits.DESCRIPTIONS.keySet())));
			return 0;
		}
		if (!name.matches(Battlefield.NAME_PATTERN)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.bad_name", name));
			return 0;
		}
		if (Battlefields.get(name) != null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.exists", name));
			return 0;
		}
		if (Battlefields.ownedBy(owner.getUUID()) >= Battlefields.MAX_PER_OWNER || Battlefields.all().size() >= Battlefields.MAX_TOTAL) {
			src.sendFailure(Component.translatable("battlefield.practicekit.limit", Battlefields.MAX_PER_OWNER, Battlefields.MAX_TOTAL));
			return 0;
		}
		if (!checkRule(src, rounds, wins)) return 0;
		int botLevel = 500;
		String personaText = personaArg(ctx);
		Persona.P persona = null;
		if (personaText != null) {
			if (!opp.equalsIgnoreCase("bot")) {
				src.sendFailure(Component.translatable("battlefield.practicekit.not_bot"));
				return 0;
			}
			persona = Persona.find(personaText);
			if (persona == null) {
				src.sendFailure(Component.translatable("command.practicekit.unknown_persona", personaText, String.join(", ", Persona.names())));
				return 0;
			}
		}
		if ("-".equals(levelText)) levelText = null; // no level given (player battles that set a seed)
		if (persona != null && levelText == null) botLevel = persona.level(); // 1.14: the character's own level
		if (levelText != null) {
			if (!opp.equalsIgnoreCase("bot")) {
				src.sendFailure(Component.translatable("battlefield.practicekit.not_bot"));
				return 0;
			}
			botLevel = BotSettings.parseLevel(levelText);
			if (botLevel < 0) {
				src.sendFailure(Component.translatable("command.practicekit.unknown_level", levelText));
				return 0;
			}
		}
		ServerPlayer opponent = null;
		boolean noBots = opp.equalsIgnoreCase("none");
		if (!opp.equalsIgnoreCase("bot") && !noBots) {
			opponent = src.getServer().getPlayerList().getPlayerByName(opp);
			if (opponent == null) {
				src.sendFailure(Component.translatable("battlefield.practicekit.no_player", opp));
				return 0;
			}
			if (opponent == owner) {
				src.sendFailure(Component.translatable("battlefield.practicekit.self"));
				return 0;
			}
		}
		if (name.equals("as")) {
			src.sendFailure(Component.translatable("battlefield.practicekit.bad_name", name));
			return 0;
		}
		String seedText = seedArg(ctx);
		String map = mapArg(ctx);
		if (map != null && !Wilds.allNames().contains(map)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.unknown_map", map, String.join(", ", Wilds.allNames())));
			return 0;
		}
		Battlefield bf = Battlefields.create(name, type, owner, opponent, botLevel, rounds, wins, customKits, persona != null ? persona.id() : null,
			seedText != null ? parseSeed(seedText) : null, map, countdownArg(ctx));
		if (noBots) {
			bf.withBots = false; // 2.6: the players who join fight each other
			Battlefields.save();
		}
		src.sendSuccess(() -> Component.translatable("battlefield.practicekit.created", bf.name, type, bf.opponentLabel(),
			rules(bf), mapLabel(bf), bf.name), false);
		if (opponent != null) {
			opponent.sendSystemMessage(Component.translatable("battlefield.practicekit.invite", owner.getName(), bf.name, type, rules(bf), bf.name));
		}
		return 1;
	}

	/** "meadow (시드 123)": the map and the seed its terrain comes from. */
	static Component mapLabel(Battlefield bf) {
		return Component.translatable("battlefield.practicekit.map_seed", bf.map, Long.toString(bf.seed));
	}

	/** "3판 2선승, 커스텀 키트 허용"-style line for messages. */
	static Component rules(Battlefield bf) {
		return Component.translatable("battlefield.practicekit.rules", bf.rounds, bf.winsNeeded,
			Component.translatable(bf.customKits ? "battlefield.practicekit.custom_on" : "battlefield.practicekit.custom_off"));
	}

	private static boolean checkRule(CommandSourceStack src, int rounds, int wins) {
		if (wins > rounds) {
			src.sendFailure(Component.translatable("battlefield.practicekit.bad_rounds", rounds, wins));
			return false;
		}
		return true;
	}

	/** The bot-battle settings of /battlefield modify (1.18). False (with a message) when the value is wrong. */
	private static boolean modifyBots(CommandSourceStack src, CommandContext<CommandSourceStack> ctx, Battlefield bf, String what, String value) {
		List<Battlefield.BotSpec> specs = bf.specs();
		if (what.equals("bots")) {
			bf.setBotCount(IntegerArgumentType.getInteger(ctx, "count"));
			return true;
		}
		if (what.equals("target") || what.equals("bot.target")) {
			if (!BotTargets.validSpec(value)) {
				src.sendFailure(Component.translatable("command.practicekit.target.invalid", value, String.join(", ", BotTargets.MODES)));
				return false;
			}
		}
		if (what.equals("target")) {
			for (Battlefield.BotSpec b : specs) b.target = BotTargets.normalize(value);
			return true;
		}
		if (what.equals("kit") || what.equals("bot.kit")) {
			String k = value.toLowerCase(Locale.ROOT);
			if (!k.equals("default") && !Kits.exists(k)) {
				src.sendFailure(Component.translatable("battlefield.practicekit.unknown_type", value, String.join(", ", Kits.DESCRIPTIONS.keySet())));
				return false;
			}
			value = k.equals("default") ? null : Kits.canonical(k);
		}
		if (what.equals("kit")) {
			for (Battlefield.BotSpec b : specs) b.kit = value; // one kit for every bot
			return true;
		}
		int i = IntegerArgumentType.getInteger(ctx, "index") - 1;
		if (i >= specs.size()) {
			src.sendFailure(Component.translatable("battlefield.practicekit.no_bot", i + 1, specs.size()));
			return false;
		}
		Battlefield.BotSpec b = specs.get(i);
		switch (what) {
			case "bot.kit" -> b.kit = value;
			case "bot.level" -> {
				int lv = BotSettings.parseLevel(value);
				if (lv < 0) {
					src.sendFailure(Component.translatable("command.practicekit.unknown_level", value));
					return false;
				}
				b.level = lv;
			}
			case "bot.persona" -> {
				if (value.equalsIgnoreCase("none")) {
					b.persona = null;
				} else {
					Persona.P p = Persona.find(value);
					if (p == null) {
						src.sendFailure(Component.translatable("command.practicekit.unknown_persona", value, String.join(", ", Persona.names())));
						return false;
					}
					b.persona = p.id();
				}
			}
			case "bot.target" -> b.target = BotTargets.normalize(value);
			case "bot.skin" -> {
				if (value.equalsIgnoreCase("random") || value.equalsIgnoreCase("none")) {
					b.skin = null;
				} else if (kr.hoyeon.practicekit.bot.Skins.bundledName(value) == null && kr.hoyeon.practicekit.bot.SkinLibrary.saved(src.getServer(), value) == null
					&& !net.minecraft.util.StringUtil.isValidPlayerName(value)) {
					src.sendFailure(Component.translatable("command.practicekit.skin.invalid", value));
					return false;
				} else {
					b.skin = value;
				}
				bf.botSkins.remove(i); // the next round wears the new choice
			}
			default -> {
				return false;
			}
		}
		return true;
	}

	/** /battlefield modify <name> <rounds> <wins> | customkit <true|false> | level <level> | map <theme> */
	private static int modify(CommandContext<CommandSourceStack> ctx, String what, String value) {
		CommandSourceStack src = ctx.getSource();
		String name = StringArgumentType.getString(ctx, "name").toLowerCase(Locale.ROOT);
		Battlefield bf = Battlefields.get(name);
		if (bf == null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.unknown", name));
			return 0;
		}
		boolean owner = src.getEntity() instanceof ServerPlayer p && bf.owner.equals(p.getUUID());
		if (!owner && !isAdmin(src)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.not_owner_modify", bf.ownerName));
			return 0;
		}
		if (bf.inMatch()) {
			src.sendFailure(Component.translatable("battlefield.practicekit.busy"));
			return 0;
		}
		switch (what) {
			case "rounds" -> {
				int rounds = IntegerArgumentType.getInteger(ctx, "rounds"), wins = IntegerArgumentType.getInteger(ctx, "wins");
				if (!checkRule(src, rounds, wins)) return 0;
				bf.rounds = rounds;
				bf.winsNeeded = wins;
			}
			case "customkit" -> bf.customKits = BoolArgumentType.getBool(ctx, "allow");
			case "level" -> {
				if (!bf.isBotBattle()) {
					src.sendFailure(Component.translatable("battlefield.practicekit.not_bot"));
					return 0;
				}
				int lv = BotSettings.parseLevel(value);
				if (lv < 0) {
					src.sendFailure(Component.translatable("command.practicekit.unknown_level", value));
					return 0;
				}
				bf.botLevel = lv;
				for (Battlefield.BotSpec b : bf.specs()) b.level = lv; // every bot
			}
			case "countdown" -> bf.countdown = IntegerArgumentType.getInteger(ctx, "seconds");
			case "bots" -> {
				int n = IntegerArgumentType.getInteger(ctx, "count");
				bf.withBots = n > 0; // 2.6: 0 = no bots, the players fight each other
				if (n > 0) bf.setBotCount(n);
			}
			case "access.mode" -> bf.access = value;
			case "access.clear" -> bf.accessList.clear();
			case "access.add" -> {
				ServerPlayer target = src.getServer().getPlayerList().getPlayerByName(value);
				UUID id;
				String pn;
				if (target != null) {
					id = target.getUUID();
					pn = target.getName().getString();
				} else {
					var known = src.getServer().services().nameToIdCache().get(value);
					if (known.isEmpty()) {
						src.sendFailure(Component.translatable("battlefield.practicekit.no_player", value));
						return 0;
					}
					id = known.get().id();
					pn = known.get().name();
				}
				if (id.equals(bf.owner)) {
					src.sendFailure(Component.translatable("battlefield.practicekit.self"));
					return 0;
				}
				bf.accessList.put(id, pn);
			}
			case "access.remove" -> {
				UUID found = null;
				for (java.util.Map.Entry<UUID, String> e : bf.accessList.entrySet()) if (e.getValue().equalsIgnoreCase(value)) found = e.getKey();
				if (found == null) {
					src.sendFailure(Component.translatable("battlefield.practicekit.not_listed", value));
					return 0;
				}
				bf.accessList.remove(found);
			}
			case "target", "kit", "bot.kit", "bot.level", "bot.persona", "bot.target", "bot.skin" -> {
				if (!bf.isBotBattle()) {
					src.sendFailure(Component.translatable("battlefield.practicekit.not_bot"));
					return 0;
				}
				if (!modifyBots(src, ctx, bf, what, value)) return 0;
			}
			case "seed" -> {
				long sd = parseSeed(value);
				src.sendSuccess(() -> Component.translatable("battlefield.practicekit.generating", bf.name, bf.map), false);
				Battlefields.reseed(bf, sd);
			}
			case "map" -> {
				String m = value.toLowerCase(Locale.ROOT);
				if (!Wilds.allNames().contains(m)) {
					src.sendFailure(Component.translatable("battlefield.practicekit.unknown_map", value, String.join(", ", Wilds.allNames())));
					return 0;
				}
				bf.map = m;
				src.sendSuccess(() -> Component.translatable("battlefield.practicekit.generating", bf.name, m), false);
				Battlefields.rebuild(bf); // a new world for the new map
			}
			default -> {
				return 0;
			}
		}
		Battlefields.save();
		if (what.startsWith("access.")) Battlefields.dropDisallowed(bf);
		Component msg = Component.translatable("battlefield.practicekit.modified", bf.name, rules(bf), bf.opponentLabel(), mapLabel(bf));
		src.sendSuccess(() -> msg, false);
		// the players waiting in the arena should know the rules changed
		for (UUID id : new ArrayList<>(bf.joined)) {
			ServerPlayer other = src.getServer().getPlayerList().getPlayer(id);
			if (other != null && other != src.getEntity()) other.sendSystemMessage(msg);
		}
		return 1;
	}

	private static int join(CommandContext<CommandSourceStack> ctx, String kit) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer p = src.getPlayerOrException();
		String name = StringArgumentType.getString(ctx, "name").toLowerCase(Locale.ROOT);
		Battlefield bf = Battlefields.get(name);
		if (bf == null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.unknown", name));
			return 0;
		}
		if (Battlefields.isJoined(p)) { // the command is hidden then, but a typed one still arrives
			src.sendFailure(Component.translatable("battlefield.practicekit.already_joined"));
			return 0;
		}
		if (!bf.canJoin(p.getUUID())) {
			src.sendFailure(Component.translatable("battlefield.practicekit.not_allowed", bf.name, bf.ownerName));
			return 0;
		}
		if (bf.inMatch()) {
			src.sendFailure(Component.translatable("battlefield.practicekit.busy"));
			return 0;
		}
		if (kit != null) {
			kit = kit.toLowerCase(Locale.ROOT);
			if (!bf.customKits) {
				src.sendFailure(Component.translatable("battlefield.practicekit.custom_disabled", bf.name, bf.type));
				return 0;
			}
			if (!kr.hoyeon.practicekit.kit.PlayerKits.exists(src.getServer(), kit)) {
				src.sendFailure(Component.translatable("battlefield.practicekit.kit_missing", kit));
				return 0;
			}
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.kit_chosen", kit));
		}
		Battlefields.join(bf, p, kit);
		return 1;
	}

	private static int kit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		ServerPlayer p = src.getPlayerOrException();
		Battlefield bf = Battlefields.joinedBy(p.getUUID());
		if (bf == null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.not_joined"));
			return 0;
		}
		if (bf.inMatch()) {
			src.sendFailure(Component.translatable("battlefield.practicekit.busy"));
			return 0;
		}
		String kit = StringArgumentType.getString(ctx, "kit").toLowerCase(Locale.ROOT);
		if (kit.equals("default")) {
			Battlefields.setKit(bf, p, null);
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.kit_default", bf.type));
			return 1;
		}
		if (!bf.customKits) {
			src.sendFailure(Component.translatable("battlefield.practicekit.custom_disabled", bf.name, bf.type));
			return 0;
		}
		if (!kr.hoyeon.practicekit.kit.PlayerKits.exists(src.getServer(), kit)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.kit_missing", kit));
			return 0;
		}
		Battlefields.setKit(bf, p, kit);
		p.sendSystemMessage(Component.translatable("battlefield.practicekit.kit_chosen", kit));
		return 1;
	}

	private static int play(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		Battlefield bf = Battlefields.joinedBy(p.getUUID());
		if (bf == null) {
			ctx.getSource().sendFailure(Component.translatable("battlefield.practicekit.not_joined"));
			return 0;
		}
		if (bf.inMatch()) {
			ctx.getSource().sendFailure(Component.translatable("battlefield.practicekit.busy"));
			return 0;
		}
		return Battlefields.play(bf, p) ? 1 : 0;
	}

	private static int leave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		Battlefield bf = Battlefields.joinedBy(p.getUUID());
		if (bf == null) {
			ctx.getSource().sendFailure(Component.translatable("battlefield.practicekit.not_joined"));
			return 0;
		}
		Battlefields.leave(bf, p);
		return 1;
	}

	private static int delete(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack src = ctx.getSource();
		String name = StringArgumentType.getString(ctx, "name").toLowerCase(Locale.ROOT);
		Battlefield bf = Battlefields.get(name);
		if (bf == null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.unknown", name));
			return 0;
		}
		boolean owner = src.getEntity() instanceof ServerPlayer p && bf.owner.equals(p.getUUID());
		if (!owner && !isAdmin(src)) {
			src.sendFailure(Component.translatable("battlefield.practicekit.not_owner", bf.ownerName));
			return 0;
		}
		Battlefields.delete(bf);
		src.sendSuccess(() -> Component.translatable("battlefield.practicekit.deleted", name), false);
		return 1;
	}

	/** "everybody", "only Steve, Alex", "everybody but Bob". */
	static Component accessText(Battlefield bf) {
		String names = String.join(", ", bf.accessList.values());
		return switch (bf.access) {
			case "allow" -> Component.translatable("battlefield.practicekit.access.allow", names.isEmpty() ? "-" : names);
			case "deny" -> Component.translatable("battlefield.practicekit.access.deny", names.isEmpty() ? "-" : names);
			default -> Component.translatable("battlefield.practicekit.access.all");
		};
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		MutableComponent msg = Component.translatable("battlefield.practicekit.list_header", Battlefields.all().size());
		for (Battlefield bf : Battlefields.all()) {
			String vs = bf.opponentLabel();
			msg.append(Component.literal("\n - "));
			String rec = bf.recordText();
			msg.append(Component.translatable("battlefield.practicekit.list_entry2", bf.name, bf.type, bf.ownerName, vs,
				Component.translatable(bf.inMatch() ? "battlefield.practicekit.state.match" : "battlefield.practicekit.state.waiting"),
				bf.joined.size(), accessText(bf), rec.isEmpty() ? "-" : rec, rules(bf), mapLabel(bf)));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return Battlefields.all().size();
	}
}
