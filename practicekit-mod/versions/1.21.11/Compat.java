package kr.hoyeon.practicekit.compat;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Minecraft 1.21.11 compatibility calls. */
public final class Compat {
	private Compat() {
	}

	public static void swing(LivingEntity e, InteractionHand hand) {
		e.swing(hand);
	}

	public static void markVelocityChanged(Entity e) {
		e.hurtMarked = true;
	}

	public static boolean randomTeleport(LivingEntity e, double x, double y, double z) {
		return e.randomTeleport(x, y, z, true);
	}
}
