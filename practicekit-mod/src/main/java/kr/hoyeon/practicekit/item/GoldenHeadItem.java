package kr.hoyeon.practicekit.item;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Golden Head (황금 머리), the UHC healing item: right-click to eat it at once, even on a full hunger bar.
 * Effects follow the MCTiers-compliant UHC golden head plugins: Regeneration III for 5 s and Absorption II for
 * 2 min, then a 10 s cooldown. Bots use {@link #applyTo} directly.
 */
public class GoldenHeadItem extends Item {
	public static final int COOLDOWN_TICKS = 200;

	public GoldenHeadItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		if (player.getCooldowns().isOnCooldown(stack)) return InteractionResult.FAIL;
		if (!level.isClientSide()) {
			applyTo(player);
			player.getCooldowns().addCooldown(stack, COOLDOWN_TICKS);
			stack.consume(1, player);
		}
		return InteractionResult.SUCCESS;
	}

	/** The golden head's effects and sound, for players and bots alike. */
	public static void applyTo(LivingEntity e) {
		e.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 100, 2));
		e.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 2400, 1));
		e.level().playSound(null, e.getX(), e.getY(), e.getZ(), SoundEvents.PLAYER_BURP, SoundSource.PLAYERS, 0.6F, 1.0F);
	}
}
