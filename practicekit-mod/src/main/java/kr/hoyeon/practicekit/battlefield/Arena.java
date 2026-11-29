package kr.hoyeon.practicekit.battlefield;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * The arena in a battlefield dimension (an empty void world): a square floor centred on 0,0 (bedrock, two dirt,
 * grass with a stone-brick edge), barrier walls and a barrier roof. The size follows the kit: open kits (bow, cart,
 * UHC, mace) get room to move, the mace kits a tall space for wind-charge jumps and elytra dives.
 * Players stand on y = {@link #STAND_Y}; the two spawns face each other along the x axis.
 */
record Arena(int half, int height) {
	static final int FLOOR_Y = 63;        // grass
	static final int STAND_Y = FLOOR_Y + 1;
	private static final int BOTTOM_Y = FLOOR_Y - 3; // bedrock

	static Arena forType(String type) {
		return switch (type) {
			case "mace", "elytra_mace", "spear_mace" -> new Arena(32, 80);
			case "bow", "tnt_cart", "uhc", "classic", "early_game", "late_game" -> new Arena(32, 24);
			case "crystal", "creeper", "trident" -> new Arena(22, 24);
			default -> new Arena(16, 16);
		};
	}

	int roofY() {
		return STAND_Y + height;
	}

	/** Spawn 0 at -x facing +x, spawn 1 at +x facing -x, 4 blocks in from the edge. */
	Vec3 spawn(int i) {
		double x = (half - 4) * (i == 0 ? -1 : 1) + 0.5;
		return new Vec3(x, STAND_Y, 0.5);
	}

	float spawnYaw(int i) {
		return i == 0 ? -90F : 90F;
	}

	private BlockState expected(int x, int y, int z) {
		int ax = Math.abs(x), az = Math.abs(z);
		if (ax > half + 1 || az > half + 1 || y < BOTTOM_Y || y > roofY()) return Blocks.AIR.defaultBlockState();
		if (ax == half + 1 || az == half + 1 || y == roofY()) return Blocks.BARRIER.defaultBlockState();
		if (y == BOTTOM_Y) return Blocks.BEDROCK.defaultBlockState();
		if (y < FLOOR_Y) return Blocks.DIRT.defaultBlockState();
		if (y == FLOOR_Y) return (ax == half || az == half) ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
		return Blocks.AIR.defaultBlockState();
	}

	/** Keeps every chunk of the arena loaded (and ticking) while a match runs, or lets them go. */
	void forceLoad(ServerLevel level, boolean on) {
		int min = (-half - 1) >> 4, max = (half + 1) >> 4;
		for (int cx = min; cx <= max; cx++) {
			for (int cz = min; cz <= max; cz++) level.setChunkForced(cx, cz, on);
		}
	}

	/**
	 * Builds the arena, or puts it back as it was before the last match (craters, placed blocks, lava, cobwebs):
	 * only blocks that differ are set. Returns how many blocks were changed.
	 */
	int build(ServerLevel level) {
		int changed = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -half - 1; x <= half + 1; x++) {
			for (int z = -half - 1; z <= half + 1; z++) {
				for (int y = BOTTOM_Y; y <= roofY(); y++) {
					p.set(x, y, z);
					BlockState want = expected(x, y, z);
					if (level.getBlockState(p) != want) {
						// no neighbour updates while rebuilding: water and lava must not flow into the new floor
						level.setBlock(p, want, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						changed++;
					}
				}
			}
		}
		return changed;
	}
}
