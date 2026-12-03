package kr.hoyeon.practicekit.compat;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.SwingAnimation;

/**
 * The few game calls that differ between Minecraft versions. This is the 26.3 version (copied over the 26.2 one by
 * the 26.3 build): 26.3 takes the swing animation from the held item's attack_animation component and renamed the
 * entity velocity-sync flag to needsSync.
 */
public final class Compat {
	private Compat() {
	}

	/** Arm swing animation, sent to watching players. */
	public static void swing(LivingEntity e, InteractionHand hand) {
		e.swing(hand, e.getItemInHand(hand).getOrDefault(DataComponents.ATTACK_ANIMATION, SwingAnimation.DEFAULT), false);
	}

	/** Makes the server send this entity's new velocity to clients right away (after knockback we apply). */
	public static void markVelocityChanged(Entity e) {
		e.needsSync = true;
	}

	/** A chorus-fruit style teleport to (about) this spot; false when there is nowhere safe to stand. */
	public static boolean randomTeleport(LivingEntity e, double x, double y, double z) {
		return e.randomTeleport(x, y, z, true, net.minecraft.tags.BlockTags.CONSUMABLE_DOES_NOT_TELEPORT_TO);
	}
}
