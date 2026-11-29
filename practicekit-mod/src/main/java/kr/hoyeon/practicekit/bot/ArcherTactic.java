package kr.hoyeon.practicekit.bot;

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
	private final RodUse rod = new RodUse();

	ArcherTactic(boolean classic) {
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
		float forward = dist < 8 ? -1F : dist > 18 ? 1F : 0F;
		self.zza = forward;
		self.xxa = s.strafe ? strafe : 0F;
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		if (!self.hasLineOfSight(t)) {
			stopDraw(self);
			return true;
		}
		return BowUse.tick(b, level, self, s, lead(t, dist), true, () -> draw++, d -> draw = d);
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
