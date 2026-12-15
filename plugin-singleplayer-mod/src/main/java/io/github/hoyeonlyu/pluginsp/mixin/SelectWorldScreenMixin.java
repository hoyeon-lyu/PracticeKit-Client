package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps "Play Selected World" usable for a world that is hosted by this mod's server (it joins the server). */
@Mixin(SelectWorldScreen.class)
public abstract class SelectWorldScreenMixin {
	@Shadow private @Nullable Button playWorldButton;

	@Inject(method = "updateButtonStatus", at = @At("TAIL"))
	private void pluginsp$hostedButton(@Nullable LevelSummary summary, CallbackInfo ci) {
		if (summary != null && playWorldButton != null && PluginSpClient.isHosted(summary)) {
			playWorldButton.active = true;
			playWorldButton.setMessage(Component.translatable("pluginsp.join_hosted"));
		}
	}
}
