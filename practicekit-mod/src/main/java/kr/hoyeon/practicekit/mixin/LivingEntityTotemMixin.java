package kr.hoyeon.practicekit.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 2.6.6, measurement only: tells the bot instrumentation when a totem saved someone. Reads the result and changes
 * nothing (no cancel, no return value set).
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityTotemMixin {
	@Inject(method = "checkTotemDeathProtection", at = @At("RETURN"))
	private void practicekit$countTotem(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) kr.hoyeon.practicekit.bot.Instrument.totemPopped((LivingEntity) (Object) this);
	}
}
