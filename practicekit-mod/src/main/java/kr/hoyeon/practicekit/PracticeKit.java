package kr.hoyeon.practicekit;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;

/**
 * /practicebot spawn [count] [easy|normal|hard|expert] [none|iron|diamond|netherite]
 * /practicebot clear
 * /practicebot list
 * Only available in singleplayer worlds (the integrated server).
 */
public final class PracticeKit implements ModInitializer {
	private static final List<String> DIFFICULTIES = List.of("easy", "normal", "hard", "expert");
	private static final List<String> KITS = List.of("none", "iron", "diamond", "netherite");

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));
	}

	private static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("practicebot")
			.requires(src -> src.getServer() != null && src.getServer().isSingleplayer())
			.then(Commands.literal("spawn")
				.executes(ctx -> spawn(ctx, 1, "normal", "diamond"))
				.then(Commands.argument("count", IntegerArgumentType.integer(1, 16))
					.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), "normal", "diamond"))
					.then(Commands.argument("difficulty", StringArgumentType.word())
						.suggests((c, b) -> SharedSuggestionProvider.suggest(DIFFICULTIES, b))
						.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"), StringArgumentType.getString(ctx, "difficulty"), "diamond"))
						.then(Commands.argument("kit", StringArgumentType.word())
							.suggests((c, b) -> SharedSuggestionProvider.suggest(KITS, b))
							.executes(ctx -> spawn(ctx, IntegerArgumentType.getInteger(ctx, "count"),
								StringArgumentType.getString(ctx, "difficulty"), StringArgumentType.getString(ctx, "kit")))))))
			.then(Commands.literal("clear").executes(PracticeKit::clear))
			.then(Commands.literal("list").executes(PracticeKit::list)));
	}

	private static List<Mannequin> bots(ServerLevel level) {
		List<Mannequin> out = new java.util.ArrayList<>();
		for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> ((PracticeBotHolder) m).practicekit$isBot())) out.add(m);
		return out;
	}

	private static int spawn(CommandContext<CommandSourceStack> ctx, int count, String difficulty, String kit) throws CommandSyntaxException {
		CommandSourceStack src = ctx.getSource();
		String diff = difficulty.toLowerCase(Locale.ROOT);
		String k = kit.toLowerCase(Locale.ROOT);
		if (!DIFFICULTIES.contains(diff)) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_difficulty", difficulty));
			return 0;
		}
		if (!KITS.contains(k)) {
			src.sendFailure(Component.translatable("command.practicekit.unknown_kit", kit));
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
			BotSettings settings = BotSettings.preset(diff);
			equip(bot, k);
			if (k.equals("none")) settings.goldenApples = 0;
			((PracticeBotHolder) bot).practicekit$setSettings(settings);
			bot.setCustomName(Component.literal("PvP Bot [" + diff + "]"));
			bot.setCustomNameVisible(true);
			if (level.addFreshEntity(bot)) made++;
		}
		int total = made;
		src.sendSuccess(() -> Component.translatable("command.practicekit.spawned", total), false);
		return made;
	}

	private static void equip(Mannequin bot, String kit) {
		Item helmet, chest, legs, boots, sword;
		switch (kit) {
			case "iron" -> { helmet = Items.IRON_HELMET; chest = Items.IRON_CHESTPLATE; legs = Items.IRON_LEGGINGS; boots = Items.IRON_BOOTS; sword = Items.IRON_SWORD; }
			case "netherite" -> { helmet = Items.NETHERITE_HELMET; chest = Items.NETHERITE_CHESTPLATE; legs = Items.NETHERITE_LEGGINGS; boots = Items.NETHERITE_BOOTS; sword = Items.NETHERITE_SWORD; }
			case "diamond" -> { helmet = Items.DIAMOND_HELMET; chest = Items.DIAMOND_CHESTPLATE; legs = Items.DIAMOND_LEGGINGS; boots = Items.DIAMOND_BOOTS; sword = Items.DIAMOND_SWORD; }
			default -> { return; }
		}
		bot.setItemSlot(EquipmentSlot.HEAD, new ItemStack(helmet));
		bot.setItemSlot(EquipmentSlot.CHEST, new ItemStack(chest));
		bot.setItemSlot(EquipmentSlot.LEGS, new ItemStack(legs));
		bot.setItemSlot(EquipmentSlot.FEET, new ItemStack(boots));
		bot.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(sword));
		bot.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
	}

	private static int clear(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = bots(ctx.getSource().getLevel());
		list.forEach(Mannequin::discard);
		ctx.getSource().sendSuccess(() -> Component.translatable("command.practicekit.removed", list.size()), false);
		return list.size();
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		List<Mannequin> list = bots(ctx.getSource().getLevel());
		net.minecraft.network.chat.MutableComponent msg = Component.translatable("command.practicekit.list_header", list.size());
		for (Mannequin m : list) {
			BotSettings s = ((PracticeBotHolder) m).practicekit$getSettings();
			msg.append(Component.literal("\n - "));
			msg.append(Component.translatable("command.practicekit.list_entry",
				m.getUUID().toString().substring(0, 8),
				String.format(Locale.ROOT, "%.0f %.0f %.0f", m.getX(), m.getY(), m.getZ()),
				s.difficulty,
				String.format(Locale.ROOT, "%.1f", s.reach),
				String.format(Locale.ROOT, "%.0f%%", s.hitChance * 100),
				s.goldenApples,
				String.format(Locale.ROOT, "%.1f", m.getHealth())));
		}
		ctx.getSource().sendSuccess(() -> msg, false);
		return list.size();
	}
}
