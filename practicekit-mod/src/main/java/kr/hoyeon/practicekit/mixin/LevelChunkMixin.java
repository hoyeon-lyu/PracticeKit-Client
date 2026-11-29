package kr.hoyeon.practicekit.mixin;

import kr.hoyeon.practicekit.battlefield.ChangeLog;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 1.9: records the old block before it changes in a battlefield world that is being recorded (see ChangeLog). */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
	@Inject(method = "setBlockState", at = @At("HEAD"))
	private void practicekit$recordChange(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
		ChangeLog.before((LevelChunk) (Object) this, pos, state);
	}
}
