package kr.hoyeon.screenrecorder.mixin;

//#if MC >= 26.1
import com.mojang.blaze3d.audio.DeviceList;
//#endif
import com.mojang.blaze3d.audio.Library;
import kr.hoyeon.screenrecorder.GameAudio;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.IntBuffer;

/**
 * Minecraft's OpenAL setup with the game's mix going through GameAudio (a loopback device) so it can be recorded:
 * the real device is opened by GameAudio, Minecraft's context gets the loopback one, and the name and the
 * "disconnected" check still refer to the real device (Minecraft switches devices on those as before).
 */
@Mixin(Library.class)
public abstract class LibraryMixin {
	//#if MC >= 26.1
	@Redirect(method = "init", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/audio/Library;openDeviceOrFallback(Ljava/lang/String;Ljava/lang/String;)J"))
	private long screenrecorder$open(String preferred, String systemDefault) {
		return GameAudio.openDevices(preferred, systemDefault);
	}

	@Redirect(method = "init", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/audio/Library;queryDeviceName(J)Ljava/lang/String;"))
	private String screenrecorder$name(long device) {
		return GameAudio.realName();
	}
	//#else
	//$$ @Redirect(method = "init", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/audio/Library;openDeviceOrFallback(Ljava/lang/String;)J"))
	//$$ private static long screenrecorder$open(String preferred) {
	//$$ 	return GameAudio.openDevices(preferred, null);
	//$$ }
	//$$
	//$$ @Inject(method = "getCurrentDeviceName", at = @At("HEAD"), cancellable = true)
	//$$ private void screenrecorder$name(CallbackInfoReturnable<String> cir) {
	//$$ 	if (GameAudio.active()) cir.setReturnValue(GameAudio.realName());
	//$$ }
	//#endif

	@Inject(method = "createAttributes", at = @At("HEAD"), cancellable = true)
	private void screenrecorder$attributes(MemoryStack stack, boolean enableHrtf, CallbackInfoReturnable<IntBuffer> cir) {
		if (GameAudio.active()) cir.setReturnValue(GameAudio.attributes(stack, enableHrtf));
	}

	@Inject(method = "init", at = @At("TAIL"))
	//#if MC >= 26.1
	private void screenrecorder$started(String preferredDevice, DeviceList currentDevices, boolean useHrtf, CallbackInfo ci) {
	//#else
	//$$ private void screenrecorder$started(String preferredDevice, boolean useHrtf, CallbackInfo ci) {
	//#endif
		GameAudio.start();
	}

	@Inject(method = "isCurrentDeviceDisconnected", at = @At("HEAD"), cancellable = true)
	private void screenrecorder$disconnected(CallbackInfoReturnable<Boolean> cir) {
		cir.setReturnValue(GameAudio.realDisconnected());
	}

	@Inject(method = "cleanup", at = @At("HEAD"))
	private void screenrecorder$stopping(CallbackInfo ci) {
		GameAudio.stop();
	}

	@Inject(method = "cleanup", at = @At("TAIL"))
	private void screenrecorder$stopped(CallbackInfo ci) {
		GameAudio.closeReal();
	}
}
