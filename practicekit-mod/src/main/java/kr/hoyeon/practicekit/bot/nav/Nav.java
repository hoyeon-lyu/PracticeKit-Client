package kr.hoyeon.practicekit.bot.nav;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Walking pathfinder for practice bots (mannequins have no vanilla navigation). Grid A* over block positions.
 * <p>
 * Moves (1.11, rebuilt for every level of bot - good or bad, they all have to get around):
 * <ul>
 *   <li>walk, and diagonals without cutting corners</li>
 *   <li>step up one block, drop down up to three (deeper into water, which breaks the fall)</li>
 *   <li>jump gaps: over a 1- or 2-block hole to the ground beyond, also landing one lower (sprint jumps)</li>
 *   <li>climb ladders, vines, scaffolding and twisting/weeping vines up and down</li>
 *   <li>swim on and through water, at a cost: swimming is slow</li>
 * </ul>
 * Costs steer it the way a player goes: around water rather than through it, away from lava and fire next to the
 * path, off soul sand and honey. Never into lava, fire, cactus, berry bushes, powder snow, cobwebs or unloaded chunks.
 * Block lookups are cached per search, so a search costs about half what it did (and goes up to 4000 nodes).
 * Returns the best partial path when the goal is out of reach.
 */
public final class Nav {
	public static final int MAX_NODES = 4000;

	private static final int SOLID = 1, DANGER = 2, WATER = 4, CLIMB = 8, FLOOR = 16, TALL = 32, LAVA = 64, SLOW = 128, DONE = 256,
		DRIP = 512;

	private Nav() {
	}

	public static boolean loaded(ServerLevel level, BlockPos p) {
		return level.hasChunkAt(p);
	}

	public static boolean solid(ServerLevel level, BlockPos p) {
		BlockState s = level.getBlockState(p);
		return !s.getCollisionShape(level, p).isEmpty();
	}

	public static boolean danger(BlockState s) {
		return s.getFluidState().is(FluidTags.LAVA) || s.is(BlockTags.FIRE) || s.is(BlockTags.CAMPFIRES)
			|| s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH)
			|| s.is(Blocks.POWDER_SNOW) || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.COBWEB);
	}

	public static boolean water(ServerLevel level, BlockPos p) {
		return level.getFluidState(p).is(FluidTags.WATER);
	}

	/** A body (two blocks tall) can stand at p. */
	public static boolean standable(ServerLevel level, BlockPos p) {
		return new Grid(level, false).standable(p);
	}

	/** Block facts for one search, looked up once per position. */
	static final class Grid {
		final ServerLevel level;
		final Long2IntOpenHashMap cache;
		final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		int maxDrop = 3;
		it.unimi.dsi.fastutil.longs.LongSet avoid;

		Grid(ServerLevel level, boolean cached) {
			this.level = level;
			this.cache = cached ? new Long2IntOpenHashMap(8192) : null;
		}

		int flags(BlockPos p) {
			if (cache != null) {
				int f = cache.get(p.asLong());
				if (f != 0) return f;
			}
			int f = DONE;
			BlockState s = level.getBlockState(p);
			boolean collides = !s.getCollisionShape(level, p).isEmpty();
			boolean climb = s.is(BlockTags.CLIMBABLE);
			if (collides) f |= FLOOR;
			if (collides && !climb) f |= SOLID; // a ladder's plate doesn't stop the body: you stand in the ladder block
			if (climb) f |= CLIMB;
			if (danger(s)) f |= DANGER;
			if (s.getFluidState().is(FluidTags.WATER)) f |= WATER;
			if (s.getFluidState().is(FluidTags.LAVA) || s.is(BlockTags.FIRE)) f |= LAVA;
			if (s.is(BlockTags.FENCES) || s.is(BlockTags.WALLS) || s.is(BlockTags.FENCE_GATES)) f |= TALL;
			if (s.is(Blocks.SOUL_SAND) || s.is(Blocks.HONEY_BLOCK) || s.is(Blocks.SLIME_BLOCK)) f |= SLOW;
			if (s.is(Blocks.POINTED_DRIPSTONE)) f |= DRIP;
			if (cache != null) cache.put(p.asLong(), f);
			return f;
		}

		boolean is(BlockPos p, int flag) {
			return (flags(p) & flag) != 0;
		}

		boolean loaded(BlockPos p) {
			return level.hasChunkAt(p);
		}

		/** Body-sized room at p (feet and head), nothing dangerous in it. */
		boolean clear(BlockPos p) {
			return loaded(p) && !is(p, SOLID | DANGER) && !is(p.above(), SOLID | DANGER);
		}

		boolean standable(BlockPos p) {
			if (!clear(p)) return false;
			BlockPos below = p.below();
			int fl = flags(below);
			if ((fl & DANGER) != 0) return false;
			if (is(p, WATER) || is(p, CLIMB)) return true;
			if ((fl & TALL) != 0) return false; // fences and walls are taller than one block: not on top of them
			return (fl & (FLOOR | WATER)) != 0;
		}

		/** Extra cost of being at p: swimming is slow, lava or fire right beside the path is a risk, slow floors. */
		double extra(BlockPos p) {
			double c = 0;
			if (is(p, WATER)) c += 1.6;
			if (is(p.below(), SLOW)) c += 0.6;
			if (is(p, DRIP) || is(p.below(), DRIP)) c += 4.0; // pointed dripstone: no stepping (or jumping) on tips
			if (avoid != null && avoid.contains(p.asLong())) c += 6.0; // a stretch it kept going round in (Walker)
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos n = p.relative(d);
				if (is(n, LAVA) || is(n.below(), LAVA)) {
					c += 2.5;
					break;
				}
			}
			return c;
		}
	}

	private record Node(BlockPos pos, Node parent, double g, double f) {
	}

	/** Finds a walking path from start to (near) goal. Empty when start itself is not standable. */
	public static List<BlockPos> find(ServerLevel level, BlockPos start, BlockPos goal, double reachDist) {
		return find(level, start, goal, reachDist, 3);
	}

	/**
	 * maxDrop: the deepest drop onto solid ground it accepts (3 is free; every block deeper costs a heart of fall
	 * damage, so it is used only when it saves a long way round - down from a tree, off a ledge).
	 */
	public static List<BlockPos> find(ServerLevel level, BlockPos start, BlockPos goal, double reachDist, int maxDrop) {
		return find(level, start, goal, reachDist, maxDrop, null);
	}

	/** avoid: cells to keep off if there is any other way (each costs 6 more). */
	public static List<BlockPos> find(ServerLevel level, BlockPos start, BlockPos goal, double reachDist, int maxDrop,
			it.unimi.dsi.fastutil.longs.LongSet avoid) {
		Grid grid = new Grid(level, true);
		grid.maxDrop = Math.max(3, Math.min(12, maxDrop));
		grid.avoid = avoid;
		if (!grid.standable(start)) {
			// a little lenient: the bot can be on a slab edge or half in a block
			if (grid.standable(start.above())) start = start.above();
			else if (grid.standable(start.below()) && !grid.is(start.below(), SOLID)) start = start.below();
			else return List.of();
		}
		PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
		Long2DoubleOpenHashMap best = new Long2DoubleOpenHashMap(4096);
		best.defaultReturnValue(Double.MAX_VALUE);
		Node first = new Node(start, null, 0, h(start, goal));
		open.add(first);
		best.put(start.asLong(), 0.0);
		Node closest = first;
		double closestH = h(start, goal);
		int expanded = 0;
		while (!open.isEmpty() && expanded < MAX_NODES) {
			Node cur = open.poll();
			if (best.get(cur.pos.asLong()) < cur.g - 1e-9) continue;
			expanded++;
			double hh = h(cur.pos, goal);
			if (hh < closestH) {
				closestH = hh;
				closest = cur;
			}
			if (hh <= reachDist) {
				closest = cur;
				break;
			}
			for (Direction d : Direction.Plane.HORIZONTAL) {
				if (!expand(grid, cur, cur.pos.relative(d), 1.0, goal, open, best)) jumpGap(grid, cur, d, goal, open, best);
			}
			// diagonals, only when both side cells are open (no corner cutting)
			int[][] diag = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
			for (int[] dd : diag) {
				BlockPos a = cur.pos.offset(dd[0], 0, 0), b = cur.pos.offset(0, 0, dd[1]);
				if (grid.clear(a) && grid.clear(b)) expand(grid, cur, cur.pos.offset(dd[0], 0, dd[1]), 1.4142, goal, open, best);
			}
			climb(grid, cur, goal, open, best);
		}
		List<BlockPos> path = new ArrayList<>();
		for (Node n = closest; n != null; n = n.parent) path.add(n.pos);
		Collections.reverse(path);
		return path;
	}

	/** Walk, step up or drop to the side cell. False when none of them works (then a gap jump is tried). */
	private static boolean expand(Grid g, Node cur, BlockPos side, double cost, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
		if (!g.loaded(side)) return true;
		// same level
		if (g.standable(side)) {
			push(cur, side, cost + g.extra(side), goal, open, best);
			return true;
		}
		// step up one block (needs head room above the current spot)
		BlockPos up = side.above();
		if (g.standable(up) && !g.is(cur.pos.above(2), SOLID | DANGER)) {
			push(cur, up, cost + 0.8 + g.extra(up), goal, open, best);
			return true;
		}
		// drop down: up to three blocks free, deeper (to maxDrop) for a heart a block, any depth into water
		if (g.clear(side) && cost < 1.2) {
			for (int dy = 1; dy <= Math.max(8, g.maxDrop); dy++) {
				BlockPos down = side.below(dy);
				if (g.is(down.above(), SOLID | DANGER) && dy > 1) break;
				if (g.standable(down)) {
					boolean wet = g.is(down, WATER);
					if (dy > g.maxDrop && !wet) break;
					double hurt = wet ? 0 : Math.max(0, dy - 3) * 3.0;
					push(cur, down, cost + 0.3 * dy + hurt + g.extra(down), goal, open, best);
					return true;
				}
				if (g.is(down, DANGER)) break;
			}
		}
		return false;
	}

	/**
	 * A hole in front (nothing to stand on within three blocks down): jump it. Over one or two blocks of gap to
	 * ground at the same height or one lower, with head room all the way (a sprint jump covers about four blocks).
	 */
	private static void jumpGap(Grid g, Node cur, Direction d, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
		if (g.is(cur.pos, WATER) || g.is(cur.pos.above(2), SOLID | DANGER)) return;
		BlockPos c = cur.pos;
		for (int k = 1; k <= 3; k++) {
			BlockPos over = c.relative(d, k);
			if (k < 3 && (!g.clear(over) || g.is(over.above(2), SOLID | DANGER))) return; // flown through: needs room
			if (k == 1) continue; // the gap itself
			for (int dy = 0; dy >= -1; dy--) {
				BlockPos land = over.above(dy);
				if (g.standable(land) && !g.is(land, WATER)) {
					push(cur, land, k + 1.5 - dy * 0.3 + g.extra(land), goal, open, best);
					return;
				}
			}
			if (!g.clear(over)) return;
		}
	}

	/** Up or down a ladder, vine or scaffolding column. */
	private static void climb(Grid g, Node cur, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
		BlockPos up = cur.pos.above();
		if ((g.is(cur.pos, CLIMB) || g.is(up, CLIMB)) && g.clear(up) && (g.is(up, CLIMB) || g.standable(up))) {
			push(cur, up, 1.6, goal, open, best);
		}
		BlockPos down = cur.pos.below();
		if (g.is(down, CLIMB) && g.clear(down)) push(cur, down, 1.2, goal, open, best);
	}

	private static void push(Node cur, BlockPos p, double cost, BlockPos goal, PriorityQueue<Node> open, Long2DoubleOpenHashMap best) {
		double g = cur.g + cost;
		if (best.get(p.asLong()) <= g) return;
		best.put(p.asLong(), g);
		open.add(new Node(p, cur, g, g + h(p, goal)));
	}

	private static double h(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX(), dy = a.getY() - b.getY(), dz = a.getZ() - b.getZ();
		return Math.sqrt(dx * dx + dy * dy * 1.5 + dz * dz);
	}

	/** True when the body can walk straight from a to b on one level (for cutting corners off a path). */
	public static boolean straightWalk(ServerLevel level, net.minecraft.world.phys.Vec3 a, BlockPos b) {
		Grid g = new Grid(level, false);
		int y = b.getY();
		if (Math.abs(a.y - y) > 0.6) return false;
		double tx = b.getX() + 0.5, tz = b.getZ() + 0.5;
		double dx = tx - a.x, dz = tz - a.z, len = Math.sqrt(dx * dx + dz * dz);
		if (len < 1e-3) return true;
		double px = -dz / len * 0.3, pz = dx / len * 0.3; // the body's half width, both sides
		for (double t = 0; t <= len; t += 0.4) {
			double x = a.x + dx * t / len, z = a.z + dz * t / len;
			for (int side = -1; side <= 1; side++) {
				BlockPos p = BlockPos.containing(x + px * side, y, z + pz * side);
				if (!g.standable(p) || g.is(p, WATER) || g.extra(p) > 0) return false;
			}
		}
		return true;
	}
}
