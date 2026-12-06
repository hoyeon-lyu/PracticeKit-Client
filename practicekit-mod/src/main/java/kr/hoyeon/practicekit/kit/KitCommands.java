package kr.hoyeon.practicekit.kit;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import kr.hoyeon.practicekit.Perms;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.net.FakeLag;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.Locale;

/**
 * /kit (the kit menu, 1.15), /kit edit <kit>, /kit save|load|list|delete and /kit load default <kit>; /ping set|get|off.
 * Singleplayer only, like /practicebot.
 */
public final class KitCommands {
	private KitCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("kit")
			.requires(src -> Perms.allowed(src, Perms.Feature.KIT)) // 2.6.2: ops and players given it (/pkperm)
			// 1.15: /kit alone opens the MCPVP-style kit menu, /kit edit <kit> its layout editor
			.executes(ctx -> {
				KitMenus.openSelect(ctx.getSource().getPlayerOrException(), 0);
				return 1;
			})
			.then(Commands.literal("edit")
				.then(Commands.argument("kit", StringArgumentType.word())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(Kits.DESCRIPTIONS.keySet(), b))
					.executes(ctx -> {
						String k = StringArgumentType.getString(ctx, "kit").toLowerCase(Locale.ROOT);
						if (!Kits.exists(k)) {
							ctx.getSource().sendFailure(Component.translatable("command.practicekit.unknown_kit", k, String.join(", ", Kits.DESCRIPTIONS.keySet())));
							return 0;
						}
						KitMenus.openEditor(ctx.getSource().getPlayerOrException(), k, 0);
						return 1;
					})))
			.then(Commands.literal("save")
				.then(Commands.argument("name", StringArgumentType.word()).executes(KitCommands::save)))
			.then(Commands.literal("load")
				.then(Commands.literal("default")
					.then(Commands.argument("kit", StringArgumentType.word())
						.suggests((c, b) -> SharedSuggestionProvider.suggest(Kits.DESCRIPTIONS.keySet(), b))
						.executes(KitCommands::loadDefault)))
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(PlayerKits.list(c.getSource().getServer()), b))
					.executes(KitCommands::load)))
			.then(Commands.literal("delete")
				.then(Commands.argument("name", StringArgumentType.word())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(PlayerKits.list(c.getSource().getServer()), b))
					.executes(KitCommands::delete)))
			.then(Commands.literal("list").executes(KitCommands::list)));

		dispatcher.register(Commands.literal("ping")
			.requires(src -> Perms.allowed(src, Perms.Feature.PING))
			.then(Commands.literal("set")
				.then(Commands.argument("ms", IntegerArgumentType.integer(0, 2000))
					.executes(ctx -> setPing(ctx, IntegerArgumentType.getInteger(ctx, "ms"), 0))
					.then(Commands.argument("jitter", IntegerArgumentType.integer(0, 500))
						.executes(ctx -> setPing(ctx, IntegerArgumentType.getInteger(ctx, "ms"), IntegerArgumentType.getInteger(ctx, "jitter"))))))
			.then(Commands.literal("off").executes(ctx -> setPing(ctx, 0, 0)))
			.then(Commands.literal("get").executes(ctx -> {
				int[] st = FakeLag.get(ctx.getSource().getPlayerOrException().getUUID());
				ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.ping.get", st[0], st[1]), false);
				return st[0];
			})));
	}

	private static String name(CommandContext<CommandSourceStack> ctx) {
		return StringArgumentType.getString(ctx, "name").toLowerCase(Locale.ROOT);
	}

	private static int save(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		String n = name(ctx);
		if (!PlayerKits.validName(n) || Kits.exists(n) || n.equals("default")) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.kit.bad_name", n));
			return 0;
		}
		// 1.18: at most 20 kits per player (saving over one of your own is fine)
		if (!(PlayerKits.exists(p.level().getServer(), n) && p.getStringUUID().equals(PlayerKits.ownerOf(p.level().getServer(), n)))
			&& PlayerKits.countOwnedBy(p.level().getServer(), p.getStringUUID()) >= PlayerKits.MAX_PER_PLAYER) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.kit.limit", PlayerKits.MAX_PER_PLAYER));
			return 0;
		}
		try {
			PlayerKits.save(p, n);
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal(e.toString()));
			return 0;
		}
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.kit.saved", n, n, n), false);
		return 1;
	}

	private static int load(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		String n = name(ctx);
		if (!PlayerKits.exists(ctx.getSource().getServer(), n)) {
			if (Kits.exists(n)) return giveDefault(ctx, p, n); // "/kit load crystal" works too
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.kit.missing", n));
			return 0;
		}
		try {
			PlayerKits.load(p, n);
		} catch (IOException e) {
			ctx.getSource().sendFailure(Component.literal(e.toString()));
			return 0;
		}
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.kit.loaded", n), false);
		return 1;
	}

	private static int loadDefault(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer p = ctx.getSource().getPlayerOrException();
		String k = StringArgumentType.getString(ctx, "kit").toLowerCase(Locale.ROOT);
		if (!Kits.exists(k)) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.unknown_kit", k, String.join(", ", Kits.DESCRIPTIONS.keySet())));
			return 0;
		}
		return giveDefault(ctx, p, k);
	}

	private static int giveDefault(CommandContext<CommandSourceStack> ctx, ServerPlayer p, String k) {
		Kits.giveTo(p.level(), p, k);
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.kit.loaded_default", k), false);
		return 1;
	}

	private static int delete(CommandContext<CommandSourceStack> ctx) {
		String n = name(ctx);
		boolean ok;
		try {
			ok = PlayerKits.delete(ctx.getSource().getServer(), n);
		} catch (IOException e) {
			ok = false;
		}
		if (!ok) {
			ctx.getSource().sendFailure(Component.translatable("command.practicekit.kit.missing", n));
			return 0;
		}
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.kit.deleted", n), false);
		return 1;
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		var names = PlayerKits.list(ctx.getSource().getServer());
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.kit.list",
			names.isEmpty() ? "-" : String.join(", ", names), String.join(", ", Kits.DESCRIPTIONS.keySet())), false);
		return names.size();
	}

	/** 2.6.2: the player's own lag (others on LAN or the server are not slowed). */
	private static int setPing(CommandContext<CommandSourceStack> ctx, int ms, int jitter) throws CommandSyntaxException {
		FakeLag.set(ctx.getSource().getPlayerOrException(), ms, jitter);
		ctx.getSource().sendSuccess(() -> ms == 0
			? Component.translatable("command.practicekit.ping.off")
			: Component.translatable("command.practicekit.ping.set", ms, jitter), false);
		return ms;
	}
}
