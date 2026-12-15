package kr.hoyeon.screenrecorder.mixin;

import kr.hoyeon.screenrecorder.Mc;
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

	//#if MC < 26.1
	//$$ @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen()V"))
	//#elif MC < 26.2
	//$$ @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen()V"))
	//#elif MC < 26.3
	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;submit()V"))
	//#else
	//$$ @Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
	//#endif
	private void screenrecorder$capture(boolean advanceGameTime, CallbackInfo ci) {
		Recorder.onFrame(Mc.mainTarget());
	}

	@Inject(method = "createTitle", at = @At("RETURN"), cancellable = true)
	private void screenrecorder$title(CallbackInfoReturnable<String> cir) {
		cir.setReturnValue(ScreenRecorderMod.title(cir.getReturnValue()));
	}
}
