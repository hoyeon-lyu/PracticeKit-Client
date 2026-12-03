package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Fishing rod (1.9+ behaviour): the hook lands after a flight time, stops the target's sprint, and reeling
 * pulls it 10% of the way toward the bot (FishingHook#pullEntity) — used to interrupt combos and pull in.
 */
final class RodUse {
	private int cooldown, flight = -1, reel = -1;
	private double lastDist = -1;

	void reset() {
		flight = -1;
		reel = -1;
	}

	boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (cooldown > 0) cooldown--;
		if (flight >= 0) {
			if (--flight < 0 && self.hasLineOfSight(t) && level.getRandom().nextFloat() < Math.min(0.85F, s.hitChance * 0.85F)) {
				level.playSound(null, t.getX(), t.getY(), t.getZ(), SoundEvents.FISHING_BOBBER_SPLASH, SoundSource.NEUTRAL, 0.4F, 1.5F);
				t.setSprinting(false);
				b.stats.inc("rod_hook");
				reel = 4 + level.getRandom().nextInt(4);
			}
			b.aim(self, s, t);
			return true;
		}
		if (reel >= 0 && --reel < 0) {
			Vec3 pull = self.position().subtract(t.position()).scale(0.1);
			t.push(pull.x, pull.y, pull.z);
			Compat.markVelocityChanged(t);
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.NEUTRAL, 1F, 0.8F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
		}
		boolean hasRod = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.FISHING_ROD)).getCount() > 0;
		// rod an opponent who is running in (to break the sprint before the trade) - not every second
		// player velocity is client-side, so measure closing speed from the distance change
		double closing = lastDist > 0 ? lastDist - dist : 0;
		lastDist = dist;
		if (hasRod && cooldown <= 0 && dist > 3.2 && dist < 8 && closing > 0.08 && self.hasLineOfSight(t) && s.utility >= 0.3F
			&& level.getRandom().nextFloat() < 0.1F + 0.2F * s.utility) {
			BotInventory.hold(self, s.inventory, EquipmentSlot.MAINHAND, st -> st.is(Items.FISHING_ROD));
			BotBrain.stopShield(self);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			level.playSound(null, self.getX(), self.getY(), self.getZ(), SoundEvents.FISHING_BOBBER_THROW, SoundSource.NEUTRAL, 0.5F, 0.4F);
			flight = (int) Math.ceil(dist / 1.4);
			b.stats.inc("rod_cast");
			cooldown = 60 - Math.round(20 * s.utility);
			return true;
		}
		if (self.getMainHandItem().is(Items.FISHING_ROD)) b.holdWeapon(self, s);
		return false;
	}
}
