package io.github.hoyeonlyu.pluginsp.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import io.github.hoyeonlyu.pluginsp.ServerOnlyMode;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Server-only mode: 2 fps while idle, 20 fps for 2 seconds after any mouse/keyboard input so buttons stay usable. */
@Mixin(FramerateLimitTracker.class)
public abstract class FramerateLimitTrackerMixin {
	@Shadow private long latestInputTime;

	@Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
	private void pluginsp$serverOnly(CallbackInfoReturnable<Integer> cir) {
		if (!ServerOnlyMode.active()) return;
		boolean recentInput = Util.getMillis() - latestInputTime < 2000L;
		cir.setReturnValue(Math.min(cir.getReturnValueI(), recentInput ? 20 : 2));
	}
}
