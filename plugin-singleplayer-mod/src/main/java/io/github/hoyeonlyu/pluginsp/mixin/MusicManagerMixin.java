package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.ServerOnlyMode;
import net.minecraft.client.sounds.MusicManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No menu music in server-only mode. */
@Mixin(MusicManager.class)
public abstract class MusicManagerMixin {
	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void pluginsp$silent(CallbackInfo ci) {
		if (ServerOnlyMode.active()) ci.cancel();
	}
}
