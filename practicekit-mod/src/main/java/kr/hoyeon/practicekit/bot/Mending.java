package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.mixin.ExperienceOrbAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantedItemInUse;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.Optional;

/**
 * Durability like a player's (1.10): armor wears when hit (MannequinMixin#hurtArmor), weapons when they hit, shields
 * when they block, tools when they dig. Mending gear is fixed the way players do it: bottles o' enchanting thrown at
 * the feet, and the experience orbs that touch the bot repair a random damaged Mending item (vanilla's rule: 2
 * durability per experience point, the rest goes to the next item). Mannequins don't pull orbs in like players, so
 * only orbs that actually reach it count - an enemy standing close can steal them.
 */
final class Mending {
	/** Starts topping up when a Mending piece it wears or holds is down to this share of its durability... */
	static final float START = 0.45F;
	/** ...and keeps throwing until every one is back to this. */
	static final float DONE = 0.95F;

	private boolean active;
	private int throwTimer;

	void reset() {
		active = false;
		throwTimer = 0;
	}

	boolean active() {
		return active;
	}

	/** The orbs touching the bot repair its Mending gear (every tick, fighting or not). */
	void absorb(ServerLevel level, Mannequin self, BotStats stats) {
		for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, self.getBoundingBox().inflate(0.5), o -> o.isAlive())) {
			int count = ((ExperienceOrbAccessor) orb).practicekit$getCount();
			int xp = orb.getValue();
			int used = 0;
			for (int i = 0; i < Math.max(1, count); i++) used += xp - repair(level, self, xp);
			orb.discard();
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.NEUTRAL, 0.1F,
				0.5F * ((level.getRandom().nextFloat() - level.getRandom().nextFloat()) * 0.7F + 1.8F));
			if (used > 0) stats.add("xp_mended", used);
		}
	}

	/** Vanilla's ExperienceOrb#repairPlayerItems for the bot. Returns the experience left over. */
	static int repair(ServerLevel level, Mannequin self, int xp) {
		while (xp > 0) {
			Optional<EnchantedItemInUse> item = EnchantmentHelper.getRandomItemWith(EnchantmentEffectComponents.REPAIR_WITH_XP, self, ItemStack::isDamaged);
			if (item.isEmpty()) return xp;
			ItemStack st = item.get().itemStack();
			int canRepair = EnchantmentHelper.modifyDurabilityToRepairFromXp(level, st, xp);
			int fix = Math.min(canRepair, st.getDamageValue());
			st.setDamageValue(st.getDamageValue() - fix);
			if (fix <= 0 || canRepair <= 0) return 0;
			xp = xp - fix * xp / canRepair;
		}
		return 0;
	}

	/** The lowest durability share among the Mending pieces it wears or holds (1 = none damaged or none at all). */
	static float worst(Mannequin self) {
		float worst = 1F;
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			ItemStack st = self.getItemBySlot(slot);
			if (st.isEmpty() || !st.isDamageableItem() || !EnchantmentHelper.has(st, EnchantmentEffectComponents.REPAIR_WITH_XP)) continue;
			worst = Math.min(worst, 1F - st.getDamageValue() / (float) st.getMaxDamage());
		}
		return worst;
	}

	/**
	 * Throws bottles at its feet while some Mending piece is worn down (and it is safe, which BotBrain decides).
	 * Returns true while it is busy with it.
	 */
	boolean tick(ServerLevel level, Mannequin self, BotSettings s, BotStats stats, boolean safe) {
		if (!BotInventory.has(s.inventory, Items.EXPERIENCE_BOTTLE)) {
			active = false;
			return false;
		}
		float worst = worst(self);
		if (!active && worst > START) return false;
		if (worst >= DONE || !safe) {
			active = false;
			return false;
		}
		if (!active) stats.inc("mend_start");
		active = true;
		self.setXRot(Math.min(90F, self.getXRot() + 30F)); // looks at its feet
		if (--throwTimer > 0) return true;
		throwTimer = Math.max(2, s.actionDelay);
		ItemStack bottle = BotInventory.takeOne(s.inventory, st -> st.is(Items.EXPERIENCE_BOTTLE));
		if (bottle.isEmpty()) return false;
		float pitch = self.getXRot();
		self.setXRot(90F);
		Projectile.spawnProjectileFromRotation(ThrownExperienceBottle::new, level, bottle, self, -20F, 0.7F, 1.0F);
		self.setXRot(pitch);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.EXPERIENCE_BOTTLE_THROW, SoundSource.NEUTRAL, 0.5F,
			0.4F / (level.getRandom().nextFloat() * 0.4F + 0.8F));
		stats.inc("xp_bottle");
		return true;
	}
}
