package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.PiercingWeapon;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Mace: wind charge at its own feet, fly up, steer onto the target and smash on the way down.
 * - Stun slam: against a raised shield, an axe hit (disables the shield) and the smash land in the same tick.
 * - Breach swap: on the ground against heavy armor, swing the breach mace while the sword's damage attribute
 *   is still active (attributes update a tick later) — the attribute swap.
 * Spear-mace adds the spear: Lunge jabs to dash in, a sprinting charge from mid range, jabs up close.
 */
final class MaceTactic implements Tactic {
	private final boolean spear;
	private boolean airborne;
	private boolean airDashed; // 2.3: the one spear dash of this flight is used
	private int airTicks;
	private int launchCooldown;
	private int charge;
	private int chargeCooldown;
	private int lungeCooldown;
	private boolean smashed;
	private Boolean swapRoll; // 2.2: this fall's density swap came off (null: not tried yet)
	private int dodgeTicks, dodgeCooldown, armorFlash;
	private boolean reglided, hovered;
	private Vec3 dodgeDir = Vec3.ZERO;
	// elytra dive: 0 = none, 1 = taking off, 2 = climbing on a rocket / gliding in, 3 = diving
	private int glide;
	private int glideTicks;
	private int glideCooldown = 20;
	private int rockets;
	private net.minecraft.world.entity.projectile.FireworkRocketEntity rocket;
	// no rockets in the kit (elytra_mace): a wind charge at the feet gets it up, the elytra opens at the top, more
	// wind charges in flight keep the height (1.9)
	private boolean windGlide;
	private int windBoosts;

	MaceTactic(boolean spear) {
		this.spear = spear;
	}

	public void reset() {
		airborne = false;
		charge = 0;
		glide = 0; // the brain closes the elytra and puts the chestplate back
		rocket = null;
	}

	/** Up in the air on purpose (wind charge jump, pearl catch, elytra): no fall saves meanwhile. */
	public boolean inAir() {
		return airborne || gliding();
	}

	public boolean gliding() {
		return glide > 0;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (launchCooldown > 0) launchCooldown--;
		if (chargeCooldown > 0) chargeCooldown--;
		if (lungeCooldown > 0) lungeCooldown--;
		if (glideCooldown > 0) glideCooldown--;
		if (dodgeCooldown > 0) dodgeCooldown--;
		Vec3 to = t.position().subtract(self.position());
		double horiz = Math.sqrt(to.x * to.x + to.z * to.z);

		if (glide > 0) {
			elytraTick(b, level, self, s, t, horiz);
			return true;
		}

		if (airborne) {
			airTicks++;
			// 2.2 density swap (sword-mace attribute swap, mace guides): the sword stays in the hand on the way
			// down and the Density mace comes in on the very click (its smash with the sword's charge); a bot that
			// hasn't learned it holds the mace the whole fall
			// (2.3: the spear mace kit too - it carries a sword and a Density mace; the spear-mace swap below is for
			// just past sword reach, this one for a fall inside it)
			boolean swapper = BotSettings.knows(self, s, "density_swap", 420, true)
				&& (BotInventory.count(s.inventory, KitTactics::isDensityMace) > 0 || isDensityMace(self.getMainHandItem()))
				&& (self.getMainHandItem().is(ItemTags.SWORDS) || BotInventory.count(s.inventory, st -> st.is(ItemTags.SWORDS)) > 0);
			if (swapper && !smashed && !self.getMainHandItem().is(ItemTags.SWORDS)) {
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.SWORDS));
			} else if (!swapper) {
				holdMace(self, s);
			}
			Walker.steer(self, to, 1F);
			// 2.3 air spear dash (spear mace guides): up on a wind charge, a Lunge jab in the air carries the bot across
			// to them fast (on the ground, close up, it would only burn food) - once per flight, with the spear
			// swapped in for the jab and straight out again
			if (spear && !airDashed && !smashed && airTicks >= 3 && self.getDeltaMovement().y > -0.35 && horiz >= 3.5 && horiz < 14
				&& lungeCooldown <= 0 && s.food >= 7 && b.yawError(self, t) < 20F && BotSettings.knows(self, s, "air_spear_dash", 380, true)
				&& b.clean(self, s, "air_spear_dash", 380, true)) {
				airDashed = true;
				if (lungeJab(b, self, s, "air_spear_dash")) lungeCooldown = 14 - Math.round(4 * s.utility);
			}
			boolean descending = self.getDeltaMovement().y < 0;
			// 2.0 spear-mace swap (spear mace guides): falling onto them just past sword reach - the click starts with
			// the spear (its 4.5-block reach) and swaps to the mace on it, so the smash lands from spear range
			double r0 = BotBrain.reachTo(self, t);
			if (spear && !smashed && descending && self.fallDistance > 1.5 && r0 > s.reach - 0.2 && r0 <= 4.4 && BotSettings.knows(self, s, "spear_mace_swap", 400, true)
				&& BotBrain.canSeeTarget(self, t) && (BotInventory.has(s.inventory, Items.NETHERITE_SPEAR) || self.getOffhandItem().is(Items.NETHERITE_SPEAR))
				&& b.clean(self, s, "spear_mace_swap", 400, true)) {
				holdMace(self, s);
				if (self.getMainHandItem().is(Items.MACE)) {
					b.lookAt(self, s, t.position().add(0, t.getBbHeight() * 0.5, 0), 0F, 0F);
					Compat.swing(self, InteractionHand.MAIN_HAND);
					b.hit(level, self, t, self.getMainHandItem(), 1F, false);
					b.ticksSinceAttack = 0;
					smashed = true;
					b.stats.inc("spear_mace_swap");
					b.stats.inc("mace_smash");
				}
			}
			if (descending && self.fallDistance > 1.5 && BotBrain.reachTo(self, t) <= s.reach + 0.3) {
				if (t.isBlocking() && s.utility >= 0.5F && self.hasLineOfSight(t) && b.clean(self, s, "stun_slam", 500, true)
					&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(ItemTags.AXES))) {
					b.stats.inc("stun_slam");
					// stun slam: the axe disables the shield, the mace lands in the same tick
					Compat.swing(self, InteractionHand.MAIN_HAND);
					b.hit(level, self, t, self.getMainHandItem(), 1F, false);
					holdMace(self, s);
				}
				// one charged smash per fall (the swap from the sword keeps its charge); later swings obey the cooldown
				boolean swapped = false;
				if (!smashed) {
					// one try per fall: it comes off, or this fall's smash is lost
					if (swapper && swapRoll == null) swapRoll = b.clean(self, s, "density_swap", 420, true);
					if (swapper && swapRoll) {
						holdMace(self, s);
						swapped = true;
					} else if (swapper) {
						holdMace(self, s); // fumbled: the mace comes in a tick late - its own cooldown, not the sword's
						b.ticksSinceAttack = 0;
					}
					if (!swapper || isDensityMace(self.getMainHandItem()) && b.ticksSinceAttack > 0) b.ticksSinceAttack = 1000;
				}
				int before = b.ticksSinceAttack;
				b.melee(level, self, s, t, dist, false);
				if (b.ticksSinceAttack == 0 && before > 0) {
					smashed = true;
					if (swapped) b.stats.inc("density_swap");
				}
			}
			if ((self.onGround() && airTicks > 4) || airTicks > 80 || self.isInWater()) {
				airborne = false;
				launchCooldown = Math.max(6, 30 - Math.round(24 * s.utility));
			}
			return true;
		}

		// 1.18 mace dodge (mace guides): they come down on us with a mace - sprint out sideways, so the smash misses
		// and they land next to us without their fall
		if (dodgeTicks > 0) {
			dodgeTicks--;
			Walker.steer(self, dodgeDir, 1F);
			self.setSprinting(true);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			return true;
		}
		if (BotSettings.knows(self, s, "mace_dodge", 400, true) && dodgeCooldown <= 0 && !t.onGround() && t.getMainHandItem().is(Items.MACE) && t.getDeltaMovement().y < -0.3
			&& t.getY() > self.getY() + 2.5 && horiz < 4.5 && t.fallDistance > 2 && b.clean(self, s, "mace_dodge", 400, true)) {
			Vec3 flat = new Vec3(to.x, 0, to.z);
			Vec3 side = flat.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : new Vec3(-flat.z, 0, flat.x).normalize();
			if (self.getRandom().nextBoolean()) side = side.scale(-1);
			dodgeDir = side.add(flat.lengthSqr() < 1e-4 ? Vec3.ZERO : flat.normalize().scale(-0.4));
			dodgeTicks = 6;
			dodgeCooldown = 30;
			b.stats.inc("mace_dodge");
			return true;
		}
		// spear: an ongoing charge
		if (spear && charge > 0) {
			charge--;
			BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR));
			self.zza = 1F;
			self.setSprinting(true);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			// a charge that connects costs food like a player's stab (0.1 exhaustion per hit, 1.11)
			if (t.hurtTime == t.hurtDuration - 1) Hunger.exhaust(s, 0.1F);
			if (charge == 0 || dist < 1.5) {
				self.stopUsingItem();
				charge = 0;
				chargeCooldown = 50;
			}
			return true;
		}
		// spear: Lunge jab to dash into range (the lunge impulse fires on every jab)
		// (1.11: like a player, only with more than 6 food - the jab's dash needs it - and it costs food: see below)
		// 2.3: on the ground only to close a long gap with plenty of food; close up a jab's 4 exhaustion a time is a
		// nerf (food to eat mid-fight) - the dash is for the air, after a wind charge (air_spear_dash above)
		if (spear && lungeCooldown <= 0 && horiz >= 9 && horiz < 16 && self.onGround() && s.utility >= 0.4F && s.food >= 16
			&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR))
			&& Kits.hasEnch(self.getMainHandItem(), Enchantments.LUNGE)) {
			PiercingWeapon pw = self.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
			if (pw != null && b.yawError(self, t) < 12F) {
				BotBrain.stopShield(self);
				self.setXRot(0F);
				int lunge = Kits.enchLevel(self.getMainHandItem(), Enchantments.LUNGE);
				pw.attack(self, EquipmentSlot.MAINHAND);
				// vanilla Lunge: 4 exhaustion per level (players only - so the bot's food bar gets it here), and the stab 0.1
				Hunger.exhaust(s, 4F * lunge + 0.1F);
				b.stats.inc("lunge");
				b.ticksSinceAttack = 0;
				lungeCooldown = 20 - Math.round(8 * s.utility);
				return true;
			}
		}
		// 2.0 none-spear swap (lunge swap, spear mace guides): chasing from further off, a click with the hand that
		// holds no spear swaps to the Lunge spear for that one jab - the dash - and straight back
		// (2.2: used far more - from 4 to 16 blocks, learned earlier, a shorter wait between dashes)
		if (spear && lungeCooldown <= 0 && horiz >= 9 && horiz < 16 && self.onGround() && BotSettings.knows(self, s, "none_spear_swap", 360, true) && s.food >= 16
			&& !self.getMainHandItem().is(Items.NETHERITE_SPEAR) && b.yawError(self, t) < 15F && b.clean(self, s, "none_spear_swap", 360, true)) {
			ItemStack before = self.getMainHandItem();
			if (BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR) && Kits.hasEnch(st, Enchantments.LUNGE))) {
				PiercingWeapon pw = self.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
				if (pw != null) {
					BotBrain.stopShield(self);
					self.setXRot(0F);
					int lunge = Kits.enchLevel(self.getMainHandItem(), Enchantments.LUNGE);
					pw.attack(self, EquipmentSlot.MAINHAND);
					Hunger.exhaust(s, 4F * lunge + 0.1F);
					b.stats.inc("none_spear_swap");
					lungeCooldown = 10 - Math.round(4 * s.utility);
				}
				// back to what was in the hand (the attack cooldown of the sword is not touched)
				final ItemStack was = before;
				BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> ItemStack.isSameItemSameComponents(st, was));
				if (pw != null) return true;
			}
		}
		// spear: sprinting charge from mid range
		// (2.3: not when a wind charge and an air dash will do it - up and across is the spear mace way in)
		boolean dashWay = launchCooldown <= 0 && horiz < 12 && canAirDash(self, s) && Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT);
		if (spear && !dashWay && chargeCooldown <= 0 && horiz > 7.5 && horiz < 16 && self.onGround() && self.hasLineOfSight(t)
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

		// 2.8.14, experiment only: an even random pick among what is possible, in place of the order and chances below
		if (!spear && b.clock.trial != null) return trialTick(b, level, self, s, t, dist, horiz);

		// elytra mace (mace kits only): up on a rocket or a wind charge, glide in, dive, swap the chestplate back and smash
		if (!spear && startElytra(b, level, self, s, t, horiz, false)) return true;

		// pearl catch: throw a pearl up toward the target, burst it with a wind charge at the top, arrive high
		if (pearlCatch(b, level, self, s, t, horiz, false)) return true;

		// wind charge launch when close
		if (canLaunch(level, self, s, horiz) && BotSettings.tech(level.getRandom(), 0.3F + 0.6F * s.utility)) {
			launch(b, level, self, s);
			return true;
		}

		if (breachSwap(b, level, self, s, t, dist)) return true;

		// otherwise fight with the normal weapon (spear jabs or the sword)
		if (self.getMainHandItem().is(Items.MACE)) b.holdWeapon(self, s);
		return false;
	}

	private boolean canLaunch(ServerLevel level, Mannequin self, BotSettings s, double horiz) {
		boolean hasMace = BotInventory.count(s.inventory, KitTactics::isDensityMace) > 0 || isDensityMace(self.getMainHandItem())
			|| BotInventory.has(s.inventory, Items.MACE) || self.getMainHandItem().is(Items.MACE);
		// (2.2: the spear kit launches from further out too - the spear-mace swap smashes from spear range)
		return launchCooldown <= 0 && self.onGround() && horiz > 1.2 && horiz < (spear ? (canAirDash(self, s) ? 12.0 : 7.0) : 5.5)
			&& Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT) && hasMace
			&& !Nav.solid(level, self.blockPosition().above(2)) && !Nav.solid(level, self.blockPosition().above(3));
	}

	private void launch(BotBrain b, ServerLevel level, Mannequin self, BotSettings s) {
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
		swapRoll = null;
		airborne = true;
		airDashed = false;
		airTicks = 0;
	}

	private boolean breachSwap(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		// breach swap on the ground against heavy armor
		int cooldown = BotBrain.cooldownTicks(self);
		if (!spear && s.utility >= 0.6F && t.getArmorValue() >= 15 && b.ticksSinceAttack >= cooldown
			&& BotBrain.reachTo(self, t) <= s.reach && BotBrain.canSeeTarget(self, t) && !t.isBlocking()
			&& Kits.isPrimaryWeapon(s.weaponKit(), self.getMainHandItem()) && b.clean(self, s, "breach_swap", 460, true)
			&& BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isBreachMace)) {
			b.melee(level, self, s, t, dist, true);
			if (b.ticksSinceAttack == 0) b.stats.inc("breach_swap"); // counted only when the swing went out
			return true;
		}
		return false;
	}

	/** 2.8.14, TacticTrial: a pearl in the air is caught as ever; else, unless a stay on the ground still runs, one pick. */
	private boolean trialTick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist, double horiz) {
		TacticTrial trial = b.clock.trial;
		long now = level.getGameTime();
		if (pearl != null || highBoost > 0) {
			if (pearlCatch(b, level, self, s, t, horiz, true)) return true;
		} else if (catchCooldown > 0) {
			catchCooldown--;
		}
		if (pearl == null && highBoost == 0 && now >= trial.groundUntil && self.onGround()) {
			int can = 1 << TacticTrial.GROUND;
			if (canLaunch(level, self, s, horiz)) can |= 1 << TacticTrial.LAUNCH;
			if (canPearl(level, self, s, t, horiz) && (horiz >= 6.5 || lowGrappleRoom(level, self))) can |= 1 << TacticTrial.PEARL;
			if (canElytra(level, self, s, horiz)) can |= 1 << TacticTrial.ELYTRA;
			if (can != 1 << TacticTrial.GROUND) {
				String state = TacticTrial.state(self, t, horiz, b.ticksSinceAttack, BotInventory.count(s.inventory, st -> st.is(Items.WIND_CHARGE)),
					BotInventory.count(s.inventory, st -> st.is(Items.ENDER_PEARL)));
				int pick = trial.pick(can);
				boolean ok = true;
				switch (pick) {
					case TacticTrial.LAUNCH -> launch(b, level, self, s);
					case TacticTrial.PEARL -> ok = pearlCatch(b, level, self, s, t, horiz, true);
					case TacticTrial.ELYTRA -> ok = startElytra(b, level, self, s, t, horiz, true);
					default -> trial.groundUntil = now + TacticTrial.GROUND_TICKS;
				}
				trial.picked(now, can, pick, ok, state);
				if (pick != TacticTrial.GROUND && ok) return true;
			}
		}
		if (breachSwap(b, level, self, s, t, dist)) return true;
		if (self.getMainHandItem().is(Items.MACE)) b.holdWeapon(self, s);
		return false;
	}

	private net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl pearl;
	private int pearlAge, catchCooldown, highBoost;

	private boolean canPearl(ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double horiz) {
		return !(catchCooldown > 0 || s.utility < 0.6F || horiz > 16 || !self.onGround() || !t.onGround() || !self.hasLineOfSight(t)
			|| !Supplies.spare(self, s, Items.ENDER_PEARL, Supplies.Use.COMBAT) || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT, 2)
			|| Nav.solid(level, self.blockPosition().above(2)));
	}

	private static boolean lowGrappleRoom(ServerLevel level, Mannequin self) {
		for (int dy = 3; dy <= 9; dy++) if (Nav.solid(level, self.blockPosition().above(dy))) return false;
		return true;
	}

	/** {@code picked}: the tactic trial has decided for it - no chance roll. */
	private boolean pearlCatch(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double horiz, boolean picked) {
		if (catchCooldown > 0) catchCooldown--;
		if (pearl != null) {
			pearlAge++;
			boolean apex = pearl.getDeltaMovement().y < 0.1 || pearlAge > 14;
			if (pearl.isRemoved()) {
				pearl = null;
				return false;
			}
			// 2.2: the burst has to come at the top - a fumbled one leaves the pearl to land on its own
			if (apex && b.clean(self, s, "pearl_catch", 400, true) && BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
				Vec3 at = pearl.position();
				pearl.discard();
				pearl = null;
				b.ins.teleported("mace_pearl_catch"); // 2.8.9 measurement only
				self.teleportTo(at.x, at.y, at.z);
				if (Compat.PEARL_RESETS_MOMENTUM) self.setDeltaMovement(Vec3.ZERO); // 26.3+: a pearl teleport stops you
				self.resetFallDistance();
				level.playSound(null, at.x, at.y, at.z, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
				level.playSound(null, at.x, at.y, at.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.NEUTRAL, 0.6F, 1F);
				holdMace(self, s);
				b.stats.inc("pearl_catch");
				smashed = false;
			swapRoll = null;
				airborne = true;
				airTicks = 0;
			}
			return true;
		}
		// higher pearl catch (mace guides): the wind jump from the last tick is still rising, throw the pearl now
		// so it carries the jump's speed and the catch lands far higher
		boolean boosted = highBoost > 0 && --highBoost == 0 && !self.onGround() && self.getDeltaMovement().y > 0.2;
		// (2.3: not at someone up in the air on wind charges - the smash would come down where they no longer are)
		if (!boosted && !canPearl(level, self, s, t, horiz)) return false;
		if (!boosted && BotSettings.knows(self, s, "high_pearl_catch", 580, true) && horiz < 6.5 && Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT, 3)
			&& level.getRandom().nextFloat() < 0.5F && b.clean(self, s, "high_pearl_catch", 580, true)) {
			boolean open = true;
			for (int dy = 3; dy <= 14; dy++) if (Nav.solid(level, self.blockPosition().above(dy))) open = false;
			if (open && BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
				// a wind charge at the feet while jumping: the jump adds to the burst (mace guides)
				self.setDeltaMovement(self.getDeltaMovement().x, 1.15, self.getDeltaMovement().z);
				Compat.markVelocityChanged(self);
				level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				highBoost = 2;
				b.stats.inc("high_pearl_catch");
				return true;
			}
		}
		// close in: a vertical "low grapple" (pearl almost straight up, burst at the top, smash on the way down);
		// needs open sky and is mixed with plain wind-charge jumps
		boolean vertical = horiz < 6.5;
		if (vertical && !boosted) {
			if (!lowGrappleRoom(level, self)) return false;
			if (!picked && !BotSettings.tech(level.getRandom(), 0.35F + 0.3F * s.utility)) {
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
		catchCooldown = Math.round(50 + 90 * (1 - s.utility)); // 1.9: more often from the middle levels up (about 3-4 s at 50)
		return true;
	}

	private boolean canElytra(ServerLevel level, Mannequin self, BotSettings s, double horiz) {
		if (glideCooldown > 0 || s.utility < 0.6F || !self.onGround() || self.isInWater() || horiz > 30) return false;
		if (!BotInventory.has(s.inventory, Items.ELYTRA)) return false;
		boolean hasRockets = Supplies.spare(self, s, Items.FIREWORK_ROCKET, Supplies.Use.COMBAT, 2);
		// without rockets the glide starts from a wind-charge jump (~7 blocks): only from mid range, with charges to spare
		if (!hasRockets && (horiz < 5 || horiz > 18 || !Supplies.spare(self, s, Items.WIND_CHARGE, Supplies.Use.COMBAT, 3))) return false;
		if (BotInventory.count(s.inventory, KitTactics::isDensityMace) == 0 && !isDensityMace(self.getMainHandItem())) return false;
		if (self.getHealth() + self.getAbsorptionAmount() < 14F) return false;
		BlockPos head = self.blockPosition();
		for (int dy = 2; dy <= 8; dy++) if (Nav.solid(level, head.above(dy))) return false; // needs open sky
		return true;
	}

	private boolean startElytra(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double horiz, boolean picked) {
		if (!canElytra(level, self, s, horiz)) return false;
		boolean hasRockets = Supplies.spare(self, s, Items.FIREWORK_ROCKET, Supplies.Use.COMBAT, 2);
		if (!picked && !BotSettings.tech(level.getRandom(), 0.08F + 0.17F * s.utility)) {
			glideCooldown = 20; // not every chance: mix it with pearls and wind charges
			return false;
		}
		BotBrain.stopShield(self);
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(Items.ELYTRA))) return false;
		windGlide = !hasRockets;
		windBoosts = 0;
		if (windGlide) {
			throwWindDown(b, level, self, s);
			b.stats.inc("elytra_wind_takeoff");
		} else {
			self.setJumping(true);
		}
		b.stats.inc("elytra_takeoff");
		glide = 1;
		glideTicks = 0;
		rockets = 0;
		rocket = null;
		return true;
	}

	private void elytraTick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double horiz) {
		glideTicks++;
		PracticeBotHolder h = (PracticeBotHolder) self;
		float yaw = Walker.yawTo(self.position(), t.position());
		double above = self.getY() - t.getY();
		if (glide == 1 && windGlide) {
			// launched by the wind charge: open the elytra at the top of the jump and glide toward them
			if (!self.onGround() && glideTicks >= 3 && self.getDeltaMovement().y < 0.15) {
				h.practicekit$setGliding(true);
				self.setYRot(yaw);
				self.setXRot(10F);
				glide = 2;
			} else if (glideTicks > 30 || (self.onGround() && glideTicks > 4)) {
				endGlide(self, s, false); // the launch failed (blocked, no burst): back to the ground game
			}
			return;
		}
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
		if (glide == 2 && windGlide) {
			// lower than a rocket climb: dive from a shallower angle, and a wind charge burst at the feet lifts it
			// again when it sinks too low before getting over them
			if (above >= 4 && dh <= above * 1.6) {
				glide = 3;
				b.stats.inc("elytra_dive");
			} else {
				self.setYRot(yaw);
				self.setXRot(12F); // a slight dive keeps the glide fast
				if (above < 3 && windBoosts < 2 && BotInventory.remove(s.inventory, Items.WIND_CHARGE, 1) == 1) {
					Vec3 v = self.getDeltaMovement();
					self.setDeltaMovement(v.x, Math.max(v.y, 0) + 1.05, v.z); // the burst's upward push
					Compat.markVelocityChanged(self);
					level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.NEUTRAL, 1F, 1F);
					Compat.swing(self, InteractionHand.MAIN_HAND);
					windBoosts++;
					b.stats.inc("elytra_wind_boost");
				} else if (above < 1.5) {
					endGlide(self, s, false);
				}
				return;
			}
		}
		// 1.18 firework mace re-glide: high up with the rocket still burning, the chestplate goes on for a moment
		// (an arrow or a hit in the air meets armor), then the elytra again - the rocket's boost is still there, so
		// the dive starts at full speed
		if (armorFlash > 0) {
			if (--armorFlash == 0) {
				if (BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(Items.ELYTRA))) {
					((PracticeBotHolder) self).practicekit$setGliding(true);
					glide = 3;
					b.stats.inc("rocket_reglide");
				} else {
					endGlide(self, s, true);
				}
			}
			return;
		}
		if (glide == 2 && !windGlide && !reglided && BotSettings.knows(self, s, "rocket_reglide", 600, false) && rocket != null && !rocket.isRemoved() && above >= 10 && dh < 16
			&& BotInventory.count(s.inventory, st -> st.is(ItemTags.CHEST_ARMOR)) > 0) {
			reglided = true;
			((PracticeBotHolder) self).practicekit$setGliding(false);
			BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(ItemTags.CHEST_ARMOR));
			armorFlash = 3;
			return;
		}
		if (glide == 2) {
			// steep enough above them (about 40 degrees or more): dive
			if (above >= 9 && dh <= above * 1.2) {
				glide = 3;
				b.stats.inc("elytra_dive");
			} else {
				self.setYRot(yaw);
				boolean boosting = rocket != null && !rocket.isRemoved();
				// climb while low, level out once high; 2.0 hover (elytra guides): up high and still far off, the
				// pitch goes up when it sinks and down when it slows, so it holds its height without a rocket
				if (above >= 14 && BotSettings.knows(self, s, "elytra_hover", 500, false)) {
					self.setXRot(self.getDeltaMovement().y < -0.05 ? -22F : 8F);
					if (!hovered) {
						hovered = true;
						b.stats.inc("elytra_hover");
					}
				} else {
					self.setXRot(above < 14 ? -40F : 0F);
				}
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

	/** A wind charge thrown straight down at its own feet: the burst throws it ~7 blocks up. */
	static void throwWindDown(BotBrain b, ServerLevel level, Mannequin self, BotSettings s) {
		ItemStack wc = BotInventory.takeOne(s.inventory, st -> st.is(Items.WIND_CHARGE));
		if (wc.isEmpty()) return;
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
		reglided = false;
		hovered = false;
		armorFlash = 0;
		((PracticeBotHolder) self).practicekit$setGliding(false);
		BotInventory.hold(self, s.inventory, EquipmentSlot.CHEST, st -> st.is(ItemTags.CHEST_ARMOR));
		glide = 0;
		rocket = null;
		glideCooldown = Math.max(100, 260 - Math.round(160 * s.utility));
		if (smash) {
			holdMace(self, s);
			smashed = false;
			swapRoll = null;
			airborne = true;
			airTicks = 0;
		}
	}

	static void holdMace(Mannequin self, BotSettings s) {
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, KitTactics::isDensityMace))
			BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.MACE));
	}

	/** 2.3: a Lunge spear to dash with in the air (in the hand or the backpack), and the bot knows how. */
	static boolean canAirDash(Mannequin self, BotSettings s) {
		return BotSettings.knows(self, s, "air_spear_dash", 380, true) && s.food >= 7
			&& (self.getMainHandItem().is(Items.NETHERITE_SPEAR) && Kits.hasEnch(self.getMainHandItem(), Enchantments.LUNGE)
			|| BotInventory.count(s.inventory, st -> st.is(Items.NETHERITE_SPEAR) && Kits.hasEnch(st, Enchantments.LUNGE)) > 0);
	}

	/** One Lunge jab, toward where the bot faces, flat: the spear comes into the hand for it and goes back after. */
	private static boolean lungeJab(BotBrain b, Mannequin self, BotSettings s, String stat) {
		ItemStack before = self.getMainHandItem();
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.NETHERITE_SPEAR) && Kits.hasEnch(st, Enchantments.LUNGE))) return false;
		PiercingWeapon pw = self.getMainHandItem().get(DataComponents.PIERCING_WEAPON);
		boolean done = false;
		if (pw != null) {
			BotBrain.stopShield(self);
			float op = self.getXRot();
			self.setXRot(0F);
			int lunge = Kits.enchLevel(self.getMainHandItem(), Enchantments.LUNGE);
			pw.attack(self, EquipmentSlot.MAINHAND);
			self.setXRot(op);
			Hunger.exhaust(s, 4F * lunge + 0.1F); // vanilla Lunge: 4 exhaustion a level (+0.1 the stab)
			b.stats.inc(stat);
			done = true;
		}
		final ItemStack was = before;
		if (!was.isEmpty()) BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> ItemStack.isSameItemSameComponents(st, was));
		return done;
	}
}
