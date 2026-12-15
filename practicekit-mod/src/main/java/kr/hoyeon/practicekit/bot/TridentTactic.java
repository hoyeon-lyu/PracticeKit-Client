package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Trident: melee with the trident; at range charge it (10+ ticks, like a player holding right click) and throw
 * it with lead and a ballistic arc; Loyalty brings it back (Channeling calls lightning in a thunderstorm).
 * Riptide dash to close the gap, from water or rain, or after pouring a water bucket at its own feet; it hits
 * whatever it crashes into on the way (vanilla riptide: 8 damage), then picks the water back up.
 */
final class TridentTactic implements Tactic {
	private net.minecraft.world.entity.projectile.arrow.ThrownTrident thrown;
	private ItemStack thrownStack = ItemStack.EMPTY;
	private int thrownAge, charge, throwCooldown, riptideCooldown, spin;
	private boolean riptideCharging;
	private BlockPos water;
	private int waterTicks, pufferCooldown;

	public void reset() {
		charge = 0;
		riptideCharging = false;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (throwCooldown > 0) throwCooldown--;
		if (riptideCooldown > 0) riptideCooldown--;
		if (pufferCooldown > 0) pufferCooldown--;
		pickUpWater(b, level, s);

		// a thrown trident: wait for loyalty to bring it home (for non-player owners the game removes it on return)
		if (thrown != null) {
			thrownAge++;
			if (thrown.isRemoved() || thrownAge > 200) {
				if (!thrown.isRemoved()) thrown.discard();
				BotInventory.add(s.inventory, thrownStack);
				b.stats.inc("trident_return");
				thrown = null;
				thrownStack = ItemStack.EMPTY;
			}
		}

		// riptide spin in progress: crash into the target
		if (spin > 0) {
			spin--;
			if (self.getBoundingBox().inflate(0.4).intersects(t.getBoundingBox()) && self.hasLineOfSight(t)) {
				var src = self.damageSources().mobAttack(self);
				if (t.hurtServer(level, src, 8F)) {
					Vec3 kb = t.position().subtract(self.position()).normalize();
					//#if MC >= 26.2
					t.knockback(0.6, -kb.x, -kb.z, src, 8F);
					//#else
					//$$ t.knockback(0.6, -kb.x, -kb.z);
					//#endif
					b.stats.inc("riptide_hit");
				}
				self.setDeltaMovement(self.getDeltaMovement().scale(-0.2));
				spin = 0;
			}
			b.aim(self, s, t);
			return true;
		}

		boolean los = self.hasLineOfSight(t);
		// charging a throw or a riptide
		if (charge > 0) {
			if (!los || !self.isUsingItem()) {
				charge = 0;
				self.stopUsingItem();
				return false;
			}
			charge++;
			if (riptideCharging) {
				b.lookAt(self, s, t.getEyePosition().add(0, 0.6, 0), 0F, 0F);
				if (charge >= 11 && self.isInWaterOrRain()) {
					riptide(b, level, self, s);
					return true;
				}
				if (charge > 30) {
					charge = 0;
					self.stopUsingItem();
				}
				return true;
			}
			Vec3 at = t.position().add(t.getDeltaMovement().scale(dist / 2.5)).add(0, t.getBbHeight() * 0.6, 0);
			float yaw = Walker.yawTo(self.position(), at);
			Float pitch = BotBrain.solvePitch(self.getEyePosition(), at, yaw, 2.5F, 0.05, 0.99);
			if (pitch == null) {
				charge = 0;
				self.stopUsingItem();
				return false;
			}
			BotBrain.face(self, yaw, Math.max(30F, s.turnSpeed));
			self.setXRot(Mth.approachDegrees(self.getXRot(), pitch, Math.max(30F, s.turnSpeed)));
			if (charge >= 12 + Math.round(4 * (1 - s.utility))) throwTrident(b, level, self, s, yaw, pitch);
			return true;
		}

		// riptide to close distance
		boolean hasRiptide = BotInventory.count(s.inventory, KitTactics::isRiptideTrident) > 0 || isRiptideTrident(self.getMainHandItem());
		boolean canThrow = thrown == null && throwCooldown <= 0 && dist > 6 && dist < 32
			&& (BotInventory.count(s.inventory, KitTactics::isLoyaltyTrident) > 0 || isLoyaltyTrident(self.getMainHandItem()));
		// far away: mostly throw (and keep the riptide to follow up); closer: riptide in
		boolean preferThrow = canThrow && (dist > 11 ? level.getRandom().nextFloat() < 0.7F : level.getRandom().nextFloat() < 0.25F);
		if (!preferThrow && hasRiptide && riptideCooldown <= 0 && dist > 5.5 && dist < 18 && los && s.utility >= 0.5F && self.onGround()) {
			if (!self.isInWaterOrRain() && water == null && BotInventory.has(s.inventory, Items.WATER_BUCKET)) {
				BlockPos feet = self.blockPosition();
				if (BotBrain.place(level, self, feet, Blocks.WATER.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.WATER_BUCKET, 1);
					BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
					level.playSound(null, feet, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, 1F, 1F);
					water = feet;
					waterTicks = 0;
					b.stats.inc("riptide_water");
				}
			}
			if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isRiptideTrident)) {
				BotBrain.stopShield(self);
				self.startUsingItem(InteractionHand.MAIN_HAND);
				charge = 1;
				riptideCharging = true;
				return true;
			}
		}

		if (pufferfish(b, level, self, s, t, dist)) return true;

		// throw at range
		if (canThrow && los && b.actionCooldown <= 0
			&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isLoyaltyTrident)) {
			BotBrain.stopShield(self);
			self.startUsingItem(InteractionHand.MAIN_HAND);
			charge = 1;
			riptideCharging = false;
			return true;
		}
		if (isRiptideTrident(self.getMainHandItem())) b.holdWeapon(self, s);
		return false; // melee: the trident (or the sword while it is out)
	}

	/**
	 * MCPVP Trident (1.15): a bucket of pufferfish emptied at the target's feet - the fish puffs up next to them
	 * and poisons them, and the water is there for the next riptide. The bucket comes back empty.
	 */
	private boolean pufferfish(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (pufferCooldown > 0 || b.actionCooldown > 0 || dist > 3.8 || dist < 1.6 || !t.onGround() || s.utility < 0.4F) return false;
		if (!BotInventory.has(s.inventory, Items.PUFFERFISH_BUCKET) || !los(self, t)) return false;
		if (!BotSettings.tech(level.getRandom(), 0.03F + 0.1F * s.utility)) return false;
		BlockPos spot = t.blockPosition();
		if (!level.getBlockState(spot).isAir() || spot.closerThan(self.blockPosition(), 1.2)) return false;
		if (!BotBrain.place(level, self, spot, Blocks.WATER.defaultBlockState())) return false;
		BotInventory.remove(s.inventory, Items.PUFFERFISH_BUCKET, 1);
		BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
		//#if MC >= 26.2
		var fish = net.minecraft.world.entity.EntityTypes.PUFFERFISH.create(level, net.minecraft.world.entity.EntitySpawnReason.BUCKET);
		//#else
		//$$ var fish = net.minecraft.world.entity.EntityType.PUFFERFISH.create(level, net.minecraft.world.entity.EntitySpawnReason.BUCKET);
		//#endif
		if (fish != null) {
			fish.snapTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0F, 0F);
			fish.setFromBucket(true);
			level.addFreshEntity(fish);
		}
		level.playSound(null, spot, SoundEvents.BUCKET_EMPTY_FISH, SoundSource.BLOCKS, 1F, 1F);
		b.lookAt(self, s, Vec3.atCenterOf(spot), 0F, 0F);
		pufferCooldown = 160;
		b.actionCooldown = Math.max(b.actionCooldown, s.actionDelay);
		b.stats.inc("pufferfish");
		return true;
	}

	private static boolean los(Mannequin self, LivingEntity t) {
		return self.hasLineOfSight(t);
	}

	private void throwTrident(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, float yaw, float pitch) {
		self.stopUsingItem();
		charge = 0;
		ItemStack stack = self.getMainHandItem();
		if (!isLoyaltyTrident(stack)) return;
		self.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
		float oy = self.getYRot(), op = self.getXRot();
		self.setYRot(yaw);
		self.setXRot(pitch);
		thrown = Projectile.spawnProjectileFromRotation(net.minecraft.world.entity.projectile.arrow.ThrownTrident::new, level, stack.copy(),
			self, 0F, 2.5F, 0.3F + 3F * (1F - s.utility));
		self.setYRot(oy);
		self.setXRot(op);
		thrownStack = stack.copy();
		thrownAge = 0;
		throwCooldown = 30;
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, thrown, SoundEvents.TRIDENT_THROW.value(), SoundSource.NEUTRAL, 1F, 1F);
		b.stats.inc("trident_throw");
		b.holdWeapon(self, s);
	}

	private void riptide(BotBrain b, ServerLevel level, Mannequin self, BotSettings s) {
		self.stopUsingItem();
		charge = 0;
		riptideCharging = false;
		ItemStack stack = self.getMainHandItem();
		float strength = net.minecraft.world.item.enchantment.EnchantmentHelper.getTridentSpinAttackStrength(stack, self);
		if (strength <= 0F) return;
		// TridentItem#releaseUsing: push along the look direction by the riptide strength
		float yr = self.getYRot() * Mth.DEG_TO_RAD, xr = self.getXRot() * Mth.DEG_TO_RAD;
		Vec3 dir = new Vec3(-Mth.sin(yr) * Mth.cos(xr), -Mth.sin(xr), Mth.cos(yr) * Mth.cos(xr)).normalize().scale(strength);
		self.push(dir.x, dir.y, dir.z);
		if (self.onGround()) self.move(net.minecraft.world.entity.MoverType.SELF, new Vec3(0, 1.1999999F, 0));
		spin = 20;
		riptideCooldown = 50 - Math.round(20 * s.utility);
		level.playSound(null, self, SoundEvents.TRIDENT_RIPTIDE_3.value(), SoundSource.NEUTRAL, 1F, 1F);
		b.stats.inc("riptide");
	}

	private void pickUpWater(BotBrain b, ServerLevel level, BotSettings s) {
		if (water != null && ++waterTicks > 12) {
			b.liquids.later(level, water, false, 0, "riptide_water"); // (2.3: clicked back with the bucket, from within reach)
			water = null;
		}
	}
}
