package kr.hoyeon.practicekit.bot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * The bot's food bar (1.10): mannequins have none, so this is the player's FoodData rule for rule. Sprinting,
 * jumping, swimming, attacking and taking damage cost exhaustion; every 4 exhaustion eats a point of saturation,
 * then a point of food. A full bar heals like a player's (fast while saturated at 20 food, slow from 18), an empty
 * one starves. At 6 food or less it can't sprint. Eating adds the food's nutrition and saturation (steak 8 / 12.8,
 * golden apple 4 / 9.6).
 */
final class Hunger {
	private Vec3 lastPos;
	private boolean wasOnGround = true;
	private int lastHurtTime;
	private int timer;

	void reset() {
		lastPos = null;
		timer = 0;
	}

	static void fill(BotSettings s) {
		s.spareTools = 0; // a fresh kit (Kits.apply) - its spare tools can be taken out again
		s.food = 20;
		s.saturation = 5F;
		s.exhaustion = 0F;
	}

	static void exhaust(BotSettings s, float amount) {
		s.exhaustion = Math.min(40F, s.exhaustion + amount);
	}

	/** After a bite: the food's nutrition and saturation, like a player's. */
	static void eat(BotSettings s, Item food) {
		FoodProperties f = new ItemStack(food).get(DataComponents.FOOD);
		if (f == null) return;
		s.food = Math.min(20, s.food + f.nutrition());
		s.saturation = Math.min(s.food, s.saturation + f.saturation());
	}

	static boolean canSprint(BotSettings s) {
		return s.food > 6;
	}

	void tick(ServerLevel level, Mannequin self, BotSettings s, BotStats stats) {
		Vec3 pos = self.position();
		if (lastPos != null && !self.isPassenger()) {
			double dx = pos.x - lastPos.x, dy = pos.y - lastPos.y, dz = pos.z - lastPos.z;
			double h = Math.sqrt(dx * dx + dz * dz);
			if (h < 2.0) { // not a teleport
				if (self.isInWater() && self.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)) exhaust(s, 0.01F * (float) Math.sqrt(h * h + dy * dy));
				else if (self.isInWater()) exhaust(s, 0.01F * (float) h);
				else if (self.onGround() && self.isSprinting()) exhaust(s, 0.1F * (float) h);
			}
		}
		// a jump: off the ground going up
		if (wasOnGround && !self.onGround() && self.getDeltaMovement().y > 0.2 && !self.isInWater()) exhaust(s, self.isSprinting() ? 0.2F : 0.05F);
		wasOnGround = self.onGround();
		lastPos = pos;
		// hit: hurtTime jumps back up to 10
		if (self.hurtTime > lastHurtTime) exhaust(s, 0.1F);
		lastHurtTime = self.hurtTime;
		if (!canSprint(s) && self.isSprinting()) self.setSprinting(false);

		Difficulty diff = level.getDifficulty();
		if (s.exhaustion > 4F) {
			s.exhaustion -= 4F;
			if (s.saturation > 0F) s.saturation = Math.max(s.saturation - 1F, 0F);
			else if (diff != Difficulty.PEACEFUL) s.food = Math.max(s.food - 1, 0);
		}
		boolean regen = level.getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
		boolean hurt = self.getHealth() > 0F && self.getHealth() < self.getMaxHealth();
		if (diff == Difficulty.PEACEFUL && regen) {
			// peaceful, like a player: health and food come back by themselves
			if (self.tickCount % 20 == 0 && hurt) self.heal(1F);
			if (self.tickCount % 10 == 0 && s.food < 20) s.food++;
		}
		if (regen && s.saturation > 0F && hurt && s.food >= 20) {
			if (++timer >= 10) {
				float f = Math.min(s.saturation, 6F);
				self.heal(f / 6F);
				exhaust(s, f);
				timer = 0;
				stats.add("regen_hp", f / 6F);
			}
		} else if (regen && s.food >= 18 && hurt) {
			if (++timer >= 80) {
				self.heal(1F);
				exhaust(s, 6F);
				timer = 0;
				stats.add("regen_hp", 1F);
			}
		} else if (s.food <= 0) {
			if (++timer >= 80) {
				float hp = self.getHealth();
				if (hp > 10F || diff == Difficulty.HARD || hp > 1F && diff == Difficulty.NORMAL) {
					self.hurtServer(level, level.damageSources().starve(), 1F);
					stats.inc("starve");
				}
				timer = 0;
			}
		} else {
			timer = 0;
		}
	}
}
