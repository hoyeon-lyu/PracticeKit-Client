package kr.hoyeon.screenrecorder.mixin;

import kr.hoyeon.screenrecorder.Mc;
import kr.hoyeon.screenrecorder.Recorder;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The moment the world is drawn and the HUD and menus are not yet: recording without the HUD, and the preview. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	//#if MC >= 26.2
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
	//#else
	//$$ @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
	//#endif
	private void screenrecorder$world(CallbackInfo ci) {
		Recorder.onWorldFrame(Mc.mainTarget());
	}
}
