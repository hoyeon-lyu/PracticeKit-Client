package kr.hoyeon.practicekit.bot.nav;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Walking pathfinder for practice bots (mannequins have no vanilla navigation).
 * Grid A* over block positions: walk, step up one block, drop up to three, swim on water surfaces.
 * Never steps into unloaded chunks. Returns the best partial path when the goal is out of reach.
 */
public final class Nav {
	public static final int MAX_NODES = 3000;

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
		if (!loaded(level, p)) return false;
		BlockState feet = level.getBlockState(p), head = level.getBlockState(p.above());
		if (danger(feet) || danger(head)) return false;
		if (solid(level, p) || solid(level, p.above())) return false;
		BlockPos below = p.below();
		BlockState floor = level.getBlockState(below);
		if (danger(floor)) return false;
		if (water(level, p)) return true;
		// fences and walls are taller than one block: do not stand on top of them
		if (floor.is(BlockTags.FENCES) || floor.is(BlockTags.WALLS) || floor.is(BlockTags.FENCE_GATES)) return false;
		return solid(level, below) || water(level, below);
	}

	private record Node(BlockPos pos, Node parent, double g, double f) {
	}

	/** Finds a walking path from start to (near) goal. Empty when start itself is not standable. */
	public static List<BlockPos> find(ServerLevel level, BlockPos start, BlockPos goal, double reachDist) {
		if (!standable(level, start)) {
			// a little lenient: the bot can be on a slab edge or half in a block
			if (standable(level, start.above())) start = start.above();
			else return List.of();
		}
		PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.f, b.f));
		Map<Long, Double> best = new HashMap<>();
		Node first = new Node(start, null, 0, h(start, goal));
		open.add(first);
		best.put(start.asLong(), 0.0);
		Node closest = first;
		double closestH = first.f;
		int expanded = 0;
		while (!open.isEmpty() && expanded < MAX_NODES) {
			Node cur = open.poll();
			Double known = best.get(cur.pos.asLong());
			if (known != null && known < cur.g - 1e-9) continue;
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
				expand(level, cur, cur.pos.relative(d), 1.0, goal, open, best);
			}
			// diagonals, only when both side cells are open (no corner cutting)
			int[][] diag = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
			for (int[] dd : diag) {
				BlockPos a = cur.pos.offset(dd[0], 0, 0), b = cur.pos.offset(0, 0, dd[1]);
				if (clear(level, a) && clear(level, b)) {
					expand(level, cur, cur.pos.offset(dd[0], 0, dd[1]), 1.4142, goal, open, best);
				}
			}
		}
		List<BlockPos> path = new ArrayList<>();
		for (Node n = closest; n != null; n = n.parent) path.add(n.pos);
		Collections.reverse(path);
		return path;
	}

	private static boolean clear(ServerLevel level, BlockPos p) {
		return loaded(level, p) && !solid(level, p) && !solid(level, p.above());
	}

	private static void expand(ServerLevel level, Node cur, BlockPos side, double cost, BlockPos goal,
							   PriorityQueue<Node> open, Map<Long, Double> best) {
		if (!loaded(level, side)) return;
		// same level
		if (standable(level, side)) {
			push(cur, side, cost, goal, open, best);
			return;
		}
		// step up one block (needs head room above the current spot)
		BlockPos up = side.above();
		if (standable(level, up) && !solid(level, cur.pos.above(2))) {
			push(cur, up, cost + 0.6, goal, open, best);
			return;
		}
		// drop down up to three blocks
		if (!solid(level, side) && !solid(level, side.above())) {
			for (int dy = 1; dy <= 3; dy++) {
				BlockPos down = side.below(dy);
				if (solid(level, down.above()) && dy > 1) break;
				if (standable(level, down)) {
					push(cur, down, cost + 0.2 * dy, goal, open, best);
					return;
				}
			}
		}
	}

	private static void push(Node cur, BlockPos p, double cost, BlockPos goal, PriorityQueue<Node> open, Map<Long, Double> best) {
		double g = cur.g + cost;
		Double old = best.get(p.asLong());
		if (old != null && old <= g) return;
		best.put(p.asLong(), g);
		open.add(new Node(p, cur, g, g + h(p, goal)));
	}

	private static double h(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX(), dy = a.getY() - b.getY(), dz = a.getZ() - b.getZ();
		return Math.sqrt(dx * dx + dy * dy * 1.5 + dz * dz);
	}
}
