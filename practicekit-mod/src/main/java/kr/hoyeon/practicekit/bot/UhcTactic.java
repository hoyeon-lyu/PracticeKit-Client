package kr.hoyeon.practicekit.bot;

import java.util.ArrayList;
import java.util.List;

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
	private int lavaTicks, waterTicks, trapCooldown, pushWeb;
	private int webCooldown, lavaCooldown;
	private final RodUse rod = new RodUse();

	public void reset() {
		draw = 0;
		rod.reset();
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (webCooldown > 0) webCooldown--;
		if (trapCooldown > 0) trapCooldown--;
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
		if (pushWeb > 0) pushWeb--;
		boolean webNow = pushWeb > 0 && pushWeb < 17 ? true : shieldDown ? s.utility >= 0.5F
			: s.utility >= 0.55F && BotSettings.tech(level.getRandom(), 0.04F + 0.12F * s.utility);
		if (dist <= 3.8 && webCooldown <= 0 && t.onGround() && webNow && Supplies.spare(self, s, Items.COBWEB, Supplies.Use.COMBAT)) {
			BlockPos spot = t.blockPosition();
			if (!spot.closerThan(self.blockPosition(), 1.5) && b.clean(self, s, shieldDown ? "stun_web" : "cobweb", 420, true)
				&& BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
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
		if (webbed && BotSettings.knows(self, s, "double_web", 500, true) && webCooldown <= 40 && dist <= 4.5 && BotInventory.has(s.inventory, Items.COBWEB) && b.clean(self, s, "double_web", 500, true)) {
			BlockPos top = level.getBlockState(tf.above()).is(Blocks.COBWEB) ? tf.above(2) : tf.above();
			if (level.getBlockState(top).isAir() && BotBrain.place(level, self, top, Blocks.COBWEB.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.COBWEB, 1);
				b.stats.inc("double_web");
				webCooldown = 120;
				return true;
			}
		}
		// 2.0 water push (UHC/SMP guides): a target with a wall a block or two behind it - water on our side of it
		// washes it into the corner, where the web goes next (the water comes back into the bucket)
		if (!webbed && water == null && BotSettings.knows(self, s, "water_push", 560, false) && dist <= 4.2 && dist >= 2.2 && t.onGround() && trapCooldown <= 0
			&& b.actionCooldown <= 0 && BotInventory.has(s.inventory, Items.WATER_BUCKET) && BotInventory.has(s.inventory, Items.COBWEB)) {
			Vec3 away = t.position().subtract(self.position()).multiply(1, 0, 1).normalize();
			BlockPos behind1 = BlockPos.containing(t.position().add(away.scale(1.0))), behind2 = BlockPos.containing(t.position().add(away.scale(2.0)));
			boolean wall = Nav.solid(level, behind1) || Nav.solid(level, behind2);
			BlockPos src = BlockPos.containing(t.position().subtract(away.scale(1.0)));
			if (wall && !src.equals(self.blockPosition()) && level.getBlockState(src).canBeReplaced() && Nav.solid(level, src.below())
				&& BotSettings.tech(level.getRandom(), 0.15F + 0.25F * s.utility) && b.clean(self, s, "water_push", 560, false)
				&& BotBrain.place(level, self, src, Blocks.WATER.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1);
				BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
				level.playSound(null, src, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
				water = src;
				waterTicks = 0;
				webCooldown = 0; // the web goes in as soon as they are pushed against the wall
				pushWeb = 20;
				trapCooldown = 80;
				b.stats.inc("water_push");
				return true;
			}
		}
		// 2.0 web trap (UHC/SMP guides): a webbed target in a corner gets boxed in - blocks on its open sides, so
		// it can't walk out once the web is gone - and lava into its head block
		if (webbed && BotSettings.knows(self, s, "web_trap", 540, false) && dist <= 4.5 && dist >= 1.8 && b.actionCooldown <= 0 && trapCooldown <= 0) {
			int open = 0;
			List<BlockPos> sides = new ArrayList<>();
			for (BlockPos q : new BlockPos[]{tf.north(), tf.south(), tf.east(), tf.west()}) {
				if (level.getBlockState(q).canBeReplaced() && !level.getBlockState(q).is(Blocks.COBWEB)) {
					open++;
					if (!q.closerThan(self.blockPosition(), 1.2) && Nav.solid(level, q.below())) sides.add(q);
				}
			}
			// against a wall or in a corner (three sides or fewer open): close them; in the open it isn't worth the blocks
			if (open > 0 && open <= 3 && !sides.isEmpty() && !BotBrain.wallBlock(s).isEmpty() && b.clean(self, s, "web_box", 540, false)) {
				int placed = 0;
				for (BlockPos q : sides) {
					// the side toward us stays open: we still want to hit them
					Vec3 c = Vec3.atCenterOf(q);
					if (c.distanceTo(self.position()) < Vec3.atCenterOf(tf).distanceTo(self.position())) continue;
					if (BotBrain.placeWallBlock(level, self, s, q)) placed++;
				}
				if (placed > 0) {
					b.stats.inc("web_box");
					trapCooldown = 60;
					b.actionCooldown = Math.max(2, s.actionDelay);
					return true;
				}
			}
			BlockPos head = tf.above();
			if (lava == null && !t.isOnFire() && level.getBlockState(head).isAir() && BotInventory.has(s.inventory, Items.LAVA_BUCKET)
				&& !head.closerThan(self.blockPosition(), 1.8) && self.getEyePosition().distanceTo(Vec3.atCenterOf(head)) <= 4.8
				&& BotBrain.canSee(level, self, Vec3.atCenterOf(head), head)) {
				// the bucket is emptied onto the top of the web, so the lava goes into the block above it
				level.setBlockAndUpdate(head, Blocks.LAVA.defaultBlockState());
				b.lookAt(self, s, Vec3.atCenterOf(head), 0F, 0F);
				BotInventory.remove(s.inventory, Items.LAVA_BUCKET, 1);
				BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
				level.playSound(null, head, SoundEvents.BUCKET_EMPTY_LAVA, SoundSource.BLOCKS, 1F, 1F);
				lava = head;
				lavaTicks = 0;
				lavaCooldown = 160;
				trapCooldown = 60;
				b.stats.inc("web_lava");
				return true;
			}
		}
		if (BotSettings.knows(self, s, "web_drain", 580, false) && dist <= 4.5 && BotInventory.has(s.inventory, Items.BUCKET)) {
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
		if (dist > 8 && dist < 32 && self.hasLineOfSight(t) && BotInventory.hasArrows(s.inventory) && !BowUse.resting(b, level, draw)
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
