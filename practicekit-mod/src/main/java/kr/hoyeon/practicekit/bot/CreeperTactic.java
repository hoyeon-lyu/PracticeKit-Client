package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Creeper: a creeper from a spawn egg on the far side of the target, lit at once with flint and steel
 * (a lit creeper cannot be stopped), then the bot hits the target back into it and steps out of the blast
 * (radius 3, 30-tick fuse). At mid range an unlit creeper is released toward the target to chase it.
 */
final class CreeperTactic implements Tactic {
	private final List<net.minecraft.world.entity.monster.Creeper> mine = new ArrayList<>();
	private int cooldown;
	private net.minecraft.world.entity.monster.Creeper launch;
	private int launchTicks;

	public void reset() {
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, Player t, double dist) {
		if (cooldown > 0) cooldown--;
		mine.removeIf(c -> c.isRemoved() || !c.isAlive());
		// a creeper we just set down for a launch: hit it at the target once it stands (creeper guide "launch")
		if (launch != null) {
			if (launch.isRemoved() || !launch.isAlive() || ++launchTicks > 12) {
				launch = null;
			} else if (launchTicks >= 2 && BotBrain.cooldownTicks(self) <= b.ticksSinceAttack) {
				if (smack(b, level, self, s, launch, t)) b.stats.inc("creeper_launch");
				launch = null;
				return true;
			} else {
				b.lookAt(self, s, launch.position().add(0, 0.8, 0), 0F, 0F);
				return true;
			}
		}
		// stay out of our own lit creepers' blast (not the one about to be hit away)
		for (var c : mine) {
			if (c != launch && c.isIgnited() && self.distanceTo(c) < 4.6) {
				Walker.steer(self, self.position().subtract(c.position()), 1F);
				self.setSprinting(true);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				// hit the target into it if it is in reach on the way out
				if (dist < s.reach && b.ticksSinceAttack >= BotBrain.cooldownTicks(self) && BotBrain.canSeeTarget(self, t)) b.melee(level, self, s, t, dist, false);
				return true;
			}
		}
		// rebound: their creeper is next to us, between us and them - send it back (creeper guide), from 200
		if (s.level >= 500 && b.ticksSinceAttack >= BotBrain.cooldownTicks(self)) {
			for (var c : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class, self.getBoundingBox().inflate(3.0))) {
				if (mine.contains(c) || c.entityTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID())) continue;
				Vec3 toC = c.position().subtract(self.position()), toT = t.position().subtract(self.position());
				if (toC.horizontalDistance() < 0.6 || toC.normalize().dot(toT.normalize()) < 0.5) continue;
				if (smack(b, level, self, s, c, t)) {
					b.stats.inc("creeper_rebound");
					return true;
				}
			}
		}
		boolean eggs = BotInventory.has(s.inventory, Items.CREEPER_SPAWN_EGG);
		if (!eggs || cooldown > 0 || b.actionCooldown > 0 || !self.hasLineOfSight(t)) return false;
		// launch: a lit creeper right in front, then a sword hit sends it flying at them (from 120)
		if (s.level >= 340 && dist > 4.5 && dist < 8 && t.onGround() && flintFor(self, s) && BotSettings.tech(level.getRandom(), 0.3F + 0.4F * s.utility)) {
			Vec3 toward = t.position().subtract(self.position());
			toward = new Vec3(toward.x, 0, toward.z).normalize();
			BlockPos spot = BlockPos.containing(self.position().add(toward.scale(1.3)));
			int before = mine.size();
			if (spawnCreeper(b, level, self, s, spot, true) && mine.size() > before) {
				launch = mine.get(mine.size() - 1);
				launchTicks = 0;
				cooldown = 60 - Math.round(25 * s.utility);
				return true;
			}
		}
		boolean flint = BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.FLINT_AND_STEEL)).getCount() > 0;

		if (dist > 2.2 && dist < 5.2 && t.onGround() && s.utility >= 0.3F) {
			// behind the target, as seen from the bot
			Vec3 away = t.position().subtract(self.position());
			away = new Vec3(away.x, 0, away.z).normalize();
			for (double off : new double[]{1.2, 0.8, 1.6}) {
				BlockPos spot = BlockPos.containing(t.position().add(away.scale(off)));
				if (spawnCreeper(b, level, self, s, spot, flint && s.utility >= 0.5F)) {
					cooldown = 70 - Math.round(30 * s.utility);
					return true;
				}
			}
		}
		if (dist > 6 && dist < 12 && s.utility >= 0.4F && BotSettings.tech(level.getRandom(), 0.02F + 0.05F * s.utility)) {
			Vec3 toward = t.position().subtract(self.position()).normalize();
			BlockPos spot = BlockPos.containing(self.position().add(toward.scale(3.0)));
			if (spawnCreeper(b, level, self, s, spot, false)) {
				cooldown = 120;
				return true;
			}
		}
		return false;
	}

	private static boolean flintFor(Mannequin self, BotSettings s) {
		return BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.FLINT_AND_STEEL)).getCount() > 0;
	}

	/** A sword hit on a creeper, facing the target so the knockback sends it their way. */
	private static boolean smack(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, net.minecraft.world.entity.monster.Creeper c, Player t) {
		if (self.distanceTo(c) > s.reach + 0.8 || !self.hasLineOfSight(c)) return false;
		float yaw = Walker.yawTo(self.position(), t.position());
		BotBrain.face(self, yaw, 180F);
		b.holdWeapon(self, s);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		b.hit(level, self, c, self.getMainHandItem(), 1F, false);
		b.ticksSinceAttack = 0;
		return true;
	}

	private boolean spawnCreeper(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot, boolean light) {
		for (int dy = 1; dy >= -1; dy--) {
			BlockPos p = spot.offset(0, dy, 0);
			if (!Nav.solid(level, p.below()) || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) continue;
			// a spawn egg is used on the top face of the block below: it has to be in reach and in sight
			Vec3 top = new Vec3(p.getX() + 0.5, p.getY() + 0.01, p.getZ() + 0.5);
			if (self.getEyePosition().distanceTo(top) > 4.8 || !BotBrain.canSee(level, self, top.add(0, -0.02, 0), p.below())) continue;
			var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
			if (creeper == null) return false;
			creeper.snapTo(top.x, p.getY(), top.z, self.getYRot() + 180F, 0F);
			if (!level.noCollision(creeper)) continue;
			creeper.addTag(PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID()); // never turns on its own bot
			BotInventory.remove(s.inventory, Items.CREEPER_SPAWN_EGG, 1);
			level.addFreshEntity(creeper);
			b.lookAt(self, s, top, 0F, 0F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			b.stats.inc("creeper_spawn");
			if (light) {
				creeper.ignite();
				level.playSound(null, creeper.getX(), creeper.getY(), creeper.getZ(), SoundEvents.FLINTANDSTEEL_USE, SoundSource.NEUTRAL, 1F, 1F);
				b.stats.inc("creeper_lit");
			}
			mine.add(creeper);
			return true;
		}
		return false;
	}
}
