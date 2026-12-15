package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.battlefield.Battlefields;
import net.minecraft.server.level.ServerLevel;
//#if MC >= 26.1
import net.minecraft.world.level.dimension.end.EnderDragonFight;
//#else
//$$ import net.minecraft.world.level.dimension.end.EndDragonFight;
//#endif
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 1.9: an End battlefield is a real End world, but without the dragon, its portal or gateways. */
//#if MC >= 26.1
@Mixin(EnderDragonFight.class)
//#else
//$$ @Mixin(EndDragonFight.class)
//#endif
abstract class EnderDragonFightMixin {
	@Shadow
	private ServerLevel level;

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void practicekit$noDragonInBattlefields(CallbackInfo ci) {
		if (level != null && Battlefields.isArenaDimension(level.dimension().identifier())) ci.cancel();
	}
}
