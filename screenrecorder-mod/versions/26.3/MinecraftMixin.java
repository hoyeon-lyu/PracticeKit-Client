package kr.hoyeon.screenrecorder.mixin;

import kr.hoyeon.screenrecorder.Recorder;
import kr.hoyeon.screenrecorder.ScreenRecorderMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The finished frame (world, HUD, menus) is taken just before it is submitted and shown; the title shows "● REC". */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow
	@Final
	public GameRenderer gameRenderer;

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
	private void screenrecorder$capture(boolean advanceGameTime, CallbackInfo ci) {
		Recorder.onFrame(this.gameRenderer.mainRenderTarget());
	}

	@Inject(method = "createTitle", at = @At("RETURN"), cancellable = true)
	private void screenrecorder$title(CallbackInfoReturnable<String> cir) {
		cir.setReturnValue(ScreenRecorderMod.title(cir.getReturnValue()));
	}
}
