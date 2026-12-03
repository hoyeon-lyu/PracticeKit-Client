package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlocksAttacks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 1.18: an axe hit disables a bot's shield too (vanilla only puts a player's shield on cooldown; a mannequin just
 * lowered it and could raise it again at once). Needed now that bots fight bots.
 */
@Mixin(BlocksAttacks.class)
public class BlocksAttacksMixin {
	@Inject(method = "disable", at = @At("HEAD"))
	private void practicekit$botShieldCooldown(ServerLevel level, LivingEntity user, float baseSeconds, ItemStack blockingWith, CallbackInfo ci) {
		if (user instanceof PracticeBotHolder h && h.practicekit$isBot() && baseSeconds > 0) {
			h.practicekit$getBrain().disableShield(Math.round(baseSeconds * 20F));
		}
	}
}
