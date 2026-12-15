package kr.hoyeon.practicekit.bot.nav;

import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/**
 * Moves a bot: follows A* paths over the ground, and when allowed, tunnels through stone like a player
 * (mines the two blocks in front of it, one at a time, with the time a pickaxe really needs).
 * Movement is written into xxa/zza relative to the bot's current yaw, so the bot can look at an enemy
 * while it walks somewhere else.
 */
public final class Walker {
	private List<BlockPos> path = List.of();
	private int index;
	private BlockPos plannedGoal;
	private long plannedAt = -1000;
	private Vec3 lastPos = Vec3.ZERO;
	private int stuck;
	private int digMode;            // ticks left of tunnelling instead of walking
	private BlockPos mining;        // block being broken
	private float progress;
	public String debug = "";
	private BlockPos tunnelStep;
	/** How far (blocks) the best walking path ends from the goal: big when the goal is up a cliff it can't climb. */
	public double pathGap;
	public long pathGapAt = -1000;
	/** Deepest drop it will take (BotBrain sets it from the bot's health: a long drop costs hearts). */
	public int maxDrop = 3;

	/** Where the current path ends (the closest it can walk to the goal), or null. */
	public BlockPos pathEnd() {
		return path.isEmpty() ? null : path.get(path.size() - 1);
	}

	public void reset() {
		pathGap = 0;
		path = List.of();
		index = 0;
		plannedGoal = null;
		digMode = 0;
		stuck = 0;
	}

	public boolean isMining() {
		return mining != null;
	}

	/** Sets xxa/zza so the bot moves along world direction dir (only x/z used). */
	public static void steer(LivingEntity self, Vec3 dir, float amount) {
		double len = Math.sqrt(dir.x * dir.x + dir.z * dir.z);
		if (len < 1e-4) return;
		double x = dir.x / len, z = dir.z / len;
		float yaw = self.getYRot() * Mth.DEG_TO_RAD;
		float sin = Mth.sin(yaw), cos = Mth.cos(yaw);
		self.xxa = (float) (x * cos + z * sin) * amount;
		self.zza = (float) (-x * sin + z * cos) * amount;
	}

	/** Yaw that faces from a to b. */
	public static float yawTo(Vec3 a, Vec3 b) {
		return (float) (Mth.atan2(b.z - a.z, b.x - a.x) * Mth.RAD_TO_DEG) - 90F;
	}

	/**
	 * One tick of travel toward goal. lookAlong: also turn the bot to face where it walks (when it has
	 * nothing else to look at). allowDig: may tunnel when walking does not work. tool: what it mines with.
	 * Returns true while it is still on the way.
	 */
	public boolean tick(ServerLevel level, LivingEntity self, Vec3 goal, double arriveDist, boolean sprint,
						boolean lookAlong, boolean allowDig, ItemStack tool, Consumer<Float> turnTo) {
		Vec3 pos = self.position();
		double distGoal = Math.sqrt(sq(goal.x - pos.x) + sq(goal.z - pos.z));
		if (distGoal <= arriveDist && Math.abs(goal.y - pos.y) < 2.5) {
			stopMining(level, self);
			return false;
		}
		long now = level.getGameTime();
		BlockPos goalBlock = BlockPos.containing(goal);
		BlockPos feet = self.blockPosition();

		// detect being stuck
		boolean replanNow = false;
		if (now % 20 == 0) {
			if (pos.distanceToSqr(lastPos) < 0.25 && mining == null) {
				stuck++;
				replanNow = true; // 1.11: a second without moving: plan again from where it really is (and hop)
				if (self.onGround()) self.setJumping(true);
			} else {
				stuck = 0;
			}
			lastPos = pos;
		}
		// 1.13: going round in circles - the same few blocks again and again without getting any closer: those
		// blocks are kept off (cost) for a while and another way is planned
		if (loopCheck(level, feet, goalBlock, distGoal, now)) replanNow = true;
		// knocked off the path (a hit, a pearl, water): plan again instead of walking back to a node behind it
		if (index < path.size()) {
			BlockPos n = path.get(index);
			if (sq(n.getX() + 0.5 - pos.x) + sq(n.getZ() + 0.5 - pos.z) > 9 || Math.abs(n.getY() - pos.y) > 3) replanNow = true;
		}
		if (stuck >= 2 && allowDig && digMode <= 0) {
			digMode = 100;
			stuck = 0;
		}

		if (digMode > 0) {
			digMode--;
			Vec3 target = path.size() > index ? Vec3.atBottomCenterOf(path.get(index)) : goal;
			if (target.distanceToSqr(pos) < 0.5) target = goal;
			tunnelToward(level, self, target, tool, turnTo, sprint);
			return true;
		}

		// (re)plan
		boolean goalMoved = plannedGoal == null || plannedGoal.distSqr(goalBlock) > 9;
		if (goalMoved || replanNow || now - plannedAt > 40 || index >= path.size()) {
			BlockPos clamped = clampGoal(feet, goalBlock, 40);
			path = Nav.find(level, feet, clamped, 1.5, maxDrop, avoid.isEmpty() ? null : avoid.keySet());
			index = path.size() > 1 ? 1 : 0;
			BlockPos end = path.isEmpty() ? feet : path.get(path.size() - 1);
			pathGap = Math.sqrt(end.distSqr(clamped));
			pathGapAt = now;
			plannedGoal = goalBlock;
			plannedAt = now;
			if (path.size() <= 1 && allowDig && distGoal > 2.5) {
				digMode = 60;
			}
		}

		Vec3 next;
		boolean leap = false, climbing = false;
		if (index < path.size()) {
			BlockPos n = path.get(index);
			next = Vec3.atBottomCenterOf(n);
			if (sq(next.x - pos.x) + sq(next.z - pos.z) < 0.16 && Math.abs(n.getY() - pos.y) < 1.2) {
				index++;
				if (index < path.size()) next = Vec3.atBottomCenterOf(path.get(index));
			}
			// 1.11: cut corners - head for the farthest of the next few nodes it can walk to in a straight line
			if (self.onGround() && !self.isInWater()) {
				for (int k = Math.min(path.size() - 1, index + 4); k > index; k--) {
					if (!jumpStep(k) && !jumpStep(index) && Nav.straightWalk(level, pos, path.get(k))) {
						index = k;
						next = Vec3.atBottomCenterOf(path.get(k));
						break;
					}
				}
			}
			if (index < path.size()) {
				BlockPos nb = path.get(index);
				leap = jumpStep(index);
				climbing = nb.getX() == feet.getX() && nb.getZ() == feet.getZ() && nb.getY() != feet.getY();
				if (nb.getY() > feet.getY() && self.onGround()) self.setJumping(true);
				// on a ladder with the path going up (straight up, or the exit at the top): keep climbing
				if (self.onClimbable() && nb.getY() >= feet.getY() && (climbing || nb.getY() > feet.getY() || self.horizontalCollision)) {
					climbing = nb.getY() > feet.getY() || climbing;
					self.setJumping(true);
				}
			}
		} else {
			next = goal;
		}
		if (lookAlong || leap) turnTo.accept(yawTo(pos, next));
		Vec3 dir = next.subtract(pos);
		if (climbing && next.y > pos.y) {
			// up a ladder: push toward where the climb leads (into the wall the ladder hangs on), which keeps it on
			for (int k = index + 1; k < path.size(); k++) {
				BlockPos q = path.get(k);
				if (q.getX() != feet.getX() || q.getZ() != feet.getZ()) {
					dir = Vec3.atBottomCenterOf(q).subtract(pos);
					break;
				}
			}
			steer(self, dir, 1F);
		} else if (!climbing || dir.horizontalDistanceSqr() > 0.04) {
			steer(self, dir, 1F);
		}
		if (self.horizontalCollision && self.onGround()) self.setJumping(true);
		if (self.isInWater()) self.setJumping(next.y + 0.2 > pos.y || self.horizontalCollision);
		boolean straight = Math.abs(Mth.wrapDegrees(yawTo(pos, next) - self.getYRot())) < 35;
		self.setSprinting((sprint || leap) && straight && !self.isInWater());
		if (leap && self.onGround()) {
			// a gap jump: sprint to the edge and jump off it (when the ground ahead runs out)
			Vec3 ahead = pos.add(dir.horizontal().normalize().scale(0.55));
			if (!Nav.solid(level, BlockPos.containing(ahead.x, pos.y - 0.5, ahead.z))) self.setJumping(true);
		}
		return true;
	}

	// ------------------------------------------------------------------ loops (1.13)

	/** Recent cells it walked into, with the time it entered them (oldest first). */
	private final java.util.ArrayDeque<long[]> visits = new java.util.ArrayDeque<>();
	/** Cells to keep off, and until when. */
	private final it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap avoid = new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap();
	private BlockPos lastCell, bestGoalPos;
	private double bestGoalDist = Double.MAX_VALUE;
	private long bestGoalAt;
	public int loops;

	/**
	 * True when the walk has looped: in the last 20 seconds it entered some cell 3+ times, and hasn't got closer
	 * to the goal for 6 seconds. The cells of that loop are then avoided for 15 seconds (twice as long on a second
	 * loop) - so the next plan has to find another way, and gives the old one back if there is none.
	 */
	private boolean loopCheck(ServerLevel level, BlockPos feet, BlockPos goal, double distGoal, long now) {
		avoid.long2LongEntrySet().removeIf(e -> e.getLongValue() < now);
		if (bestGoalPos == null || bestGoalPos.distSqr(goal) > 16) { // a new goal (they moved off): start over
			bestGoalPos = goal;
			bestGoalDist = distGoal;
			bestGoalAt = now;
		}
		if (distGoal < bestGoalDist - 1.0) {
			bestGoalDist = distGoal;
			bestGoalAt = now;
		}
		if (feet.equals(lastCell)) return false;
		lastCell = feet;
		visits.addLast(new long[]{feet.asLong(), now});
		while (!visits.isEmpty() && visits.peekFirst()[1] < now - 400) visits.removeFirst();
		if (now - bestGoalAt < 120 || visits.size() < 12) return false;
		it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap n = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
		boolean looped = false;
		for (long[] v : visits) if (n.addTo(v[0], 1) >= 2) looped = true;
		if (!looped) return false;
		loops++;
		long until = now + (loops > 1 ? 600 : 300);
		for (it.unimi.dsi.fastutil.longs.Long2IntMap.Entry e : n.long2IntEntrySet()) {
			if (e.getIntValue() >= 2 && !BlockPos.of(e.getLongKey()).equals(feet)) avoid.put(e.getLongKey(), until);
		}
		visits.clear();
		bestGoalAt = now; // give the new way a fair go
		bestGoalDist = distGoal;
		return true;
	}

	/** The path's step into node i is a jump over a gap (more than one block across). */
	private boolean jumpStep(int i) {
		if (i <= 0 || i >= path.size()) return false;
		BlockPos a = path.get(i - 1), b = path.get(i);
		int dx = Math.abs(a.getX() - b.getX()), dz = Math.abs(a.getZ() - b.getZ());
		return dx >= 2 || dz >= 2;
	}

	private static BlockPos clampGoal(BlockPos from, BlockPos to, int max) {
		double dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
		double d = Math.sqrt(dx * dx + dz * dz);
		if (d <= max) return to;
		double k = max / d;
		return BlockPos.containing(from.getX() + dx * k, from.getY() + Compat.clamp(dy, -max, max), from.getZ() + dz * k);
	}

	/** Walks one block at a time toward target, mining whatever blocks the way. */
	public void tunnelToward(ServerLevel level, LivingEntity self, Vec3 target, ItemStack tool, Consumer<Float> turnTo, boolean sprint) {
		Vec3 pos = self.position();
		BlockPos feet = self.blockPosition();
		double dx = target.x - pos.x, dz = target.z - pos.z;
		int ty = Mth.floor(target.y);
		// the body occupies feet and feet+1: go down when the target is below the feet, up when above the head
		int vertical = ty < feet.getY() ? -1 : ty > feet.getY() + 1 ? 1 : 0;
		boolean sideways = Math.abs(dx) >= 0.6 || Math.abs(dz) >= 0.6;
		BlockPos step;
		if (!sideways) step = feet;
		else if (tunnelStep != null && tunnelStep.distManhattan(feet) == 1 && tunnelStep.getY() == feet.getY()) {
			step = tunnelStep; // keep the chosen direction until that cell is reached (no dithering on diagonals)
		} else if (Math.abs(dx) >= Math.abs(dz)) step = feet.offset((int) Math.signum(dx), 0, 0);
		else step = feet.offset(0, 0, (int) Math.signum(dz));
		tunnelStep = sideways ? step : null;
		if (!sideways && vertical > 0) {
			digMode = 0; // straight up needs blocks to pillar with; let walking handle it
			stopMining(level, self);
			return;
		}
		if (!sideways && vertical == 0) {
			stopMining(level, self);
			return;
		}
		BlockPos dest = step.above(vertical);
		// blocks that must be clear: the destination body, plus head room for steps
		BlockPos[] need;
		if (!sideways) need = new BlockPos[]{feet.below()};                       // dig straight down
		else if (vertical > 0) need = new BlockPos[]{feet.above(2), dest, dest.above()};
		else if (vertical < 0) need = new BlockPos[]{step.above(), step, dest};
		else need = new BlockPos[]{dest.above(), dest};
		for (BlockPos p : need) {
			if (p.equals(feet) || p.equals(feet.above())) continue;
			if (Nav.solid(level, p) || Nav.danger(level.getBlockState(p))) {
				debug = "mine " + p.toShortString() + " " + level.getBlockState(p).getBlock().getDescriptionId();
				if (!breakable(level, p)) {
					debug = "blocked " + p.toShortString();
					digMode = 0; // give up tunnelling here; walking will re-plan
					stopMining(level, self);
					return;
				}
				Vec3 c = Vec3.atCenterOf(p);
				turnTo.accept(yawTo(pos, c));
				self.setXRot((float) -(Mth.atan2(c.y - self.getEyeY(), Math.sqrt(sq(c.x - pos.x) + sq(c.z - pos.z))) * Mth.RAD_TO_DEG));
				mineTick(level, self, p, tool);
				self.setSprinting(false);
				return;
			}
		}
		stopMining(level, self);
		// floor: place nothing, but never walk into a drop over lava
		if (Nav.danger(level.getBlockState(dest.below()))) {
			digMode = 0;
			return;
		}
		Vec3 c = Vec3.atBottomCenterOf(dest);
		debug = String.format(java.util.Locale.ROOT, "walk %s from %.2f,%.2f,%.2f to %.2f,%.2f,%.2f", dest.toShortString(), pos.x, pos.y, pos.z, target.x, target.y, target.z);
		turnTo.accept(yawTo(pos, c));
		steer(self, c.subtract(pos), 1F);
		if (vertical > 0 && self.onGround()) self.setJumping(true);
		self.setSprinting(sprint);
	}

	/** Breaks the block at p over time like a player would. Returns true once it is broken. */
	public boolean mineTick(ServerLevel level, LivingEntity self, BlockPos p, ItemStack tool) {
		BlockState state = level.getBlockState(p);
		if (state.isAir() || !state.getFluidState().isEmpty() && state.getCollisionShape(level, p).isEmpty()) {
			stopMining(level, self);
			return true;
		}
		if (!p.equals(mining)) {
			stopMining(level, self);
			mining = p;
			progress = 0;
		}
		float hardness = state.getDestroySpeed(level, p);
		if (hardness < 0) return false;
		float speed = tool.isEmpty() ? 1F : tool.getDestroySpeed(state);
		boolean correct = !state.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(state));
		progress += hardness == 0 ? 1F : speed / hardness / (correct ? 30F : 100F);
		if (level.getGameTime() % 4 == 0) Compat.swing(self, InteractionHand.MAIN_HAND);
		level.destroyBlockProgress(self.getId(), p, Math.min(9, (int) (progress * 10)));
		if (progress >= 1F) {
			level.destroyBlockProgress(self.getId(), p, -1);
			lastDrops = Block.getDrops(state, level, p, level.getBlockEntity(p), self, tool);
			level.destroyBlock(p, false, self);
			if (!tool.isEmpty()) tool.getItem().mineBlock(tool, level, state, p, self); // the tool wears, like a player's (1.10)
			mining = null;
			progress = 0;
			return true;
		}
		return false;
	}

	/** Items dropped by the last block mineTick finished breaking (the bot picks them up directly). */
	public List<ItemStack> lastDrops = List.of();

	public void stopMining(ServerLevel level, LivingEntity self) {
		if (mining != null) {
			level.destroyBlockProgress(self.getId(), mining, -1);
			mining = null;
			progress = 0;
		}
	}

	/** Natural blocks only: no containers or other block entities, nothing unbreakable or absurdly hard. */
	public static boolean breakable(ServerLevel level, BlockPos p) {
		BlockState s = level.getBlockState(p);
		if (s.isAir()) return true;
		if (!s.getFluidState().isEmpty() && s.getCollisionShape(level, p).isEmpty()) return false;
		if (s.hasBlockEntity()) return false;
		float h = s.getDestroySpeed(level, p);
		if (h < 0 || h > 10F) return false;
		if (s.is(Blocks.BEDROCK) || s.is(Blocks.OBSIDIAN) || s.is(Blocks.CRYING_OBSIDIAN)) return false;
		// don't open a hole into lava
		for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
			if (level.getFluidState(p.relative(d)).is(FluidTags.LAVA)) return false;
		}
		return true;
	}

	private static double sq(double v) {
		return v * v;
	}
}
