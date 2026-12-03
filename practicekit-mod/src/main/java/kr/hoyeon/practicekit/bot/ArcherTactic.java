package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Bow: keep 8-18 blocks away, strafe side to side (A-D) between shots so return fire misses, shoot with
 * lead, and back-pedal when rushed; inside 3.5 blocks fight with the sword.
 * Classic (Hypixel Classic Duels style): melee first, the fishing rod to hook the target and pull it in /
 * break its sprint (1.9+ rod mechanics), and the few arrows for chip damage at range.
 */
final class ArcherTactic implements Tactic {
	private final boolean classic;
	private int draw;
	private int strafeTimer;
	private float strafe = 1F;
	private int dodgeCooldown, hold;
	private float lastLat;
	private final RodUse rod = new RodUse();

	ArcherTactic(boolean classic) {
		this.classic = classic;
	}

	public void reset() {
		draw = 0;
		rod.reset();
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		boolean hasBow = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).getCount() > 0;
		boolean arrows = BotInventory.hasArrows(s.inventory);

		if (classic) {
			if (rod.tick(b, level, self, s, t, dist)) return true;
			if (hasBow && arrows && dist > 12 && dist < 30 && self.hasLineOfSight(t) && !BowUse.resting(b, level, draw)) {
				return BowUse.tick(b, level, self, s, lead(t, dist), true, () -> draw++, d -> draw = d);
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
		// bow guide: dodge an active shot - their bow is fully drawn and aimed at us, so change direction now
		// (and keep moving afterwards: stopping after a dodge is what gets shot)
		if (dodgeCooldown > 0) dodgeCooldown--;
		if (BotSettings.knows(self, s, "bow_dodge", 340, true) && dodgeCooldown <= 0 && t.isUsingItem() && t.getUseItem().is(Items.BOW) && t.getTicksUsingItem() >= 16
			&& self.hasLineOfSight(t) && BotSettings.tech(level.getRandom(), 0.25F + 0.5F * s.utility)) {
			strafe = -strafe;
			strafeTimer = 8 + level.getRandom().nextInt(7);
			dodgeCooldown = 12;
			b.stats.inc("bow_dodge");
		}
		float forward = dist < 8 ? -1F : dist > 18 ? 1F : 0F;
		self.zza = forward;
		self.xxa = s.strafe ? strafe : 0F;
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		if (!self.hasLineOfSight(t) || BowUse.resting(b, level, draw)) {
			stopDraw(self);
			return true; // (between volleys: keep strafing, no draw)
		}
		// shot bait (bow guide): hold a full draw a moment; when they dodge one way, shoot where they're going
		int need = 20 - Math.round(6 * s.utility);
		Vec3 side = new Vec3(-to.z, 0, to.x).normalize();
		float lat = (float) t.getKnownMovement().dot(side);
		boolean flipped = Math.signum(lat) != Math.signum(lastLat) && Math.abs(lat) > 0.05F;
		lastLat = lat;
		if (draw == need && BotSettings.knows(self, s, "bow_hold", 580, false) && hold == 0 && level.getRandom().nextFloat() < 0.35F) hold = 14;
		if (hold > 0 && draw >= need) {
			if (--hold > 0 && !flipped) return BowUse.tick(b, level, self, s, lead(t, dist), false, () -> draw++, d -> draw = d);
			if (flipped) b.stats.inc("bow_bait");
			hold = 0;
		}
		return BowUse.tick(b, level, self, s, lead(t, dist), true, () -> draw++, d -> draw = d);
	}

	private static Vec3 lead(LivingEntity t, double dist) {
		return t.position().add(t.getDeltaMovement().scale(dist / 2.6)).add(0, t.getBbHeight() * 0.55, 0);
	}

	private void stopDraw(Mannequin self) {
		if (draw > 0) {
			draw = 0;
			self.stopUsingItem();
		}
	}
}
