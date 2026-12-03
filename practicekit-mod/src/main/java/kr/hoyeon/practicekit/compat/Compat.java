package kr.hoyeon.practicekit.compat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * The few game calls that differ between Minecraft versions. This is the 26.2 version; the 26.3 build replaces this
 * one file (versions/26.3/Compat.java) and compiles the rest of the mod unchanged.
 */
public final class Compat {
	private Compat() {
	}

	/** Arm swing animation, sent to watching players. */
	public static void swing(LivingEntity e, InteractionHand hand) {
		e.swing(hand);
	}

	/** Makes the server send this entity's new velocity to clients right away (after knockback we apply). */
	public static void markVelocityChanged(Entity e) {
		e.hurtMarked = true;
	}

	/** A chorus-fruit style teleport to (about) this spot; false when there is nowhere safe to stand. */
	public static boolean randomTeleport(LivingEntity e, double x, double y, double z) {
		return e.randomTeleport(x, y, z, true);
	}
}
