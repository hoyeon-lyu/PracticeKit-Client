package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/** Shared bow handling: hold the bow, draw for a level-dependent time, release an arrow at a point. */
final class BowUse {
	static boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, boolean release,
						java.util.function.IntSupplier drawCounter, java.util.function.IntConsumer setDraw) {
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.BOW))) return false;
		BotBrain.stopShield(self);
		b.lookAt(self, s, at, 0F, 0F);
		if (!self.isUsingItem()) self.startUsingItem(InteractionHand.MAIN_HAND);
		int drawn = drawCounter.getAsInt();
		int need = 20 - Math.round(6 * s.utility);
		if (drawn < need || !release) return true;
		// 1.9 jump shot (UHC guides): jump with the bow drawn and let go at the top of the jump
		if (BotSettings.knows(self, s, "jump_shot", 420, true)) {
			if (self.onGround() && drawn == need && self.getRandom().nextFloat() < 0.25F + 0.4F * s.utility) {
				self.setJumping(true);
				b.stats.inc("jump_shot");
				return true;
			}
			if (!self.onGround() && self.getDeltaMovement().y > 0.05 && drawn < need + 12) return true;
		}
		return release(b, level, self, s, at, drawn, setDraw);
	}

	static boolean release(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at, int drawn,
						   java.util.function.IntConsumer setDraw) {
		self.stopUsingItem();
		setDraw.accept(0);
		ItemStack bow = self.getMainHandItem();
		if (!bow.is(Items.BOW)) return false;
		ItemStack arrow = takeArrow(s, bow);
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
		noteShot(b, level, s);
		return true;
	}

	/** 2.2: a player shoots a few and then does something else (closes in, heals, moves) - not shot after shot. */
	static void noteShot(BotBrain b, ServerLevel level, BotSettings s) {
		long now = level.getGameTime();
		if (now - b.lastBowShot > 100) b.bowVolley = 0;
		b.lastBowShot = now;
		boolean bowKit = "bow".equals(s.style);
		int volley = bowKit ? 2 + level.getRandom().nextInt(3) : 1 + level.getRandom().nextInt(2);
		if (++b.bowVolley >= volley) {
			b.bowVolley = 0;
			b.bowRestUntil = now + (bowKit ? 25 + level.getRandom().nextInt(25) : 70 + level.getRandom().nextInt(70));
			b.stats.inc("bow_rest");
		}
	}

	/** Between volleys: no new draw (a draw already going is finished). */
	static boolean resting(BotBrain b, ServerLevel level, int draw) {
		return draw == 0 && level.getGameTime() < b.bowRestUntil;
	}

	/**
	 * The arrow for a bow shot, taken out of the backpack like a player's. Infinity: a plain arrow is shot without
	 * using it up (vanilla rule, so a 1-arrow Infinity kit keeps firing); tipped and spectral arrows are always used
	 * up. Without Infinity the hurting ones go first (harming, then slowness/poison), then plain arrows.
	 */
	static ItemStack takeArrow(BotSettings s, ItemStack bow) {
		boolean infinity = Kits.hasEnch(bow, net.minecraft.world.item.enchantment.Enchantments.INFINITY);
		if (infinity && BotInventory.has(s.inventory, Items.ARROW)) return new ItemStack(Items.ARROW);
		ItemStack tipped = BotInventory.takeOne(s.inventory, st -> st.is(Items.TIPPED_ARROW) && Kits.harmful(st));
		if (!tipped.isEmpty()) return tipped;
		return BotInventory.takeOne(s.inventory, BotInventory::isArrow);
	}

	/** The arrow for loading a crossbow (never free, even plain): harming bolts first, then any arrow. */
	static ItemStack takeArrowForCrossbow(BotSettings s) {
		ItemStack tipped = BotInventory.takeOne(s.inventory, st -> st.is(Items.TIPPED_ARROW) && Kits.harmful(st));
		if (!tipped.isEmpty()) return tipped;
		return BotInventory.takeOne(s.inventory, BotInventory::isArrow);
	}
}
