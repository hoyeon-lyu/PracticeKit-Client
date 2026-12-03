package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Crystal PvP: obsidian next to the target, an end crystal on it, hit the crystal; at high levels the next
 * crystal goes on the same base right away (D-tap) to pop a fresh totem. Respawn anchors (정박기) when the
 * target is airborne, no crystal spot works, or to mix it up: place, charge with glowstone, optionally put a
 * glowstone block between itself and the anchor (safe anchor), then detonate. Totems: the brain re-equips.
 */
final class CrystalTactic implements Tactic {
	private BlockPos anchor;
	private boolean shielded;
	private int waitTicks;
	private int jumpCooldown, pearlCooldown, lowCooldown, lowTicks;
	private BlockPos lowSpot;

	public void reset() {
		anchor = null;
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		// a crystal lands by our feet: jump now and then (not every time, or they learn it) so the blast hits
		// lower on the body (crystal guide), from level 240
		if (jumpCooldown > 0) jumpCooldown--;
		if (pearlCooldown > 0) pearlCooldown--;
		if (BotSettings.knows(self, s, "crystal_jump", 580, true) && jumpCooldown <= 0 && self.onGround()) {
			for (EndCrystal c : level.getEntitiesOfClass(EndCrystal.class, self.getBoundingBox().inflate(2.5, 1.0, 2.5))) {
				if (c.tickCount <= 2 && c.distanceTo(self) < c.distanceTo(t)) {
					jumpCooldown = 30;
					if (level.getRandom().nextFloat() < 0.45F && b.clean(self, s, "crystal_jump", 580, true)) {
						self.setJumping(true);
						b.stats.inc("crystal_jump");
					}
					break;
				}
			}
		}
		if (dist > 6.5) {
			anchor = null;
			return false;
		}
		boolean crystals = BotInventory.has(s.inventory, Items.END_CRYSTAL);
		boolean anchors = BotInventory.has(s.inventory, Items.RESPAWN_ANCHOR) && BotInventory.has(s.inventory, Items.GLOWSTONE)
			&& anchorExplodes(level, t.blockPosition());
		if (!crystals && !anchors && anchor == null) return false;
		Vec3 to = t.position().subtract(self.position());
		// 2.1 low ground (crystal guides): in crystal PvP the lower player has the edge - a crystal can't be put down
		// under them, ours go in at their feet and the blast comes up into them. So the bot keeps to the lowest
		// spot it can stand on a few blocks around (still in crystal range); high above them with no way down on
		// foot, it pearls down next to them.
		boolean lowMove = false;
		if (BotSettings.knows(self, s, "low_ground", 400, true)) {
			if (lowCooldown > 0) lowCooldown--;
			if (lowSpot != null && (self.blockPosition().equals(lowSpot) || ++lowTicks > 40 || self.getBlockY() <= lowSpot.getY())) lowSpot = null;
			if (lowSpot == null && lowCooldown <= 0 && self.onGround()) {
				lowCooldown = 20;
				lowSpot = lowestSpot(level, self, t);
				lowTicks = 0;
				if (lowSpot != null) b.stats.inc("low_ground");
			}
			if (lowSpot != null) {
				Walker.steer(self, Vec3.atBottomCenterOf(lowSpot).subtract(self.position()), 1F);
				lowMove = true;
			}
		}
		if (!lowMove && BotSettings.knows(self, s, "crystal_pearl", 600, false) && self.getY() > t.getY() + 2.5 && dist < 12
			&& self.onGround() && pearlCooldown <= 0) {
			Vec3 near = t.position().add(self.position().subtract(t.position()).multiply(1, 0, 1).normalize().scale(2.5));
			pearlCooldown = 60;
			if (b.pearl(level, self, s, near, dist)) {
				b.stats.inc("crystal_pearl");
				return true;
			}
		}
		// on the way down there is no range keeping
		if (!lowMove && dist < 2.8) Walker.steer(self, to.scale(-1), 0.9F);
		else if (!lowMove && dist > 4.5) Walker.steer(self, to, 1F);
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		b.holdWeapon(self, s);
		if (b.actionCooldown > 0) {
			if (dist < 3.2) b.melee(level, self, s, t, dist, false); // keep swinging between actions
			return true;
		}

		if (anchor != null) return anchorStep(b, level, self, s, t);

		// 1. detonate a crystal next to the target
		AABB around = t.getBoundingBox().inflate(3.5);
		for (EndCrystal c : level.getEntitiesOfClass(EndCrystal.class, around)) {
			if (self.getEyePosition().distanceTo(c.position()) > 5.0) continue;
			if (!BotBrain.canSee(level, self, c.position().add(0, 1.0, 0), null)
				&& !BotBrain.canSee(level, self, c.position().add(0, 0.3, 0), null)) continue; // no hitting through blocks
			float tD = effectiveBlast(level, c.position(), 6F, t), sD = effectiveBlast(level, c.position(), 6F, self);
			if (tD < 1F || (sD > tD && !self.getOffhandItem().is(Items.TOTEM_OF_UNDYING))) continue;
			b.lookAt(self, s, c.position().add(0, 0.5, 0), 0F, 0F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			BlockPos base = c.blockPosition().below();
			c.hurtServer(level, self.damageSources().mobAttack(self), 1F);
			b.stats.inc("crystal_break");
			b.actionCooldown = s.actionDelay;
			// D-tap: the base survives, so the next crystal goes on it at once
			if (s.actionDelay <= 2 && crystals && isBase(level, base) && crystalSpace(level, base) && b.clean(self, s, "d_tap", 500, true)) {
				if (placeCrystal(level, self, s, base)) b.stats.inc("d_tap");
				b.actionCooldown = Math.max(1, s.actionDelay);
			}
			return true;
		}

		if (!crystals) return anchors && startAnchor(b, level, self, s, t);

		// hit crystal (crystal guide): knock them up with the sword first, then crystal them in the air, where a
		// crystal by their feet hurts more; from level 120
		if (BotSettings.knows(self, s, "hit_crystal", 340, true) && t.onGround() && BotBrain.reachTo(self, t) <= s.reach
			&& b.ticksSinceAttack >= BotBrain.cooldownTicks(self) && BotBrain.canSeeTarget(self, t) && b.clean(self, s, "hit_crystal", 340, true)) {
			b.melee(level, self, s, t, dist, false);
			if (b.ticksSinceAttack == 0) {
				b.stats.inc("hit_crystal");
				return true;
			}
		}

		// 3. place a crystal on obsidian/bedrock by the target
		// every candidate is judged by the blast it would really deal (distance + exposure, like vanilla):
		// a base down in a hole or behind a block, or one that hurts the bot more than the target, is skipped
		BlockPos feet = t.blockPosition();
		BlockPos base = null;
		double bestScore = 0;
		List<ScoredSpot> obsidianSpots = new ArrayList<>();
		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				for (int dy = -2; dy <= 1; dy++) {
					BlockPos p = feet.offset(dx, dy, dz);
					BlockState st = level.getBlockState(p);
					if (isBase(level, p) && crystalSpace(level, p)) {
						double score = crystalScore(level, self, t, p);
						// 1.18 lowest-y chain (crystal guides): of two about as good bases, the lower one - the blast
						// lifts them less and the next crystal can go right back on it
						if (score > 0) score *= 1.0 - 0.06 * (p.getY() - (feet.getY() - 1));
						if (score > bestScore && canClickTop(level, self, p)) {
							bestScore = score;
							base = p;
						}
					} else if (dy >= -1 && dy <= 0 && (dx != 0 || dz != 0) && st.canBeReplaced() && Nav.solid(level, p.below())
						&& crystalSpace(level, p)) {
						double score = crystalScore(level, self, t, p); // ~200 raycasts: computed once, kept for the sort
						if (score > 0) obsidianSpots.add(new ScoredSpot(p, score));
					}
				}
			}
		}
		// crystals are the main damage; an anchor only mixes in now and then, or when no crystal spot is good
		if (anchors && BotSettings.tech(level.getRandom(), 0.12F * s.utility) && startAnchor(b, level, self, s, t)) return true;
		if (base != null) {
			b.lookAt(self, s, Vec3.atCenterOf(base.above()), 0F, 0F);
			if (placeCrystal(level, self, s, base)) {
				b.stats.inc("crystal_place");
				b.actionCooldown = s.actionDelay;
				return true;
			}
			return false;
		}
		if (!obsidianSpots.isEmpty() && BotInventory.has(s.inventory, Items.OBSIDIAN)) {
			obsidianSpots.sort((a1, a2) -> Double.compare(a2.score(), a1.score()));
			for (ScoredSpot spot : obsidianSpots) {
				BlockPos p = spot.pos();
				if (p.closerThan(self.blockPosition(), 1.5)) continue;
				if (BotBrain.place(level, self, p, Blocks.OBSIDIAN.defaultBlockState())) {
					BotInventory.remove(s.inventory, Items.OBSIDIAN, 1);
					b.stats.inc("obsidian");
					b.lookAt(self, s, Vec3.atCenterOf(p), 0F, 0F);
					b.actionCooldown = Math.max(1, s.actionDelay / 2);
					// 2.0 flat-ground crystal ("평엔", crystal guides): on flat ground the obsidian goes down at their
					// feet level and the crystal on it in the same click rhythm, before they can step away
					if (BotSettings.knows(self, s, "flat_crystal", 560, true) && p.getY() == feet.getY() && crystalSpace(level, p) && canClickTop(level, self, p)
						&& b.clean(self, s, "flat_crystal", 560, true) && placeCrystal(level, self, s, p)) {
						b.stats.inc("flat_crystal");
						b.stats.inc("crystal_place");
						b.actionCooldown = Math.max(1, s.actionDelay);
					}
					return true;
				}
			}
		}
		return anchors && startAnchor(b, level, self, s, t);
	}

	/**
	 * The lowest spot to stand on within 3 blocks that is lower than where the bot stands now and still 2.5-5.5
	 * blocks from the target (crystal range), the nearest of the lowest; null when there is none.
	 */
	private static BlockPos lowestSpot(ServerLevel level, Mannequin self, LivingEntity t) {
		BlockPos me = self.blockPosition();
		BlockPos best = null;
		double bestD = 0;
		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				for (int dy = 0; dy >= -4; dy--) {
					BlockPos p = me.offset(dx, dy, dz);
					if (!Nav.solid(level, p.below())) continue;
					if (!level.getBlockState(p).getCollisionShape(level, p).isEmpty() || !level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()) break;
					if (!level.getFluidState(p).isEmpty()) break;
					if (p.getY() >= me.getY()) break;
					double toT = Vec3.atBottomCenterOf(p).distanceTo(t.position());
					if (toT < 2.5 || toT > 5.5) break;
					double d = Vec3.atBottomCenterOf(p).distanceTo(self.position());
					if (best == null || p.getY() < best.getY() || (p.getY() == best.getY() && d < bestD)) {
						best = p;
						bestD = d;
					}
					break;
				}
			}
		}
		return best;
	}

	private static boolean isBase(ServerLevel level, BlockPos p) {
		BlockState st = level.getBlockState(p);
		return st.is(Blocks.OBSIDIAN) || st.is(Blocks.BEDROCK);
	}

	private static boolean placeCrystal(ServerLevel level, Mannequin self, BotSettings s, BlockPos base) {
		if (BotInventory.remove(s.inventory, Items.END_CRYSTAL, 1) != 1) return false;
		BlockPos top = base.above();
		EndCrystal crystal = new EndCrystal(level, top.getX() + 0.5, top.getY(), top.getZ() + 0.5);
		crystal.setShowBottom(false);
		level.addFreshEntity(crystal);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		return true;
	}

	/** Places an anchor right next to the target (not inside it, not next to itself). */
	private boolean startAnchor(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		// 1.18 (anchor guides): an anchor only when they are level with us or lower - from below, the blast hits us
		if (t.getY() > self.getY() + 0.6) return false;
		BlockPos feet = t.blockPosition();
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				for (int dy = -1; dy <= 1; dy++) {
					BlockPos p = feet.offset(dx, dy, dz);
					if (p.equals(feet) || p.equals(feet.above())) continue;
					if (!level.getBlockState(p).canBeReplaced()) continue;
					if (!Nav.solid(level, p.below()) && dy <= 0) continue;
					if (p.closerThan(self.blockPosition(), 2.0) || p.closerThan(self.blockPosition().above(), 2.0)) continue;
					if (self.getEyePosition().distanceTo(Vec3.atCenterOf(p)) > 5.0) continue;
					if (!BotBrain.noEntitiesIn(level, new AABB(p))) continue;
					Vec3 c = Vec3.atCenterOf(p);
					float tD = effectiveBlast(level, c, 5F, t), sD = effectiveBlast(level, c, 5F, self);
					if (tD < 2F || sD > tD * 0.8F) continue;
					double d = -(tD - 0.6 * sD);
					if (d < bestD) {
						bestD = d;
						best = p;
					}
				}
			}
		}
		if (best == null) return false;
		if (!BotBrain.place(level, self, best, Blocks.RESPAWN_ANCHOR.defaultBlockState())) return false;
		BotInventory.remove(s.inventory, Items.RESPAWN_ANCHOR, 1);
		b.stats.inc("anchor_place");
		Compat.swing(self, InteractionHand.MAIN_HAND);
		b.lookAt(self, s, Vec3.atCenterOf(best), 0F, 0F);
		anchor = best;
		shielded = false;
		waitTicks = 0;
		b.actionCooldown = Math.max(1, s.actionDelay / 2);
		return true;
	}

	/** Charge with glowstone -> (safe anchor: glowstone wall) -> detonate. One step per action. */
	private boolean anchorStep(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t) {
		BlockState st = level.getBlockState(anchor);
		if (!st.is(Blocks.RESPAWN_ANCHOR) || self.getEyePosition().distanceTo(Vec3.atCenterOf(anchor)) > 5.5
			|| !BotBrain.canSee(level, self, Vec3.atCenterOf(anchor), anchor)) {
			anchor = null;
			return false;
		}
		b.lookAt(self, s, Vec3.atCenterOf(anchor), 0F, 0F);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		if (st.getValue(RespawnAnchorBlock.CHARGE) == 0) {
			if (BotInventory.remove(s.inventory, Items.GLOWSTONE, 1) != 1) {
				anchor = null;
				return false;
			}
			RespawnAnchorBlock.charge(self, level, anchor, st);
			b.actionCooldown = Math.max(1, s.actionDelay / 2);
			return true;
		}
		if (!shielded && s.utility >= 0.7F && BotInventory.count(s.inventory, Items.GLOWSTONE) > 1) {
			shielded = true;
			// safe anchor: a glowstone block between itself and the anchor soaks up its side of the blast
			Vec3 dir = self.position().subtract(Vec3.atCenterOf(anchor));
			int sx = Math.abs(dir.x) >= Math.abs(dir.z) ? (int) Math.signum(dir.x) : 0;
			int sz = sx == 0 ? (int) Math.signum(dir.z) : 0;
			BlockPos wall = anchor.offset(sx, 0, sz);
			if (!wall.equals(anchor) && !wall.closerThan(self.blockPosition(), 1.0)
				&& BotBrain.place(level, self, wall, Blocks.GLOWSTONE.defaultBlockState())) {
				BotInventory.remove(s.inventory, Items.GLOWSTONE, 1);
				b.stats.inc("safe_anchor");
				b.actionCooldown = 1;
				return true;
			}
		}
		// don't blow ourselves up: step away until the blast hurts the target more than us
		Vec3 c = Vec3.atCenterOf(anchor);
		float tD = effectiveBlast(level, c, 5F, t), sD = effectiveBlast(level, c, 5F, self);
		float myHp = self.getHealth() + self.getAbsorptionAmount();
		boolean safe = sD < tD * 0.8F && (sD < myHp - 1F || self.getOffhandItem().is(Items.TOTEM_OF_UNDYING) && tD > 6F);
		if (!safe && ++waitTicks < 12) {
			Walker.steer(self, self.position().subtract(c), 1F);
			return true;
		}
		if (tD > sD) {
			explodeAnchor(level, anchor);
			b.stats.inc("anchor_blast");
		}
		anchor = null;
		waitTicks = 0;
		b.actionCooldown = s.actionDelay;
		return true;
	}

	/** Expected value of a crystal on this base: damage to the target minus a share of the damage to itself. */
	private static double crystalScore(ServerLevel level, Mannequin self, LivingEntity t, BlockPos base) {
		Vec3 c = new Vec3(base.getX() + 0.5, base.getY() + 1, base.getZ() + 0.5);
		if (self.getEyePosition().distanceTo(c) > 5.0) return 0;
		float tD = effectiveBlast(level, c, 6F, t), sD = effectiveBlast(level, c, 6F, self);
		float myHp = self.getHealth() + self.getAbsorptionAmount();
		boolean totem = self.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
		// worth it when it hurts them clearly more than us, and never a blast that would kill us without a totem
		if (tD < 2F || sD > tD * 0.6F || (!totem && sD >= myHp - 1F)) return 0;
		return tD - 0.7 * sD;
	}

	private record ScoredSpot(BlockPos pos, double score) {
	}

	/** A player can only place a crystal on a top face they can see. */
	private static boolean canClickTop(ServerLevel level, Mannequin self, BlockPos base) {
		Vec3 top = new Vec3(base.getX() + 0.5, base.getY() + 0.95, base.getZ() + 0.5);
		var hit = level.clip(new net.minecraft.world.level.ClipContext(self.getEyePosition(), top,
			net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, self));
		return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS || hit.getBlockPos().equals(base);
	}

	/** Two empty blocks above the base and nothing standing there. */
	private static boolean crystalSpace(ServerLevel level, BlockPos base) {
		BlockPos a = base.above(), c = base.above(2);
		if (!level.getBlockState(a).isAir() || !level.getBlockState(c).isAir()) return false;
		return BotBrain.noEntitiesIn(level, new AABB(a.getX(), a.getY(), a.getZ(), a.getX() + 1, a.getY() + 2, a.getZ() + 1));
	}
}
