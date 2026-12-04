package kr.hoyeon.screenrecorder.mixin;

import kr.hoyeon.screenrecorder.Recorder;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The moment the world is drawn and the HUD and menus are not yet: recording without the HUD, and the preview. */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
	private void screenrecorder$world(CallbackInfo ci) {
		Recorder.onWorldFrame(((GameRenderer) (Object) this).mainRenderTarget());
	}
}
