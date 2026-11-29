package kr.hoyeon.practicekit.battlefield;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ColorCollection;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.PipeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * The arena in a battlefield dimension (an empty void world), centred on 0,0. Since 1.9 it is built in one of
 * several themes taken from the duel arenas in the 2026 video study: a colosseum with a raised dais and a ring of
 * columns, a castle courtyard with a ruined keep and corner ramparts, a meadow with hills, trees, rocks and a pond,
 * a desert with dunes, a temple and an oasis, a snowfield with a frozen lake and ice spikes, a crimson nether with
 * giant fungi and basalt, the end with obsidian spikes and a purpur arch, and a clean tiled e-sports arena with
 * raised side decks. Every map has terrain (steps of one block, so players and the bot can walk all of it), cover
 * in small pieces (the bot walks around or jumps over them), a themed wall with a barrier above it up to the roof,
 * and scenery outside the wall (stands, towers, forest, dunes, lava, floating islands).
 * <p>
 * Everything is mirror-symmetric in x and z, so both spawns see the same arena. Only plain blocks (no block
 * entities), so {@link #build} can put it back exactly before every round. The two spawns face each other along
 * the x axis on flat pads at y = {@link #STAND_Y}.
 */
record Arena(int half, int height, Theme theme) {
	static final int FLOOR_Y = 63;
	static final int STAND_Y = FLOOR_Y + 1;
	private static final int BOTTOM_Y = FLOOR_Y - 4;
	private static final int OUTSIDE = 8; // scenery ring outside the wall
	private static final Map<Arena, Plan> PLANS = new ConcurrentHashMap<>();

	enum Theme {
		COLOSSEUM, CASTLE, MEADOW, DESERT, SNOW, NETHER, END, TILES;

		static final List<String> NAMES = Arrays.stream(values()).map(Theme::id).toList();

		static Theme byName(String name) {
			for (Theme t : values()) if (t.name().equalsIgnoreCase(name)) return t;
			return null;
		}

		String id() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** The theme a new arena gets: one that suits the kit, picked by the arena's name when several do. */
	static Theme defaultTheme(String type, String name) {
		Theme[] pool = switch (type) {
			case "crystal" -> new Theme[]{Theme.END, Theme.NETHER};
			case "mace", "elytra_mace", "firework_mace", "spear_mace" -> new Theme[]{Theme.COLOSSEUM, Theme.CASTLE};
			case "uhc", "early_game", "late_game", "classic", "creeper" -> new Theme[]{Theme.MEADOW, Theme.SNOW, Theme.DESERT};
			case "bow", "tnt_cart" -> new Theme[]{Theme.DESERT, Theme.MEADOW};
			case "trident" -> new Theme[]{Theme.SNOW, Theme.MEADOW};
			default -> new Theme[]{Theme.COLOSSEUM, Theme.CASTLE, Theme.TILES, Theme.NETHER, Theme.SNOW};
		};
		return pool[Math.floorMod(name.hashCode(), pool.length)];
	}

	static Arena of(String type, Theme theme) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace" -> new Arena(32, 80, theme);
			case "bow", "tnt_cart", "uhc", "classic", "early_game", "late_game" -> new Arena(32, 24, theme);
			case "crystal", "creeper", "trident" -> new Arena(22, 24, theme);
			default -> new Arena(16, 16, theme);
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

	/** Keeps every chunk of the arena loaded (and ticking) while a match runs, or lets them go. */
	void forceLoad(ServerLevel level, boolean on) {
		int min = (-half - 1 - OUTSIDE) >> 4, max = (half + 1 + OUTSIDE) >> 4;
		for (int cx = min; cx <= max; cx++) {
			for (int cz = min; cz <= max; cz++) level.setChunkForced(cx, cz, on);
		}
	}

	/**
	 * Builds the arena, or puts it back as it was before the last round (craters, placed blocks, lava, cobwebs,
	 * or another theme's blocks): only blocks that differ are set. Returns how many blocks were changed.
	 */
	int build(ServerLevel level) {
		Plan plan = PLANS.computeIfAbsent(this, a -> new Generator(a).generate());
		int changed = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -plan.r; x <= plan.r; x++) {
			for (int z = -plan.r; z <= plan.r; z++) {
				for (int y = BOTTOM_Y; y <= plan.top; y++) {
					p.set(x, y, z);
					BlockState want = plan.get(x, y, z);
					if (level.getBlockState(p) != want) {
						// no neighbour updates while rebuilding: water and lava must not flow, plants must not pop off
						level.setBlock(p, want, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						changed++;
					}
				}
			}
		}
		return changed;
	}

	// ================================================================== the finished layout

	private static final class Plan {
		final int r, top, w, h;
		final BlockState[] b;

		Plan(int r, int top) {
			this.r = r;
			this.top = top;
			this.w = 2 * r + 1;
			this.h = top - BOTTOM_Y + 1;
			this.b = new BlockState[w * w * h];
			Arrays.fill(b, Blocks.AIR.defaultBlockState());
		}

		boolean in(int x, int y, int z) {
			return Math.abs(x) <= r && Math.abs(z) <= r && y >= BOTTOM_Y && y <= top;
		}

		BlockState get(int x, int y, int z) {
			if (!in(x, y, z)) return Blocks.AIR.defaultBlockState();
			return b[((x + r) * w + (z + r)) * h + (y - BOTTOM_Y)];
		}

		void set(int x, int y, int z, BlockState s) {
			if (in(x, y, z)) b[((x + r) * w + (z + r)) * h + (y - BOTTOM_Y)] = s;
		}
	}

	// ================================================================== making it

	private static final class Generator {
		final int c;          // half
		final Theme t;
		final Plan p;
		final int[][] hq;     // ground height above FLOOR_Y inside the wall, by |x|, |z|

		Generator(Arena a) {
			this.c = a.half;
			this.t = a.theme;
			this.p = new Plan(a.half + 1 + OUTSIDE, a.roofY());
			this.hq = new int[c + 1][c + 1];
		}

		// ------------------------------------------------------------ small helpers

		static BlockState s(Block b) {
			return b.defaultBlockState();
		}

		static BlockState leaves(Block b) {
			return b.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true); // never decays
		}

		static BlockState color(ColorCollection<Block> set, DyeColor dye) {
			return set.pick(dye).defaultBlockState();
		}

		/** Stable pseudo-random 0..99 for a spot; symmetric when given |x| and |z|. */
		static int hash(int ax, int az, int seed) {
			int h = ax * 73856093 ^ az * 19349663 ^ seed * 83492791;
			h ^= h >>> 13;
			h *= 0x5bd1e995;
			h ^= h >>> 15;
			return Math.floorMod(h, 100);
		}

		/** Smooth value noise 0..1 (patches, hills), symmetric when given |x| and |z|. */
		static double noise(double x, double z, double scale, int seed) {
			double fx = x / scale, fz = z / scale;
			int ix = (int) Math.floor(fx), iz = (int) Math.floor(fz);
			double tx = fx - ix, tz = fz - iz;
			tx = tx * tx * (3 - 2 * tx);
			tz = tz * tz * (3 - 2 * tz);
			double a = hash(ix, iz, seed), b = hash(ix + 1, iz, seed), c = hash(ix, iz + 1, seed), d = hash(ix + 1, iz + 1, seed);
			return ((a * (1 - tx) + b * tx) * (1 - tz) + (c * (1 - tx) + d * tx) * tz) / 99.0;
		}

		/** Ground height inside the wall (0 = the spawn level), outside: 0. */
		int hAt(int x, int z) {
			int ax = Math.abs(x), az = Math.abs(z);
			return ax <= c && az <= c ? hq[ax][az] : 0;
		}

		/** The first air block above the ground at this column (inside the wall). */
		int groundY(int x, int z) {
			return FLOOR_Y + hAt(x, z) + 1;
		}

		/** Runs the action at (x, z) and its mirror images (each spot once). */
		void sym(int x, int z, BiConsumer<Integer, Integer> action) {
			action.accept(x, z);
			if (x != 0) action.accept(-x, z);
			if (z != 0) action.accept(x, -z);
			if (x != 0 && z != 0) action.accept(-x, -z);
		}

		int f(double frac) {
			return (int) Math.round(c * frac);
		}

		boolean onSpawnPad(int ax, int az) {
			return ax >= c - 7 && ax <= c - 1 && az <= 3;
		}

		void column(int x, int fromY, int toY, int z, BlockState st) {
			for (int y = fromY; y <= toY; y++) p.set(x, y, z, st);
		}

		// ------------------------------------------------------------ generation

		Plan generate() {
			heights();
			interior();
			wall();
			outside();
			features();
			// the spawn pads and the air above them stay clear whatever the features did
			for (int x = c - 6; x <= c - 2; x++) {
				for (int z = -2; z <= 2; z++) {
					column(x, STAND_Y, STAND_Y + 3, z, s(Blocks.AIR));
					column(-x, STAND_Y, STAND_Y + 3, z, s(Blocks.AIR));
				}
			}
			connect();
			return p;
		}

		/** Raw hill height for the theme; smoothed to one-block steps afterwards. */
		double rawHeight(int ax, int az) {
			double d = Math.sqrt(ax * ax + az * az);
			return switch (t) {
				case COLOSSEUM -> {
					double r = Math.max(2.5, c * 0.16);
					yield d < r ? 2 : d < r + 1.6 ? 1 : 0;
				}
				case CASTLE -> ax >= c - 5 && az >= c - 5 ? 3 : 0;                         // ramparts in the corners
				case MEADOW -> nearPond(ax, az, f(0.5), c * 0.14) ? 0 : 3.4 * noise(ax, az, 7, 1) - 0.9;
				case DESERT -> ax <= 4 && az <= 4 ? 1 : nearPond(ax, az, f(0.72), c * 0.13) ? 0
					: 3.2 * noise(ax, az, 6, 2) - 0.7;                                       // the temple platform, the oasis
				case SNOW -> d < c * 0.3 + 1 ? 0 : 3.0 * noise(ax, az, 8, 3) - 0.6;        // the frozen lake stays flat
				case NETHER -> 2.8 * noise(ax, az, 5, 4) - 0.5;
				case END -> ax <= 1 || az <= 1 ? 0 : 2.4 * noise(ax, az, 7, 5) - 0.4;      // flat cross-shaped paths
				case TILES -> az >= c - 4 ? 2 : az >= c - 6 ? 1 : 0;                      // raised side decks
			};
		}

		/** Flat ground round a pond on the z axis, so there is always a way out of the water. */
		static boolean nearPond(int ax, int az, int pz, double r) {
			double dz = az - pz;
			return Math.sqrt(ax * ax + dz * dz) < Math.max(2, r) + 2.5;
		}

		void heights() {
			for (int ax = 0; ax <= c; ax++) {
				for (int az = 0; az <= c; az++) {
					// hills fade out round the spawn pads, so nobody starts in a pit
					double pad = Math.hypot(Math.max(0, Math.max(c - 7 - ax, ax - (c - 1))), Math.max(0, az - 3));
					double raw = rawHeight(ax, az);
					if (t != Theme.CASTLE && t != Theme.TILES) raw *= Math.min(1, pad / 4.0);
					int v = (int) Math.floor(raw);
					hq[ax][az] = onSpawnPad(ax, az) ? 0 : Math.max(0, Math.min(3, v));
				}
			}
			// smooth: never more than one block up from a neighbour (walkable, and the bot can always jump it)
			boolean again = true;
			while (again) {
				again = false;
				for (int ax = 0; ax <= c; ax++) {
					for (int az = 0; az <= c; az++) {
						int min = Integer.MAX_VALUE;
						int[][] nb = {{ax - 1, az}, {ax + 1, az}, {ax, az - 1}, {ax, az + 1}};
						for (int[] n : nb) {
							int nx = Math.abs(n[0]), nz = Math.abs(n[1]); // the mirror image across the axis
							if (nx > c || nz > c) continue;
							min = Math.min(min, hq[nx][nz]);
						}
						if (hq[ax][az] > min + 1) {
							hq[ax][az] = min + 1;
							again = true;
						}
					}
				}
			}
		}

		BlockState under(int depth) {
			return switch (t) {
				case MEADOW, CASTLE, SNOW -> depth <= 2 ? s(Blocks.DIRT) : s(Blocks.STONE);
				case DESERT, COLOSSEUM -> s(Blocks.SANDSTONE);
				case NETHER -> s(Blocks.NETHERRACK);
				case END -> s(Blocks.END_STONE);
				case TILES -> s(Blocks.SMOOTH_STONE);
			};
		}

		BlockState floor(int x, int z, int h) {
			int ax = Math.abs(x), az = Math.abs(z);
			double d = Math.sqrt(ax * ax + az * az);
			double v = noise(ax, az, 4, 11), v2 = noise(ax + 50, az + 50, 5, 12);
			int n = hash(ax, az, 13);
			return switch (t) {
				case COLOSSEUM -> {
					double r = Math.max(2.5, c * 0.16);
					if (d < 1.5) yield s(Blocks.CHISELED_SANDSTONE);
					if (d < r) yield s(Blocks.CUT_SANDSTONE);
					if (d < r + 1.6) yield s(Blocks.SMOOTH_SANDSTONE);
					yield v > 0.72 ? s(Blocks.SMOOTH_SANDSTONE) : s(Blocks.SAND);
				}
				case CASTLE -> {
					if (h > 0) yield n < 20 ? s(Blocks.MOSSY_STONE_BRICKS) : s(Blocks.STONE_BRICKS);
					if (Math.max(ax, az) == keep() + 2) yield s(Blocks.COBBLESTONE);
					if (v2 > 0.66) yield s(Blocks.GRASS_BLOCK);
					if (v > 0.68) yield s(Blocks.MOSSY_STONE_BRICKS);
					yield n < 8 ? s(Blocks.CRACKED_STONE_BRICKS) : s(Blocks.STONE_BRICKS);
				}
				case MEADOW -> az <= 1 && h == 0 && n < 92 ? s(Blocks.DIRT_PATH)
					: v > 0.8 ? s(Blocks.COARSE_DIRT) : s(Blocks.GRASS_BLOCK);
				case DESERT -> {
					if (ax <= 4 && az <= 4) yield ax <= 1 && az <= 1 ? s(Blocks.CHISELED_SANDSTONE) : s(Blocks.CUT_SANDSTONE);
					yield v > 0.74 ? s(Blocks.SANDSTONE) : s(Blocks.SAND);
				}
				case SNOW -> {
					double r = c * 0.3;
					if (d < r) yield s(Blocks.PACKED_ICE);
					if (d < r + 1) yield n < 50 ? s(Blocks.PACKED_ICE) : s(Blocks.SNOW_BLOCK);
					yield s(Blocks.SNOW_BLOCK);
				}
				case NETHER -> {
					if (d < 1.5) yield s(Blocks.SHROOMLIGHT);
					if (d < 3.5) yield s(Blocks.POLISHED_BLACKSTONE_BRICKS);
					if (h >= 2) yield s(Blocks.SMOOTH_BASALT);
					yield v > 0.6 ? s(Blocks.CRIMSON_NYLIUM) : v < 0.25 ? s(Blocks.SOUL_SOIL) : s(Blocks.BLACKSTONE);
				}
				case END -> {
					if (d < 1.5) yield s(Blocks.PURPUR_PILLAR);
					if (d < 3) yield s(Blocks.PURPUR_BLOCK);
					if (ax <= 1 || az <= 1) yield s(Blocks.END_STONE_BRICKS);
					yield s(Blocks.END_STONE);
				}
				case TILES -> {
					if (h > 0) yield az == c - 6 || az == c - 4 ? s(Blocks.QUARTZ_PILLAR) : s(Blocks.SMOOTH_QUARTZ);
					if (ax >= c - 6 && ax <= c - 2 && az <= 2 && (ax == c - 6 || ax == c - 2 || az == 2))
						yield color(Blocks.CONCRETE, x < 0 ? DyeColor.BLUE : DyeColor.RED); // spawn squares
					if (Math.abs(d - 4) < 0.6 || ax == 0 && az <= 4) yield color(Blocks.CONCRETE, DyeColor.CYAN);
					if (ax % 8 == 4 && az % 8 == 4) yield s(Blocks.SEA_LANTERN);
					if (ax % 4 == 0 || az % 4 == 0) yield color(Blocks.CONCRETE, DyeColor.LIGHT_GRAY);
					yield color(Blocks.CONCRETE, DyeColor.WHITE);
				}
			};
		}

		/** Small walk-through things on the floor: flowers, grass, dead bushes, roots. */
		BlockState decor(int ax, int az) {
			int n = hash(az + 7, ax + 3, 21);
			double v = noise(ax + 20, az + 20, 3.5, 22);
			return switch (t) {
				case MEADOW -> v > 0.7 ? (n < 30 ? s(Blocks.POPPY) : n < 55 ? s(Blocks.DANDELION) : n < 70 ? s(Blocks.CORNFLOWER)
					: n < 80 ? s(Blocks.OXEYE_DAISY) : null) : n < 12 ? s(Blocks.SHORT_GRASS) : null;
				case DESERT -> n < 2 ? s(Blocks.DEAD_BUSH) : null;
				case CASTLE -> n < 3 ? s(Blocks.SHORT_GRASS) : null;
				case NETHER -> n < 4 ? s(Blocks.CRIMSON_ROOTS) : null;
				default -> null;
			};
		}

		void interior() {
			for (int x = -c; x <= c; x++) {
				for (int z = -c; z <= c; z++) {
					int h = hAt(x, z);
					int surf = FLOOR_Y + h;
					p.set(x, BOTTOM_Y, z, s(Blocks.BEDROCK));
					for (int y = BOTTOM_Y + 1; y < surf; y++) p.set(x, y, z, under(surf - y));
					BlockState fl = floor(x, z, h);
					p.set(x, surf, z, fl);
					int ax = Math.abs(x), az = Math.abs(z);
					BlockState d = onSpawnPad(ax, az) ? null : decor(ax, az);
					if (d != null && (fl.is(Blocks.GRASS_BLOCK) || fl.is(Blocks.SAND) || fl.is(Blocks.CRIMSON_NYLIUM))) p.set(x, surf + 1, z, d);
					p.set(x, p.top, z, s(Blocks.BARRIER));
				}
			}
		}

		// ------------------------------------------------------------ the wall

		int wallHeight() {
			return switch (t) {
				case TILES -> 4;
				case CASTLE, NETHER, COLOSSEUM -> 6;
				default -> 5;
			};
		}

		BlockState wallBlock(int along, int dy, int ax, int az) {
			int wh = wallHeight();
			boolean post = Math.floorMod(along, 6) == 0;
			int n = hash(ax, az, dy + 40);
			return switch (t) {
				case COLOSSEUM -> {
					int g = Math.floorMod(along, 14);
					if (g >= 6 && g <= 8 && dy <= 3) yield s(Blocks.IRON_BARS);        // gates
					if (g >= 5 && g <= 9 && dy == 4) yield s(Blocks.CHISELED_SANDSTONE);
					yield dy == wh ? s(Blocks.CUT_SANDSTONE) : dy == 1 ? s(Blocks.SANDSTONE) : s(Blocks.SMOOTH_SANDSTONE);
				}
				case CASTLE -> dy == 1 ? s(Blocks.COBBLESTONE) : n < 15 ? s(Blocks.MOSSY_STONE_BRICKS)
					: n < 25 ? s(Blocks.CRACKED_STONE_BRICKS) : s(Blocks.STONE_BRICKS);
				case MEADOW -> post ? s(Blocks.OAK_LOG) : dy <= 1 ? s(Blocks.MOSSY_COBBLESTONE) : leaves(Blocks.OAK_LEAVES);
				case DESERT -> dy == wh ? s(Blocks.CUT_SANDSTONE) : dy == 3 && post ? s(Blocks.CHISELED_SANDSTONE) : s(Blocks.SANDSTONE);
				case SNOW -> post ? s(Blocks.SPRUCE_LOG) : dy == wh ? s(Blocks.SNOW_BLOCK) : s(Blocks.SPRUCE_PLANKS);
				case NETHER -> post ? s(Blocks.BASALT) : dy == wh ? s(Blocks.CHISELED_POLISHED_BLACKSTONE)
					: n < 6 ? s(Blocks.GILDED_BLACKSTONE) : n < 25 ? s(Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS) : s(Blocks.POLISHED_BLACKSTONE_BRICKS);
				case END -> post ? s(Blocks.PURPUR_PILLAR) : dy == 1 ? s(Blocks.END_STONE_BRICKS) : s(Blocks.PURPUR_BLOCK);
				case TILES -> Math.floorMod(along, 4) == 0 ? s(Blocks.QUARTZ_PILLAR) : dy == 1 ? color(Blocks.CONCRETE, DyeColor.WHITE)
					: color(Blocks.STAINED_GLASS, DyeColor.LIGHT_GRAY);
			};
		}

		BlockState wallTop(int along) {
			if (Math.floorMod(along, 6) != 0) {
				// battlements on the castle wall
				return t == Theme.CASTLE && Math.floorMod(along, 2) == 1 ? s(Blocks.STONE_BRICKS) : null;
			}
			return switch (t) {
				case COLOSSEUM, CASTLE, DESERT, SNOW, MEADOW -> s(Blocks.LANTERN);
				case NETHER -> s(Blocks.SOUL_LANTERN);
				case END -> s(Blocks.END_ROD);
				default -> null;
			};
		}

		void wall() {
			int wr = c + 1, wh = wallHeight();
			for (int x = -wr; x <= wr; x++) {
				for (int z = -wr; z <= wr; z++) {
					int ax = Math.abs(x), az = Math.abs(z);
					if (Math.max(ax, az) != wr) continue;
					int along = ax == wr ? z : x;
					p.set(x, BOTTOM_Y, z, s(Blocks.BEDROCK));
					for (int y = BOTTOM_Y + 1; y <= FLOOR_Y; y++) p.set(x, y, z, under(FLOOR_Y + 1 - y));
					for (int dy = 1; dy <= wh; dy++) p.set(x, FLOOR_Y + dy, z, wallBlock(along, dy, ax, az));
					int y = FLOOR_Y + wh + 1;
					BlockState top = wallTop(along);
					if (top != null) p.set(x, y++, z, top);
					// can't be climbed or jumped over, up to the roof
					for (; y <= p.top; y++) p.set(x, y, z, s(Blocks.BARRIER));
				}
			}
		}

		// ------------------------------------------------------------ outside the wall

		void outside() {
			int wr = c + 1, wh = wallHeight();
			for (int x = -p.r; x <= p.r; x++) {
				for (int z = -p.r; z <= p.r; z++) {
					int ax = Math.abs(x), az = Math.abs(z);
					int m = Math.max(ax, az);
					if (m <= wr) continue;
					int d = m - wr; // 1..OUTSIDE
					int along = ax >= az ? z : x;
					boolean corner = ax > wr && az > wr;
					switch (t) {
						case COLOSSEUM -> {
							// stands rising away from the arena: seats and steps, a rim, outer columns
							int seatTop = FLOOR_Y + wh - 2 + d;
							if (d <= 6) {
								column(x, BOTTOM_Y, seatTop - 1, z, s(Blocks.SANDSTONE));
								p.set(x, seatTop, z, d % 2 == 1 ? color(Blocks.DYED_TERRACOTTA, DyeColor.ORANGE) : s(Blocks.SMOOTH_SANDSTONE));
							} else if (d == 7) {
								column(x, BOTTOM_Y, FLOOR_Y + wh + 6, z, s(Blocks.CUT_SANDSTONE));
							} else if (Math.floorMod(along, 6) == 0 && !corner) {
								column(x, BOTTOM_Y, FLOOR_Y + wh + 9, z, s(Blocks.SMOOTH_SANDSTONE));
								p.set(x, FLOOR_Y + wh + 10, z, s(Blocks.LANTERN));
							}
						}
						case CASTLE -> {
							p.set(x, BOTTOM_Y, z, s(Blocks.STONE));
							if (d <= 2) { // the moat
								column(x, BOTTOM_Y + 1, FLOOR_Y - 3, z, s(Blocks.DIRT));
								column(x, FLOOR_Y - 2, FLOOR_Y - 1, z, s(Blocks.WATER));
							} else {
								column(x, BOTTOM_Y + 1, FLOOR_Y - 1, z, s(Blocks.DIRT));
								p.set(x, FLOOR_Y - 1 + (d >= 6 ? 1 : 0), z, s(Blocks.GRASS_BLOCK));
							}
						}
						case MEADOW, SNOW -> {
							boolean snow = t == Theme.SNOW;
							int g = FLOOR_Y + (int) Math.floor(2.5 * noise(ax, az, 5, 31) + d * 0.25);
							column(x, BOTTOM_Y, g - 1, z, s(Blocks.DIRT));
							p.set(x, g, z, snow ? s(Blocks.SNOW_BLOCK) : s(Blocks.GRASS_BLOCK));
							if (!snow && hash(ax, az, 32) < 15) p.set(x, g + 1, z, s(Blocks.SHORT_GRASS));
						}
						case DESERT -> {
							int g = FLOOR_Y + (int) Math.floor(3.5 * noise(ax, az, 6, 33) + d * 0.35);
							column(x, BOTTOM_Y, g - 2, z, s(Blocks.SANDSTONE));
							column(x, g - 1, g, z, s(Blocks.SAND));
						}
						case NETHER -> {
							column(x, BOTTOM_Y, FLOOR_Y - 1, z, s(Blocks.NETHERRACK));
							double v = noise(ax, az, 4, 34);
							if (v < 0.32 && d >= 2) p.set(x, FLOOR_Y, z, s(Blocks.LAVA));
							else p.set(x, FLOOR_Y, z, v > 0.75 ? s(Blocks.CRIMSON_NYLIUM) : s(Blocks.NETHERRACK));
						}
						case END -> {
							// floating islands in the void
							double v = noise(ax, az, 4, 35);
							if (v > 0.55) column(x, FLOOR_Y - (v > 0.75 ? 3 : 2), FLOOR_Y + (v > 0.8 ? 1 : 0), z, s(Blocks.END_STONE));
						}
						case TILES -> {
							// stands: gray seats and quartz steps, sea lanterns, a glass rail on top
							int seatTop = FLOOR_Y + Math.min(d, 6);
							column(x, BOTTOM_Y, seatTop - 1, z, s(Blocks.SMOOTH_STONE));
							p.set(x, seatTop, z, d >= 7 ? s(Blocks.QUARTZ_BLOCK) : d % 2 == 1 ? color(Blocks.CONCRETE, DyeColor.GRAY)
								: Math.floorMod(along, 8) == 0 ? s(Blocks.SEA_LANTERN) : s(Blocks.SMOOTH_QUARTZ));
							if (d == OUTSIDE) p.set(x, seatTop + 1, z, color(Blocks.STAINED_GLASS, DyeColor.WHITE));
						}
					}
				}
			}
			outsideStructures();
		}

		void outsideStructures() {
			int wr = c + 1, wh = wallHeight();
			switch (t) {
				case CASTLE -> {
					// round towers on the corners and in the middle of every side
					int cc = wr + 4;
					sym(cc, cc, (x, z) -> tower(x, z, 3, FLOOR_Y + wh + 7));
					sym(cc, 0, (x, z) -> tower(x, z, 2, FLOOR_Y + wh + 4));
					sym(0, cc, (x, z) -> tower(x, z, 2, FLOOR_Y + wh + 4));
				}
				case MEADOW, SNOW -> {
					boolean snow = t == Theme.SNOW;
					// a ring of trees on a loose grid outside the wall
					for (int a = 0; a <= p.r - 2; a += 4) {
						for (int out = wr + 3; out <= p.r - 2; out += 4) {
							int jit = hash(a, out, 36) % 3 - 1;
							int h = 5 + hash(a, out, 38) % 3;
							boolean birch = hash(a, out, 39) < 35;
							int aa = Math.max(0, a + jit);
							for (int[] q : new int[][]{{out, aa}, {aa, out}}) {
								sym(q[0], q[1], (x, z) -> {
									int g = topSolid(x, z) + 1;
									if (snow) spruce(x, g, z, h + 1);
									else oak(x, g, z, h, birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG, birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES);
								});
							}
						}
					}
				}
				case DESERT -> {
					// step pyramids on the corners
					int cc = wr + 4;
					sym(cc, cc, (x, z) -> {
						for (int i = 0; i <= 4; i++) {
							for (int dx = -4 + i; dx <= 4 - i; dx++) {
								for (int dz = -4 + i; dz <= 4 - i; dz++) {
									column(x + dx, FLOOR_Y + 1, FLOOR_Y + 1 + i, z + dz, i == 4 ? s(Blocks.CHISELED_SANDSTONE) : s(Blocks.SMOOTH_SANDSTONE));
								}
							}
						}
					});
				}
				case NETHER -> {
					// basalt spikes and giant fungi
					for (int a = 0; a <= p.r; a += 6) {
						int out = wr + 3 + hash(a, 1, 41) % 3;
						int h = 4 + hash(a, 2, 42) % 5;
						sym(out, a, (x, z) -> column(x, FLOOR_Y + 1, FLOOR_Y + h, z, s(Blocks.BASALT)));
						sym(a, out, (x, z) -> column(x, FLOOR_Y + 1, FLOOR_Y + h, z, s(Blocks.BASALT)));
					}
					int cc = wr + 4;
					sym(cc, cc, (x, z) -> fungus(x, FLOOR_Y + 1, z, 9, 3));
				}
				case END -> {
					int cc = wr + 4;
					sym(cc, cc, (x, z) -> endSpike(x, FLOOR_Y - 2, z, 14));
					sym(cc + 1, 0, (x, z) -> endSpike(x, FLOOR_Y - 2, z, 10));
					sym(0, cc + 1, (x, z) -> endSpike(x, FLOOR_Y - 2, z, 10));
				}
				default -> {
				}
			}
		}

		int topSolid(int x, int z) {
			for (int y = p.top - 1; y > BOTTOM_Y; y--) {
				BlockState st = p.get(x, y, z);
				if (!st.isAir() && !st.is(Blocks.SHORT_GRASS) && !(st.getBlock() instanceof LeavesBlock)) return y;
			}
			return FLOOR_Y;
		}

		void tower(int x, int z, int radius, int top) {
			for (int dx = -radius - 1; dx <= radius + 1; dx++) {
				for (int dz = -radius - 1; dz <= radius + 1; dz++) {
					double d = Math.sqrt(dx * dx + dz * dz);
					if (d > radius + 0.5) continue;
					column(x + dx, BOTTOM_Y + 1, top, z + dz, hash(Math.abs(x + dx), Math.abs(z + dz), 43) < 18
						? s(Blocks.MOSSY_STONE_BRICKS) : s(Blocks.STONE_BRICKS));
					// battlements round the rim
					if (d > radius - 0.5 && Math.floorMod(dx + dz, 2) == 0) p.set(x + dx, top + 1, z + dz, s(Blocks.STONE_BRICKS));
				}
			}
			p.set(x, top + 1, z, s(Blocks.LANTERN));
		}

		// ------------------------------------------------------------ pieces

		void oak(int x, int y, int z, int trunk, Block log, Block leaf) {
			for (int dy = trunk - 3; dy <= trunk; dy++) {
				int r = dy >= trunk - 1 ? 1 : 2;
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (Math.abs(dx) == r && Math.abs(dz) == r && (r == 1 || hash(Math.abs(x + dx), Math.abs(z + dz), dy) < 60)) continue;
						if (p.get(x + dx, y + dy, z + dz).isAir()) p.set(x + dx, y + dy, z + dz, leaves(leaf));
					}
				}
			}
			p.set(x, y + trunk + 1, z, leaves(leaf));
			column(x, y, y + trunk - 1, z, s(log));
		}

		void spruce(int x, int y, int z, int trunk) {
			int top = y + trunk;
			for (int yy = y + 2; yy <= top + 1; yy++) {
				int fromTop = top + 1 - yy;
				int r = fromTop == 0 ? 0 : fromTop % 2 == 1 ? 1 : Math.min(2, 1 + fromTop / 3);
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (r == 2 && Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
						if (p.get(x + dx, yy, z + dz).isAir()) p.set(x + dx, yy, z + dz, leaves(Blocks.SPRUCE_LEAVES));
					}
				}
			}
			column(x, y, top - 1, z, s(Blocks.SPRUCE_LOG));
		}

		void fungus(int x, int y, int z, int stem, int capR) {
			int top = y + stem;
			for (int dy = -2; dy <= 0; dy++) {
				int r = dy == 0 ? capR - 1 : capR;
				for (int dx = -r; dx <= r; dx++) {
					for (int dz = -r; dz <= r; dz++) {
						if (Math.abs(dx) == r && Math.abs(dz) == r) continue;
						boolean rim = Math.abs(dx) == r || Math.abs(dz) == r || dy == 0;
						if (!rim) continue; // hollow underneath
						p.set(x + dx, top + dy, z + dz, hash(Math.abs(x + dx), Math.abs(z + dz), 44 + dy) < 12
							? s(Blocks.SHROOMLIGHT) : s(Blocks.NETHER_WART_BLOCK));
					}
				}
			}
			column(x, y, top - 1, z, s(Blocks.CRIMSON_STEM));
		}

		void endSpike(int x, int y, int z, int h) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (Math.abs(dx) + Math.abs(dz) == 2 && h < 6) continue; // small ones are a plus shape
					int hh = Math.abs(dx) + Math.abs(dz) == 2 ? h - 2 : h;
					column(x + dx, y, y + hh - 1, z + dz, hash(Math.abs(x + dx), Math.abs(z + dz), 45) < 12
						? s(Blocks.CRYING_OBSIDIAN) : s(Blocks.OBSIDIAN));
				}
			}
			p.set(x, y + h, z, s(Blocks.END_ROD));
		}

		/** A pillar on the ground: base, shaft, capital (base or capital may be null). */
		void pillar(int x, int z, int height, BlockState base, BlockState shaft, BlockState cap) {
			int y = groundY(x, z);
			for (int i = 0; i < height; i++) {
				BlockState st = i == 0 && base != null ? base : i == height - 1 && cap != null ? cap : shaft;
				p.set(x, y + i, z, st);
			}
		}

		void boulder(int x, int z, int seed) {
			int sx = x >= 0 ? 1 : -1, sz = z >= 0 ? 1 : -1;
			for (int dx = 0; dx <= 1; dx++) {
				for (int dz = 0; dz <= 1; dz++) {
					int bx = x + dx * sx, bz = z + dz * sz;
					int hh = dx + dz == 0 ? 2 : dx + dz == 2 ? 0 : 1;
					for (int i = 0; i < hh; i++) {
						int n = hash(Math.abs(bx), Math.abs(bz), seed + i);
						p.set(bx, groundY(bx, bz) + i, bz, n < 40 ? s(Blocks.MOSSY_COBBLESTONE) : n < 75 ? s(Blocks.COBBLESTONE) : s(Blocks.ANDESITE));
					}
				}
			}
		}

		void pond(int cx, int cz, double r, boolean reeds) {
			for (int dx = -(int) r - 2; dx <= r + 2; dx++) {
				for (int dz = -(int) r - 2; dz <= r + 2; dz++) {
					double d = Math.sqrt(dx * dx + dz * dz);
					int x = cx + dx, z = cz + dz;
					if (Math.abs(x) > c || Math.abs(z) > c) continue;
					if (d < r) {
						// water down to two below the floor, level with the ground at the edge
						column(x, FLOOR_Y + 1, FLOOR_Y + 4, z, s(Blocks.AIR));
						p.set(x, FLOOR_Y - 2, z, t == Theme.DESERT ? s(Blocks.SAND) : s(Blocks.DIRT));
						column(x, FLOOR_Y - 1, FLOOR_Y, z, s(Blocks.WATER));
						hq[Math.abs(x)][Math.abs(z)] = 0;
					} else if (d < r + 1.2 && reeds && hAt(x, z) == 0 && hash(Math.abs(x), Math.abs(z), 46) < 30) {
						p.set(x, FLOOR_Y, z, s(Blocks.SAND));
						column(x, FLOOR_Y + 1, FLOOR_Y + 2, z, s(Blocks.SUGAR_CANE));
					}
				}
			}
		}

		int keep() {
			return Math.max(3, f(0.22));
		}

		// ------------------------------------------------------------ cover and landmarks inside

		void features() {
			switch (t) {
				case COLOSSEUM -> {
					// a ring of columns: tall ones and broken ones, a fallen drum beside each broken one
					int rc = f(0.62);
					int tx = (int) Math.round(rc * Math.cos(Math.toRadians(22.5))), tz = (int) Math.round(rc * Math.sin(Math.toRadians(22.5)));
					sym(tx, tz, (x, z) -> pillar(x, z, 5, s(Blocks.CHISELED_SANDSTONE), s(Blocks.SMOOTH_SANDSTONE), s(Blocks.CUT_SANDSTONE)));
					sym(tz, tx, (x, z) -> pillar(x, z, 2, s(Blocks.CHISELED_SANDSTONE), s(Blocks.SMOOTH_SANDSTONE), null));
					sym(tz + 2, tx - 1, (x, z) -> pillar(x, z, 1, null, s(Blocks.SMOOTH_SANDSTONE), null));
					if (c >= 22) {
						// low broken walls further out on the big arenas
						int w = f(0.82);
						for (int i = 0; i < 3; i++) {
							sym(f(0.45) + i, w, (x, z) -> pillar(x, z, 1 + hash(Math.abs(x), Math.abs(z), 47) % 2, null, s(Blocks.SANDSTONE), null));
						}
					}
				}
				case CASTLE -> {
					// the ruined keep: four walls with doorways on both axes
					int k = keep();
					for (int q = 2; q <= k; q++) {
						int hh = 1 + hash(q, k, 48) % 4;
						sym(k, q, (x, z) -> wallColumn(x, z, hh));
						sym(q, k, (x, z) -> wallColumn(x, z, hh));
					}
					// hay bales, and a well on the z axis
					sym(f(0.55), f(0.5), (x, z) -> {
						pillar(x, z, 1, null, s(Blocks.HAY_BLOCK), null);
						pillar(x + (x > 0 ? 1 : -1), z, 2, null, s(Blocks.HAY_BLOCK), null);
					});
					sym(0, f(0.72), this::well);
				}
				case MEADOW -> {
					sym(0, f(0.5), (x, z) -> pond(x, z, Math.max(2, c * 0.14), false));
					sym(f(0.3), f(0.62), (x, z) -> oak(x, groundY(x, z), z, 5, Blocks.OAK_LOG, Blocks.OAK_LEAVES));
					sym(f(0.82), f(0.6), (x, z) -> oak(x, groundY(x, z), z, 6, Blocks.BIRCH_LOG, Blocks.BIRCH_LEAVES));
					sym(f(0.4), 2, (x, z) -> boulder(x, z, 49));
					sym(f(0.65), f(0.3), (x, z) -> boulder(x, z, 50));
				}
				case DESERT -> {
					// the oasis with a palm
					int oz = f(0.72);
					sym(0, oz, (x, z) -> pond(x, z, Math.max(2, c * 0.13), true));
					sym(4, oz, this::palm);
					// the temple: four pillars on the platform, lintels across the top along x
					sym(3, 3, (x, z) -> pillar(x, z, 5, s(Blocks.CHISELED_SANDSTONE), s(Blocks.CUT_SANDSTONE), s(Blocks.CHISELED_SANDSTONE)));
					for (int x = -3; x <= 3; x++) {
						p.set(x, groundY(x, 3) + 5, 3, s(Blocks.SMOOTH_SANDSTONE));
						p.set(x, groundY(x, -3) + 5, -3, s(Blocks.SMOOTH_SANDSTONE));
					}
					// broken L-shaped walls
					int w = f(0.58);
					for (int i = 0; i < 3; i++) {
						int q = i;
						sym(w + q, w, (x, z) -> pillar(x, z, q == 0 ? 3 : 2 - hash(Math.abs(x), Math.abs(z), 51) % 2, null, s(Blocks.SANDSTONE), null));
						if (q > 0) sym(w, w + q, (x, z) -> pillar(x, z, 2, null, s(Blocks.SANDSTONE), null));
					}
				}
				case SNOW -> {
					sym(f(0.55), f(0.55), (x, z) -> iceSpike(x, z, 7));
					sym(f(0.82), f(0.3), (x, z) -> iceSpike(x, z, 4));
					sym(f(0.32), f(0.82), (x, z) -> spruce(x, groundY(x, z), z, 6));
					sym(f(0.86), f(0.8), (x, z) -> spruce(x, groundY(x, z), z, 5));
					// snow-covered rocks
					sym(f(0.42), f(0.4), (x, z) -> {
						boulder(x, z, 53);
						int sx = x > 0 ? 1 : -1, sz = z > 0 ? 1 : -1;
						for (int[] o : new int[][]{{0, 0}, {sx, 0}, {0, sz}}) {
							int y = topSolid(x + o[0], z + o[1]) + 1;
							p.set(x + o[0], y, z + o[1], s(Blocks.SNOW_BLOCK));
						}
					});
				}
				case NETHER -> {
					sym(f(0.58), f(0.62), (x, z) -> fungus(x, groundY(x, z), z, 6, 2));
					sym(f(0.38), 3, (x, z) -> {
						pillar(x, z, 3, null, s(Blocks.BASALT), null);
						pillar(x + (x > 0 ? 1 : -1), z, 2, null, s(Blocks.BASALT), null);
						pillar(x, z + (z > 0 ? 1 : -1), 4, null, s(Blocks.BASALT), null);
					});
					sym(f(0.8), f(0.35), (x, z) -> pillar(x, z, 2, s(Blocks.POLISHED_BLACKSTONE_BRICKS), s(Blocks.GILDED_BLACKSTONE), null));
					// posts round the centre with soul lanterns
					sym(3, 3, (x, z) -> {
						pillar(x, z, 2, null, s(Blocks.POLISHED_BLACKSTONE_BRICKS), null);
						p.set(x, groundY(x, z) + 2, z, s(Blocks.SOUL_LANTERN));
					});
				}
				case END -> {
					sym(f(0.55), f(0.55), (x, z) -> endSpike(x, groundY(x, z), z, 6));
					sym(f(0.84), f(0.3), (x, z) -> endSpike(x, groundY(x, z), z, 3));
					sym(f(0.3), f(0.78), (x, z) -> chorus(x, z, 4));
					sym(f(0.7), f(0.86), (x, z) -> chorus(x, z, 3));
					// the purpur arch over the middle, across the path between the spawns
					sym(0, 3, (x, z) -> pillar(x, z, 4, null, s(Blocks.PURPUR_PILLAR), null));
					for (int z = -3; z <= 3; z++) p.set(0, groundY(0, z) + 4, z, s(Blocks.PURPUR_BLOCK));
					p.set(0, groundY(0, 0) + 3, 0, s(Blocks.END_ROD));
				}
				case TILES -> {
					// glass screens off the centre line, quartz pillars
					int gx = f(0.4);
					for (int q = 2; q <= 4; q++) {
						sym(gx, q, (x, z) -> pillar(x, z, 2, null, color(Blocks.STAINED_GLASS, DyeColor.LIGHT_BLUE), null));
					}
					sym(f(0.68), f(0.45), (x, z) -> {
						int sx = x > 0 ? 1 : -1, sz = z > 0 ? 1 : -1;
						for (int[] o : new int[][]{{0, 0}, {sx, 0}, {0, sz}, {sx, sz}})
							pillar(x + o[0], z + o[1], 3, null, s(Blocks.QUARTZ_PILLAR), s(Blocks.QUARTZ_BLOCK));
					});
				}
			}
		}

		void wallColumn(int x, int z, int h) {
			int y = groundY(x, z);
			for (int i = 0; i < h; i++) {
				int n = hash(Math.abs(x), Math.abs(z), 52 + i);
				p.set(x, y + i, z, n < 25 ? s(Blocks.MOSSY_STONE_BRICKS) : n < 40 ? s(Blocks.CRACKED_STONE_BRICKS) : s(Blocks.STONE_BRICKS));
			}
		}

		void well(int x, int z) {
			int y = groundY(x, z);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dz == 0) {
						p.set(x, y - 1, z, s(Blocks.WATER));
						p.set(x, y - 2, z, s(Blocks.WATER));
						p.set(x, y - 3, z, s(Blocks.COBBLESTONE));
					} else {
						p.set(x + dx, y, z + dz, s(Blocks.COBBLESTONE));
					}
				}
			}
			column(x - 1, y + 1, y + 2, z - 1, s(Blocks.OAK_FENCE));
			column(x + 1, y + 1, y + 2, z + 1, s(Blocks.OAK_FENCE));
			for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) p.set(x + dx, y + 3, z + dz, s(Blocks.OAK_PLANKS));
		}

		void palm(int x, int z) {
			int y = groundY(x, z);
			column(x, y, y + 4, z, s(Blocks.JUNGLE_LOG));
			int top = y + 5;
			p.set(x, top, z, leaves(Blocks.JUNGLE_LEAVES));
			for (int[] o : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
				p.set(x + o[0], top, z + o[1], leaves(Blocks.JUNGLE_LEAVES));
				p.set(x + 2 * o[0], top, z + 2 * o[1], leaves(Blocks.JUNGLE_LEAVES));
				p.set(x + 3 * o[0], top - 1, z + 3 * o[1], leaves(Blocks.JUNGLE_LEAVES));
			}
		}

		void iceSpike(int x, int z, int h) {
			int y = groundY(x, z);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					int hh = dx == 0 && dz == 0 ? h : Math.abs(dx) + Math.abs(dz) == 1 ? Math.max(1, h / 2) : h >= 6 ? 1 : 0;
					if (hh > 0) column(x + dx, y, y + hh - 1, z + dz, s(Blocks.PACKED_ICE));
				}
			}
		}

		void chorus(int x, int z, int h) {
			int y = groundY(x, z);
			column(x, y, y + h - 2, z, s(Blocks.CHORUS_PLANT));
			p.set(x, y + h - 1, z, s(Blocks.CHORUS_FLOWER));
			int side = y + h / 2;
			int sx = x > 0 ? 1 : -1;
			p.set(x + sx, side, z, s(Blocks.CHORUS_PLANT));
			p.set(x + sx, side + 1, z, s(Blocks.CHORUS_FLOWER));
		}

		/** Fences, iron bars, glass panes and chorus plants link to their neighbours (built without block updates). */
		void connect() {
			for (int x = -p.r; x <= p.r; x++) {
				for (int z = -p.r; z <= p.r; z++) {
					for (int y = BOTTOM_Y; y <= p.top; y++) {
						BlockState st = p.get(x, y, z);
						if (st.getBlock() instanceof CrossCollisionBlock) {
							p.set(x, y, z, st
								.setValue(CrossCollisionBlock.NORTH, links(p.get(x, y, z - 1)))
								.setValue(CrossCollisionBlock.SOUTH, links(p.get(x, y, z + 1)))
								.setValue(CrossCollisionBlock.WEST, links(p.get(x - 1, y, z)))
								.setValue(CrossCollisionBlock.EAST, links(p.get(x + 1, y, z))));
						} else if (st.is(Blocks.CHORUS_PLANT)) {
							BlockState below = p.get(x, y - 1, z);
							p.set(x, y, z, st
								.setValue(PipeBlock.UP, chorusLink(p.get(x, y + 1, z)))
								.setValue(PipeBlock.DOWN, chorusLink(below) || below.is(Blocks.END_STONE) || below.is(Blocks.END_STONE_BRICKS))
								.setValue(PipeBlock.NORTH, chorusLink(p.get(x, y, z - 1)))
								.setValue(PipeBlock.SOUTH, chorusLink(p.get(x, y, z + 1)))
								.setValue(PipeBlock.WEST, chorusLink(p.get(x - 1, y, z)))
								.setValue(PipeBlock.EAST, chorusLink(p.get(x + 1, y, z))));
						}
					}
				}
			}
		}

		static boolean links(BlockState n) {
			return n.getBlock() instanceof CrossCollisionBlock || n.canOcclude() && !n.is(Blocks.BARRIER);
		}

		static boolean chorusLink(BlockState n) {
			return n.is(Blocks.CHORUS_PLANT) || n.is(Blocks.CHORUS_FLOWER);
		}
	}
}
