package kr.hoyeon.practicekit;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import kr.hoyeon.practicekit.item.ModItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /practicebot spawn [count 1-100] [level 0-100 | easy|normal|hard|veryhard|max | lt5..ht1] [kit]
 * /practicebot kits | list | clear
 * Only available in singleplayer worlds (the integrated server).
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class PracticeKit implements ModInitializer {
	private static final List<String> LEVEL_SUGGESTIONS = new ArrayList<>();

	static {
		for (int i = BotSettings.MIN_LEVEL; i <= BotSettings.MAX_LEVEL; i += 5) LEVEL_SUGGESTIONS.add(Integer.toString(i));
		LEVEL_SUGGESTIONS.addAll(List.of("easy", "normal", "hard", "veryhard", "max",
			"lt5", "ht5", "lt4", "ht4", "lt3", "ht3", "lt2", "ht2", "lt1", "ht1"));
	}

	@Override
	public void onInitialize() {
		ModItems.init();
		// Mannequins get the attack attributes a player has, so vanilla weapon code (spear jabs and charges,
		// mace smash, attack cooldown) works for practice bots exactly as it does for players.
		FabricDefaultAttributeRegistry.MODIFY.register(ctx -> ctx.modify(EntityTypes.MANNEQUIN, (type, builder) ->
			builder.add(Attributes.ATTACK_DAMAGE, 1.0).add(Attributes.ATTACK_SPEED, 4.0).add(Attributes.MOVEMENT_SPEED, 0.1)));
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			register(dispatcher);
			kr.hoyeon.practicekit.kit.KitCommands.register(dispatcher);
		});
		// learned stances live in the world folder
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(kr.hoyeon.practicekit.bot.Learner::load);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> kr.hoyeon.practicekit.bot.Learner.save());
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (server.getTickCount() % 1200 == 0) kr.hoyeon.practicekit.bot.Learner.save();
		});
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("practicebot")
			.requires(src -> src.getServer() != null && src.getServer().isSingleplayer())
			.then(Commands.literal("spawn")
				.executes(ctx -> spawn(ctx, 1, "normal", "diamond"))
				.then(Commands.argument("count", IntegerArgumentType.integer(1, 100))
					.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), "normal", "diamond"))
					.then(Commands.argument("level", StringArgumentType.word())
						.suggests((c, b) -> SharedSuggestionProvider.suggest(LEVEL_SUGGESTIONS, b))
						.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), StringArgumentType.getString(ctx, "level"), "diamond"))
						.then(Commands.argument("kit", StringArgumentType.word())
							.suggests((c, b) -> {
								List<String> all = new ArrayList<>(Kits.DESCRIPTIONS.keySet());
								all.addAll(kr.hoyeon.practicekit.kit.PlayerKits.list(c.getSource().getServer()));
								return SharedSuggestionProvider.suggest(all, b);
							})
							.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"),
								StringArgumentType.getString(ctx, "level"), StringArgumentType.getString(ctx, "kit")))
							.then(Commands.argument("skin", StringArgumentType.word())
								.suggests((c, b) -> SharedSuggestionProvider.suggest(kr.hoyeon.practicekit.bot.Skins.names(), b))
								.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"),
									StringArgumentType.getString(ctx, "level"), StringArgumentType.getString(ctx, "kit"),
									StringArgumentType.getString(ctx, "skin"))))))))
			.then(Commands.literal("skins").executes(ctx -> {
				ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.skin.list",
					String.join(", ", kr.hoyeon.practicekit.bot.Skins.names())), false);
				return kr.hoyeon.practicekit.bot.Skins.BUNDLED.size();
			}))
			.then(Commands.literal("kits").executes(PracticeKit::kits))
			.then(Commands.literal("clear").executes(PracticeKit::clear))
			.then(Commands.literal("list").executes(PracticeKit::list))
			.then(Commands.literal("stats")
				.executes(ctx -> {
					List<Mannequin> list = bots(ctx.getSource().getLevel());
					long now = ctx.getSource().getLevel().getGameTime();
					MutableComponent msg = Component.translatable("command.practicekit.stats.header", list.size());
					for (Mannequin m : list) {
						PracticeBotHolder h = (PracticeBotHolder) m;
						msg.append(Component.literal("\n - Lv" + h.practicekit$getSettings().level + " " + h.practicekit$getSettings().kit + ": "
							+ h.practicekit$getBrain().stats.summary(now)));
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
						.suggests((c, b) -> SharedSuggestionProvider.suggest(Kits.DESCRIPTIONS.keySet(), b))
						.executes(ctx -> {
							String st = StringArgumentType.getString(ctx, "style").toLowerCase(Locale.ROOT);
							kr.hoyeon.practicekit.bot.Learner.reset(st);
							ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.learning.reset", st), false);
							return 1;
						})))));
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
		float yaw = player.getYRot();
		Vec3 forward = new Vec3(-Mth.sin(yaw * Mth.DEG_TO_RAD), 0, Mth.cos(yaw * Mth.DEG_TO_RAD));
		Vec3 side = new Vec3(forward.z, 0, -forward.x);
		int made = 0;
		List<Mannequin> spawned = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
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
			((PracticeBotHolder) bot).practicekit$setSettings(settings);
			bot.setCustomName(Component.literal("PvP Bot [Lv" + lv + " " + kit + "]"));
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

	private static int clear(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = bots(ctx.getSource().getLevel());
		list.forEach(Mannequin::discard);
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.removed", list.size()), false);
		return list.size();
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = bots(ctx.getSource().getLevel());
		MutableComponent msg = Component.translatable("command.practicekit.list_header", list.size());
		for (Mannequin m : list) {
			PracticeBotHolder h = (PracticeBotHolder) m;
			BotSettings s = h.practicekit$getSettings();
			msg.append(Component.literal("\n - "));
			msg.append(Component.translatable("command.practicekit.list_entry",
				m.getUUID().toString().substring(0, 8),
				String.format(Locale.ROOT, "%.0f %.0f %.0f", m.getX(), m.getY(), m.getZ()),
				s.level, s.kit,
				String.format(Locale.ROOT, "%.1f", m.getHealth()),
				h.practicekit$getBrain().status(m, s)));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return list.size();
	}
}
