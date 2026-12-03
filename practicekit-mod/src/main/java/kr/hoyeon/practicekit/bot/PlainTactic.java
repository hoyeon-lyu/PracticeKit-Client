package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/** Sword, axe, pot and armor kits: plain melee (pots and pearls are handled by the brain). */
final class PlainTactic implements Tactic {
	public void reset() {
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		return false;
	}
}
