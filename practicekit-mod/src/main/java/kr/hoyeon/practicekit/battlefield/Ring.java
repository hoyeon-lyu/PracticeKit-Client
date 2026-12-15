package kr.hoyeon.practicekit.battlefield;

import kr.hoyeon.practicekit.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Locale;

/**
 * The round maps (1.18), drawn after the duel arenas of PvP servers such as mcpvp.club and onlysword.xyz: one huge
 * open field inside a circular wall, gentle wide slopes only (no trees, water, tall grass, canyons or caves, and no
 * mobs), no roof at all, solid ground well below the floor but not endless, and the two sides starting at opposite
 * ends of the circle. Plain grass, desert sand or bare stone. Arrows, pearls, wind charges and the like that fly at
 * the wall are turned back inwards ({@link #pushProjectiles}).
 */
record Ring(Kind kind, int radius, long seed) implements Layout {
	enum Kind { PLAIN, DESERT, STONE }

	static final List<String> NAMES = List.of("ring_plain", "ring_desert", "ring_stone");
	static final int FLOOR_Y = Arena.FLOOR_Y;
	/** Solid ground this far under the floor, then bedrock: crystals and TNT dig, but never through. */
	static final int DEPTH = 24;
	/** The wall: 3 thick, its top 24 above the floor level (one height all round), pillars with lanterns, battlements;
	 *  then invisible barrier this much higher (above it, keepInside). */
	static final int WALL_TOP = 24, THICK = 3, PILLAR_EVERY = 16, BARRIER = 24;
	/** Projectiles closer to the wall than this are turned inwards. */
	static final double PUSH_ZONE = 8;

	static boolean is(String map) {
		return NAMES.contains(map);
	}

	static Ring of(String map, String type, long seed) {
		Kind k = switch (map) {
			case "ring_desert" -> Kind.DESERT;
			case "ring_stone" -> Kind.STONE;
			default -> Kind.PLAIN;
		};
		// "very wide": the mace and elytra kits get even more room than the rest
		int r = switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra" -> 140;
			default -> 110;
		};
		return new Ring(k, r, seed);
	}

	int bottomY() {
		return FLOOR_Y - DEPTH;
	}

	// ------------------------------------------------------------------ the ground's shape

	private int salt() {
		return Arena.salt(seed);
	}

	private static double hash(int x, int z, int s) {
		long h = x * 0x27D4EB2DL + z * 0x165667B1L + s * 0x9E3779B9L;
		h = (h ^ (h >>> 15)) * 0x85EBCA77L;
		h = (h ^ (h >>> 13)) * 0xC2B2AE3DL;
		h ^= h >>> 16;
		return (h & 0xFFFFFF) / (double) 0xFFFFFF;
	}

	/** Smooth value noise, 0..1. */
	private static double noise(double x, double z, double scale, int s) {
		double fx = x / scale, fz = z / scale;
		int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
		double tx = fx - ix, tz = fz - iz;
		tx = tx * tx * (3 - 2 * tx);
		tz = tz * tz * (3 - 2 * tz);
		double a = hash(ix, iz, s), b = hash(ix + 1, iz, s), c = hash(ix, iz + 1, s), d = hash(ix + 1, iz + 1, s);
		return (a + (b - a) * tx) + ((c + (d - c) * tx) - (a + (b - a) * tx)) * tz;
	}

	/** Raw height above FLOOR_Y: wide low hills (mirrored across x = 0, so both sides get the same ground), rising a little towards the wall. */
	private double raw(int x, int z) {
		int s = salt();
		double ax = Math.abs(x);
		double h = (noise(ax, z, 46, s) - 0.5) * 9 + (noise(ax, z, 19, s + 7) - 0.5) * 3;
		double d = Math.sqrt((double) x * x + (double) z * z);
		h += Math.max(0, d - (radius - 16)) * 0.3; // a shallow bowl
		return h;
	}

	private static final java.util.Map<Ring, int[]> HEIGHTS = new java.util.concurrent.ConcurrentHashMap<>();

	/** Height above FLOOR_Y of the ground at this column; flat around the two spawns (2.2: worked out once per map). */
	int height(int x, int z) {
		int r = radius + THICK, w = 2 * r + 1;
		if (Math.abs(x) > r || Math.abs(z) > r) return heightRaw(x, z);
		int[] h = HEIGHTS.computeIfAbsent(this, k -> {
			int[] a = new int[w * w];
			for (int ix = -r; ix <= r; ix++) for (int iz = -r; iz <= r; iz++) a[(ix + r) * w + iz + r] = heightRaw(ix, iz);
			return a;
		});
		return h[(x + r) * w + z + r];
	}

	private int heightRaw(int x, int z) {
		int sx = radius - 8;
		double spawnH = raw(sx, 0);
		double ds = Math.sqrt((double) (Math.abs(x) - sx) * (Math.abs(x) - sx) + (double) z * z);
		double w = Math.min(1, Math.max(0, (ds - 4) / 10));
		return (int) Math.round(spawnH * (1 - w) + raw(x, z) * w);
	}

	// ------------------------------------------------------------------ blocks

	private static BlockState s(Block b) {
		return b.defaultBlockState();
	}

	/** The ground block at this column, depth blocks below its surface (0 = the surface itself). */
	private BlockState ground(int x, int z, int y, int depth) {
		if (y <= bottomY()) return s(Blocks.BEDROCK);
		if (depth > 2 || depth > 0 && kind != Kind.DESERT) {
			// below the top: no patches, no noise needed (2.2: most of the blocks, so this is worth it)
			return switch (kind) {
				case PLAIN -> depth <= 3 ? s(Blocks.DIRT) : s(Blocks.STONE);
				case DESERT -> depth <= 6 ? s(Blocks.SANDSTONE) : s(Blocks.STONE);
				case STONE -> s(Blocks.STONE);
			};
		}
		double n = noise(x, z, 11, salt() + 31);
		double m = hash(x, z, salt() + 3);
		return switch (kind) {
			case PLAIN -> depth == 0 ? (m < 0.03 ? s(Blocks.COARSE_DIRT) : s(Blocks.GRASS_BLOCK))
				: depth <= 3 ? s(Blocks.DIRT) : s(Blocks.STONE);
			case DESERT -> depth <= 2 ? (depth == 0 && n > 0.78 ? s(Blocks.SMOOTH_SANDSTONE) : s(Blocks.SAND))
				: depth <= 6 ? s(Blocks.SANDSTONE) : s(Blocks.STONE);
			case STONE -> depth == 0 ? (n > 0.72 ? s(Blocks.ANDESITE) : n < 0.2 ? s(Blocks.GRAVEL) : m < 0.05 ? s(Blocks.COBBLESTONE) : s(Blocks.STONE))
				: s(Blocks.STONE);
		};
	}

	/** Where the wall's top is: one level all the way round (10-20 blocks above the ground next to it). */
	int wallTopY() {
		return FLOOR_Y + WALL_TOP;
	}

	/** Blocks along the circle at this column (for the pillars and battlements). */
	private int along(int x, int z) {
		return (int) Math.floor(Math.atan2(z, x) * radius);
	}

	/** A pillar every 16 blocks round the wall, 3 wide. */
	private boolean pillar(int x, int z) {
		return Math.floorMod(along(x, z), PILLAR_EVERY) < 3;
	}

	private boolean pillarCentre(int x, int z) {
		return Math.floorMod(along(x, z), PILLAR_EVERY) == 1;
	}

	private BlockState wallBody(int x, int y, int z, int surf) {
		int top = wallTopY();
		double m = hash(x, z, y + 55);
		boolean base = y <= surf + 1, cap = y == top, band = y == top - 1 || y == FLOOR_Y + 14;
		return switch (kind) {
			case PLAIN -> base ? s(Blocks.MOSSY_COBBLESTONE) : cap ? s(Blocks.SMOOTH_STONE) : band ? s(Blocks.POLISHED_ANDESITE)
				: m < 0.18 ? s(Blocks.MOSSY_STONE_BRICKS) : m < 0.28 ? s(Blocks.CRACKED_STONE_BRICKS) : s(Blocks.STONE_BRICKS);
			//#if MC >= 26.2
			case DESERT -> base ? s(Blocks.CUT_SANDSTONE) : cap ? s(Blocks.SMOOTH_SANDSTONE) : band ? Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.ORANGE).defaultBlockState()
			//#else
			//$$ case DESERT -> base ? s(Blocks.CUT_SANDSTONE) : cap ? s(Blocks.SMOOTH_SANDSTONE) : band ? Blocks.ORANGE_TERRACOTTA.defaultBlockState()
			//#endif
				: m < 0.2 ? s(Blocks.SMOOTH_SANDSTONE) : s(Blocks.SANDSTONE);
			case STONE -> base ? s(Blocks.COBBLED_DEEPSLATE) : cap ? s(Blocks.POLISHED_DEEPSLATE) : band ? s(Blocks.DEEPSLATE_TILES)
				: m < 0.2 ? s(Blocks.CRACKED_DEEPSLATE_BRICKS) : s(Blocks.DEEPSLATE_BRICKS);
		};
	}

	private BlockState pillarBlock(int y) {
		boolean alt = Math.floorMod(y, 4) == 0;
		return switch (kind) {
			case PLAIN -> alt ? s(Blocks.CHISELED_STONE_BRICKS) : s(Blocks.POLISHED_ANDESITE);
			case DESERT -> alt ? s(Blocks.CHISELED_SANDSTONE) : s(Blocks.CUT_SANDSTONE);
			case STONE -> alt ? s(Blocks.CHISELED_DEEPSLATE) : s(Blocks.POLISHED_DEEPSLATE);
		};
	}

	private BlockState merlon() {
		return switch (kind) {
			case PLAIN -> s(Blocks.STONE_BRICKS);
			case DESERT -> s(Blocks.CUT_SANDSTONE);
			case STONE -> s(Blocks.DEEPSLATE_BRICKS);
		};
	}

	private BlockState lantern() {
		return kind == Kind.STONE ? s(Blocks.SOUL_LANTERN) : s(Blocks.LANTERN);
	}

	/** Inside the field (INSIDE), the 1-block buttress in front of a pillar (BUTTRESS), the wall itself (WALL), outside (NONE). */
	private enum Col { INSIDE, BUTTRESS, WALL, NONE }

	private Col col(int x, int z) {
		double d = Math.sqrt((double) x * x + (double) z * z);
		if (d < radius - 1) return Col.INSIDE;
		if (d < radius) return pillar(x, z) ? Col.BUTTRESS : Col.INSIDE;
		if (d < radius + THICK) return Col.WALL;
		return Col.NONE;
	}

	/** Highest block this column wants (above it only air, or barrier up to it). */
	private int solidTop(Col c, int surf) {
		return switch (c) {
			case INSIDE -> surf;
			case BUTTRESS -> wallTopY() - 2;
			default -> wallTopY() + BARRIER;
		};
	}

	/** The block this map wants at x, y, z (inside, buttress or wall columns). */
	private BlockState want(Col c, int x, int y, int z, int surf, boolean p, boolean centre, boolean merlonCol) {
		if (y <= bottomY()) return s(Blocks.BEDROCK);
		if (y <= surf) {
			if (c == Col.INSIDE) return ground(x, z, y, surf - y);
			// under the wall: no grass (it would turn to dirt under the blocks and be "reset" every round); deeper
			// down a barrier, so nobody digs out under the wall
			return y > surf - 3 ? ground(x, z, y, surf - y + 1) : s(Blocks.BARRIER);
		}
		if (c == Col.INSIDE) return s(Blocks.AIR);
		int top = wallTopY();
		if (c == Col.BUTTRESS) return y <= top - 2 ? pillarBlock(y) : s(Blocks.AIR);
		if (y <= top) return p ? pillarBlock(y) : wallBody(x, y, z, surf);
		if (p) {
			// the pillar stands 4 above the wall, a lantern on its middle block
			if (y <= top + 4) return pillarBlock(y);
			if (y == top + 5 && centre) return lantern();
		} else if (y <= top + 2 && merlonCol) {
			return merlon(); // battlements
		}
		if (y <= top + BARRIER) return s(Blocks.BARRIER);
		return s(Blocks.AIR);
	}

	// ------------------------------------------------------------------ Layout

	@Override
	public Vec3 spawn(int i) {
		int x = (radius - 8) * (i == 0 ? -1 : 1);
		return new Vec3(x + 0.5, FLOOR_Y + height(x, 0) + 1, 0.5);
	}

	@Override
	public float spawnYaw(int i) {
		return i == 0 ? -90F : 90F;
	}

	@Override
	public void forceLoad(ServerLevel level, boolean on) {
		int min = (-radius - THICK) >> 4, max = (radius + THICK) >> 4;
		for (int cx = min; cx <= max; cx++) {
			for (int cz = min; cz <= max; cz++) level.setChunkForced(cx, cz, on);
		}
	}

	@Override
	public int build(ServerLevel level) {
		int changed = 0, r = radius + THICK, top = level.getMaxY(), bottom = bottomY();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -r; x <= r; x++) {
			for (int z = -r; z <= r; z++) {
				Col c = col(x, z);
				if (c == Col.NONE) continue;
				int surf = FLOOR_Y + height(x, z);
				// 2.2: what only depends on the column, worked out once for it rather than for every block
				boolean pil = c != Col.INSIDE && pillar(x, z), centre = pil && pillarCentre(x, z);
				boolean merlonCol = c == Col.WALL && Math.floorMod(along(x, z) / 2, 2) == 0;
				int solidTop = solidTop(c, surf);
				LevelChunk chunk = level.getChunk(x >> 4, z >> 4);
				for (int y = bottom; y <= top; y++) {
					if (y > solidTop && (y & 15) == 0) {
						// above the map: whole empty sections need no look (no roof, so this goes up to the build limit)
						LevelChunkSection sec = chunk.getSection(chunk.getSectionIndex(y));
						if (sec.hasOnlyAir()) {
							y += 15;
							continue;
						}
					}
					p.set(x, y, z);
					BlockState w = want(c, x, y, z, surf, pil, centre, merlonCol);
					if (chunk.getBlockState(p) != w) {
						level.setBlock(p, w, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						changed++;
					}
				}
			}
		}
		return changed;
	}

	@Override
	public boolean inside(Entity e) {
		double dx = e.getX() - 0.5, dz = e.getZ() - 0.5;
		double lim = radius - 0.5 - e.getBbWidth() / 2 + 0.05;
		return dx * dx + dz * dz <= lim * lim && e.getY() > bottomY();
	}

	/** Turns anything thrown or shot at the wall back towards the middle, keeping its speed. */
	void pushProjectiles(ServerLevel level) {
		// 2.2: the map's own dimension holds little more than the fight, so every projectile in it is looked at
		// (much cheaper than a search box the size of the whole map, every tick)
		for (Projectile pr : level.getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(Projectile.class), e -> true)) {
			double dx = pr.getX() - 0.5, dz = pr.getZ() - 0.5;
			double d = Math.sqrt(dx * dx + dz * dz);
			if (d < radius - PUSH_ZONE || d < 1e-3) continue;
			double ux = dx / d, uz = dz / d;
			Vec3 v = pr.getDeltaMovement();
			double out = v.x * ux + v.z * uz;
			if (v.lengthSqr() < 0.0025 || out <= 0) continue; // stuck in something, or already heading inwards
			// mirror the outward part (a little softer), plus a nudge inwards right at the wall
			double back = out * 1.7 + (d > radius - 1.5 ? 0.15 : 0);
			pr.setDeltaMovement(v.x - ux * back, v.y, v.z - uz * back);
			Compat.markVelocityChanged(pr);
		}
	}

	static String id(Kind k) {
		return "ring_" + k.name().toLowerCase(Locale.ROOT);
	}
}
