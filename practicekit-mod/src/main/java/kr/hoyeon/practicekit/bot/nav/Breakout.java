package kr.hoyeon.practicekit.bot.nav;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.Function;

/**
 * Digging out of a wall or a box (1.9). When the bot is stuck, this looks at the blocks around it and asks: if I
 * broke some of these, could I walk on toward the target? A small search over the cells near the bot (walk, step
 * up, step down) where every move may cost the time it takes to break the blocks in the way with the best tool it
 * carries; the cheapest way out that the walking pathfinder can carry on from wins - and only if it is worth it
 * (not too many blocks, not too slow, nothing unbreakable, never opening into lava or a drop into the void).
 */
public final class Breakout {
	/** Horizontal search radius around the bot, and how far up or down it may dig. */
	static final int RADIUS = 4, UP = 2, DOWN = 2;
	/** A plan that needs longer than this (in ticks of digging) is not worth it. */
	public static final int MAX_TICKS = 160;
	public static final int MAX_BLOCKS = 6;

	/** The way out: cells to walk through, in order, and the blocks to break, in order. */
	public record Plan(List<BlockPos> cells, List<BlockPos> breaks, int ticks) {
	}

	private record Node(BlockPos pos, Node parent, double g, List<BlockPos> breaks, int ticks) {
	}

	private Breakout() {
	}

	/** Ticks it takes to break the block at p with the best of the given tools; -1 when it must not be broken. */
	public static int breakTicks(ServerLevel level, BlockPos p, List<ItemStack> tools) {
		BlockState st = level.getBlockState(p);
		if (st.getCollisionShape(level, p).isEmpty() && !Nav.danger(st)) return 0;
		if (!Walker.breakable(level, p)) return -1;
		float hardness = st.getDestroySpeed(level, p);
		if (hardness == 0) return 1;
		float best = 0;
		for (ItemStack tool : tools) {
			float speed = tool.isEmpty() ? 1F : tool.getDestroySpeed(st);
			boolean correct = !st.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(st));
			best = Math.max(best, speed / hardness / (correct ? 30F : 100F));
		}
		return best <= 0 ? -1 : (int) Math.ceil(1F / best);
	}

	/** The tool (from `tools`) that breaks the block at p fastest. */
	public static ItemStack bestTool(ServerLevel level, BlockPos p, List<ItemStack> tools) {
		BlockState st = level.getBlockState(p);
		ItemStack best = ItemStack.EMPTY;
		float bestSpeed = 1F;
		for (ItemStack tool : tools) {
			if (tool.isEmpty()) continue;
			float speed = tool.getDestroySpeed(st);
			boolean correct = !st.requiresCorrectToolForDrops() || tool.isCorrectToolForDrops(st);
			if (!correct) speed /= 3.33F;
			if (speed > bestSpeed) {
				bestSpeed = speed;
				best = tool;
			}
		}
		return best;
	}

	/**
	 * Plans a way out from `start` (the bot's feet) toward `goal`. `pathOk` says whether the walking pathfinder can
	 * carry on from a cell (it is called for a few of the best candidates only). Null when nothing is worth it.
	 */
	public static Plan plan(ServerLevel level, BlockPos start, BlockPos goal, List<ItemStack> tools, Function<BlockPos, Boolean> pathOk) {
		return plan(level, start, goal, tools, pathOk, MAX_TICKS);
	}

	/** maxTicks: how much digging it is willing to do (more the longer it has been stuck with nothing better). */
	public static Plan plan(ServerLevel level, BlockPos start, BlockPos goal, List<ItemStack> tools, Function<BlockPos, Boolean> pathOk, int maxTicks) {
		PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.g, b.g));
		Map<Long, Double> best = new HashMap<>();
		// standing inside a block: the feet and head blocks are the first to go
		List<BlockPos> first = new ArrayList<>();
		int firstTicks = 0;
		for (BlockPos p : new BlockPos[]{start.above(), start}) {
			int t = breakTicks(level, p, tools);
			if (t < 0) return null;
			if (t > 0) {
				first.add(p);
				firstTicks += t;
			}
		}
		open.add(new Node(start, null, firstTicks, first, firstTicks));
		best.put(start.asLong(), (double) firstTicks);
		double startDist = dist(start, goal);
		List<Node> exits = new ArrayList<>();
		int expanded = 0;
		while (!open.isEmpty() && expanded < 600) {
			Node cur = open.poll();
			Double known = best.get(cur.pos.asLong());
			if (known != null && known < cur.g - 1e-9) continue;
			expanded++;
			// an exit: some digging done, standing free, and closer to the goal than where it started (or open sky)
			if (!cur.breaks.isEmpty() && Nav.standable(level, cur.pos) && dist(cur.pos, goal) < startDist + 1) exits.add(cur);
			for (Direction d : Direction.Plane.HORIZONTAL) {
				for (int dy = -1; dy <= 1; dy++) step(level, cur, cur.pos.relative(d).above(dy), dy, start, tools, open, best, maxTicks);
			}
		}
		if (exits.isEmpty()) return null;
		// cheapest first, nearer the goal breaking ties; check the walking path from the best few
		exits.sort((a, b) -> Double.compare(a.g + 2 * dist(a.pos, goal), b.g + 2 * dist(b.pos, goal)));
		Node fallback = null;
		for (int i = 0; i < Math.min(6, exits.size()); i++) {
			Node n = exits.get(i);
			if (pathOk.apply(n.pos)) return toPlan(n);
			if (fallback == null && dist(n.pos, goal) < startDist - 2) fallback = n;
		}
		// no full path from any of them: still worth it if it gets clearly closer
		return fallback != null ? toPlan(fallback) : null;
	}

	private static void step(ServerLevel level, Node cur, BlockPos next, int dy, BlockPos start, List<ItemStack> tools,
			PriorityQueue<Node> open, Map<Long, Double> best, int maxTicks) {
		if (Math.abs(next.getX() - start.getX()) > RADIUS || Math.abs(next.getZ() - start.getZ()) > RADIUS) return;
		if (next.getY() - start.getY() > UP || start.getY() - next.getY() > DOWN) return;
		if (!Nav.loaded(level, next)) return;
		// a floor to stand on: never dig into a drop, the void, or lava
		BlockPos floor = next.below();
		BlockState fl = level.getBlockState(floor);
		if (Nav.danger(fl) || !Nav.solid(level, floor) && !Nav.water(level, floor)) return;
		if (Nav.danger(level.getBlockState(next)) && !level.getBlockState(next).is(net.minecraft.world.level.block.Blocks.COBWEB)) return;
		// what has to be broken: feet and head of the next cell, plus the block over our head when stepping up
		// (we jump through it) or over the next cell's head when stepping down (we walk through it first)
		List<BlockPos> need = new ArrayList<>(List.of(next.above(), next));
		if (dy > 0) need.add(0, cur.pos.above(2));
		if (dy < 0) need.add(0, next.above(2));
		List<BlockPos> breaks = new ArrayList<>(cur.breaks);
		int ticks = cur.ticks;
		for (BlockPos p : need) {
			if (breaks.contains(p)) continue;
			int t = breakTicks(level, p, tools);
			if (t < 0) return;
			if (t > 0) {
				breaks.add(p);
				ticks += t;
			}
		}
		if (breaks.size() > MAX_BLOCKS || ticks > maxTicks) return;
		double g = ticks + (cur.g - cur.ticks) + (dy != 0 ? 1.5 : 1.0);
		Double known = best.get(next.asLong());
		if (known != null && known <= g) return;
		best.put(next.asLong(), g);
		open.add(new Node(next, cur, g, breaks, ticks));
	}

	private static Plan toPlan(Node n) {
		List<BlockPos> cells = new ArrayList<>();
		for (Node x = n; x != null; x = x.parent) cells.add(x.pos);
		Collections.reverse(cells);
		return new Plan(cells, List.copyOf(new LinkedHashSet<>(n.breaks)), n.ticks);
	}

	private static double dist(BlockPos a, BlockPos b) {
		double dx = a.getX() - b.getX(), dy = a.getY() - b.getY(), dz = a.getZ() - b.getZ();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}
}
