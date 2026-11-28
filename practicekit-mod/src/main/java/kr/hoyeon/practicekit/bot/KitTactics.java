package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Kit-specific fighting. Each tactic gets the first say every combat tick; returning true means it
 * controlled the bot this tick and the plain melee routine is skipped.
 */
final class KitTactics {
	interface Tactic {
		void reset();

		boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist);
	}

	private KitTactics() {
	}

	static Tactic forKit(String kit) {
		return switch (kit) {
			case "mace" -> new Mace(false);
			case "spear_mace" -> new Mace(true);
			case "crystal" -> new Crystal();
			case "tnt_cart" -> new TntCart();
			case "uhc" -> new Uhc();
			default -> new Plain();
		};
	}

	/** Sword, axe, pot and armor kits: plain melee (pots and pearls are handled by the brain). */
	static final class Plain implements Tactic {
		public void reset() {
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			return false;
		}
	}

	// ---------------------------------------------------------------------------------- mace / spear

	/**
	 * Mace: look down, throw a wind charge at its own feet, fly up, steer onto the target and smash with the
	 * mace on the way down (damage grows with fall distance). Spear-mace adds the spear: a sprinting lunge
	 * (charge attack) from mid range and normal spear jabs up close.
	 */
	static final class Mace implements Tactic {
		private final boolean spear;
		private boolean airborne;
		private int airTicks;
		private int launchCooldown;
		private int charge;          // ticks of an ongoing spear charge
		private int chargeCooldown;

		Mace(boolean spear) {
			this.spear = spear;
		}

		public void reset() {
			airborne = false;
			charge = 0;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (launchCooldown > 0) launchCooldown--;
			if (chargeCooldown > 0) chargeCooldown--;
			Vec3 to = t.position().subtract(self.position());
			double horiz = Math.sqrt(to.x * to.x + to.z * to.z);

			if (airborne) {
				airTicks++;
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.MACE));
				Walker.steer(self, to, 1F);
				boolean descending = self.getDeltaMovement().y < 0;
				if (descending && self.fallDistance > 1.5 && BotBrain.reachTo(self, t) <= s.reach + 0.3) {
					b.ticksSinceAttack = 1000; // a smash is never on cooldown in practice: the fall charges it
					b.melee(level, self, s, t, dist, false);
				}
				if ((self.onGround() && airTicks > 4) || airTicks > 80 || self.isInWater()) {
					airborne = false;
					launchCooldown = Math.max(10, 40 - Math.round(30 * s.utility));
				}
				return true;
			}

			// spear charge from mid range
			if (spear && charge > 0) {
				charge--;
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR));
				self.zza = 1F;
				self.setSprinting(true);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				if (charge == 0 || dist < 1.5) {
					self.stopUsingItem();
					charge = 0;
					chargeCooldown = 60;
				}
				return true;
			}
			if (spear && chargeCooldown <= 0 && horiz > 5 && horiz < 14 && self.onGround() && self.hasLineOfSight(t)
				&& s.utility >= 0.2F && BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR))) {
				var kinetic = self.getMainHandItem().get(DataComponents.KINETIC_WEAPON);
				if (kinetic != null) {
					BotBrain.stopShield(self);
					self.startUsingItem(InteractionHand.MAIN_HAND);
					charge = Math.min(kinetic.computeDamageUseDuration(), 40);
					return true;
				}
			}

			// wind charge launch when close
			boolean canLaunch = launchCooldown <= 0 && self.onGround() && horiz > 1.5 && horiz < 5.5
				&& s.utility >= 0.2F && BotInventory.has(s.inventory, Items.WIND_CHARGE)
				&& (BotInventory.has(s.inventory, Items.MACE) || self.getMainHandItem().is(Items.MACE))
				&& !Nav.solid(level, self.blockPosition().above(2)) && !Nav.solid(level, self.blockPosition().above(3));
			if (canLaunch && level.getRandom().nextFloat() < 0.15F + 0.5F * s.utility) {
				BotBrain.stopShield(self);
				ItemStack charge = BotInventory.takeOne(s.inventory, st -> st.is(Items.WIND_CHARGE));
				float op = self.getXRot();
				self.setXRot(90F);
				Projectile.spawnProjectileFromRotation((lvl, shooter, st) -> {
					WindCharge w = new WindCharge(lvl, shooter.getX(), shooter.getEyeY(), shooter.getZ(), Vec3.ZERO);
					w.setOwner(shooter);
					return w;
				}, level, charge, self, 0F, 1.5F, 0F);
				self.setXRot(op);
				self.swing(InteractionHand.MAIN_HAND);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_THROW, SoundSource.NEUTRAL, 0.5F, 0.6F);
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.MACE));
				airborne = true;
				airTicks = 0;
				return true;
			}

			// otherwise fight with the normal weapon (spear jabs or the sword)
			if (self.getMainHandItem().is(Items.MACE)) b.holdWeapon(self, s);
			return false;
		}
	}

	// ---------------------------------------------------------------------------------- crystal

	/**
	 * Crystal PvP: put obsidian next to the target, place an end crystal on it, and hit the crystal.
	 * Keeps a totem in the off hand (the brain re-equips it after it pops). Speed scales with level.
	 */
	static final class Crystal implements Tactic {
		public void reset() {
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (dist > 6.5 || !BotInventory.has(s.inventory, Items.END_CRYSTAL)) return false;
			// keep a comfortable distance while crystalling
			Vec3 to = t.position().subtract(self.position());
			if (dist < 2.8) Walker.steer(self, to.scale(-1), 0.9F);
			else if (dist > 4.5) Walker.steer(self, to, 1F);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			b.holdWeapon(self, s);
			if (b.actionCooldown > 0) {
				// still swing the sword when it is close and charged
				if (dist < 3.2) b.melee(level, self, s, t, dist, false);
				return true;
			}

			// 1. detonate a crystal next to the target
			AABB around = t.getBoundingBox().inflate(3.5);
			for (EndCrystal c : level.getEntitiesOfClass(EndCrystal.class, around)) {
				if (self.getEyePosition().distanceTo(c.position()) > 5.0) continue;
				b.lookAt(self, s, c.position().add(0, 0.5, 0), 0F, 0F);
				self.swing(InteractionHand.MAIN_HAND);
				c.hurtServer(level, self.damageSources().mobAttack(self), 1F);
				b.actionCooldown = s.actionDelay;
				return true;
			}

			// 2. place a crystal on obsidian/bedrock by the target
			BlockPos feet = t.blockPosition();
			BlockPos base = null;
			double bestScore = Double.MAX_VALUE;
			List<BlockPos> obsidianSpots = new ArrayList<>();
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					for (int dy = -1; dy <= 0; dy++) {
						BlockPos p = feet.offset(dx, dy, dz);
						BlockState st = level.getBlockState(p);
						double score = p.distSqr(feet) - 0.3 * p.distSqr(self.blockPosition());
						if ((st.is(Blocks.OBSIDIAN) || st.is(Blocks.BEDROCK)) && crystalSpace(level, p)) {
							if (score < bestScore && self.getEyePosition().distanceTo(Vec3.atCenterOf(p.above())) <= 5.0) {
								bestScore = score;
								base = p;
							}
						} else if (dy == 0 && (dx != 0 || dz != 0) && st.canBeReplaced() && Nav.solid(level, p.below())
							&& crystalSpace(level, p)) {
							obsidianSpots.add(p);
						}
					}
				}
			}
			if (base != null) {
				BlockPos top = base.above();
				b.lookAt(self, s, Vec3.atCenterOf(top), 0F, 0F);
				if (BotInventory.remove(s.inventory, Items.END_CRYSTAL, 1) == 1) {
					EndCrystal crystal = new EndCrystal(level, top.getX() + 0.5, top.getY(), top.getZ() + 0.5);
					crystal.setShowBottom(false);
					level.addFreshEntity(crystal);
					self.swing(InteractionHand.MAIN_HAND);
					b.actionCooldown = s.actionDelay;
					return true;
				}
				return false;
			}
			// 3. no base: put obsidian down first
			if (!obsidianSpots.isEmpty() && BotInventory.has(s.inventory, Items.OBSIDIAN)) {
				obsidianSpots.sort((p1, p2) -> Double.compare(p1.distSqr(feet), p2.distSqr(feet)));
				for (BlockPos p : obsidianSpots) {
					if (p.closerThan(self.blockPosition(), 1.5)) continue;
					if (BotBrain.place(level, self, p, Blocks.OBSIDIAN.defaultBlockState())) {
						BotInventory.remove(s.inventory, Items.OBSIDIAN, 1);
						b.lookAt(self, s, Vec3.atCenterOf(p), 0F, 0F);
						b.actionCooldown = Math.max(1, s.actionDelay / 2);
						return true;
					}
				}
			}
			return false;
		}

		/** Two empty blocks above the base and nothing standing there. */
		private static boolean crystalSpace(ServerLevel level, BlockPos base) {
			BlockPos a = base.above(), c = base.above(2);
			if (!level.getBlockState(a).isAir() || !level.getBlockState(c).isAir()) return false;
			return BotBrain.noEntitiesIn(level, new AABB(a.getX(), a.getY(), a.getZ(), a.getX() + 1, a.getY() + 2, a.getZ() + 1));
		}
	}

	// ---------------------------------------------------------------------------------- TNT minecart

	/**
	 * TNT minecart: put a rail where the target stands, set a TNT minecart on it, back off and set it off
	 * with a flame arrow (vanilla: a burning arrow detonates the cart at once). At range it just shoots.
	 */
	static final class TntCart implements Tactic {
		private MinecartTNT cart;
		private int draw;      // bow draw ticks
		private int phaseTicks;

		public void reset() {
			cart = null;
			draw = 0;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (cart != null && (cart.isRemoved() || cart.distanceTo(self) > 20 || ++phaseTicks > 160)) {
				cart = null;
				draw = 0;
				self.stopUsingItem();
			}
			boolean hasBow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
			boolean arrows = BotInventory.has(s.inventory, Items.ARROW);

			if (cart != null) {
				// back off to a safe distance, then shoot the cart
				double cd = self.distanceTo(cart);
				Vec3 away = self.position().subtract(cart.position());
				if (cd < 4.5) Walker.steer(self, away, 1F);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				if (!hasBow || !arrows) return false;
				// aim low at the cart's near edge: the target stands on it, and its hitbox is narrower than the cart's
				Vec3 toBot = self.position().subtract(cart.position());
				Vec3 edge = cart.position().add(new Vec3(toBot.x, 0, toBot.z).normalize().scale(0.42)).add(0, 0.2, 0);
				return shoot(b, level, self, s, edge, cd >= 3.5);
			}

			// place a cart when close enough
			if (dist <= 4.2 && b.actionCooldown <= 0 && s.utility >= 0.2F && hasBow && arrows
				&& BotInventory.has(s.inventory, Items.RAIL) && BotInventory.has(s.inventory, Items.TNT_MINECART)) {
				BlockPos spot = t.blockPosition();
				if (Nav.solid(level, spot.below()) && level.getBlockState(spot).canBeReplaced()
					&& BotBrain.place(level, self, spot, Blocks.RAIL.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.RAIL, 1);
					BotInventory.remove(s.inventory, Items.TNT_MINECART, 1);
					MinecartTNT c = EntityTypes.TNT_MINECART.create(level, EntitySpawnReason.TRIGGERED);
					if (c != null) {
						c.snapTo(spot.getX() + 0.5, spot.getY() + 0.0625, spot.getZ() + 0.5, self.getYRot(), 0F);
						level.addFreshEntity(c);
						cart = c;
						phaseTicks = 0;
						draw = 0;
						b.actionCooldown = Math.max(20, s.actionDelay * 4);
						return true;
					}
				}
			}
			// mid range: flame arrows
			if (dist > 6 && dist < 28 && hasBow && arrows && self.hasLineOfSight(t)) {
				Vec3 at = t.position().add(0, t.getBbHeight() * 0.5, 0);
				return shoot(b, level, self, s, at, true);
			}
			if (draw > 0) {
				draw = 0;
				self.stopUsingItem();
			}
			return false;
		}

		private boolean shoot(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, boolean release) {
			return Bow.tick(b, level, self, s, at, release, this::drawTicks, d -> draw = d);
		}

		private int drawTicks() {
			return draw++;
		}
	}

	/** Shared bow handling: hold the bow, draw for a level-dependent time, release an arrow at a point. */
	static final class Bow {
		static boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, boolean release,
							java.util.function.IntSupplier drawCounter, java.util.function.IntConsumer setDraw) {
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
			BotBrain.stopShield(self);
			b.lookAt(self, s, at, 0F, 0F);
			if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
			int drawn = drawCounter.getAsInt();
			int need = 20 - Math.round(6 * s.utility);
			if (drawn < need || !release) return true;
			self.stopUsingItem();
			setDraw.accept(0);
			ItemStack bow = self.getMainHandItem();
			ItemStack arrow = BotInventory.takeOne(s.inventory, st -> st.is(Items.ARROW));
			if (arrow.isEmpty()) return false;
			float power = BowItem.getPowerForTime(drawn);
			AbstractArrow a = ProjectileUtil.getMobArrow(self, arrow, power, bow);
			float speed = power * 3.0F;
			float inaccuracy = 0.5F + 6F * (1F - s.utility);
			float yaw = Walker.yawTo(self.position(), at);
			Float pitch = BotBrain.solvePitch(new Vec3(self.getX(), a.getY(), self.getZ()), at, yaw, speed, 0.05, 0.99);
			if (pitch == null) {
				double dx = at.x - self.getX(), dz = at.z - self.getZ(), h = Math.sqrt(dx * dx + dz * dz);
				pitch = (float) -(Mth.atan2(at.y - a.getY() + h * 0.1, h) * Mth.RAD_TO_DEG);
			}
			final float fPitch = pitch;
			Projectile.spawnProjectile(a, level, arrow, p -> p.shootFromRotation(self, fPitch, yaw, 0F, speed, inaccuracy));
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1F,
				1F / (level.getRandom().nextFloat() * 0.4F + 1.2F) + power * 0.5F);
			b.actionCooldown = Math.max(b.actionCooldown, 4);
			return true;
		}
	}

	// ---------------------------------------------------------------------------------- UHC

	/**
	 * UHC: bow at range, lava under the target up close (picked back up after a few seconds), cobwebs on the
	 * target to trap it, water to put itself out or to break a fall, golden apples (brain).
	 */
	static final class Uhc implements Tactic {
		private int draw;
		private BlockPos lava, water;
		private int lavaTicks, waterTicks;
		private int webCooldown;

		public void reset() {
			draw = 0;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (webCooldown > 0) webCooldown--;
			pickUpLiquids(level, self, s);

			// water: extinguish or clutch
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

			// lava under the target
			if (lava == null && dist >= 2.0 && dist <= 4.5 && t.onGround() && b.actionCooldown <= 0 && s.utility >= 0.45F
				&& BotInventory.has(s.inventory, Items.LAVA_BUCKET) && level.getRandom().nextFloat() < 0.1F + 0.3F * s.utility) {
				BlockPos spot = t.blockPosition();
				if (Nav.solid(level, spot.below()) && !spot.closerThan(self.blockPosition(), 1.8)
					&& BotBrain.place(level, self, spot, Blocks.LAVA.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.LAVA_BUCKET, 1);
					BotInventory.add(s.inventory, new ItemStack(Items.BUCKET));
					level.playSound(null, spot, SoundEvents.BUCKET_EMPTY_LAVA, SoundSource.BLOCKS, 1F, 1F);
					lava = spot;
					lavaTicks = 0;
					b.actionCooldown = s.actionDelay * 3;
					return true;
				}
			}

			// cobweb on the target
			if (dist <= 3.5 && webCooldown <= 0 && t.onGround() && s.utility >= 0.55F && BotInventory.has(s.inventory, Items.COBWEB)
				&& level.getRandom().nextFloat() < 0.05F + 0.15F * s.utility) {
				BlockPos spot = t.blockPosition();
				if (!spot.closerThan(self.blockPosition(), 1.5) && BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.COBWEB, 1);
					webCooldown = 200;
					return true;
				}
			}

			// bow at range
			if (dist > 8 && dist < 32 && self.hasLineOfSight(t) && BotInventory.has(s.inventory, Items.ARROW)
				&& BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0) {
				Vec3 lead = t.position().add(t.getDeltaMovement().scale(dist / 3.0)).add(0, t.getBbHeight() * 0.5, 0);
				b.walker.tick(level, self, t.position(), 6, false, false, false, ItemStack.EMPTY, b.turner(self, s));
				return Bow.tick(b, level, self, s, lead, true, () -> draw++, d -> draw = d);
			}
			if (draw > 0) {
				draw = 0;
				self.stopUsingItem();
			}
			if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
			return false;
		}

		private void pickUpLiquids(ServerLevel level, Mannequin self, BotSettings s) {
			if (lava != null && ++lavaTicks > 60) {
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

	static float clampYaw(float v) {
		return Mth.wrapDegrees(v);
	}
}
