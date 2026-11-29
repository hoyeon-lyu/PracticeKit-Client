package kr.hoyeon.practicekit.battlefield;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.Map;

/**
 * Remembers what every block looked like before a match touched it, in the battlefield dimensions that use a real
 * generated world (1.9): a natural map is far too big to rebuild block by block before each round, so instead
 * every block change (placed, broken, blown up, burnt, flowed into) is recorded the first time it happens — the
 * old block and its block entity data — and put back at the start of the next round and when the match ends.
 * Fed by LevelChunkMixin; only levels that are being recorded pay anything.
 */
public final class ChangeLog {
	private record Old(BlockState state, CompoundTag blockEntity) {
	}

	private static final Map<ResourceKey<Level>, Map<Long, Old>> LOGS = new HashMap<>();
	private static boolean restoring;

	private ChangeLog() {
	}

	static void start(ServerLevel level) {
		LOGS.computeIfAbsent(level.dimension(), k -> new HashMap<>());
	}

	static void stop(ServerLevel level) {
		LOGS.remove(level.dimension());
	}

	static boolean recording(ServerLevel level) {
		return LOGS.containsKey(level.dimension());
	}

	/**
	 * Called from LevelChunk.setBlockState before a block changes. Not recorded: the same block in another state
	 * (leaves, water levels, fences linking) and anything in a chunk that has been active near players for less
	 * than 3 seconds — a freshly loaded chunk settles by itself (water and lava flow, sand falls, bubble columns
	 * form), and undoing that every round would fight the game's own physics.
	 */
	public static void before(LevelChunk chunk, BlockPos pos, BlockState now) {
		if (restoring || LOGS.isEmpty() || !(chunk.getLevel() instanceof ServerLevel level)) return;
		Map<Long, Old> log = LOGS.get(level.dimension());
		if (log == null) return;
		long key = pos.asLong();
		if (log.containsKey(key)) return;
		BlockState old = chunk.getBlockState(pos);
		if (old.getBlock() == now.getBlock() || chunk.getInhabitedTime() < 60 || natural(old, now)) return;
		BlockEntity be = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
		log.put(key, new Old(old, be == null ? null : be.saveWithFullMetadata(level.registryAccess())));
	}

	/** Changes the world makes by itself all the time: bubble columns, grass and mycelium spreading, snow and ice. */
	private static boolean natural(BlockState old, BlockState now) {
		return pair(old, now, Blocks.WATER, Blocks.BUBBLE_COLUMN) || pair(old, now, Blocks.DIRT, Blocks.GRASS_BLOCK)
			|| pair(old, now, Blocks.DIRT, Blocks.MYCELIUM) || pair(old, now, Blocks.SNOW, Blocks.AIR)
			|| pair(old, now, Blocks.WATER, Blocks.ICE) || pair(old, now, Blocks.FARMLAND, Blocks.DIRT);
	}

	private static boolean pair(BlockState a, BlockState b, Block x, Block y) {
		return a.is(x) && b.is(y) || a.is(y) && b.is(x);
	}

	/** Puts every changed block back as it was. Returns how many. Keeps recording. */
	static int restore(ServerLevel level) {
		Map<Long, Old> log = LOGS.get(level.dimension());
		if (log == null || log.isEmpty()) return 0;
		int n = 0;
		restoring = true;
		try {
			BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
			for (Map.Entry<Long, Old> e : log.entrySet()) {
				p.set(e.getKey());
				Old old = e.getValue();
				// no neighbour updates: water, lava and sand must not move while the world is put back
				level.setBlock(p, old.state(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
				if (old.blockEntity() != null) {
					BlockEntity be = BlockEntity.loadStatic(p.immutable(), old.state(), old.blockEntity(), level.registryAccess());
					if (be != null) level.setBlockEntity(be);
				}
				n++;
			}
			log.clear();
		} finally {
			restoring = false;
		}
		return n;
	}
}
