package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.bot.nav.Nav;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 2.3: where and when the lit TNT and creepers around will go off, read from how they move - the way a Creeper kit
 * player watches a TNT that was knocked into the air, or a creeper sent flying by a sword hit, and knows where it
 * comes down and when the fuse runs out.
 * <p>
 * The bot's read depends on its level: {@code skill} 0 sees only where a thing is now (and misjudges the fuse by up
 * to half a second), 1 follows the vanilla motion exactly. In between both the place and the time are off a little.
 * <p>
 * Vanilla numbers used: lit TNT - gravity 0.04, drag 0.98, on the ground x0.7 sideways and -0.5 up, power 4, blows
 * up when its fuse reaches 0. Creeper - gravity 0.08, drag 0.98 (0.91 sideways in the air, 0.546 on the ground),
 * power 3 (6 when charged), a swelling creeper stands still and goes off 30 swell ticks after it started.
 * Explosion harm at a distance d: (1 - d / (2 x power)) of the full blast (the "impact"), 0 beyond 2 x power.
 */
final class BlastSense {
	static final int CREEPER_SWELL = 30;

	record Blast(Entity src, Vec3 at, int ticks, float power, boolean own) {
		double radius() {
			return power * 2.0;
		}

		/** The share of the full blast at a point (0 outside the radius). */
		double impact(Vec3 p) {
			double d = p.distanceTo(at);
			return d >= radius() ? 0 : 1 - d / radius();
		}
	}

	private BlastSense() {
	}

	/**
	 * Every lit TNT and swelling or lit creeper within {@code range}, with where and in how many ticks it goes off as
	 * this bot reads it. {@code ownTag} marks the bot's own creepers (and its own TNT is the one it lit).
	 */
	static List<Blast> read(ServerLevel level, Entity self, double range, float skill, RandomSource rnd, String ownTag) {
		List<Blast> out = new ArrayList<>();
		AABB box = self.getBoundingBox().inflate(range);
		for (PrimedTnt tnt : level.getEntitiesOfClass(PrimedTnt.class, box)) {
			int fuse = tnt.getFuse();
			Vec3 at = simulate(level, tnt.position(), tnt.getDeltaMovement(), fuse, 0.04, 0.98, 0.98, 0.7, -0.5);
			out.add(guess(tnt, tnt.position(), at, fuse, 4F, tnt.getOwner() == self, skill, rnd));
		}
		for (Creeper c : level.getEntitiesOfClass(Creeper.class, box, c -> c.isAlive())) {
			boolean lit = c.isIgnited();
			if (!lit && c.getSwellDir() <= 0) continue;
			int left = Math.max(1, Math.round((1F - c.getSwelling(1F)) * (CREEPER_SWELL - 2)) + 2);
			Vec3 v = c.getDeltaMovement();
			// a creeper standing and swelling doesn't walk; one flying (hit, blown) follows its throw
			Vec3 at = c.onGround() && v.y <= 0.01 && v.horizontalDistanceSqr() < 0.04 ? c.position()
				: simulate(level, c.position(), v, left, 0.08, 0.98, 0.91, 0.546, 0);
			float power = c.isPowered() ? 6F : 3F;
			//#if MC >= 26.1
			out.add(guess(c, c.position(), at, left, power, c.entityTags().contains(ownTag), skill, rnd));
			//#else
			//$$ out.add(guess(c, c.position(), at, left, power, c.getTags().contains(ownTag), skill, rnd));
			//#endif
		}
		return out;
	}

	/** What a bot of this skill makes of it: the way there and the fuse, both off by more the lower the skill. */
	private static Blast guess(Entity src, Vec3 now, Vec3 at, int ticks, float power, boolean own, float skill, RandomSource rnd) {
		// (the error is fixed per thing and per bot for a while - a seed from the entity id - not new noise every tick)
		long seed = src.getId() * 31L + (src.tickCount / 20);
		RandomSource r = RandomSource.create(seed ^ rnd.nextInt(1));
		double follow = skill * skill; // a little skill reads a little of the motion
		Vec3 where = now.add(at.subtract(now).scale(follow));
		double spread = (1 - skill) * 1.5;
		where = where.add((r.nextDouble() - 0.5) * spread, 0, (r.nextDouble() - 0.5) * spread);
		int off = Math.round((float) ((r.nextDouble() - 0.5) * 2 * (1 - skill) * 10));
		return new Blast(src, where, Math.max(0, ticks + (own ? 0 : off)), power, own);
	}

	/** Moves a point the way an entity falls and slides, block collisions included (good enough for a few seconds). */
	static Vec3 simulate(ServerLevel level, Vec3 p, Vec3 v, int ticks, double gravity, double drag, double airSide, double groundSide, double bounce) {
		double x = p.x, y = p.y, z = p.z, vx = v.x, vy = v.y, vz = v.z;
		for (int i = 0; i < Math.min(ticks, 100); i++) {
			vy -= gravity;
			// sideways: stop at a wall
			if (Nav.solid(level, BlockPos.containing(x + vx, y + 0.1, z))) vx = 0;
			if (Nav.solid(level, BlockPos.containing(x, y + 0.1, z + vz))) vz = 0;
			x += vx;
			z += vz;
			// down: land on the top of a block
			boolean ground = false;
			if (vy < 0) {
				BlockPos below = BlockPos.containing(x, y + vy, z);
				if (Nav.solid(level, below)) {
					y = below.getY() + 1;
					vy = 0;
					ground = true;
				}
			} else if (Nav.solid(level, BlockPos.containing(x, y + vy + 0.98, z))) {
				vy = 0;
			}
			y += vy;
			if (y < level.getMinY() - 8) break;
			vx *= ground ? groundSide : airSide;
			vz *= ground ? groundSide : airSide;
			vy *= ground ? bounce : drag;
		}
		return new Vec3(x, y, z);
	}

	/** The share of a full blast that reaches a point from all of these that go off within {@code within} ticks. */
	static double danger(List<Blast> blasts, Vec3 p, int within) {
		double sum = 0;
		for (Blast b : blasts) if (b.ticks <= within) sum += b.impact(p);
		return sum;
	}
}
