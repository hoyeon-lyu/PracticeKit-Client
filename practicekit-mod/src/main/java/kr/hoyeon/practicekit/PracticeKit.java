package kr.hoyeon.practicekit;

import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.item.ModItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//$$ import net.minecraft.world.entity.LivingEntity;
//#endif
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.ArrayList;
import java.util.List;

/**
 * Mod entry point: items, the mannequin attributes bots need, commands (/practicebot in bot.BotCommands, /kit and
 * /ping in kit.KitCommands, /battlefield in battlefield.BattlefieldCommands) and the server lifecycle hooks.
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class PracticeKit implements ModInitializer {
	public static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("practicekit");
	public static final List<String> LEVEL_SUGGESTIONS = new ArrayList<>();

	static {
		for (int i = BotSettings.MIN_LEVEL; i <= BotSettings.MAX_LEVEL; i += 50) LEVEL_SUGGESTIONS.add(Integer.toString(i));
		LEVEL_SUGGESTIONS.addAll(List.of("easy", "normal", "hard", "veryhard", "max",
			"lt5", "ht5", "lt4", "ht4", "lt3", "ht3", "lt2", "ht2", "lt1", "ht1"));
	}

	@Override
	public void onInitialize() {
		ModItems.init();
		kr.hoyeon.practicekit.kit.KitItems.init(); // 1.15: the Creeper kit's TNT goes down lit
		kr.hoyeon.practicekit.kit.KitMenus.init(); // 1.15: the /kit menus (MCPVP style)
		kr.hoyeon.practicekit.ui.PracticeMenu.init(); // 1.17: /pk, one menu for every command
		// Mannequins get the attack attributes a player has, so vanilla weapon code (spear jabs and charges,
		// mace smash, attack cooldown) works for practice bots exactly as it does for players.
		//#if MC >= 26.2
		FabricDefaultAttributeRegistry.MODIFY.register(ctx -> ctx.modify(EntityTypes.MANNEQUIN, (type, builder) ->
			builder.add(Attributes.ATTACK_DAMAGE, 1.0).add(Attributes.ATTACK_SPEED, 4.0).add(Attributes.MOVEMENT_SPEED, 0.1)));
		//#elif MC >= 26.1
		//$$ FabricDefaultAttributeRegistry.register(EntityType.MANNEQUIN, LivingEntity.createLivingAttributes()
		//$$ 	.add(Attributes.ATTACK_DAMAGE, 1.0).add(Attributes.ATTACK_SPEED, 4.0).add(Attributes.MOVEMENT_SPEED, 0.1));
		//#else
		//$$ // before 26.1 only players have entity_interaction_range, and vanilla spear code (jab, charge, the default
		//$$ // attack range) reads it from the attacker: without it a mannequin with a spear throws and the bot stops.
		//$$ // 26.1 gives it to every living entity; this does the same for the practice bots.
		//$$ FabricDefaultAttributeRegistry.register(EntityType.MANNEQUIN, LivingEntity.createLivingAttributes()
		//$$ 	.add(Attributes.ATTACK_DAMAGE, 1.0).add(Attributes.ATTACK_SPEED, 4.0).add(Attributes.MOVEMENT_SPEED, 0.1)
		//$$ 	.add(Attributes.ENTITY_INTERACTION_RANGE));
		//#endif
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			kr.hoyeon.practicekit.bot.BotCommands.register(dispatcher);
			kr.hoyeon.practicekit.ui.PracticeMenu.register(dispatcher);
			kr.hoyeon.practicekit.kit.KitCommands.register(dispatcher);
			kr.hoyeon.practicekit.battlefield.BattlefieldCommands.register(dispatcher);
			Perms.register(dispatcher); // 2.6.2: who may use bots, kits and ping
		});
		kr.hoyeon.practicekit.battlefield.Battlefields.init();
		Perms.init();
		// learned stances live in the world folder
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(kr.hoyeon.practicekit.bot.Learner::load);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> kr.hoyeon.practicekit.bot.Learner.save());
		// /ping belongs to one world: the next world (or server) starts without the simulated lag
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			kr.hoyeon.practicekit.net.FakeLag.clear();
			kr.hoyeon.practicekit.bot.EvalRunner.clear();
		});
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
			kr.hoyeon.practicekit.bot.EvalRunner.tick(server); // 2.8.3
			if (server.getTickCount() % 1200 == 0) {
				try {
					kr.hoyeon.practicekit.bot.Learner.save();
				} catch (RuntimeException e) {
					LOGGER.error("Saving the bots' learning failed", e); // never takes the server down (1.10)
				}
			}
		});
	}
}
