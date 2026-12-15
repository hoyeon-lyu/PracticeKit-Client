package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.LivingEntity;
import kr.hoyeon.practicekit.compat.Compat;
import kr.hoyeon.practicekit.bot.nav.Nav;
import kr.hoyeon.practicekit.bot.nav.Walker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

import static kr.hoyeon.practicekit.bot.KitTactics.*;

/**
 * Creeper (MCPVP): the kit's spawn eggs hatch creepers that are already lit (1.15, like the player's), so a creeper
 * goes on the far side of the target and the bot hits the target back into it, or one goes down right in front and
 * a sword hit sends it flying at them (launch); then it steps out of the blast (radius 3, 30-tick fuse). The kit's
 * TNT is placed burning too (2 s fuse, 1.15.2): next to a target stuck in a cobweb or cornered, then the bot gets clear.
 */
final class CreeperTactic implements Tactic {
	private final List<net.minecraft.world.entity.monster.Creeper> mine = new ArrayList<>();
	private int cooldown;
	private net.minecraft.world.entity.monster.Creeper launch;
	private int launchTicks;
	private int tntCooldown, draw;
	private net.minecraft.world.entity.item.PrimedTnt myTnt;
	private boolean pearledOut, knocked;
	private int blockCooldown, cannonCooldown;

	public void reset() {
	}

	public boolean tick(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (cooldown > 0) cooldown--;
		if (tntCooldown > 0) tntCooldown--;
		mine.removeIf(c -> c.isRemoved() || !c.isAlive());
		// 1.15.1: our own TNT goes off quickly (2 s since 1.15.2) - get clear at once (no reaction time: we lit it)
		if (myTnt != null && myTnt.isRemoved()) myTnt = null;
		if (blockCooldown > 0) blockCooldown--;
		// 2.0 a block in front (creeper guides): a creeper about to go off right by us and no time to run - a
		// block (two high) between us takes most of the blast
		if (BotSettings.knows(self, s, "creeper_block", 520, false) && blockCooldown <= 0 && !BotBrain.wallBlock(s).isEmpty()) {
			for (var c : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class, self.getBoundingBox().inflate(3.5))) {
				if (c == launch || c.getSwelling(1F) < 0.55F) continue;
				Vec3 dir = c.position().subtract(self.position()).multiply(1, 0, 1);
				if (dir.lengthSqr() < 0.8) continue; // on top of us: too late
				BlockPos front = BlockPos.containing(self.position().add(dir.normalize().scale(1.1)));
				if (front.equals(c.blockPosition()) || !b.clean(self, s, "creeper_block", 520, false)) continue;
				boolean placed = false;
				for (BlockPos q : new BlockPos[]{front, front.above()}) placed |= BotBrain.placeWallBlock(level, self, s, q);
				if (placed) {
					blockCooldown = 40;
					b.stats.inc("creeper_block");
					return true;
				}
			}
		}
		// 2.0 knock the TNT at them (creeper guides): our TNT lies between us - a wind burst on our side of it throws
		// it onto them and away from us (only with wind charges, e.g. a saved kit)
		if (myTnt != null && !knocked && BotSettings.knows(self, s, "tnt_knock", 620, false) && myTnt.getFuse() > 14 && self.distanceTo(myTnt) >= 2.5 && myTnt.distanceTo(t) < 6
			&& myTnt.distanceTo(t) < self.distanceTo(t) && BotInventory.has(s.inventory, Items.WIND_CHARGE)) {
			Vec3 toT = t.position().subtract(myTnt.position()).multiply(1, 0, 1);
			if (toT.lengthSqr() > 0.25) {
				Vec3 at = myTnt.position().subtract(toT.normalize().scale(0.7)).add(0, 0.6, 0);
				Mobility.burst(level, self, s, at, new Vec3(0, -1, 0));
				knocked = true;
				b.stats.inc("tnt_knock");
				return true;
			}
		}
		// 1.18 "TNT, then pearl out" (creeper guides): the fuse is short and the way out is blocked - pearl clear
		if (myTnt != null && !pearledOut && BotSettings.knows(self, s, "tnt_pearl_out", 600, false) && self.distanceTo(myTnt) < 3.6 && myTnt.getFuse() < Kits.LIT_TNT_FUSE - 8
			&& (self.horizontalCollision || self.distanceTo(myTnt) < 2.5) && b.pearlAway(level, self, s, t)) {
			pearledOut = true;
			b.stats.inc("tnt_pearl_out");
			return true;
		}
		boolean reads = BotSettings.knows(self, s, "blast_read", 300, true); // 2.3: the brain's blasts() keeps it clear
		b.blastIgnore = launch;
		if (myTnt != null && self.distanceTo(myTnt) < 6.5 && !reads) {
			Walker.steer(self, self.position().subtract(myTnt.position()).multiply(1, 0, 1), 1F);
			self.setSprinting(true);
			if (self.horizontalCollision && self.onGround()) self.setJumping(true);
			return true;
		}
		// a creeper we just set down for a launch: hit it at the target once it stands (creeper guide "launch")
		if (launch != null) {
			if (launch.isRemoved() || !launch.isAlive() || ++launchTicks > 12) {
				launch = null;
			} else if (launchTicks >= 2 && BotBrain.cooldownTicks(self) <= b.ticksSinceAttack) {
				// 2.2: hitting it the right way at the right moment takes practice; a fumble leaves it where it stands
				if (b.clean(self, s, "creeper_launch", 340, true) && smack(b, level, self, s, launch, t)) b.stats.inc("creeper_launch");
				launch = null;
				return true;
			} else {
				b.lookAt(self, s, launch.position().add(0, 0.8, 0), 0F, 0F);
				return true;
			}
		}
		// 1.18 "TNT right before the creeper blows" (creeper guides): lit TNT on our side of our own creeper next to
		// them - the creeper's blast throws the TNT onto them (a second blast they can't walk out of in time)
		if (BotSettings.knows(self, s, "tnt_before_creeper", 520, false) && tntCooldown <= 0 && BotInventory.count(s.inventory, Kits::isLitTnt) > 0) {
			for (var c : mine) {
				if (!c.isIgnited() || c.tickCount < 16 || c.tickCount > 26 || c.distanceTo(t) > 3.5) continue;
				if (!b.clean(self, s, "tnt_before_creeper", 520, false)) break;
				Vec3 back = self.position().subtract(c.position()).multiply(1, 0, 1);
				if (back.lengthSqr() < 1e-4) continue;
				BlockPos spot = BlockPos.containing(c.position().add(back.normalize().scale(1.1)));
				Vec3 at = Vec3.atBottomCenterOf(spot);
				if (at.distanceTo(self.position()) < 2.8 || self.getEyePosition().distanceTo(at) > 4.8) continue;
				if (!level.getBlockState(spot).canBeReplaced() || !Nav.solid(level, spot.below())) continue;
				if (BotInventory.remove(s.inventory, Kits::isLitTnt, 1) != 1) break;
				var tnt = new net.minecraft.world.entity.item.PrimedTnt(level, at.x, spot.getY(), at.z, self);
				tnt.setFuse(Kits.LIT_TNT_FUSE);
				myTnt = tnt;
				pearledOut = false;
				level.addFreshEntity(tnt);
				level.playSound(null, tnt.getX(), tnt.getY(), tnt.getZ(), SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1F, 1F);
				b.lookAt(self, s, at, 0F, 0F);
				Compat.swing(self, InteractionHand.MAIN_HAND);
				b.stats.inc("tnt_before_creeper");
				tntCooldown = 100 - Math.round(40 * s.utility);
				return true;
			}
		}
		// stay out of our own lit creepers' blast (not the one about to be hit away)
		for (var c : mine) {
			if (c != launch && c.isIgnited() && self.distanceTo(c) < 4.6 && !reads) {
				Walker.steer(self, self.position().subtract(c.position()), 1F);
				self.setSprinting(true);
				if (self.horizontalCollision && self.onGround()) self.setJumping(true);
				// hit the target into it if it is in reach on the way out
				if (dist < s.reach && b.ticksSinceAttack >= BotBrain.cooldownTicks(self) && BotBrain.canSeeTarget(self, t)) b.melee(level, self, s, t, dist, false);
				return true;
			}
		}
		// rebound: their creeper is next to us, between us and them - send it back (creeper guide), from 200
		if (BotSettings.knows(self, s, "creeper_rebound", 500, true) && b.ticksSinceAttack >= BotBrain.cooldownTicks(self)) {
			for (var c : level.getEntitiesOfClass(net.minecraft.world.entity.monster.Creeper.class, self.getBoundingBox().inflate(3.0))) {
				//#if MC >= 26.1
				if (mine.contains(c) || c.entityTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID())) continue;
				//#else
				//$$ if (mine.contains(c) || c.getTags().contains(PracticeBotHolder.CREEPER_OWNER_TAG + self.getStringUUID())) continue;
				//#endif
				Vec3 toC = c.position().subtract(self.position()), toT = t.position().subtract(self.position());
				if (toC.horizontalDistance() < 0.6 || toC.normalize().dot(toT.normalize()) < 0.5) continue;
				if (!b.clean(self, s, "creeper_rebound", 500, true)) break;
				if (smack(b, level, self, s, c, t)) {
					b.stats.inc("creeper_rebound");
					return true;
				}
			}
		}
		if (placeTnt(b, level, self, s, t, dist)) return true;
		if (tntCannon(b, level, self, s, t, dist)) return true;
		// out of creeper range: the bow with the kit's Slowness IV and Harming II arrows
		if (dist > 9 && dist < 30 && self.hasLineOfSight(t) && BotInventory.hasArrows(s.inventory) && !BowUse.resting(b, level, draw)
			&& !BotBrain.findInHandsOrInv(self, s, st -> st.is(Items.BOW)).isEmpty()) {
			Vec3 lead = t.position().add(t.getDeltaMovement().scale(dist / 2.6)).add(0, t.getBbHeight() * 0.55, 0);
			return BowUse.tick(b, level, self, s, lead, true, () -> draw++, d -> draw = d);
		}
		if (draw > 0) {
			draw = 0;
			self.stopUsingItem();
		}
		if (self.getMainHandItem().is(Items.BOW)) b.holdWeapon(self, s);
		boolean eggs = BotInventory.has(s.inventory, Items.CREEPER_SPAWN_EGG);
		if (!eggs || cooldown > 0 || b.actionCooldown > 0 || !self.hasLineOfSight(t)) return false;
		// launch: a lit creeper right in front, then a sword hit sends it flying at them (from 120)
		if (BotSettings.knows(self, s, "creeper_launch", 340, true) && dist > 4.5 && dist < 8 && t.onGround() && BotSettings.tech(level.getRandom(), 0.3F + 0.4F * s.utility)) {
			Vec3 toward = t.position().subtract(self.position());
			toward = new Vec3(toward.x, 0, toward.z).normalize();
			BlockPos spot = BlockPos.containing(self.position().add(toward.scale(1.3)));
			int before = mine.size();
			if (spawnCreeper(b, level, self, s, spot, true) && mine.size() > before) {
				launch = mine.get(mine.size() - 1);
				b.blastIgnore = launch;
				launchTicks = 0;
				cooldown = 60 - Math.round(25 * s.utility);
				return true;
			}
		}
		if (dist > 2.2 && dist < 5.2 && t.onGround() && s.utility >= 0.3F) {
			// behind the target, as seen from the bot - 2.3 (blast_lead): behind where they will be when it goes off
			// (a creeper takes 1.5 s; a good player puts it in their way, not where they stand now)
			Vec3 at = t.position();
			if (BotSettings.knows(self, s, "blast_lead", 560, false)) {
				float skill = BotSettings.execution(s, 560, false);
				Vec3 move = t.getKnownMovement().multiply(1, 0, 1);
				if (move.lengthSqr() > 0.0025) {
					at = at.add(move.scale(Math.min(14, 2.2 / Math.max(0.05, move.length())) * skill));
					b.stats.inc("blast_lead");
				}
			}
			Vec3 away = at.subtract(self.position());
			away = new Vec3(away.x, 0, away.z).normalize();
			for (double off : new double[]{1.2, 0.8, 1.6}) {
				BlockPos spot = BlockPos.containing(at.add(away.scale(off)));
				if (spawnCreeper(b, level, self, s, spot, true)) {
					cooldown = 70 - Math.round(30 * s.utility);
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Lit TNT (4 s fuse, power 4) where the target can't simply walk off: inside or next to the cobweb it is stuck
	 * in, or right beside it when it is cornered against a wall; the brain's TNT dodge takes the bot out of the
	 * blast afterwards.
	 */
	private boolean placeTnt(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		// 1.15.1: a short fuse - only from 3 blocks or more, so there is time to get out of the blast
		if (tntCooldown > 0 || b.actionCooldown > 0 || dist > 4.6 || dist < 3.0 || s.utility < 0.4F) return false;
		if (BotInventory.count(s.inventory, Kits::isLitTnt) == 0) return false;
		BlockPos tf = t.blockPosition();
		boolean webbed = level.getBlockState(tf).is(net.minecraft.world.level.block.Blocks.COBWEB)
			|| level.getBlockState(tf.above()).is(net.minecraft.world.level.block.Blocks.COBWEB);
		boolean cornered = t.horizontalCollision && t.onGround();
		// web them first (the kit's cobwebs), the TNT goes in on the next tick
		if (!webbed && dist <= 3.8 && t.onGround() && BotInventory.has(s.inventory, Items.COBWEB)
			&& BotSettings.tech(level.getRandom(), 0.03F + 0.08F * s.utility) && !tf.closerThan(self.blockPosition(), 1.5)
			&& BotBrain.place(level, self, tf, net.minecraft.world.level.block.Blocks.COBWEB.defaultBlockState())) {
			BotInventory.remove(s.inventory, Items.COBWEB, 1);
			b.stats.inc("tnt_web");
			return true;
		}
		if (!webbed && !(cornered && BotSettings.tech(level.getRandom(), 0.05F + 0.15F * s.utility))) return false;
		// on the target's far side, so the bot is not standing on it
		Vec3 away = t.position().subtract(self.position());
		away = new Vec3(away.x, 0, away.z).normalize();
		for (BlockPos spot : new BlockPos[]{BlockPos.containing(t.position().add(away.scale(0.9))), tf.east(), tf.west(), tf.north(), tf.south()}) {
			if (Vec3.atBottomCenterOf(spot).distanceTo(self.position()) < 2.8 || !Nav.solid(level, spot.below())) continue;
			if (!level.getBlockState(spot).canBeReplaced()) continue;
			Vec3 c = Vec3.atBottomCenterOf(spot);
			if (self.getEyePosition().distanceTo(c) > 4.8 || !BotBrain.canSee(level, self, c.add(0, 0.5, 0), spot)) continue;
			if (BotInventory.remove(s.inventory, Kits::isLitTnt, 1) != 1) return false;
			var tnt = new net.minecraft.world.entity.item.PrimedTnt(level, c.x, spot.getY(), c.z, self);
			tnt.setFuse(Kits.LIT_TNT_FUSE);
			myTnt = tnt;
			pearledOut = false;
			knocked = false;
			level.addFreshEntity(tnt);
			level.playSound(null, tnt.getX(), tnt.getY(), tnt.getZ(), SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1F, 1F);
			b.lookAt(self, s, c, 0F, 0F);
			Compat.swing(self, InteractionHand.MAIN_HAND);
			b.stats.inc("tnt_lit");
			tntCooldown = 120 - Math.round(40 * s.utility);
			b.actionCooldown = Math.max(b.actionCooldown, s.actionDelay);
			return true;
		}
		return false;
	}

	/**
	 * 2.0 TNT cannon (creeper guides): a block, a lit TNT on top of it, and one or two TNT behind it with a short
	 * fuse. The ones behind go off first and throw the top one in a high arc toward the target, where it lands and
	 * goes off; the bot runs back from the charge.
	 */
	/** 2.2: the cannon could go now (Mobility then doesn't pearl in from cannon range). */
	boolean cannonReady(Mannequin self, BotSettings s) {
		return cannonCooldown <= 0 && BotSettings.knows(self, s, "tnt_cannon", 560, false)
			&& BotInventory.count(s.inventory, Kits::isLitTnt) >= 2 && !BotBrain.wallBlock(s).isEmpty();
	}

	private boolean tntCannon(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, LivingEntity t, double dist) {
		if (cannonCooldown > 0) cannonCooldown--;
		// 2.2: learned earlier (it was 520-840, now 380-700), from 6 to 16 blocks, whether they are on the ground or
		// not, and no longer held back by the cooldown of the plain TNT (it has its own)
		if (!BotSettings.knows(self, s, "tnt_cannon", 560, false) || cannonCooldown > 0 || b.actionCooldown > 0 || dist < 6 || dist > 16
			|| !self.onGround() || BotBrain.wallBlock(s).isEmpty() || BotInventory.count(s.inventory, Kits::isLitTnt) < 2
			|| !BotSettings.tech(level.getRandom(), 0.08F + 0.15F * s.utility)) return false;
		// 2.2: aimed - every layout (where the block goes, which charges go where) is worked out with the game's own
		// explosion push and TNT flight, and the one that brings the shell down closest to them is built
		int have = BotInventory.count(s.inventory, Kits::isLitTnt);
		CannonPlan plan = planCannon(level, self, t, have);
		if (plan == null || plan.miss() > 3.0) return false;
		if (!b.clean(self, s, "tnt_cannon", 560, false) || !BotBrain.placeWallBlock(level, self, s, plan.base())) return false;
		cannonCooldown = 140;
		BlockPos base = plan.base();
		// the shell on the block: thrown when the charges go off, it explodes as it comes down
		spawnTnt(level, self, s, Vec3.atBottomCenterOf(base.above()), CHARGE_FUSE + plan.flight() + 1);
		net.minecraft.world.entity.item.PrimedTnt c1 = null;
		for (BlockPos c : plan.charges()) {
			var tnt = spawnTnt(level, self, s, Vec3.atBottomCenterOf(c), CHARGE_FUSE);
			if (c1 == null) c1 = tnt;
		}
		myTnt = c1; // the brain runs from it at once
		pearledOut = true; // no pearl needed for this one: it is in front, the way back is open
		knocked = true;
		b.lookAt(self, s, Vec3.atCenterOf(base), 0F, 0F);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		b.stats.inc("tnt_cannon");
		tntCooldown = 120;
		b.actionCooldown = Math.max(b.actionCooldown, s.actionDelay);
		return true;
	}

	private static final int CHARGE_FUSE = 10;

	/** Where the cannon's block goes, its charges, how long the shell flies and how far from the target it lands. */
	private record CannonPlan(BlockPos base, List<BlockPos> charges, int flight, double miss, Vec3 v0, Vec3 land) {
	}

	/**
	 * Tries the layouts - the block 4 or 5 blocks out toward the target, one to three charges behind it (straight
	 * behind, two behind, side by side) - and works out where each one would drop the shell: the push of every
	 * charge as vanilla gives it ((1 - distance / 8) x the share of the shell the blast can see, along the line
	 * from the blast to the shell's feet), then the TNT's flight (gravity 0.04, drag 0.98 a tick). The plan whose
	 * shell lands nearest to the target wins.
	 */
	private static CannonPlan planCannon(ServerLevel level, Mannequin self, LivingEntity t, int tnt) {
		Vec3 d = t.position().subtract(self.position()).multiply(1, 0, 1).normalize();
		Vec3 side = new Vec3(-d.z, 0, d.x);
		CannonPlan best = null;
		for (double out : new double[]{4.0, 4.6, 5.2}) {
			BlockPos base = BlockPos.containing(self.position().add(d.scale(out)));
			BlockPos top = base.above();
			if (!level.getBlockState(base).canBeReplaced() || !Nav.solid(level, base.below()) || !level.getBlockState(top).canBeReplaced()) continue;
			if (!level.getBlockState(top.above()).getCollisionShape(level, top.above()).isEmpty()) continue;
			Vec3 bc = Vec3.atBottomCenterOf(base);
			BlockPos b1 = BlockPos.containing(bc.subtract(d)), b2 = BlockPos.containing(bc.subtract(d.scale(2)));
			BlockPos l1 = BlockPos.containing(bc.subtract(d).add(side)), r1 = BlockPos.containing(bc.subtract(d).subtract(side));
			List<List<BlockPos>> layouts = new ArrayList<>();
			layouts.add(List.of(b1));
			layouts.add(List.of(b2));
			layouts.add(List.of(l1));
			layouts.add(List.of(b1, b2));
			layouts.add(List.of(l1, r1));
			layouts.add(List.of(b1, l1));
			if (tnt >= 4) layouts.add(List.of(b1, l1, r1));
			for (List<BlockPos> charges : layouts) {
				if (charges.size() + 1 > tnt) continue;
				boolean ok = true;
				for (BlockPos c : charges) {
					if (c.equals(base) || !level.getBlockState(c).canBeReplaced() || !Nav.solid(level, c.below())
						|| Vec3.atBottomCenterOf(c).distanceTo(self.position()) < 2.6) ok = false;
				}
				if (!ok) continue;
				Vec3 shellPos = Vec3.atBottomCenterOf(top);
				Vec3 v = Vec3.ZERO;
				for (BlockPos c : charges) {
					Vec3 center = Vec3.atBottomCenterOf(c).add(0, 0.98 * 0.0625, 0);
					double dist = shellPos.distanceTo(center) / 8.0;
					if (dist > 1) continue;
					double seen = seen(level, center, shellPos, base);
					Vec3 dir = shellPos.subtract(center).normalize();
					v = v.add(dir.scale((1 - dist) * seen));
				}
				if (v.lengthSqr() < 1e-4) continue;
				Vec3 v0 = v;
				// the flight, down to the target's feet level
				Vec3 p = shellPos;
				int ticks = 0;
				boolean landed = false;
				for (; ticks < 80; ticks++) {
					v = v.add(0, -0.04, 0);
					p = p.add(v);
					v = v.scale(0.98);
					if (v.y < 0 && p.y <= t.getY()) {
						landed = true;
						break;
					}
				}
				if (!landed) continue;
				double miss = Math.hypot(p.x - t.getX(), p.z - t.getZ());
				if (best == null || miss < best.miss()) best = new CannonPlan(base, charges, ticks + 1, miss, v0, p);
			}
		}
		return best;
	}

	/**
	 * The share of the shell (a 0.98 cube at {@code shell}) the blast at {@code center} can see, sampled the way
	 * vanilla does (a 4x4x4 grid of points, a line from each to the blast); the cannon's block counts as solid.
	 */
	private static double seen(ServerLevel level, Vec3 center, Vec3 shell, BlockPos base) {
		int hit = 0, all = 0;
		for (int ix = 0; ix < 4; ix++) {
			for (int iy = 0; iy < 4; iy++) {
				for (int iz = 0; iz < 4; iz++) {
					Vec3 q = new Vec3(shell.x - 0.49 + 0.98 * ix / 3, shell.y + 0.98 * iy / 3, shell.z - 0.49 + 0.98 * iz / 3);
					all++;
					boolean blocked = false;
					Vec3 step = center.subtract(q);
					int n = (int) Math.ceil(step.length() / 0.1);
					for (int k = 1; k < n && !blocked; k++) {
						BlockPos at = BlockPos.containing(q.add(step.scale(k / (double) n)));
						if (at.equals(base) || Nav.solid(level, at)) blocked = true;
					}
					if (!blocked) hit++;
				}
			}
		}
		return all == 0 ? 0 : hit / (double) all;
	}

	private static net.minecraft.world.entity.item.PrimedTnt spawnTnt(ServerLevel level, Mannequin self, BotSettings s, Vec3 at, int fuse) {
		if (BotInventory.remove(s.inventory, Kits::isLitTnt, 1) != 1) return null;
		var tnt = new net.minecraft.world.entity.item.PrimedTnt(level, at.x, at.y, at.z, self);
		tnt.setDeltaMovement(Vec3.ZERO); // no random hop: the cannon needs it where it was put
		tnt.setFuse(fuse);
		level.addFreshEntity(tnt);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1F, 1F);
		return tnt;
	}

	/** A sword hit on a creeper, facing the target so the knockback sends it their way. */
	private static boolean smack(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, net.minecraft.world.entity.monster.Creeper c, LivingEntity t) {
		if (self.distanceTo(c) > s.reach + 0.8 || !self.hasLineOfSight(c)) return false;
		float yaw = Walker.yawTo(self.position(), t.position());
		BotBrain.face(self, yaw, 180F);
		b.holdWeapon(self, s);
		Compat.swing(self, InteractionHand.MAIN_HAND);
		b.hit(level, self, c, self.getMainHandItem(), 1F, false);
		b.ticksSinceAttack = 0;
		return true;
	}

	/** A creeper from the kit's eggs: they hatch lit (1.15), so light is always true now. */
	private boolean spawnCreeper(BotBrain b, ServerLevel level, Mannequin self, BotSettings s, BlockPos spot, boolean light) {
		for (int dy = 1; dy >= -1; dy--) {
			BlockPos p = spot.offset(0, dy, 0);
			if (!Nav.solid(level, p.below()) || !level.getBlockState(p).isAir() || !level.getBlockState(p.above()).isAir()) continue;
			// a spawn egg is used on the top face of the block below: it has to be in reach and in sight
			Vec3 top = new Vec3(p.getX() + 0.5, p.getY() + 0.01, p.getZ() + 0.5);
			if (self.getEyePosition().distanceTo(top) > 4.8 || !BotBrain.canSee(level, self, top.add(0, -0.02, 0), p.below())) continue;
			//#if MC >= 26.2
			var creeper = EntityTypes.CREEPER.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
			//#else
			//$$ var creeper = EntityType.CREEPER.create(level, EntitySpawnReason.SPAWN_ITEM_USE);
			//#endif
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
				level.playSound(null, creeper.getX(), creeper.getY(), creeper.getZ(), SoundEvents.CREEPER_PRIMED, SoundSource.HOSTILE, 1F, 0.5F);
				b.stats.inc("creeper_lit");
			}
			mine.add(creeper);
			return true;
		}
		return false;
	}
}
