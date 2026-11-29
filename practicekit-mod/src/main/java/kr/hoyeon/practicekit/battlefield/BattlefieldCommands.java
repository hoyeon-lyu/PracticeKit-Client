package kr.hoyeon.practicekit.battlefield;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import kr.hoyeon.practicekit.PracticeKit;
import kr.hoyeon.practicekit.bot.BotSettings;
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
 * /battlefield new &lt;type&gt; &lt;bot | player&gt; &lt;name&gt; [bot level]  - makes an arena in a new dimension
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
							List<String> names = new ArrayList<>(List.of("bot"));
							for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) {
								if (p != c.getSource().getEntity()) names.add(p.getName().getString());
							}
							return SharedSuggestionProvider.suggest(names, b);
						})
						.then(Commands.argument("name", StringArgumentType.word())
							.executes(ctx -> create(ctx, null))
							.then(Commands.argument("level", StringArgumentType.word())
								.suggests((c, b) -> SharedSuggestionProvider.suggest(PracticeKit.LEVEL_SUGGESTIONS, b))
								.executes(ctx -> create(ctx, StringArgumentType.getString(ctx, "level"))))))))
			.then(Commands.literal("join")
				// gone from the command list (and refused) while the player has already joined an arena
				.requires(src -> !(src.getEntity() instanceof ServerPlayer p) || !Battlefields.isJoined(p))
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests((c, b) -> {
						List<String> names = new ArrayList<>();
						if (c.getSource().getEntity() instanceof ServerPlayer p) {
							for (Battlefield bf : Battlefields.all()) if (bf.isParticipant(p.getUUID())) names.add(bf.name);
						}
						return SharedSuggestionProvider.suggest(names, b);
					})
					.executes(BattlefieldCommands::join)))
			.then(Commands.literal("leave").executes(BattlefieldCommands::leave))
			.then(Commands.literal("del")
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests((c, b) -> {
						List<String> names = new ArrayList<>();
						boolean admin = isAdmin(c.getSource());
						UUID me = c.getSource().getEntity() instanceof ServerPlayer p ? p.getUUID() : null;
						for (Battlefield bf : Battlefields.all()) if (admin || bf.owner.equals(me)) names.add(bf.name);
						return SharedSuggestionProvider.suggest(names, b);
					})
					.executes(BattlefieldCommands::delete)))
			.then(Commands.literal("list").executes(BattlefieldCommands::list)));
	}

	private static boolean isAdmin(CommandSourceStack src) {
		return Commands.LEVEL_GAMEMASTERS.check(src.permissions());
	}

	private static int create(CommandContext<CommandSourceStack> ctx, String levelText) throws CommandSyntaxException {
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
		ServerPlayer opponent = null;
		int level = 50;
		if (opp.equalsIgnoreCase("bot")) {
			if (levelText != null) {
				level = BotSettings.parseLevel(levelText);
				if (level < 0) {
					src.sendFailure(Component.translatable("command.practicekit.unknown_level", levelText));
					return 0;
				}
			}
		} else {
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
		Battlefield bf = Battlefields.create(name, type, owner, opponent, level);
		String vs = opponent == null ? "Bot Lv" + level : opponent.getName().getString();
		src.sendSuccess(() -> Component.translatable("battlefield.practicekit.created", bf.name, type, vs, bf.name), false);
		if (opponent != null) {
			opponent.sendSystemMessage(Component.translatable("battlefield.practicekit.invite", owner.getName(), bf.name, type, bf.name));
		}
		return 1;
	}

	private static int join(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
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
		if (!bf.isParticipant(p.getUUID())) {
			src.sendFailure(Component.translatable("battlefield.practicekit.not_participant", bf.ownerName, bf.opponentName));
			return 0;
		}
		if (bf.inMatch()) {
			src.sendFailure(Component.translatable("battlefield.practicekit.busy"));
			return 0;
		}
		Battlefields.join(bf, p);
		return 1;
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

	private static int list(CommandContext<CommandSourceStack> ctx) {
		MutableComponent msg = Component.translatable("battlefield.practicekit.list_header", Battlefields.all().size());
		for (Battlefield bf : Battlefields.all()) {
			String vs = bf.opponentLabel();
			msg.append(Component.literal("\n - "));
			msg.append(Component.translatable("battlefield.practicekit.list_entry", bf.name, bf.type, bf.ownerName, vs,
				Component.translatable(bf.inMatch() ? "battlefield.practicekit.state.match" : "battlefield.practicekit.state.waiting"),
				bf.ownerWins, bf.opponentWins));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return Battlefields.all().size();
	}
}
