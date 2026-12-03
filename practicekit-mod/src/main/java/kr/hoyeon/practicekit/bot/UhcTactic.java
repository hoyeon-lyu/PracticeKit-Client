package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Nav;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * UHC: bow at range (with lead), lava under the target with a quick pickup (lava drain; faster at higher
 * levels), cobweb on the target right after its shield is disabled (stun web), water to put itself out or
 * to break a fall, golden apples and block-off (brain).
 */
final class UhcTactic implements Tactic {
	private int draw;
	private BlockPos lava, water;
	private int lavaTicks, waterTicks;
	private int webCooldown, lavaCooldown;
	private final RodUse rod = new RodUse();

	public void reset() {
		draw = 0;
		rod.reset();
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (webCooldown > 0) webCooldown--;
		pickUpLiquids(level, self, s);

		if (water == null && BotInventory.has(s.inventory, Items.WATER_BUCKET)) {
			boolean burning = self.isOnFire() && !self.isInWater();
			boolean clutch = self.fallDistance > 5 && self.getDeltaMovement().y < -0.4;
			if (burning || clutch) {
				BlockPos spot = burning ? self.blockPosition() : groundBelow(level, self, 3);
				if (spot != null && BotBrain.place(level, self, spot, Blocks.WATER.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1);
					BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
					level.playSound(null, spot, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
					water = spot;
					waterTicks = 0;
					return true;
				}
			}
		}

		// stun web: shield just got disabled -> web it in place; otherwise an occasional web
		boolean shieldDown = BotBrain.shieldDisabled(t);
		boolean webNow = shieldDown ? s.utility >= 0.5F
			: s.utility >= 0.55F && BotSettings.tech(level.getRandom(), 0.04F + 0.12F * s.utility);
		if (dist <= 3.8 && webCooldown <= 0 && t.onGround() && webNow && Supplies.spare(self, s, Items.COBWEB, Supplies.Use.COMBAT)) {
			BlockPos spot = t.blockPosition();
			if (!spot.closerThan(self.blockPosition(), 1.5) && BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.COBWEB, 1);
				b.stats.inc(shieldDown ? "stun_web" : "cobweb");
				webCooldown = shieldDown ? 120 : 200;
				return true;
			}
		}

		// UHC guide, intermediate: a second web on top of a webbed target (they can't water from above), and a
		// "drain" - their escape water taken away with an empty bucket - from 200 / 240
		BlockPos tf = t.blockPosition();
		boolean webbed = level.getBlockState(tf).is(Blocks.COBWEB) || level.getBlockState(tf.above()).is(Blocks.COBWEB);
		if (webbed && s.level >= 500 && webCooldown <= 40 && dist <= 4.5 && BotInventory.has(s.inventory, Items.COBWEB)) {
			BlockPos top = level.getBlockState(tf.above()).is(Blocks.COBWEB) ? tf.above(2) : tf.above();
			if (level.getBlockState(top).isAir() && BotBrain.place(level, self, top, Blocks.COBWEB.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.COBWEB, 1);
				b.stats.inc("double_web");
				webCooldown = 120;
				return true;
			}
		}
		if (s.level >= 580 && dist <= 4.5 && BotInventory.has(s.inventory, Items.BUCKET)) {
			for (BlockPos q : new BlockPos[]{tf, tf.above(), tf.above(2), tf.north(), tf.south(), tf.east(), tf.west()}) {
				if (!level.getFluidState(q).is(FluidTags.WATER) || !level.getFluidState(q).isSource() || q.equals(water)) continue;
				if (self.getEyePosition().distanceTo(Vec3.atCenterOf(q)) > 4.8) continue;
				b.lookAt(self, s, Vec3.atCenterOf(q), 0F, 0F);
				level.setBlockAndUpdate(q, Blocks.AIR.defaultBlockState());
				level.playSound(null, q, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1F, 1F);
				if (BotInventory.remove(s.inventory, Items.BUCKET, 1) == 1) BotInventory.add(s.inventory, new ItemStack(Items.WATER_BUCKET));
				b.stats.inc("web_drain");
				return true;
			}
		}

		if (lavaCooldown > 0) lavaCooldown--;
		if (lava == null && lavaCooldown <= 0 && !t.isOnFire() && dist >= 2.0 && dist <= 4.5 && t.onGround() && b.actionCooldown <= 0 && s.utility >= 0.45F
			&& BotInventory.has(s.inventory, Items.LAVA_BUCKET) && BotSettings.tech(level.getRandom(), 0.1F + 0.3F * s.utility)) {
			BlockPos spot = t.blockPosition();
			if (Nav.solid(level, spot.below()) && !spot.closerThan(self.blockPosition(), 1.8)
				&& BotBrain.place(level, self, spot, Blocks.LAVA.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.LAVA_BUCKET, 1);
				BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
				level.playSound(null, spot, SoundEvents.BUCKET_EMPTY_LAVA, SoundSource.BLOCKS, 1F, 1F);
				lava = spot;
				lavaCooldown = 200 - Math.round(80 * s.utility);
				b.stats.inc("lava");
				lavaTicks = 0;
				b.actionCooldown = s.actionDelay * 3;
				return true;
			}
		}

		if (dist <= 8 && rod.tick(b, level, self, s, t, dist)) return true;
		if (dist > 8 && dist < 32 && self.hasLineOfSight(t) && BotInventory.hasArrows(s.inventory)
			&& BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0) {
			Vec3 lead = t.position().add(t.getDeltaMovement().scale(dist / 3.0)).add(0, t.getBbHeight() * 0.5, 0);
			b.walker.tick(level, self, t.position(), 6, false, false, false, ItemStack.EMPTY, b.turner(self, s));
			return BowUse.tick(b, level, self, s, lead, true, () -> draw++, d -> draw = d);
		}
		if (draw > 0) {
			draw = 0;
			self.stopUsingItem();
		}
		if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
		return false;
	}

	private void pickUpLiquids(ServerLevel level, Mannequin self, BotSettings s) {
		int lavaTime = Math.round(60 - 40 * s.utility); // lava drain: set them alight, take it back before it spreads
		if (lava != null && ++lavaTicks > lavaTime) {
			if (level.getFluidState(lava).is(FluidTags.LAVA) && level.getFluidState(lava).isSource()) {
				level.setBlockAndUpdate(lava, Blocks.AIR.defaultBlockState());
				level.playSound(null, lava, SoundEvents.BUCKET_FILL_LAVA, SoundSource.BLOCKS, 1F, 1F);
				if (BotInventory.remove(s.inventory, Items.BUCKET, 1) == 1) BotInventory.add(s.inventory, new ItemStack(Items.LAVA_BUCKET));
			}
			lava = null;
		}
		if (water != null && ++waterTicks > 20) {
			if (level.getFluidState(water).is(FluidTags.WATER) && level.getFluidState(water).isSource()) {
				level.setBlockAndUpdate(water, Blocks.AIR.defaultBlockState());
				level.playSound(null, water, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1F, 1F);
				if (BotInventory.remove(s.inventory, Items.BUCKET, 1) == 1) BotInventory.add(s.inventory, new ItemStack(Items.WATER_BUCKET));
			}
			water = null;
		}
	}

	private static BlockPos groundBelow(ServerLevel level, Mannequin self, int max) {
		BlockPos p = self.blockPosition();
		for (int i = 0; i < max; i++) {
			BlockPos below = p.below(i + 1);
			if (Nav.solid(level, below)) return below.above();
		}
		return null;
	}
}
