package kr.hoyeon.practicekit.kit;

import kr.hoyeon.practicekit.bot.Kits;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gameevent.GameEvent;

/**
 * Kit items that behave differently from their vanilla selves (1.15, MCPVP Creeper): the kit's TNT goes down
 * already lit - a primed TNT appears where the block would have been placed and one TNT is used up (not in
 * creative). 1.15.2: it goes off after 2 seconds (Kits.LIT_TNT_FUSE), a little after a lit creeper, not after 4. The kit's creeper eggs need nothing here: their entity data hatches the creeper lit.
 */
public final class KitItems {
	private KitItems() {
	}

	public static void init() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			ItemStack stack = player.getItemInHand(hand);
			if (!Kits.isLitTnt(stack) || player.isSpectator()) return InteractionResult.PASS;
			BlockPos pos = hit.getBlockPos();
			if (!level.getBlockState(pos).canBeReplaced()) pos = pos.relative(hit.getDirection());
			// never a plain TNT block: where a lit one can't go, nothing is placed
			if (!level.getBlockState(pos).canBeReplaced() || !player.mayUseItemAt(pos, hit.getDirection(), stack)
				|| !level.mayInteract(player, pos)) return InteractionResult.FAIL;
			if (level instanceof ServerLevel server) {
				PrimedTnt tnt = new PrimedTnt(server, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player);
				tnt.setFuse(Kits.LIT_TNT_FUSE);
				server.addFreshEntity(tnt);
				server.playSound(null, tnt.getX(), tnt.getY(), tnt.getZ(), SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1F, 1F);
				server.gameEvent(player, GameEvent.PRIME_FUSE, pos);
				if (!player.getAbilities().instabuild) stack.shrink(1);
			}
			return InteractionResult.SUCCESS;
		});
	}
}
