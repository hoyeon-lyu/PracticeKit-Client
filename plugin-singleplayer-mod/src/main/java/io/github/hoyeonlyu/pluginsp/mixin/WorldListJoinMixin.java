package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A world hosted by this mod's server is locked, so vanilla would grey it out. Instead "Play Selected World"
 * (or double-click) joins the running server, or, while it is shutting down, waits and then opens it normally.
 */
@Mixin(WorldSelectionList.WorldListEntry.class)
public abstract class WorldListJoinMixin {
	@Shadow @Final private LevelSummary summary;
	@Shadow @Final private WorldSelectionList list;

	@Inject(method = "joinWorld", at = @At("HEAD"), cancellable = true)
	private void pluginsp$joinHosted(CallbackInfo ci) {
		if (((WorldSelectionListAccessor) list).pluginsp$getEntryType() != WorldSelectionList.EntryType.SINGLEPLAYER) return;
		if (PluginSpClient.joinHostedWorld(summary)) {
			ci.cancel();
			return;
		}
		// opening normally: repair worlds Paper left in its own layout (also ones broken by older versions)
		io.github.hoyeonlyu.pluginsp.WorldRef w = io.github.hoyeonlyu.pluginsp.WorldRef.of(summary);
		if (!w.isRunning()) io.github.hoyeonlyu.pluginsp.PaperLayout.toVanilla(w.dir());
	}

	@Inject(method = "canInteract", at = @At("RETURN"), cancellable = true)
	private void pluginsp$interactHosted(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && PluginSpClient.isHosted(summary)) cir.setReturnValue(true);
	}
}
