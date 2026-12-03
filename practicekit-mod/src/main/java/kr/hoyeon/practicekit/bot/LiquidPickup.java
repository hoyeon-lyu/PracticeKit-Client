package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 2.3: water and lava the bot poured out come back into the bucket the way a player takes them back - looking at the
 * source block within reach and clicking it with the empty bucket. Water a few steps away is walked back to when
 * nobody is on top of the bot; lava is only taken back from where the bot stands (it never walks toward lava).
 * <p>
 * Every pour that should come back (web water, clutch water, fire water, push water, lava on a target, web lava)
 * hands its block here with a delay: how long the liquid is meant to do its job first.
 */
final class LiquidPickup {
	private static final double REACH = 4.5;

	private record Pour(BlockPos pos, boolean lava, long due, long expire, String tag) {
	}

	private final List<Pour> pours = new ArrayList<>();

	/** Take the liquid at {@code pos} back after {@code delay} ticks; given up after 10 s more (it spread, we left...). */
	void later(ServerLevel level, BlockPos pos, boolean lava, int delay, String tag) {
		pours.removeIf(p -> p.pos.equals(pos));
		long now = level.getGameTime();
		pours.add(new Pour(pos.immutable(), lava, now + delay, now + delay + 200, tag));
	}

	boolean pending(boolean lava) {
		for (Pour p : pours) if (p.lava == lava) return true;
		return false;
	}

	void reset() {
		pours.clear();
	}

	/**
	 * One tick: takes back the first liquid that is due and in reach (a click: the rest of the tick goes on, false),
	 * or walks back to water left a few blocks behind when nobody is close (true: the walk is this tick's move).
	 */
	boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity target) {
		if (pours.isEmpty()) return false;
		long now = level.getGameTime();
		Iterator<Pour> it = pours.iterator();
		while (it.hasNext()) {
			Pour p = it.next();
			boolean still = level.getFluidState(p.pos).is(p.lava ? FluidTags.LAVA : FluidTags.WATER) && level.getFluidState(p.pos).isSource();
			if (!still || now > p.expire || p.pos.distSqr(self.blockPosition()) > 32 * 32) it.remove();
		}
		for (Pour p : pours) {
			if (now < p.due) continue;
			if (!BotInventory.has(s.inventory, Items.BUCKET)) {
				pours.remove(p);
				return false;
			}
			Vec3 c = Vec3.atCenterOf(p.pos);
			double reach = self.getEyePosition().distanceTo(c);
			if (reach <= REACH && BotBrain.canSee(level, self, c, p.pos) && !self.isUsingItem()) {
				b.lookAt(self, s, c, 0F, 0F);
				level.setBlockAndUpdate(p.pos, Blocks.AIR.defaultBlockState());
				level.playSound(null, p.pos, p.lava ? SoundEvents.BUCKET_FILL_LAVA : SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1F, 1F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				BotInventory.remove(s.inventory, Items.BUCKET, 1);
				BotInventory.add(s.inventory, new ItemStack(p.lava ? Items.LAVA_BUCKET : Items.WATER_BUCKET));
				b.stats.inc(p.tag + "_back");
				pours.remove(p);
				return false;
			}
			// water left behind: walk back for it when nobody is on top of us (never toward lava)
			boolean calm = target == null || self.distanceTo(target) > 6;
			if (!p.lava && calm && reach <= 12 && self.onGround() && !self.isInWater()) {
				Vec3 to = c.subtract(self.position());
				kr.hoyeon.practicekit.bot.nav.Walker.steer(self, new Vec3(to.x, 0, to.z), 1F);
				if (self.horizontalCollision) self.setJumping(true);
				return true;
			}
		}
		return false;
	}
}
