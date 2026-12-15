package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Crossbows (1.15): a loaded crossbow is fired at the target the way a player fires it (the bolts leave, the
 * crossbow is empty again), and an empty one is loaded by holding use for its charge time (Quick Charge makes that
 * shorter) and taking one arrow out of the backpack - with Multishot one arrow makes three bolts, as in vanilla.
 * Kits that carry them: Axe, UHC, Vanilla (slow falling bolts), Creeper, Elytra (harming bolts), Debuff.
 */
final class CrossbowUse {
	private int charging;

	void reset() {
		charging = 0;
	}

	boolean charging() {
		return charging > 0;
	}

	static boolean isLoaded(ItemStack st) {
		return st.is(Items.CROSSBOW) && CrossbowItem.isCharged(st);
	}

	static boolean isEmptyCrossbow(ItemStack st) {
		return st.is(Items.CROSSBOW) && !CrossbowItem.isCharged(st);
	}

	static boolean hasLoaded(Mannequin self, BotSettings s) {
		return !BotBrain.findInHandsOrInv(self, s, CrossbowUse::isLoaded).isEmpty();
	}

	/**
	 * Fires a loaded crossbow at the target when it is between {@code min} and {@code max} blocks away and in sight.
	 * One tick: hold it, aim with lead, shoot, and take the weapon back.
	 */
	boolean fire(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist, double min, double max) {
		if (charging > 0 || dist < min || dist > max || b.actionCooldown > 0 || self.isUsingItem()) return false;
		if (!hasLoaded(self, s) || !BotBrain.canSeeTarget(self, t) || BowUse.resting(b, level, 0)) return false;
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, CrossbowUse::isLoaded)) return false;
		BotBrain.stopShield(self);
		ItemStack crossbow = self.getMainHandItem();
		ChargedProjectiles bolts = crossbow.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
		float speed = bolts.contains(Items.FIREWORK_ROCKET) ? 1.6F : 3.15F;
		Vec3 at = t.position().add(t.getDeltaMovement().scale(dist / (speed * 0.9))).add(0, t.getBbHeight() * 0.55, 0);
		float yaw = Walker.yawTo(self.position(), at);
		Float pitch = BotBrain.solvePitch(self.getEyePosition(), at, yaw, speed, 0.05, 0.99);
		if (pitch == null) return false;
		float oy = self.getYRot(), op = self.getXRot();
		self.setYRot(yaw);
		self.setYHeadRot(yaw);
		self.setXRot(pitch);
		((CrossbowItem) Items.CROSSBOW).performShooting(level, self, InteractionHand.MAIN_HAND, crossbow, speed,
			0.5F + 5F * (1F - s.utility), null);
		self.setYRot(oy);
		self.setXRot(op);
		b.lookAt(self, s, at, 0F, 0F);
		b.actionCooldown = Math.max(b.actionCooldown, 4);
		b.stats.inc("crossbow_shot");
		BowUse.noteShot(b, level, s);
		b.holdWeapon(self, s);
		return true;
	}

	/** Fires a loaded crossbow at a point (2.0: the cart through a fire). True when it went off. */
	static boolean fireAt(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Vec3 at) {
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, CrossbowUse::isLoaded)) return false;
		BotBrain.stopShield(self);
		ItemStack crossbow = self.getMainHandItem();
		ChargedProjectiles bolts = crossbow.getOrDefault(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.EMPTY);
		float speed = bolts.contains(Items.FIREWORK_ROCKET) ? 1.6F : 3.15F;
		float yaw = Walker.yawTo(self.position(), at);
		Float pitch = BotBrain.solvePitch(self.getEyePosition(), at, yaw, speed, 0.05, 0.99);
		if (pitch == null) return false;
		float oy = self.getYRot(), op = self.getXRot();
		self.setYRot(yaw);
		self.setYHeadRot(yaw);
		self.setXRot(pitch);
		((CrossbowItem) Items.CROSSBOW).performShooting(level, self, InteractionHand.MAIN_HAND, crossbow, speed, 0.3F + 2F * (1F - s.utility), null);
		self.setYRot(oy);
		self.setXRot(op);
		b.lookAt(self, s, at, 0F, 0F);
		b.stats.inc("crossbow_shot");
		return true;
	}

	/**
	 * Loads an empty crossbow when there is time for it (the target is not on top of it). Returns true while it is
	 * charging (the brain lets it walk slowly meanwhile).
	 */
	boolean reload(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (charging > 0) {
			ItemStack held = self.getMainHandItem();
			// interrupted: the enemy closed in, or something else took the hand
			if (!isEmptyCrossbow(held) || !self.isUsingItem() || dist < 4.0) {
				charging = 0;
				if (self.isUsingItem() && self.getUseItem().is(Items.CROSSBOW)) self.stopUsingItem();
				return false;
			}
			charging++;
			self.zza = dist < 9 ? -0.5F : 0.2F;
			b.aim(self, s, t);
			if (charging < CrossbowItem.getChargeDuration(held, self)) return true;
			ItemStack arrow = BowUse.takeArrowForCrossbow(s);
			self.stopUsingItem();
			charging = 0;
			if (arrow.isEmpty()) return false;
			int copies = Kits.enchLevel(held, Enchantments.MULTISHOT) > 0 ? 3 : 1;
			List<ItemStack> ammo = new ArrayList<>();
			for (int i = 0; i < copies; i++) {
				ItemStack one = arrow.copyWithCount(1);
				if (i > 0) one.set(DataComponents.INTANGIBLE_PROJECTILE, Unit.INSTANCE);
				ammo.add(one);
			}
			//#if MC >= 26.1
			held.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(ammo));
			//#else
			//$$ held.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(ammo));
			//#endif
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.CROSSBOW_LOADING_END.value(), SoundSource.NEUTRAL, 1F,
				1F / (level.getRandom().nextFloat() * 0.5F + 1F) + 0.2F);
			b.stats.inc("crossbow_load");
			b.holdWeapon(self, s);
			return true;
		}
		if (dist < 9 || self.isUsingItem() || b.actionCooldown > 0 || hasLoaded(self, s) || !BotInventory.hasArrows(s.inventory)) return false;
		if (self.getHealth() < 8F) return false; // healing comes first
		if (BotBrain.findInHandsOrInv(self, s, CrossbowUse::isEmptyCrossbow).isEmpty()) return false;
		if (!BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, CrossbowUse::isEmptyCrossbow)) return false;
		BotBrain.stopShield(self);
		self.startUsingItem(InteractionHand.MAIN_HAND);
		charging = 1;
		return true;
	}
}
