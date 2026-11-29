package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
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
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Kit-specific fighting. Each tactic gets the first say every combat tick; returning true means it
 * controlled the bot this tick and the plain melee routine is skipped.
 * Techniques follow community guides for each mode (see README "참고한 기술").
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
			case "mace", "elytra_mace" -> new Mace(false); // the elytra dive only runs when the kit carries an elytra
			case "spear_mace" -> new Mace(true);
			case "crystal" -> new Crystal();
			case "tnt_cart" -> new TntCart();
			case "uhc" -> new Uhc();
			case "bow" -> new Archer(false);
			case "classic" -> new Archer(true);
			case "trident" -> new Trident();
			case "creeper" -> new CreeperBomber();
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

	static boolean isDensityMace(ItemStack st) {
		return st.is(Items.MACE) && !Kits.hasEnch(st, Enchantments.BREACH);
	}

	static boolean isBreachMace(ItemStack st) {
		return st.is(Items.MACE) && Kits.hasEnch(st, Enchantments.BREACH);
	}

	// ---------------------------------------------------------------------------------- mace / spear

	/**
	 * Mace: wind charge at its own feet, fly up, steer onto the target and smash on the way down.
	 * - Stun slam: against a raised shield, an axe hit (disables the shield) and the smash land in the same tick.
	 * - Breach swap: on the ground against heavy armor, swing the breach mace while the sword's damage attribute
	 *   is still active (attributes update a tick later) — the attribute swap.
	 * Spear-mace adds the spear: Lunge jabs to dash in, a sprinting charge from mid range, jabs up close.
	 */
	static final class Mace implements Tactic {
		private final boolean spear;
		private boolean airborne;
		private int airTicks;
		private int launchCooldown;
		private int charge;
		private int chargeCooldown;
		private int lungeCooldown;
		private boolean smashed;
		// elytra dive: 0 = none, 1 = taking off, 2 = climbing on a rocket / gliding in, 3 = diving
		private int glide;
		private int glideTicks;
		private int glideCooldown = 20;
		private int rockets;
		private net.minecraft.world.entity.projectile.FireworkRocketEntity rocket;

		Mace(boolean spear) {
			this.spear = spear;
		}

		public void reset() {
			airborne = false;
			charge = 0;
			glide = 0; // the brain closes the elytra and puts the chestplate back
			rocket = null;
		}

		boolean gliding() {
			return glide > 0;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (launchCooldown > 0) launchCooldown--;
			if (chargeCooldown > 0) chargeCooldown--;
			if (lungeCooldown > 0) lungeCooldown--;
			if (glideCooldown > 0) glideCooldown--;
			Vec3 to = t.position().subtract(self.position());
			double horiz = Math.sqrt(to.x * to.x + to.z * to.z);

			if (glide > 0) {
				elytraTick(b, level, self, s, t, horiz);
				return true;
			}

			if (airborne) {
				airTicks++;
				holdMace(self, s);
				Walker.steer(self, to, 1F);
				boolean descending = self.getDeltaMovement().y < 0;
				if (descending && self.fallDistance > 1.5 && BotBrain.reachTo(self, t) <= s.reach + 0.3) {
					if (t.isBlocking() && s.utility >= 0.5F && self.hasLineOfSight(t)
						&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.AXES))) {
						b.stats.inc("stun_slam");
						// stun slam: the axe disables the shield, the mace lands in the same tick
						Compat.swing(self, InteractionHand.MAIN_HAND);
						b.hit(level, self, t, self.getMainHandItem(), 1F, false);
						holdMace(self, s);
					}
					// one charged smash per fall (the swap from the sword keeps its charge); later swings obey the cooldown
					if (!smashed) b.ticksSinceAttack = 1000;
					int before = b.ticksSinceAttack;
					b.melee(level, self, s, t, dist, false);
					if (b.ticksSinceAttack == 0 && before > 0) smashed = true;
				}
				if ((self.onGround() && airTicks > 4) || airTicks > 80 || self.isInWater()) {
					airborne = false;
					launchCooldown = Math.max(6, 30 - Math.round(24 * s.utility));
				}
				return true;
			}

			// spear: an ongoing charge
			if (spear && charge > 0) {
				charge--;
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR));
				self.zza = 1F;
				self.setSprinting(true);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				if (charge == 0 || dist < 1.5) {
					self.stopUsingItem();
					charge = 0;
					chargeCooldown = 50;
				}
				return true;
			}
			// spear: Lunge jab to dash into range (the lunge impulse fires on every jab)
			if (spear && lungeCooldown <= 0 && horiz > 3.2 && horiz < 7.5 && self.onGround() && s.utility >= 0.4F
				&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR))
				&& Kits.hasEnch(self.getMainHandItem(), Enchantments.LUNGE)) {
				PiercingWeapon pw = self.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
				if (pw != null && b.yawError(self, t) < 12F) {
					BotBrain.stopShield(self);
					self.setXRot(0F);
					pw.attack(self, EquipmentSlot.MAINHAND);
					b.stats.inc("lunge");
					b.ticksSinceAttack = 0;
					lungeCooldown = 20 - Math.round(8 * s.utility);
					return true;
				}
			}
			// spear: sprinting charge from mid range
			if (spear && chargeCooldown <= 0 && horiz > 7.5 && horiz < 16 && self.onGround() && self.hasLineOfSight(t)
				&& s.utility >= 0.4F && BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR))) {
				var kinetic = self.getMainHandItem().get(DataComponents.KINETIC_WEAPON);
				if (kinetic != null) {
					BotBrain.stopShield(self);
					self.startUsingItem(InteractionHand.MAIN_HAND);
					b.stats.inc("spear_charge");
					charge = Math.min(kinetic.computeDamageUseDuration(), 40);
					return true;
				}
			}

			// elytra mace (mace kit only): rocket up, glide in, dive, swap the chestplate back and smash
			if (!spear && startElytra(b, level, self, s, t, horiz)) return true;

			// pearl catch: throw a pearl up toward the target, burst it with a wind charge at the top, arrive high
			if (pearlCatch(b, level, self, s, t, horiz)) return true;

			// wind charge launch when close
			boolean hasMace = BotInventory.count(s.inventory, KitTactics::isDensityMace) > 0 || isDensityMace(self.getMainHandItem())
				|| BotInventory.has(s.inventory, Items.MACE) || self.getMainHandItem().is(Items.MACE);
			boolean canLaunch = launchCooldown <= 0 && self.onGround() && horiz > 1.2 && horiz < 5.5
				&& BotInventory.has(s.inventory, Items.WIND_CHARGE) && hasMace
				&& !Nav.solid(level, self.blockPosition().above(2)) && !Nav.solid(level, self.blockPosition().above(3));
			if (canLaunch && level.getRandom().nextFloat() < 0.3F + 0.6F * s.utility) {
				BotBrain.stopShield(self);
				ItemStack wc = BotInventory.takeOne(s.inventory, st -> st.is(Items.WIND_CHARGE));
				float op = self.getXRot();
				self.setXRot(90F);
				Projectile.spawnProjectileFromRotation((lvl, shooter, st) -> {
					WindCharge w = new WindCharge(lvl, shooter.getX(), shooter.getEyeY(), shooter.getZ(), Vec3.ZERO);
					w.setOwner(shooter);
					return w;
				}, level, wc, self, 0F, 1.5F, 0F);
				self.setXRot(op);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_THROW, SoundSource.NEUTRAL, 0.5F, 0.6F);
				holdMace(self, s);
				b.stats.inc("wind_charge_launch");
				smashed = false;
				airborne = true;
				airTicks = 0;
				return true;
			}

			// breach swap on the ground against heavy armor
			int cooldown = BotBrain.cooldownTicks(self);
			if (!spear && s.utility >= 0.6F && t.getArmorValue() >= 15 && b.ticksSinceAttack >= cooldown
				&& BotBrain.reachTo(self, t) <= s.reach && self.hasLineOfSight(t) && !t.isBlocking()
				&& Kits.isPrimaryWeapon(s.weaponKit(), self.getMainHandItem())
				&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isBreachMace)) {
				b.melee(level, self, s, t, dist, true);
				if (b.ticksSinceAttack == 0) b.stats.inc("breach_swap"); // counted only when the swing went out
				return true;
			}

			// otherwise fight with the normal weapon (spear jabs or the sword)
			if (self.getMainHandItem().is(Items.MACE)) b.holdWeapon(self, s);
			return false;
		}

		private net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl pearl;
		private int pearlAge, catchCooldown;

		private boolean pearlCatch(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double horiz) {
			if (catchCooldown > 0) catchCooldown--;
			if (pearl != null) {
				pearlAge++;
				boolean apex = pearl.getDeltaMovement().y < 0.1 || pearlAge > 14;
				if (pearl.isRemoved()) {
					pearl = null;
					return false;
				}
				if (apex && BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
					Vec3 at = pearl.position();
					pearl.discard();
					pearl = null;
					self.teleportTo(at.x, at.y, at.z);
					self.resetFallDistance();
					level.playSound(null, at.x, at.y, at.z, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
					level.playSound(null, at.x, at.y, at.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.NEUTRAL, 0.6F, 1F);
					holdMace(self, s);
					b.stats.inc("pearl_catch");
					smashed = false;
					airborne = true;
					airTicks = 0;
				}
				return true;
			}
			if (catchCooldown > 0 || s.utility < 0.6F || horiz > 16 || !self.onGround() || !self.hasLineOfSight(t)
				|| !BotInventory.has(s.inventory, Items.ENDER_PEARL) || BotInventory.count(s.inventory, st -> st.is(Items.WIND_CHARGE)) < 2
				|| Nav.solid(level, self.blockPosition().above(2))) return false;
			// close in: a vertical "low grapple" (pearl almost straight up, burst at the top, smash on the way down);
			// needs open sky and is mixed with plain wind-charge jumps
			boolean vertical = horiz < 6.5;
			if (vertical) {
				for (int dy = 3; dy <= 9; dy++) if (Nav.solid(level, self.blockPosition().above(dy))) return false;
				if (level.getRandom().nextFloat() > 0.35F) {
					catchCooldown = 20;
					return false;
				}
			}
			ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.ENDER_PEARL));
			float yaw = Walker.yawTo(self.position(), t.position());
			float oy = self.getYRot(), op = self.getXRot();
			self.setYRot(yaw);
			self.setXRot(vertical ? -82F : -55F);
			pearl = Projectile.spawnProjectileFromRotation(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl::new,
				level, one, self, 0F, vertical ? 0.75F : (float) Math.min(1.5, 0.6 + horiz * 0.06), 0.5F);
			self.setYRot(oy);
			self.setXRot(op);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.ENDER_PEARL_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
			pearlAge = 0;
			catchCooldown = 100;
			return true;
		}

		private boolean startElytra(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double horiz) {
			if (glideCooldown > 0 || s.utility < 0.6F || !self.onGround() || self.isInWater() || horiz > 30) return false;
			if (!BotInventory.has(s.inventory, Items.ELYTRA) || !BotInventory.has(s.inventory, Items.FIREWORK_ROCKET)) return false;
			if (BotInventory.count(s.inventory, KitTactics::isDensityMace) == 0 && !isDensityMace(self.getMainHandItem())) return false;
			if (self.getHealth() + self.getAbsorptionAmount() < 14F) return false;
			BlockPos head = self.blockPosition();
			for (int dy = 2; dy <= 8; dy++) if (Nav.solid(level, head.above(dy))) return false; // needs open sky
			if (level.getRandom().nextFloat() > 0.08F + 0.17F * s.utility) {
				glideCooldown = 20; // not every chance: mix it with pearls and wind charges
				return false;
			}
			BotBrain.stopShield(self);
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(Items.ELYTRA))) return false;
			self.setJumping(true);
			b.stats.inc("elytra_takeoff");
			glide = 1;
			glideTicks = 0;
			rockets = 0;
			rocket = null;
			return true;
		}

		private void elytraTick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double horiz) {
			glideTicks++;
			PracticeBotHolder h = (PracticeBotHolder) self;
			float yaw = Walker.yawTo(self.position(), t.position());
			double above = self.getY() - t.getY();
			if (glide == 1) {
				// jump, then open the elytra once off the ground and light the first rocket climbing toward them
				if (!self.onGround() && glideTicks >= 2) {
					h.practicekit$setGliding(true);
					self.setYRot(yaw);
					// close in: rocket almost straight up to get height; far: climb toward them
					self.setXRot(horiz < 4 ? -85F : horiz < 10 ? -75F : -50F);
					fireRocket(level, self, s);
					glide = 2;
				} else if (glideTicks > 8) {
					endGlide(self, s, false);
				}
				return;
			}
			if (self.onGround() || self.isInWater() || self.horizontalCollision || glideTicks > 220
				|| self.getHealth() + self.getAbsorptionAmount() <= s.eatBelow + 2F) {
				endGlide(self, s, false);
				return;
			}
			if (!self.isFallFlying()) h.practicekit$setGliding(true);
			Vec3 eye = t.getEyePosition();
			Vec3 me = self.getEyePosition();
			double dh = Math.sqrt(Mth.square(eye.x - me.x) + Mth.square(eye.z - me.z));
			if (glide == 2) {
				// steep enough above them (about 40 degrees or more): dive
				if (above >= 9 && dh <= above * 1.2) {
					glide = 3;
					b.stats.inc("elytra_dive");
				} else {
					self.setYRot(yaw);
					boolean boosting = rocket != null && !rocket.isRemoved();
					// climb while low, level out once high
					self.setXRot(above < 14 ? -40F : 0F);
					if (!boosting && (above < 9 || dh > 18) && rockets < 3 && BotInventory.has(s.inventory, Items.FIREWORK_ROCKET)) {
						fireRocket(level, self, s);
					}
					if (!boosting && rockets >= 3 && above < 6) endGlide(self, s, false);
					return;
				}
			}
			// diving: aim straight at them; falling faster than 0.5 blocks/tick keeps the fall distance growing
			holdMace(self, s);
			self.setYRot(yaw);
			self.setXRot((float) Math.toDegrees(Math.atan2(me.y - eye.y, Math.max(0.1, dh))));
			double reach = BotBrain.reachTo(self, t);
			// a smash only counts with the elytra closed, so close it (chestplate back on) just before contact
			if (reach <= s.reach + 2.5 || above < 1.5) {
				endGlide(self, s, true);
				b.stats.inc("elytra_swap");
			}
		}

		private void fireRocket(ServerLevel level, Mannequin self, BotSettings s) {
			ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.FIREWORK_ROCKET));
			if (one.isEmpty()) return;
			rocket = new net.minecraft.world.entity.projectile.FireworkRocketEntity(level, one, self);
			level.addFreshEntity(rocket);
			Compat.swing(self, InteractionHand.OFF_HAND);
			rockets++;
		}

		private void endGlide(Mannequin self, BotSettings s, boolean smash) {
			((PracticeBotHolder) self).practicekit$setGliding(false);
			BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(ItemTags.CHEST_ARMOR));
			glide = 0;
			rocket = null;
			glideCooldown = Math.max(100, 260 - Math.round(160 * s.utility));
			if (smash) {
				holdMace(self, s);
				smashed = false;
				airborne = true;
				airTicks = 0;
			}
		}

		private static void holdMace(Mannequin self, BotSettings s) {
			if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isDensityMace))
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.MACE));
		}
	}

	// ---------------------------------------------------------------------------------- crystal

	/**
	 * Crystal PvP: obsidian next to the target, an end crystal on it, hit the crystal; at high levels the next
	 * crystal goes on the same base right away (D-tap) to pop a fresh totem. Respawn anchors (정박기) when the
	 * target is airborne, no crystal spot works, or to mix it up: place, charge with glowstone, optionally put a
	 * glowstone block between itself and the anchor (safe anchor), then detonate. Totems: the brain re-equips.
	 */
	static final class Crystal implements Tactic {
		private BlockPos anchor;
		private boolean shielded;
		private int waitTicks;

		public void reset() {
			anchor = null;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (dist > 6.5) {
				anchor = null;
				return false;
			}
			boolean crystals = BotInventory.has(s.inventory, Items.END_CRYSTAL);
			boolean anchors = BotInventory.has(s.inventory, Items.RESPAWN_ANCHOR) && BotInventory.has(s.inventory, Items.GLOWSTONE)
				&& anchorExplodes(level, t.blockPosition());
			if (!crystals && !anchors && anchor == null) return false;
			Vec3 to = t.position().subtract(self.position());
			if (dist < 2.8) Walker.steer(self, to.scale(-1), 0.9F);
			else if (dist > 4.5) Walker.steer(self, to, 1F);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			b.holdWeapon(self, s);
			if (b.actionCooldown > 0) {
				if (dist < 3.2) b.melee(level, self, s, t, dist, false); // keep swinging between actions
				return true;
			}

			if (anchor != null) return anchorStep(b, level, self, s, t);

			// 1. detonate a crystal next to the target
			AABB around = t.getBoundingBox().inflate(3.5);
			for (EndCrystal c : level.getEntitiesOfClass(EndCrystal.class, around)) {
				if (self.getEyePosition().distanceTo(c.position()) > 5.0) continue;
				if (!BotBrain.canSee(level, self, c.position().add(0, 1.0, 0), null)
					&& !BotBrain.canSee(level, self, c.position().add(0, 0.3, 0), null)) continue; // no hitting through blocks
				float tD = effectiveBlast(level, c.position(), 6F, t), sD = effectiveBlast(level, c.position(), 6F, self);
				if (tD < 1F || (sD > tD && !self.getOffhandItem().is(Items.TOTEM_OF_UNDYING))) continue;
				b.lookAt(self, s, c.position().add(0, 0.5, 0), 0F, 0F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				BlockPos base = c.blockPosition().below();
				c.hurtServer(level, self.damageSources().mobAttack(self), 1F);
				b.stats.inc("crystal_break");
				b.actionCooldown = s.actionDelay;
				// D-tap: the base survives, so the next crystal goes on it at once
				if (s.actionDelay <= 2 && crystals && isBase(level, base) && crystalSpace(level, base)) {
					if (placeCrystal(level, self, s, base)) b.stats.inc("d_tap");
					b.actionCooldown = Math.max(1, s.actionDelay);
				}
				return true;
			}

			if (!crystals) return anchors && startAnchor(b, level, self, s, t);

			// 3. place a crystal on obsidian/bedrock by the target
			// every candidate is judged by the blast it would really deal (distance + exposure, like vanilla):
			// a base down in a hole or behind a block, or one that hurts the bot more than the target, is skipped
			BlockPos feet = t.blockPosition();
			BlockPos base = null;
			double bestScore = 0;
			List<BlockPos> obsidianSpots = new ArrayList<>();
			for (int dx = -3; dx <= 3; dx++) {
				for (int dz = -3; dz <= 3; dz++) {
					for (int dy = -2; dy <= 1; dy++) {
						BlockPos p = feet.offset(dx, dy, dz);
						BlockState st = level.getBlockState(p);
						if (isBase(level, p) && crystalSpace(level, p)) {
							double score = crystalScore(level, self, t, p);
							if (score > bestScore && canClickTop(level, self, p)) {
								bestScore = score;
								base = p;
							}
						} else if (dy >= -1 && dy <= 0 && (dx != 0 || dz != 0) && st.canBeReplaced() && Nav.solid(level, p.below())
							&& crystalSpace(level, p) && crystalScore(level, self, t, p) > 0) {
							obsidianSpots.add(p);
						}
					}
				}
			}
			// crystals are the main damage; an anchor only mixes in now and then, or when no crystal spot is good
			if (anchors && level.getRandom().nextFloat() < 0.12F * s.utility && startAnchor(b, level, self, s, t)) return true;
			if (base != null) {
				b.lookAt(self, s, Vec3.atCenterOf(base.above()), 0F, 0F);
				if (placeCrystal(level, self, s, base)) {
					b.stats.inc("crystal_place");
					b.actionCooldown = s.actionDelay;
					return true;
				}
				return false;
			}
			if (!obsidianSpots.isEmpty() && BotInventory.has(s.inventory, Items.OBSIDIAN)) {
				obsidianSpots.sort((p1, p2) -> Double.compare(crystalScore(level, self, t, p2), crystalScore(level, self, t, p1)));
				for (BlockPos p : obsidianSpots) {
					if (p.closerThan(self.blockPosition(), 1.5)) continue;
					if (BotBrain.place(level, self, p, Blocks.OBSIDIAN.defaultBlockState())) {
						BotInventory.remove(s.inventory, Items.OBSIDIAN, 1);
						b.stats.inc("obsidian");
						b.lookAt(self, s, Vec3.atCenterOf(p), 0F, 0F);
						b.actionCooldown = Math.max(1, s.actionDelay / 2);
						return true;
					}
				}
			}
			return anchors && startAnchor(b, level, self, s, t);
		}

		private static boolean isBase(ServerLevel level, BlockPos p) {
			BlockState st = level.getBlockState(p);
			return st.is(Blocks.OBSIDIAN) || st.is(Blocks.BEDROCK);
		}

		private static boolean placeCrystal(ServerLevel level, Mannequin self, BotSettings s, BlockPos base) {
			if (BotInventory.remove(s.inventory, Items.END_CRYSTAL, 1) != 1) return false;
			BlockPos top = base.above();
			EndCrystal crystal = new EndCrystal(level, top.getX() + 0.5, top.getY(), top.getZ() + 0.5);
			crystal.setShowBottom(false);
			level.addFreshEntity(crystal);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			return true;
		}

		/** Places an anchor right next to the target (not inside it, not next to itself). */
		private boolean startAnchor(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t) {
			BlockPos feet = t.blockPosition();
			BlockPos best = null;
			double bestD = Double.MAX_VALUE;
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					for (int dy = -1; dy <= 1; dy++) {
						BlockPos p = feet.offset(dx, dy, dz);
						if (p.equals(feet) || p.equals(feet.above())) continue;
						if (!level.getBlockState(p).canBeReplaced()) continue;
						if (!Nav.solid(level, p.below()) && dy <= 0) continue;
						if (p.closerThan(self.blockPosition(), 2.0) || p.closerThan(self.blockPosition().above(), 2.0)) continue;
						if (self.getEyePosition().distanceTo(Vec3.atCenterOf(p)) > 5.0) continue;
						if (!BotBrain.noEntitiesIn(level, new AABB(p))) continue;
						Vec3 c = Vec3.atCenterOf(p);
						float tD = effectiveBlast(level, c, 5F, t), sD = effectiveBlast(level, c, 5F, self);
						if (tD < 2F || sD > tD * 0.8F) continue;
						double d = -(tD - 0.6 * sD);
						if (d < bestD) {
							bestD = d;
							best = p;
						}
					}
				}
			}
			if (best == null) return false;
			if (!BotBrain.place(level, self, best, Blocks.RESPAWN_ANCHOR.defaultBlockState())) return false;
			BotInventory.remove(s.inventory, Items.RESPAWN_ANCHOR, 1);
			b.stats.inc("anchor_place");
			Compat.swing(self, InteractionHand.MAIN_HAND);
			b.lookAt(self, s, Vec3.atCenterOf(best), 0F, 0F);
			anchor = best;
			shielded = false;
			waitTicks = 0;
			b.actionCooldown = Math.max(1, s.actionDelay / 2);
			return true;
		}

		/** Charge with glowstone -> (safe anchor: glowstone wall) -> detonate. One step per action. */
		private boolean anchorStep(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t) {
			BlockState st = level.getBlockState(anchor);
			if (!st.is(Blocks.RESPAWN_ANCHOR) || self.getEyePosition().distanceTo(Vec3.atCenterOf(anchor)) > 5.5
				|| !BotBrain.canSee(level, self, Vec3.atCenterOf(anchor), anchor)) {
				anchor = null;
				return false;
			}
			b.lookAt(self, s, Vec3.atCenterOf(anchor), 0F, 0F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			if (st.getValue(RespawnAnchorBlock.CHARGE) == 0) {
				if (BotInventory.remove(s.inventory, Items.GLOWSTONE, 1) != 1) {
					anchor = null;
					return false;
				}
				RespawnAnchorBlock.charge(self, level, anchor, st);
				b.actionCooldown = Math.max(1, s.actionDelay / 2);
				return true;
			}
			if (!shielded && s.utility >= 0.7F && BotInventory.count(s.inventory, Items.GLOWSTONE) > 1) {
				shielded = true;
				// safe anchor: a glowstone block between itself and the anchor soaks up its side of the blast
				Vec3 dir = self.position().subtract(Vec3.atCenterOf(anchor));
				int sx = Math.abs(dir.x) >= Math.abs(dir.z) ? (int) Math.signum(dir.x) : 0;
				int sz = sx == 0 ? (int) Math.signum(dir.z) : 0;
				BlockPos wall = anchor.offset(sx, 0, sz);
				if (!wall.equals(anchor) && !wall.closerThan(self.blockPosition(), 1.0)
					&& BotBrain.place(level, self, wall, Blocks.GLOWSTONE.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.GLOWSTONE, 1);
					b.stats.inc("safe_anchor");
					b.actionCooldown = 1;
					return true;
				}
			}
			// don't blow ourselves up: step away until the blast hurts the target more than us
			Vec3 c = Vec3.atCenterOf(anchor);
			float tD = effectiveBlast(level, c, 5F, t), sD = effectiveBlast(level, c, 5F, self);
			float myHp = self.getHealth() + self.getAbsorptionAmount();
			boolean safe = sD < tD * 0.8F && (sD < myHp - 1F || self.getOffhandItem().is(Items.TOTEM_OF_UNDYING) && tD > 6F);
			if (!safe && ++waitTicks < 12) {
				Walker.steer(self, self.position().subtract(c), 1F);
				return true;
			}
			if (tD > sD) {
				explodeAnchor(level, anchor);
				b.stats.inc("anchor_blast");
			}
			anchor = null;
			waitTicks = 0;
			b.actionCooldown = s.actionDelay;
			return true;
		}

		/** Expected value of a crystal on this base: damage to the target minus a share of the damage to itself. */
		private static double crystalScore(ServerLevel level, Mannequin self, Player t, BlockPos base) {
			Vec3 c = new Vec3(base.getX() + 0.5, base.getY() + 1, base.getZ() + 0.5);
			if (self.getEyePosition().distanceTo(c) > 5.0) return 0;
			float tD = effectiveBlast(level, c, 6F, t), sD = effectiveBlast(level, c, 6F, self);
			float myHp = self.getHealth() + self.getAbsorptionAmount();
			boolean totem = self.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
			// worth it when it hurts them clearly more than us, and never a blast that would kill us without a totem
			if (tD < 2F || sD > tD * 0.6F || (!totem && sD >= myHp - 1F)) return 0;
			return tD - 0.7 * sD;
		}

		/** A player can only place a crystal on a top face they can see. */
		private static boolean canClickTop(ServerLevel level, Mannequin self, BlockPos base) {
			Vec3 top = new Vec3(base.getX() + 0.5, base.getY() + 0.95, base.getZ() + 0.5);
			var hit = level.clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), top,
				net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
			return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(base);
		}

		/** Two empty blocks above the base and nothing standing there. */
		private static boolean crystalSpace(ServerLevel level, BlockPos base) {
			BlockPos a = base.above(), c = base.above(2);
			if (!level.getBlockState(a).isAir() || !level.getBlockState(c).isAir()) return false;
			return BotBrain.noEntitiesIn(level, new AABB(a.getX(), a.getY(), a.getZ(), a.getX() + 1, a.getY() + 2, a.getZ() + 1));
		}
	}

	/** Vanilla explosion damage (ExplosionDamageCalculator) before armor: distance falloff times exposure. */
	static float blastDamage(ServerLevel level, Vec3 center, float radius, net.minecraft.world.entity.Entity e) {
		double dist = Math.sqrt(e.distanceToSqr(center)) / (radius * 2.0);
		if (dist > 1.0) return 0F;
		float exposure = net.minecraft.world.level.ServerExplosion.getSeenPercent(center, e);
		if (exposure <= 0F) return 0F;
		double pow = (1.0 - dist) * exposure;
		return (float) ((pow * pow + pow) / 2.0 * 7.0 * radius * 2.0 + 1.0);
	}

	/** Blast damage after armor, toughness and protection enchantments (what would actually come off). */
	static float effectiveBlast(ServerLevel level, Vec3 center, float radius, net.minecraft.world.entity.LivingEntity e) {
		float raw = blastDamage(level, center, radius, e);
		if (raw <= 0F) return 0F;
		var src = level.damageSources().explosion(null, null);
		float d = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(e, raw, src, e.getArmorValue(),
			(float) e.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS));
		float prot = net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(level, e, src);
		return net.minecraft.world.damagesource.CombatRules.getDamageAfterMagicAbsorb(d, prot);
	}

	/** Respawn anchors blow up when used where they can't set spawn (the Overworld, the End). */
	static boolean anchorExplodes(ServerLevel level, BlockPos pos) {
		return !RespawnAnchorBlock.canSetSpawn(level, pos);
	}

	/** Same blast as vanilla RespawnAnchorBlock.explode (power 5, fire). */
	static void explodeAnchor(ServerLevel level, BlockPos pos) {
		level.removeBlock(pos, false);
		Vec3 boom = Vec3.atCenterOf(pos);
		level.explode(null, level.damageSources().badRespawnPointExplosion(boom), null, boom, 5.0F, true, Level.ExplosionInteraction.BLOCK);
	}

	// ---------------------------------------------------------------------------------- TNT minecart

	/**
	 * TNT minecart. High levels insta-cart: draw the flame bow first, then place rail + cart and release in the
	 * same moment so the burning arrow detonates the cart before the target steps off. Lower levels place first,
	 * back off, then shoot. At range: flame arrows with lead.
	 */
	static final class TntCart implements Tactic {
		private MinecartTNT cart;
		private int draw;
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
			boolean carts = BotInventory.has(s.inventory, Items.RAIL) && BotInventory.has(s.inventory, Items.TNT_MINECART);

			if (cart != null) {
				double cd = self.distanceTo(cart);
				Vec3 away = self.position().subtract(cart.position());
				if (cd < 4.5) Walker.steer(self, away, 1F);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				if (!hasBow || !arrows) return false;
				return shoot(b, level, self, s, cartEdge(self, cart), cd >= 3.5);
			}

			BlockPos spot = t.blockPosition();
			// a rail left from the last cart can take the next one
			boolean spotOk = Nav.solid(level, spot.below()) && (level.getBlockState(spot).canBeReplaced() || level.getBlockState(spot).is(Blocks.RAIL))
				&& level.getEntitiesOfClass(MinecartTNT.class, new AABB(spot)).isEmpty();
			boolean close = dist <= 4.2 && b.actionCooldown <= 0 && s.utility >= 0.2F && hasBow && arrows && carts && spotOk;
			if (close && s.utility >= 0.7F) {
				// insta-cart: pre-draw, then rail + cart + release together
				if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
				BotBrain.stopShield(self);
				b.aim(self, s, t);
				if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
				if (++draw < 20 - Math.round(6 * s.utility)) return true;
				MinecartTNT c = placeCart(b, level, self, s, spot);
				if (c == null) return false;
				cart = c;
				phaseTicks = 0;
				return Bow.release(b, level, self, s, cartEdge(self, c), draw, d -> draw = d);
			}
			if (close) {
				MinecartTNT c = placeCart(b, level, self, s, spot);
				if (c != null) {
					cart = c;
					phaseTicks = 0;
					draw = 0;
					return true;
				}
			}
			if (dist > 6 && dist < 28 && hasBow && arrows && self.hasLineOfSight(t)) {
				Vec3 at = t.position().add(t.getDeltaMovement().scale(dist / 3.0)).add(0, t.getBbHeight() * 0.5, 0);
				return shoot(b, level, self, s, at, true);
			}
			if (draw > 0) {
				draw = 0;
				self.stopUsingItem();
			}
			if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
			return false;
		}

		private static Vec3 cartEdge(Mannequin self, MinecartTNT cart) {
			// low at the cart's near edge: the target stands on it, and its hitbox is narrower than the cart's
			Vec3 toBot = self.position().subtract(cart.position());
			return cart.position().add(new Vec3(toBot.x, 0, toBot.z).normalize().scale(0.42)).add(0, 0.2, 0);
		}

		private static MinecartTNT placeCart(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot) {
			if (level.getBlockState(spot).is(Blocks.RAIL)) {
				// reuse the rail: the cart goes on it by clicking the rail itself
				if (self.getEyePosition().distanceTo(Vec3.atCenterOf(spot)) > 5.0
					|| !BotBrain.canSee(level, self, Vec3.atBottomCenterOf(spot).add(0, 0.06, 0), spot)) return null;
			} else {
				if (!BotBrain.place(level, self, spot, Blocks.RAIL.defaultBlockState())) return null;
				BotInventory.remove(s.inventory, Items.RAIL, 1);
			}
			BotInventory.remove(s.inventory, Items.TNT_MINECART, 1);
			MinecartTNT c = EntityTypes.TNT_MINECART.create(level, EntitySpawnReason.TRIGGERED);
			if (c == null) return null;
			c.snapTo(spot.getX() + 0.5, spot.getY() + 0.0625, spot.getZ() + 0.5, self.getYRot(), 0F);
			level.addFreshEntity(c);
			b.stats.inc("tnt_cart");
			b.actionCooldown = Math.max(12, s.actionDelay * 4);
			return c;
		}

		private boolean shoot(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, boolean release) {
			return Bow.tick(b, level, self, s, at, release, () -> draw++, d -> draw = d);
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
			return release(b, level, self, s, at, drawn, setDraw);
		}

		static boolean release(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, int drawn,
							   java.util.function.IntConsumer setDraw) {
			self.stopUsingItem();
			setDraw.accept(0);
			ItemStack bow = self.getMainHandItem();
			if (!bow.is(Items.BOW)) return false;
			// Infinity: a plain arrow is shot without using it up (vanilla rule), so a 1-arrow Infinity kit keeps firing
			boolean infinity = Kits.hasEnch(bow, net.minecraft.world.item.enchantment.Enchantments.INFINITY);
			ItemStack arrow = infinity && BotInventory.has(s.inventory, Items.ARROW) ? new ItemStack(Items.ARROW)
				: BotInventory.takeOne(s.inventory, st -> st.is(Items.ARROW));
			if (arrow.isEmpty()) return false;
			float power = BowItem.getPowerForTime(drawn);
			AbstractArrow a = ProjectileUtil.getMobArrow(self, arrow, power, bow);
			float speed = power * 3.0F;
			float inaccuracy = 0.3F + 4F * (1F - s.utility);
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
			b.stats.inc("arrow");
			return true;
		}
	}

	// ---------------------------------------------------------------------------------- UHC

	/**
	 * UHC: bow at range (with lead), lava under the target with a quick pickup (lava drain; faster at higher
	 * levels), cobweb on the target right after its shield is disabled (stun web), water to put itself out or
	 * to break a fall, golden apples and block-off (brain).
	 */
	static final class Uhc implements Tactic {
		private int draw;
		private BlockPos lava, water;
		private int lavaTicks, waterTicks;
		private int webCooldown, lavaCooldown;
		private final Rod rod = new Rod();

		public void reset() {
			draw = 0;
			rod.reset();
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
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
			boolean shieldDown = t.getCooldowns().isOnCooldown(new ItemStack(Items.SHIELD));
			boolean webNow = shieldDown ? s.utility >= 0.5F
				: s.utility >= 0.55F && level.getRandom().nextFloat() < 0.04F + 0.12F * s.utility;
			if (dist <= 3.8 && webCooldown <= 0 && t.onGround() && webNow && BotInventory.has(s.inventory, Items.COBWEB)) {
				BlockPos spot = t.blockPosition();
				if (!spot.closerThan(self.blockPosition(), 1.5) && BotBrain.place(level, self, spot, Blocks.COBWEB.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.COBWEB, 1);
					b.stats.inc(shieldDown ? "stun_web" : "cobweb");
					webCooldown = shieldDown ? 120 : 200;
					return true;
				}
			}

			if (lavaCooldown > 0) lavaCooldown--;
			if (lava == null && lavaCooldown <= 0 && !t.isOnFire() && dist >= 2.0 && dist <= 4.5 && t.onGround() && b.actionCooldown <= 0 && s.utility >= 0.45F
				&& BotInventory.has(s.inventory, Items.LAVA_BUCKET) && level.getRandom().nextFloat() < 0.1F + 0.3F * s.utility) {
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

	/**
	 * Fishing rod (1.9+ behaviour): the hook lands after a flight time, stops the target's sprint, and reeling
	 * pulls it 10% of the way toward the bot (FishingHook#pullEntity) — used to interrupt combos and pull in.
	 */
	static final class Rod {
		private int cooldown, flight = -1, reel = -1;
		private double lastDist = -1;

		void reset() {
			flight = -1;
			reel = -1;
		}

		boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (cooldown > 0) cooldown--;
			if (flight >= 0) {
				if (--flight < 0 && self.hasLineOfSight(t) && level.getRandom().nextFloat() < Math.min(0.85F, s.hitChance * 0.85F)) {
					level.playSound(null, t.getX(), t.getY(), t.getZ(), SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.NEUTRAL, 0.4F, 1.5F);
					t.setSprinting(false);
					b.stats.inc("rod_hook");
					reel = 4 + level.getRandom().nextInt(4);
				}
				b.aim(self, s, t);
				return true;
			}
			if (reel >= 0 && --reel < 0) {
				Vec3 pull = self.position().subtract(t.position()).scale(0.1);
				t.push(pull.x, pull.y, pull.z);
				Compat.markVelocityChanged(t);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.NEUTRAL, 1F, 0.8F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
			}
			boolean hasRod = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.FISHING_ROD)).getCount() > 0;
			// rod an opponent who is running in (to break the sprint before the trade) - not every second
			// player velocity is client-side, so measure closing speed from the distance change
			double closing = lastDist > 0 ? lastDist - dist : 0;
			lastDist = dist;
			if (hasRod && cooldown <= 0 && dist > 3.2 && dist < 8 && closing > 0.08 && self.hasLineOfSight(t) && s.utility >= 0.3F
				&& level.getRandom().nextFloat() < 0.1F + 0.2F * s.utility) {
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.FISHING_ROD));
				BotBrain.stopShield(self);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.FISHING_BOBBER_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
				flight = (int) Math.ceil(dist / 1.4);
				b.stats.inc("rod_cast");
				cooldown = 60 - Math.round(20 * s.utility);
				return true;
			}
			if (self.getMainHandItem().is(Items.FISHING_ROD)) b.holdWeapon(self, s);
			return false;
		}
	}

	// ---------------------------------------------------------------------------------- bow / classic

	/**
	 * Bow: keep 8-18 blocks away, strafe side to side (A-D) between shots so return fire misses, shoot with
	 * lead, and back-pedal when rushed; inside 3.5 blocks fight with the sword.
	 * Classic (Hypixel Classic Duels style): melee first, the fishing rod to hook the target and pull it in /
	 * break its sprint (1.9+ rod mechanics), and the few arrows for chip damage at range.
	 */
	static final class Archer implements Tactic {
		private final boolean classic;
		private int draw;
		private int strafeTimer;
		private float strafe = 1F;
		private final Rod rod = new Rod();

		Archer(boolean classic) {
			this.classic = classic;
		}

		public void reset() {
			draw = 0;
			rod.reset();
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			boolean hasBow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
			boolean arrows = BotInventory.has(s.inventory, Items.ARROW);

			if (classic) {
				if (rod.tick(b, level, self, s, t, dist)) return true;
				if (hasBow && arrows && dist > 12 && dist < 30 && self.hasLineOfSight(t)) {
					return Bow.tick(b, level, self, s, lead(t, dist), true, () -> draw++, d -> draw = d);
				}
				stopDraw(self);
				if (self.getMainHandItem().is(Items.BOW) || self.getMainHandItem().is(Items.FISHING_ROD)) b.holdWeapon(self, s);
				return false;
			}

			// bow kit
			if (dist < 3.5 || !hasBow || !arrows) {
				stopDraw(self);
				if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
				return false; // sword
			}
			Vec3 to = t.position().subtract(self.position());
			if (--strafeTimer <= 0) {
				strafe = -strafe;
				strafeTimer = 8 + level.getRandom().nextInt(10);
			}
			float forward = dist < 8 ? -1F : dist > 18 ? 1F : 0F;
			self.zza = forward;
			self.xxa = s.strafe ? strafe : 0F;
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			if (!self.hasLineOfSight(t)) {
				stopDraw(self);
				return true;
			}
			return Bow.tick(b, level, self, s, lead(t, dist), true, () -> draw++, d -> draw = d);
		}

		private static Vec3 lead(Player t, double dist) {
			return t.position().add(t.getDeltaMovement().scale(dist / 2.6)).add(0, t.getBbHeight() * 0.55, 0);
		}

		private void stopDraw(Mannequin self) {
			if (draw > 0) {
				draw = 0;
				self.stopUsingItem();
			}
		}
	}

	// ---------------------------------------------------------------------------------- trident

	static boolean isLoyaltyTrident(ItemStack st) {
		return st.is(Items.TRIDENT) && !Kits.hasEnch(st, Enchantments.RIPTIDE);
	}

	static boolean isRiptideTrident(ItemStack st) {
		return st.is(Items.TRIDENT) && Kits.hasEnch(st, Enchantments.RIPTIDE);
	}

	/**
	 * Trident: melee with the trident; at range charge it (10+ ticks, like a player holding right click) and throw
	 * it with lead and a ballistic arc; Loyalty brings it back (Channeling calls lightning in a thunderstorm).
	 * Riptide dash to close the gap, from water or rain, or after pouring a water bucket at its own feet; it hits
	 * whatever it crashes into on the way (vanilla riptide: 8 damage), then picks the water back up.
	 */
	static final class Trident implements Tactic {
		private net.minecraft.world.entity.projectile.arrow.ThrownTrident thrown;
		private ItemStack thrownStack = ItemStack.EMPTY;
		private int thrownAge, charge, throwCooldown, riptideCooldown, spin;
		private boolean riptideCharging;
		private BlockPos water;
		private int waterTicks;

		public void reset() {
			charge = 0;
			riptideCharging = false;
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (throwCooldown > 0) throwCooldown--;
			if (riptideCooldown > 0) riptideCooldown--;
			pickUpWater(level, s);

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
						t.knockback(0.6, -kb.x, -kb.z, src, 8F);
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

		private void pickUpWater(ServerLevel level, BotSettings s) {
			if (water != null && ++waterTicks > 12) {
				if (level.getFluidState(water).is(FluidTags.WATER) && level.getFluidState(water).isSource()
					&& BotInventory.remove(s.inventory, Items.BUCKET, 1) == 1) {
					level.setBlockAndUpdate(water, Blocks.AIR.defaultBlockState());
					level.playSound(null, water, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1F, 1F);
					BotInventory.add(s.inventory, new ItemStack(Items.WATER_BUCKET));
				}
				water = null;
			}
		}
	}

	// ---------------------------------------------------------------------------------- creeper

	/**
	 * Creeper: a creeper from a spawn egg on the far side of the target, lit at once with flint and steel
	 * (a lit creeper cannot be stopped), then the bot hits the target back into it and steps out of the blast
	 * (radius 3, 30-tick fuse). At mid range an unlit creeper is released toward the target to chase it.
	 */
	static final class CreeperBomber implements Tactic {
		private final List<net.minecraft.world.entity.monster.Creeper> mine = new ArrayList<>();
		private int cooldown;

		public void reset() {
		}

		public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
			if (cooldown > 0) cooldown--;
			mine.removeIf(c -> c.isRemoved() || !c.isAlive());
			// stay out of our own lit creepers' blast
			for (var c : mine) {
				if (c.isIgnited() && self.distanceTo(c) < 4.6) {
					Walker.steer(self, self.position().subtract(c.position()), 1F);
					self.setSprinting(true);
					if (self.horizontalCollision && self.onGround()) self.setJumping(true);
					// hit the target into it if it is in reach on the way out
					if (dist < s.reach && b.ticksSinceAttack >= BotBrain.cooldownTicks(self) && self.hasLineOfSight(t)) b.melee(level, self, s, t, dist, false);
					return true;
				}
			}
			boolean eggs = BotInventory.has(s.inventory, Items.CREEPER_SPAWN_EGG);
			if (!eggs || cooldown > 0 || b.actionCooldown > 0 || !self.hasLineOfSight(t)) return false;
			boolean flint = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.FLINT_AND_STEEL)).getCount() > 0;

			if (dist > 2.2 && dist < 5.2 && t.onGround() && s.utility >= 0.3F) {
				// behind the target, as seen from the bot
				Vec3 away = t.position().subtract(self.position());
				away = new Vec3(away.x, 0, away.z).normalize();
				for (double off : new double[]{1.2, 0.8, 1.6}) {
					BlockPos spot = BlockPos.containing(t.position().add(away.scale(off)));
					if (spawnCreeper(b, level, self, s, spot, flint && s.utility >= 0.5F)) {
						cooldown = 70 - Math.round(30 * s.utility);
						return true;
					}
				}
			}
			if (dist > 6 && dist < 12 && s.utility >= 0.4F && level.getRandom().nextFloat() < 0.02F + 0.05F * s.utility) {
				Vec3 toward = t.position().subtract(self.position()).normalize();
				BlockPos spot = BlockPos.containing(self.position().add(toward.scale(3.0)));
				if (spawnCreeper(b, level, self, s, spot, false)) {
					cooldown = 120;
					return true;
				}
			}
			return false;
		}

		private boolean spawnCreeper(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot, boolean light) {
			for (int dy = 1; dy >= -1; dy--) {
				BlockPos p = spot.offset(0, dy, 0);
				if (!Nav.solid(level, p.below()) || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) continue;
				// a spawn egg is used on the top face of the block below: it has to be in reach and in sight
				Vec3 top = new Vec3(p.getX() + 0.5, p.getY() + 0.01, p.getZ() + 0.5);
				if (self.getEyePosition().distanceTo(top) > 4.8 || !BotBrain.canSee(level, self, top.add(0, -0.02, 0), p.below())) continue;
				var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
				if (creeper == null) return false;
				creeper.snapTo(top.x, p.getY(), top.z, self.getYRot() + 180F, 0F);
				if (!level.noCollision(creeper)) continue;
				creeper.addTag(PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID()); // never turns on its own bot
				BotInventory.remove(s.inventory, Items.CREEPER_SPAWN_EGG, 1);
				level.addFreshEntity(creeper);
				b.lookAt(self, s, top, 0F, 0F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				b.stats.inc("creeper_spawn");
				if (light) {
					creeper.ignite();
					level.playSound(null, creeper.getX(), creeper.getY(), creeper.getZ(), SoundEvents.FLINTANDSTEEL_USE, SoundSource.NEUTRAL, 1F, 1F);
					b.stats.inc("creeper_lit");
				}
				mine.add(creeper);
				return true;
			}
			return false;
		}
	}

	static float clampYaw(float v) {
		return Mth.wrapDegrees(v);
	}
}
