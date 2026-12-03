package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.bot.nav.Walker;
import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * MCPVP Debuff (1.15): weak gear, strong potions. Splash Slowness IV and Poison II go on the target first (a slowed,
 * poisoned enemy can't chase or out-trade), Harming II after that or whenever it is already debuffed; each potion
 * is thrown from out of its own splash (3.5+ blocks) and used up like a player's. Healing, Regeneration and
 * Swiftness are drunk (the brain does that), the wooden sword and the crossbow do the rest.
 */
final class DebuffTactic implements Tactic {
	private int throwCooldown;

	public void reset() {
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (throwCooldown > 0) {
			throwCooldown--;
			return false;
		}
		if (dist < 3.5 || dist > 6.5 || b.actionCooldown > 0 || self.isUsingItem() || !BotBrain.canSeeTarget(self, t)) return false;
		Holder<MobEffect> want = !t.hasEffect(MobEffects.SLOWNESS) ? MobEffects.SLOWNESS
			: !t.hasEffect(MobEffects.POISON) ? MobEffects.POISON : MobEffects.INSTANT_DAMAGE;
		if (!has(s, want)) want = has(s, MobEffects.INSTANT_DAMAGE) ? MobEffects.INSTANT_DAMAGE
			: has(s, MobEffects.SLOWNESS) && !t.hasEffect(MobEffects.SLOWNESS) ? MobEffects.SLOWNESS
			: has(s, MobEffects.POISON) && !t.hasEffect(MobEffects.POISON) ? MobEffects.POISON : null;
		if (want == null) return false;
		// a lower level waits for an opening more often (it doesn't spam them)
		if (!BotSettings.tech(level.getRandom(), 0.12F + 0.4F * s.utility)) {
			throwCooldown = 10;
			return false;
		}
		// splash potions fly slowly (0.5 blocks/tick): aim where they will be, at their feet
		Vec3 at = t.position().add(t.getDeltaMovement().scale(dist / 0.45));
		float yaw = Walker.yawTo(self.position(), at);
		Float pitch = BotBrain.solvePitch(self.getEyePosition().add(0, -0.1, 0), at, yaw, 0.5F, 0.05, 0.99);
		if (pitch == null) return false;
		Holder<MobEffect> effect = want;
		ItemStack potion = BotInventory.takeOne(s.inventory, st -> st.is(Items.SPLASH_POTION) && contains(st, effect));
		if (potion.isEmpty()) return false;
		BotBrain.stopShield(self);
		float oy = self.getYRot(), op = self.getXRot();
		self.setYRot(yaw);
		self.setXRot(pitch + 20F); // the throw adds -20 degrees (vanilla splash potion)
		Projectile.spawnProjectileFromRotation(ThrownSplashPotion::new, level, potion, self, -20F, 0.5F, 0.5F + 2F * (1F - s.utility));
		self.setYRot(oy);
		self.setXRot(op);
		b.lookAt(self, s, at, 0F, 0F);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.SPLASH_POTION_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
		b.actionCooldown = Math.max(b.actionCooldown, Math.max(4, s.actionDelay));
		throwCooldown = 20 + Math.round(20 * (1F - s.utility));
		b.stats.inc(effect == MobEffects.INSTANT_DAMAGE ? "debuff_harming" : effect == MobEffects.POISON ? "debuff_poison" : "debuff_slowness");
		return true;
	}

	private static boolean has(BotSettings s, Holder<MobEffect> effect) {
		return BotInventory.count(s.inventory, st -> st.is(Items.SPLASH_POTION) && contains(st, effect)) > 0;
	}

	private static boolean contains(ItemStack st, Holder<MobEffect> effect) {
		for (var inst : st.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
			if (inst.getEffect().equals(effect)) return true;
		}
		return false;
	}
}
