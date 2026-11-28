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
 * /practicebot spawn [count] [level 1-10 | beginner|easy|normal|hard|expert|max] [kit]
 * /practicebot kits | list | clear
 * Only available in singleplayer worlds (the integrated server).
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class PracticeKit implements ModInitializer {
	private static final List<String> LEVEL_SUGGESTIONS = new ArrayList<>();

	static {
		for (int i = BotSettings.MIN_LEVEL; i <= BotSettings.MAX_LEVEL; i++) LEVEL_SUGGESTIONS.add(Integer.toString(i));
		LEVEL_SUGGESTIONS.addAll(List.of("beginner", "easy", "normal", "hard", "expert", "max"));
	}

	@Override
	public void onInitialize() {
		ModItems.init();
		// Mannequins get the attack attributes a player has, so vanilla weapon code (spear jabs and charges,
		// mace smash, attack cooldown) works for practice bots exactly as it does for players.
		FabricDefaultAttributeRegistry.MODIFY.register(ctx -> ctx.modify(EntityTypes.MANNEQUIN, (type, builder) ->
			builder.add(Attributes.ATTACK_DAMAGE, 1.0).add(Attributes.ATTACK_SPEED, 4.0).add(Attributes.MOVEMENT_SPEED, 0.1)));
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("practicebot")
			.requires(src -> src.getServer() != null && src.getServer().isSingleplayer())
			.then(Commands.literal("spawn")
				.executes(ctx -> spawn(ctx, 1, "normal", "diamond"))
				.then(Commands.argument("count", IntegerArgumentType.integer(1, 16))
					.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), "normal", "diamond"))
					.then(Commands.argument("level", StringArgumentType.word())
						.suggests((c, b) -> SharedSuggestionProvider.suggest(LEVEL_SUGGESTIONS, b))
						.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), StringArgumentType.getString(ctx, "level"), "diamond"))
						.then(Commands.argument("kit", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(Kits.DESCRIPTIONS.keySet(), b))
							.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"),
								StringArgumentType.getString(ctx, "level"), StringArgumentType.getString(ctx, "kit")))))))
			.then(Commands.literal("kits").executes(PracticeKit::kits))
			.then(Commands.literal("clear").executes(PracticeKit::clear))
			.then(Commands.literal("list").executes(PracticeKit::list)));
	}

	private static List<Mannequin> bots(ServerLevel level) {
		List<Mannequin> out = new ArrayList<>();
		for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> ((PracticeBotHolder) m).practicekit$isBot())) out.add(m);
		return out;
	}

	private static int spawn(CommandContext<CommandSourceStack> ctx, int count, String levelText, String kitText) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		int lv = BotSettings.parseLevel(levelText);
		String kit = kitText.toLowerCase(Locale.ROOT);
		if (lv < 0) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_level", levelText));
			return 0;
		}
		if (!Kits.exists(kit)) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_kit", kitText, String.join(", ", Kits.DESCRIPTIONS.keySet())));
			return 0;
		}
		ServerPlayer player = src.getPlayerOrException();
		ServerLevel level = src.getLevel();
		float yaw = player.getYRot();
		Vec3 forward = new Vec3(-Mth.sin(yaw * Mth.DEG_TO_RAD), 0, Mth.cos(yaw * Mth.DEG_TO_RAD));
		Vec3 side = new Vec3(forward.z, 0, -forward.x);
		int made = 0;
		for (int i = 0; i < count; i++) {
			Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
			if (bot == null) continue;
			double offset = (i - (count - 1) / 2.0) * 1.5;
			Vec3 pos = player.position().add(forward.scale(5)).add(side.scale(offset));
			bot.snapTo(pos.x, player.getY(), pos.z, yaw + 180F, 0F);
			bot.setYHeadRot(yaw + 180F);
			bot.setYBodyRot(yaw + 180F);
			BotSettings settings = BotSettings.forLevel(lv);
			Kits.apply(level, bot, settings, kit);
			((PracticeBotHolder) bot).practicekit$setSettings(settings);
			bot.setCustomName(Component.literal("PvP Bot [Lv" + lv + " " + kit + "]"));
			bot.setCustomNameVisible(true);
			if (level.addFreshEntity(bot)) made++;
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
