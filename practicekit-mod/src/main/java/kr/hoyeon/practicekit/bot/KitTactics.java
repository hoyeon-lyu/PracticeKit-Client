package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.phys.Vec3;

/**
 * Kit-specific fighting. Each tactic gets the first say every combat tick; returning true means it
 * controlled the bot this tick and the plain melee routine is skipped. One file per tactic (MaceTactic,
 * CrystalTactic, CartTactic, UhcTactic, ArcherTactic, TridentTactic, CreeperTactic, PlainTactic; BowUse and
 * RodUse are shared by several); this class holds the interface, the kit -> tactic table and shared helpers.
 * Techniques follow community guides for each mode (see README "참고한 기술").
 */
final class KitTactics {
	interface Tactic {
		void reset();

		/** Flying on an elytra right now (the tactic steers the bot; nothing else may take over). */
		default boolean gliding() {
			return false;
		}

		/** In the air on purpose (a mace jump, a glide): no landing clutch. */
		default boolean inAir() {
			return gliding();
		}

		boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist);
	}

	private KitTactics() {
	}

	static Tactic forKit(String kit) {
		return switch (kit) {
			// the elytra dive only runs when the kit carries an elytra; rockets or wind charges decide how it takes off
			case "mace", "elytra_mace", "firework_mace" -> new MaceTactic(false);
			case "elytra" -> new ElytraTactic();
			case "debuff" -> new DebuffTactic();
			case "og_vanilla" -> new ArcherTactic(true);
			case "spear_mace" -> new MaceTactic(true);
			case "crystal" -> new CrystalTactic();
			case "tnt_cart" -> new CartTactic();
			case "uhc" -> new UhcTactic();
			case "bow" -> new ArcherTactic(false);
			case "classic" -> new ArcherTactic(true); // og_vanilla too: bow at range, then the sword
			case "trident" -> new TridentTactic();
			case "creeper" -> new CreeperTactic();
			default -> new PlainTactic();
		};
	}

	static boolean isDensityMace(ItemStack st) {
		return st.is(Items.MACE) && !Kits.hasEnch(st, Enchantments.BREACH);
	}

	static boolean isBreachMace(ItemStack st) {
		return st.is(Items.MACE) && Kits.hasEnch(st, Enchantments.BREACH);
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
		//#if MC >= 1.21.11
		return !RespawnAnchorBlock.canSetSpawn(level, pos);
		//#else
		//$$ return !RespawnAnchorBlock.canSetSpawn(level);
		//#endif
	}

	/** Same blast as vanilla RespawnAnchorBlock.explode (power 5, fire). */
	static void explodeAnchor(ServerLevel level, BlockPos pos) {
		level.removeBlock(pos, false);
		Vec3 boom = Vec3.atCenterOf(pos);
		level.explode(null, level.damageSources().badRespawnPointExplosion(boom), null, boom, 5.0F, true, Level.ExplosionInteraction.BLOCK);
	}





	static boolean isLoyaltyTrident(ItemStack st) {
		return st.is(Items.TRIDENT) && !Kits.hasEnch(st, Enchantments.RIPTIDE);
	}

	static boolean isRiptideTrident(ItemStack st) {
		return st.is(Items.TRIDENT) && Kits.hasEnch(st, Enchantments.RIPTIDE);
	}


	static float clampYaw(float v) {
		return Mth.wrapDegrees(v);
	}
}
