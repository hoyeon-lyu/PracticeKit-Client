package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * MCPVP Elytra (1.15): the elytra is the only armor, so the fight is about range and flying. Loaded harming
 * crossbows and the Flame Infinity bow at range (the brain fires and reloads the crossbows), the sword up close,
 * and rockets to fly: far away (or with the target high up) it takes off, rockets toward a point above the target,
 * then dives onto it and closes the wings just before the hit.
 */
final class ElytraTactic implements Tactic {
	private int glide; // 0 on foot, 1 taking off, 2 flying over, 3 diving
	private int glideTicks, glideCooldown = 40, rockets, draw;
	private net.minecraft.world.entity.projectile.FireworkRocketEntity rocket;

	public void reset() {
		glide = 0; // the brain closes the wings
		rocket = null;
		draw = 0;
	}

	@Override
	public boolean gliding() {
		return glide > 0;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (glideCooldown > 0) glideCooldown--;
		if (glide > 0) {
			flyTick(b, level, self, s, t);
			return true;
		}
		double horiz = Math.hypot(t.getX() - self.getX(), t.getZ() - self.getZ());
		double above = t.getY() - self.getY();
		if (takeOff(b, level, self, s, horiz, above)) return true;

		// the bow (Infinity: the one plain arrow never runs out) between crossbow shots
		boolean bow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
		if (bow && BotInventory.hasArrows(s.inventory) && dist > 9 && dist < 34 && BotBrain.canSeeTarget(self, t)
			&& !CrossbowUse.hasLoaded(self, s) && !BowUse.resting(b, level, draw)) {
			Vec3 lead = t.position().add(t.getDeltaMovement().scale(dist / 2.8)).add(0, t.getBbHeight() * 0.55, 0);
			self.zza = dist < 14 ? -0.4F : 0.3F;
			return BowUse.tick(b, level, self, s, lead, true, () -> draw++, d -> draw = d);
		}
		if (draw > 0) {
			draw = 0;
			self.stopUsingItem();
		}
		if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
		return false; // the sword
	}

	private boolean takeOff(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, double horiz, double above) {
		if (glideCooldown > 0 || !self.onGround() || self.isInWater() || s.utility < 0.35F) return false;
		// 1.16: a flight takes 2-4 rockets; not when they are running out (Supplies)
		if (!self.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) || !Supplies.spare(self, s, Items.FIREWORK_ROCKET, Supplies.Use.COMBAT, 3)) return false;
		// far away, or they are up somewhere the bot can't walk to quickly
		if (!(horiz > 18 && horiz < 70 || above > 6 && horiz < 30)) return false;
		if (self.getHealth() + self.getAbsorptionAmount() < 10F) return false;
		BlockPos head = self.blockPosition();
		for (int dy = 2; dy <= 6; dy++) if (Nav.solid(level, head.above(dy))) return false; // needs open sky
		if (!BotSettings.tech(level.getRandom(), 0.15F + 0.35F * s.utility)) {
			glideCooldown = 20;
			return false;
		}
		BotBrain.stopShield(self);
		if (self.isUsingItem()) self.stopUsingItem();
		b.holdWeapon(self, s);
		self.setJumping(true);
		glide = 1;
		glideTicks = 0;
		rockets = 0;
		rocket = null;
		b.stats.inc("elytra_takeoff");
		return true;
	}

	private void flyTick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		glideTicks++;
		PracticeBotHolder h = (PracticeBotHolder) self;
		float yaw = Walker.yawTo(self.position(), t.position());
		if (glide == 1) {
			// off the ground: open the wings and light the first rocket, climbing toward them
			if (!self.onGround() && glideTicks >= 2) {
				h.practicekit$setGliding(true);
				self.setYRot(yaw);
				self.setXRot(-45F);
				fireRocket(level, self, s);
				glide = 2;
			} else if (glideTicks > 8) {
				land(self);
			}
			return;
		}
		if (self.onGround() || self.isInWater() || self.horizontalCollision || glideTicks > 240) {
			land(self);
			return;
		}
		if (!self.isFallFlying()) h.practicekit$setGliding(true);
		Vec3 eye = t.getEyePosition();
		Vec3 me = self.getEyePosition();
		double dh = Math.sqrt(Mth.square(eye.x - me.x) + Mth.square(eye.z - me.z));
		double over = self.getY() - t.getY();
		boolean boosting = rocket != null && !rocket.isRemoved();
		if (glide == 2) {
			if (over >= 3 && dh <= Math.max(5, over * 1.4)) {
				glide = 3;
				b.stats.inc("elytra_dive");
			} else {
				self.setYRot(yaw);
				// stay a few blocks above them on the way over: climb when low, glide flat when high enough
				self.setXRot(over < 5 ? -30F : over > 12 ? 15F : 0F);
				double speed = self.getDeltaMovement().length();
				if (!boosting && rockets < 4 && (speed < 0.9 || over < 3) && BotInventory.has(s.inventory, Items.FIREWORK_ROCKET)) {
					fireRocket(level, self, s);
				}
				if (!boosting && rockets >= 4 && over < 2) land(self);
				return;
			}
		}
		// dive: straight at them; the wings close right before the hit (a sword hit needs the ground game)
		b.holdWeapon(self, s);
		self.setYRot(yaw);
		self.setXRot((float) Math.toDegrees(Math.atan2(me.y - eye.y, Math.max(0.1, dh))));
		double reach = BotBrain.reachTo(self, t);
		if (reach <= s.reach + 1.0) {
			land(self);
			if (BotBrain.canSeeTarget(self, t) && b.ticksSinceAttack >= BotBrain.cooldownTicks(self)) {
				b.melee(level, self, s, t, self.distanceTo(t), false);
				b.stats.inc("elytra_dive_hit");
			}
		} else if (over < 0.5 && dh > 3) {
			glide = 2; // came in too low: back over them
		}
	}

	private void land(Mannequin self) {
		((PracticeBotHolder) self).practicekit$setGliding(false);
		glide = 0;
		rocket = null;
		glideCooldown = 120;
	}

	private void fireRocket(ServerLevel level, Mannequin self, BotSettings s) {
		ItemStack one = BotInventory.takeOne(s.inventory, st -> st.is(Items.FIREWORK_ROCKET));
		if (one.isEmpty()) return;
		rocket = new net.minecraft.world.entity.projectile.FireworkRocketEntity(level, one, self);
		level.addFreshEntity(rocket);
		Compat.swing(self, InteractionHand.OFF_HAND);
		rockets++;
	}
}
