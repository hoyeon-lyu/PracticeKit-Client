package kr.hoyeon.practicekit.battlefield;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
//#if MC >= 26.2
import net.minecraft.world.level.block.ColorCollection;
//#else
//#endif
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
record Arena(int half, int height, int depth, Theme theme, long seed) implements Layout {
	static final int FLOOR_Y = 63;
	static final int STAND_Y = FLOOR_Y + 1;
	private static final int OUTSIDE = 8; // scenery ring outside the wall
	private static final Map<Arena, Plan> PLANS = new ConcurrentHashMap<>();
	/**
	 * The battlefield's seed while its plan is generated (1.9): every noise, hash and Poisson draw mixes it in, so
	 * another seed gives other hills, trees, rocks and patches (still mirror-symmetric, still the theme's map).
	 */
	private static final ThreadLocal<Integer> SALT = ThreadLocal.withInitial(() -> 0);

	static int salt(long seed) {
		long z = seed * 0x9E3779B97F4A7C15L;
		return (int) (z ^ (z >>> 32));
	}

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

	/** The built arenas still offered next to the natural maps (1.9): the man-made ones. */
	static final List<String> BUILT = List.of("colosseum", "castle", "tiles");

	/** The theme a new arena gets: one that suits the kit, picked by the arena's name when several do. */
	static Theme defaultTheme(String type, String name) {
		Theme[] pool = switch (type) {
			case "crystal" -> new Theme[]{Theme.END, Theme.NETHER};
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra" -> new Theme[]{Theme.COLOSSEUM, Theme.CASTLE};
			case "uhc", "shieldless_uhc", "early_game", "late_game", "classic", "creeper", "og_vanilla" -> new Theme[]{Theme.MEADOW, Theme.SNOW, Theme.DESERT};
			case "bow", "tnt_cart" -> new Theme[]{Theme.DESERT, Theme.MEADOW};
			case "trident" -> new Theme[]{Theme.SNOW, Theme.MEADOW};
			default -> new Theme[]{Theme.COLOSSEUM, Theme.CASTLE, Theme.TILES, Theme.NETHER, Theme.SNOW};
		};
		return pool[Math.floorMod(name.hashCode(), pool.length)];
	}

	/**
	 * Size by kit (1.9): mace kits get a wide arena with a lot of air above it (wind charge jumps, elytra dives),
	 * crystal a wide one with deep ground under the floor (explosions dig craters), the long-range kits a wide flat
	 * one, the rest a compact one.
	 */
	static Arena of(String type, Theme theme, long seed) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra" -> new Arena(40, 120, 5, theme, seed);
			case "crystal" -> new Arena(32, 32, 24, theme, seed);
			case "bow", "tnt_cart", "uhc", "shieldless_uhc", "classic", "early_game", "late_game", "og_vanilla" -> new Arena(32, 24, 5, theme, seed);
			case "creeper", "trident" -> new Arena(22, 24, 6, theme, seed);
			default -> new Arena(16, 16, 4, theme, seed);
		};
	}

	int bottomY() {
		return FLOOR_Y - depth;
	}

	int roofY() {
		return STAND_Y + height;
	}

	/** Spawn 0 at -x facing +x, spawn 1 at +x facing -x, 4 blocks in from the edge. */
	@Override
	public Vec3 spawn(int i) {
		double x = (half - 4) * (i == 0 ? -1 : 1) + 0.5;
		return new Vec3(x, STAND_Y, 0.5);
	}

	@Override
	public float spawnYaw(int i) {
		return i == 0 ? -90F : 90F;
	}

	/** Within the wall, above the floor and under the roof (the ground inside the wall is blocks -half..half). */
	@Override
	public boolean inside(net.minecraft.world.entity.Entity e) {
		double lim = half + 0.5 - e.getBbWidth() / 2 + 0.05;
		return Math.abs(e.getX() - 0.5) <= lim && Math.abs(e.getZ() - 0.5) <= lim
			&& e.getY() > bottomY() && e.getY() + e.getBbHeight() <= roofY() + 0.05;
	}

	/** Keeps every chunk of the arena loaded (and ticking) while a match runs, or lets them go. */
	@Override
	public void forceLoad(ServerLevel level, boolean on) {
		int min = (-half - 1 - OUTSIDE) >> 4, max = (half + 1 + OUTSIDE) >> 4;
		for (int cx = min; cx <= max; cx++) {
			for (int cz = min; cz <= max; cz++) level.setChunkForced(cx, cz, on);
		}
	}

	/**
	 * Builds the arena, or puts it back as it was before the last round (craters, placed blocks, lava, cobwebs,
	 * or another theme's blocks): only blocks that differ are set. Returns how many blocks were changed.
	 */
	@Override
	public int build(ServerLevel level) {
		Plan plan = PLANS.computeIfAbsent(this, a -> {
			SALT.set(salt(a.seed));
			try {
				return new Generator(a).generate();
			} finally {
				SALT.remove();
			}
		});
		int changed = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -plan.r; x <= plan.r; x++) {
			for (int z = -plan.r; z <= plan.r; z++) {
				for (int y = plan.bottom; y <= plan.top; y++) {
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
		final int r, bottom, top, w, h;
		final BlockState[] b;

		Plan(int r, int bottom, int top) {
			this.r = r;
			this.bottom = bottom;
			this.top = top;
			this.w = 2 * r + 1;
			this.h = top - bottom + 1;
			this.b = new BlockState[w * w * h];
			Arrays.fill(b, Blocks.AIR.defaultBlockState());
		}

		boolean in(int x, int y, int z) {
			return Math.abs(x) <= r && Math.abs(z) <= r && y >= bottom && y <= top;
		}

		BlockState get(int x, int y, int z) {
			if (!in(x, y, z)) return Blocks.AIR.defaultBlockState();
			return b[((x + r) * w + (z + r)) * h + (y - bottom)];
		}

		void set(int x, int y, int z, BlockState s) {
			if (in(x, y, z)) b[((x + r) * w + (z + r)) * h + (y - bottom)] = s;
		}
	}

	// ================================================================== making it

	private static final class Generator {
		final int c;          // half
		final Theme t;
		final Plan p;
		final int bottomY;     // the bedrock layer
		final int[][] hq;     // ground height above FLOOR_Y inside the wall, by |x|, |z|

		Generator(Arena a) {
			this.c = a.half;
			this.t = a.theme;
			this.bottomY = a.bottomY();
			this.p = new Plan(a.half + 1 + OUTSIDE, bottomY, a.roofY());
			this.hq = new int[c + 1][c + 1];
		}

		// ------------------------------------------------------------ small helpers

		static BlockState s(Block b) {
			return b.defaultBlockState();
		}

		static BlockState leaves(Block b) {
			return b.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true); // never decays
		}

		//#if MC >= 26.2
		static BlockState color(ColorCollection<Block> set, DyeColor dye) {
			return set.pick(dye).defaultBlockState();
		//#else
		//$$ static BlockState color(String family, DyeColor dye) {
		//$$ 	String path = dye.getName() + "_" + family;
		//$$ 	return net.minecraft.core.registries.BuiltInRegistries.BLOCK
		//$$ 		.getValue(net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft", path)).defaultBlockState();
		//#endif
		}

		/** Stable pseudo-random 0..99 for a spot; symmetric when given |x| and |z|. */
		static int hash(int ax, int az, int seed) {
			int h = ax * 73856093 ^ az * 19349663 ^ (seed + SALT.get()) * 83492791;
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

		// ---- natural generation: gradient noise, fBm, domain warping, ridged noise, 3D noise, Poisson disks
		// (the usual heightmap toolkit: Perlin's gradient noise summed in octaves as fractional Brownian motion,
		// with the input coordinates warped by more fBm to break up its regularity; Bridson's Poisson disk
		// sampling for spacing trees and rocks). Every map is evaluated on |x|, |z| so it stays mirror-symmetric.

		static int hashInt(int x, int z, int seed) {
			int h = x * 0x27d4eb2d ^ z * 0x165667b1 ^ (seed + SALT.get()) * 0x5bd1e995;
			h ^= h >>> 15;
			h *= 0x85ebca6b;
			h ^= h >>> 13;
			h *= 0xc2b2ae35;
			return h ^ h >>> 16;
		}

		/** Perlin-style gradient noise, about -1..1. */
		static double gradient(double x, double z, int seed) {
			int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
			double fx = x - ix, fz = z - iz;
			double u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10); // quintic fade
			double n00 = dot(ix, iz, seed, fx, fz), n10 = dot(ix + 1, iz, seed, fx - 1, fz);
			double n01 = dot(ix, iz + 1, seed, fx, fz - 1), n11 = dot(ix + 1, iz + 1, seed, fx - 1, fz - 1);
			double a = n00 + (n10 - n00) * u, b = n01 + (n11 - n01) * u;
			return (a + (b - a) * v) * 1.41;
		}

		private static double dot(int ix, int iz, int seed, double dx, double dz) {
			double ang = (hashInt(ix, iz, seed) & 0xffff) * (Math.PI * 2 / 65536.0);
			return Math.cos(ang) * dx + Math.sin(ang) * dz;
		}

		/** Fractional Brownian motion: octaves of gradient noise, each twice as fine and half as strong. 0..1. */
		static double fbm(double x, double z, double scale, int seed, int octaves) {
			double sum = 0, amp = 1, norm = 0, fq = 1 / scale;
			for (int i = 0; i < octaves; i++) {
				sum += amp * gradient(x * fq, z * fq, seed + i * 1013);
				norm += amp;
				amp *= 0.5;
				fq *= 2;
			}
			return Math.max(0, Math.min(1, 0.5 + 0.5 * sum / norm));
		}

		/** fBm read at a position pushed around by two more fBm fields (domain warping): less regular, more natural. */
		static double warped(double x, double z, double scale, int seed) {
			double qx = fbm(x + 5.2, z + 1.3, scale, seed + 7001, 3) - 0.5;
			double qz = fbm(x + 1.7, z + 9.2, scale, seed + 7919, 3) - 0.5;
			return fbm(x + qx * scale * 1.2, z + qz * scale * 1.2, scale, seed, 4);
		}

		/** Ridged noise (1 - |n|): sharp crests, for dunes. 0..1. */
		static double ridged(double x, double z, double scale, int seed) {
			double sum = 0, amp = 1, norm = 0, fq = 1 / scale;
			for (int i = 0; i < 3; i++) {
				sum += amp * (1 - Math.abs(gradient(x * fq, z * fq, seed + i * 977)));
				norm += amp;
				amp *= 0.5;
				fq *= 2;
			}
			return sum / norm;
		}

		/** Smooth 3D value noise 0..1 (pockets of other stone in the deep ground). */
		static double noise3(double x, double y, double z, double scale, int seed) {
			double fx = x / scale, fy = y / scale, fz = z / scale;
			int ix = (int) Math.floor(fx), iy = (int) Math.floor(fy), iz = (int) Math.floor(fz);
			double tx = fx - ix, ty = fy - iy, tz = fz - iz;
			tx = tx * tx * (3 - 2 * tx);
			ty = ty * ty * (3 - 2 * ty);
			tz = tz * tz * (3 - 2 * tz);
			double r = 0;
			for (int dx = 0; dx <= 1; dx++) {
				for (int dy = 0; dy <= 1; dy++) {
					for (int dz = 0; dz <= 1; dz++) {
						double w = (dx == 1 ? tx : 1 - tx) * (dy == 1 ? ty : 1 - ty) * (dz == 1 ? tz : 1 - tz);
						r += w * ((hashInt(ix + dx, iz + dz, seed + (iy + dy) * 7919) & 0xffff) / 65535.0);
					}
				}
			}
			return r;
		}

		/**
		 * Bridson's Poisson disk sampling in the quarter [lo, hi]^2: random points no closer than r to each other
		 * (evenly spread but not on a grid, like trees in a real wood). Deterministic per seed.
		 */
		static java.util.List<double[]> poisson(double lo, double hi, double r, long seed) {
			java.util.Random rnd = new java.util.Random(seed + SALT.get() * 0x2545F4914F6CDD1DL);
			double cell = r / Math.sqrt(2);
			int n = (int) Math.ceil((hi - lo) / cell) + 1;
			double[][] grid = new double[n * n][];
			java.util.List<double[]> out = new java.util.ArrayList<>(), active = new java.util.ArrayList<>();
			double[] first = {lo + rnd.nextDouble() * (hi - lo), lo + rnd.nextDouble() * (hi - lo)};
			out.add(first);
			active.add(first);
			grid[(int) ((first[0] - lo) / cell) * n + (int) ((first[1] - lo) / cell)] = first;
			while (!active.isEmpty()) {
				int i = rnd.nextInt(active.size());
				double[] a = active.get(i);
				boolean found = false;
				for (int k = 0; k < 30 && !found; k++) {
					double ang = rnd.nextDouble() * Math.PI * 2, d = r * (1 + rnd.nextDouble()); // the annulus r..2r
					double px = a[0] + Math.cos(ang) * d, pz = a[1] + Math.sin(ang) * d;
					if (px < lo || pz < lo || px > hi || pz > hi) continue;
					int gx = (int) ((px - lo) / cell), gz = (int) ((pz - lo) / cell);
					boolean ok = true;
					for (int u = Math.max(0, gx - 2); u <= Math.min(n - 1, gx + 2) && ok; u++) {
						for (int w = Math.max(0, gz - 2); w <= Math.min(n - 1, gz + 2) && ok; w++) {
							double[] q = grid[u * n + w];
							if (q != null && (q[0] - px) * (q[0] - px) + (q[1] - pz) * (q[1] - pz) < r * r) ok = false;
						}
					}
					if (ok) {
						double[] pt = {px, pz};
						out.add(pt);
						active.add(pt);
						grid[gx * n + gz] = pt;
						found = true;
					}
				}
				if (!found) active.remove(i);
			}
			return out;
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

		/** Highest hill (blocks above the spawn level) for the arena size: bigger arenas get bigger hills. */
		int maxHill() {
			return c >= 32 ? 5 : c >= 22 ? 3 : 2;
		}

		/** Feature size of the hills: never smaller than a dozen blocks, so even a small arena gets a few broad ones. */
		double hillScale(double frac) {
			return Math.max(12, c * frac);
		}

		/**
		 * Raw ground height for the theme (in blocks, as a real number). Designed areas (dais, temple, lake, ramparts,
		 * decks, paths) take their height from {@link #fixedHeight} instead.
		 */
		double rawHeight(int ax, int az) {
			double m = maxHill();
			return switch (t) {
				// rolling hills: warped fBm, pushed down so a good part of the ground is flat meadow
				case MEADOW -> (warped(ax, az, hillScale(0.7), 1) - 0.45) * 2.6 * m;
				// dunes: ridged noise stretched along z, so the crests run across the arena like wind-blown sand
				case DESERT -> (ridged(ax * 0.6, az * 1.2, hillScale(0.8), 2) - 0.6) * 2.4 * m;
				case SNOW -> (warped(ax, az, hillScale(0.75), 3) - 0.45) * 2.4 * m;
				// broken volcanic ground: finer fBm
				case NETHER -> (fbm(ax, az, hillScale(0.5), 4, 4) - 0.48) * 2.2 * m;
				case END -> (warped(ax, az, hillScale(0.6), 5) - 0.48) * 2.0 * m;
				case COLOSSEUM, CASTLE, TILES -> 0;
			};
		}

		/** Designed heights (not natural ground), or -1 where the ground is natural. */
		int fixedHeight(int ax, int az) {
			double d = Math.sqrt(ax * ax + az * az);
			return switch (t) {
				case COLOSSEUM -> {
					double r = Math.max(2.5, c * 0.16);
					yield d < r ? 2 : d < r + 1.6 ? 1 : 0;
				}
				case CASTLE -> ax >= c - 5 && az >= c - 5 ? 3 : 0;                 // ramparts in the corners
				case TILES -> az >= c - 4 ? 2 : az >= c - 6 ? 1 : 0;              // raised side decks
				case DESERT -> ax <= 4 && az <= 4 ? 1 : nearPond(ax, az, f(0.72), c * 0.13) ? 0 : -1; // temple, oasis
				case MEADOW -> nearPond(ax, az, f(0.5), c * 0.14) ? 0 : -1;
				case SNOW -> d < c * 0.3 + 1 ? 0 : -1;                             // the frozen lake
				case END -> ax <= 1 || az <= 1 ? 0 : -1;                           // cross-shaped paths
				case NETHER -> d < 3.5 ? 0 : -1;                                   // the plaza round the centre
			};
		}

		/** Flat ground round a pond on the z axis, so there is always a way out of the water. */
		static boolean nearPond(int ax, int az, int pz, double r) {
			double dz = az - pz;
			return Math.sqrt(ax * ax + dz * dz) < Math.max(2, r) + 2.5;
		}

		/** The real-valued ground before it is cut into blocks (used for slope-based materials). */
		double[][] hf;

		void heights() {
			int n = c + 1;
			hf = new double[n][n];
			boolean[][] locked = new boolean[n][n];
			for (int ax = 0; ax <= c; ax++) {
				for (int az = 0; az <= c; az++) {
					int fixed = fixedHeight(ax, az);
					if (onSpawnPad(ax, az)) fixed = 0;
					if (fixed >= 0) {
						hf[ax][az] = fixed;
						locked[ax][az] = true;
						continue;
					}
					// hills fade out round the spawn pads, so nobody starts in a pit
					double pad = Math.hypot(Math.max(0, Math.max(c - 7 - ax, ax - (c - 1))), Math.max(0, az - 3));
					hf[ax][az] = Math.max(0, rawHeight(ax, az) * Math.min(1, pad / 5.0));
				}
			}
			// thermal erosion: wherever the ground is steeper than the angle of repose (one block per block),
			// a quarter of the excess slides to the lower neighbour; repeated, cliffs settle into natural slopes
			double talus = 0.9;
			for (int it = 0; it < 60; it++) {
				double[][] delta = new double[n][n];
				for (int ax = 0; ax <= c; ax++) {
					for (int az = 0; az <= c; az++) {
						if (locked[ax][az]) continue;
						int[][] nb = {{ax - 1, az}, {ax + 1, az}, {ax, az - 1}, {ax, az + 1}};
						for (int[] q : nb) {
							int nx = Math.abs(q[0]), nz = Math.abs(q[1]); // the mirror image across the axis
							if (nx > c || nz > c) continue;
							double diff = hf[ax][az] - hf[nx][nz];
							if (diff > talus) {
								double move = 0.25 * (diff - talus) / 2;
								delta[ax][az] -= move;
								if (!locked[nx][nz]) delta[nx][nz] += move;
							}
						}
					}
				}
				for (int ax = 0; ax <= c; ax++) for (int az = 0; az <= c; az++) hf[ax][az] += delta[ax][az];
			}
			for (int ax = 0; ax <= c; ax++) {
				for (int az = 0; az <= c; az++) hq[ax][az] = Math.max(0, Math.min(maxHill(), (int) Math.round(hf[ax][az])));
			}
			// cut into blocks: never more than one block up from a neighbour (walkable, and the bot can always jump it)
			boolean again = true;
			while (again) {
				again = false;
				for (int ax = 0; ax <= c; ax++) {
					for (int az = 0; az <= c; az++) {
						int min = Integer.MAX_VALUE;
						int[][] nb = {{ax - 1, az}, {ax + 1, az}, {ax, az - 1}, {ax, az + 1}};
						for (int[] q : nb) {
							int nx = Math.abs(q[0]), nz = Math.abs(q[1]);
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

		/** How steep the natural ground is here (blocks per block, before it was cut into blocks). */
		double slope(int ax, int az) {
			double m = 0;
			int[][] nb = {{ax - 1, az}, {ax + 1, az}, {ax, az - 1}, {ax, az + 1}};
			for (int[] q : nb) {
				int nx = Math.abs(q[0]), nz = Math.abs(q[1]);
				if (nx > c || nz > c) continue;
				m = Math.max(m, Math.abs(hf[ax][az] - hf[nx][nz]));
			}
			return m;
		}

		/** The ground below the surface; deeper down pockets of other stone (seen when crystals dig craters). */
		BlockState under(int x, int y, int z, int depth) {
			double v = depth > 3 ? noise3(Math.abs(x), y, Math.abs(z), 5, 61) : 0;
			double w = depth > 3 ? noise3(Math.abs(x) + 31, y, Math.abs(z) + 17, 4, 62) : 0;
			return switch (t) {
				case MEADOW, CASTLE, SNOW -> {
					if (depth <= 2) yield s(Blocks.DIRT);
					if (v > 0.74) yield depth > 10 ? s(Blocks.TUFF) : s(Blocks.ANDESITE);
					if (w > 0.8) yield s(Blocks.DIORITE);
					yield depth <= 10 ? s(Blocks.STONE) : s(Blocks.DEEPSLATE);
				}
				case DESERT, COLOSSEUM -> depth <= 2 ? s(Blocks.SAND) : v > 0.76 ? s(Blocks.SMOOTH_SANDSTONE) : depth > 12 && w > 0.7
					? s(Blocks.TERRACOTTA) : s(Blocks.SANDSTONE);
				case NETHER -> v > 0.72 ? s(Blocks.BLACKSTONE) : w > 0.8 ? s(Blocks.BASALT) : s(Blocks.NETHERRACK);
				case END -> v > 0.8 && depth > 6 ? s(Blocks.OBSIDIAN) : s(Blocks.END_STONE);
				case TILES -> s(Blocks.SMOOTH_STONE);
			};
		}

		BlockState floor(int x, int z, int h) {
			int ax = Math.abs(x), az = Math.abs(z);
			double d = Math.sqrt(ax * ax + az * az);
			double v = warped(ax, az, 6, 11), v2 = warped(ax + 50, az + 50, 7, 12);
			int n = hash(ax, az, 13);
			double sl = hf == null ? 0 : slope(ax, az);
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
				case MEADOW -> {
					// a worn path where it is flat, bare rock and gravel on the steepest slopes, dry patches
					if (az <= 1 && h == 0 && n < 92) yield s(Blocks.DIRT_PATH);
					if (sl > 0.75) yield n < 50 ? s(Blocks.STONE) : n < 80 ? s(Blocks.ANDESITE) : s(Blocks.GRAVEL);
					if (sl > 0.55 && n < 35) yield s(Blocks.COARSE_DIRT);
					yield v > 0.72 ? s(Blocks.COARSE_DIRT) : v2 > 0.74 ? s(Blocks.PODZOL) : s(Blocks.GRASS_BLOCK);
				}
				case DESERT -> {
					if (ax <= 4 && az <= 4) yield ax <= 1 && az <= 1 ? s(Blocks.CHISELED_SANDSTONE) : s(Blocks.CUT_SANDSTONE);
					// sandstone shows on the windward slopes, red sand in the dune hollows
					if (sl > 0.7) yield s(Blocks.SANDSTONE);
					yield v > 0.74 ? s(Blocks.SMOOTH_SANDSTONE) : v2 > 0.78 && h == 0 ? s(Blocks.SANDSTONE) : s(Blocks.SAND);
				}
				case SNOW -> {
					double r = c * 0.3;
					if (d < r) yield s(Blocks.PACKED_ICE);
					if (d < r + 1) yield n < 50 ? s(Blocks.PACKED_ICE) : s(Blocks.SNOW_BLOCK);
					// snow does not stay on the steepest slopes
					if (sl > 0.8) yield n < 60 ? s(Blocks.STONE) : s(Blocks.ANDESITE);
					yield s(Blocks.SNOW_BLOCK);
				}
				case NETHER -> {
					if (d < 1.5) yield s(Blocks.SHROOMLIGHT);
					if (d < 3.5) yield s(Blocks.POLISHED_BLACKSTONE_BRICKS);
					if (sl > 0.75 || h >= 3) yield n < 60 ? s(Blocks.BASALT) : s(Blocks.SMOOTH_BASALT);
					yield v > 0.58 ? s(Blocks.CRIMSON_NYLIUM) : v2 > 0.7 ? s(Blocks.SOUL_SOIL) : n < 6 ? s(Blocks.GILDED_BLACKSTONE) : s(Blocks.BLACKSTONE);
				}
				case END -> {
					if (d < 1.5) yield s(Blocks.PURPUR_PILLAR);
					if (d < 3) yield s(Blocks.PURPUR_BLOCK);
					if (ax <= 1 || az <= 1) yield s(Blocks.END_STONE_BRICKS);
					if (sl > 0.75 && n < 40) yield s(Blocks.OBSIDIAN);
					yield v > 0.78 ? s(Blocks.END_STONE_BRICKS) : s(Blocks.END_STONE);
				}
				case TILES -> {
					if (h > 0) yield az == c - 6 || az == c - 4 ? s(Blocks.QUARTZ_PILLAR) : s(Blocks.SMOOTH_QUARTZ);
					if (ax >= c - 6 && ax <= c - 2 && az <= 2 && (ax == c - 6 || ax == c - 2 || az == 2))
					//#if MC >= 26.2
						yield color(Blocks.CONCRETE, x < 0 ? DyeColor.BLUE : DyeColor.RED); // spawn squares
					if (Math.abs(d - 4) < 0.6 || ax == 0 && az <= 4) yield color(Blocks.CONCRETE, DyeColor.CYAN);
					//#else
					//$$ 	yield color("concrete", x < 0 ? DyeColor.BLUE : DyeColor.RED); // spawn squares
					//$$ if (Math.abs(d - 4) < 0.6 || ax == 0 && az <= 4) yield color("concrete", DyeColor.CYAN);
					//#endif
					if (ax % 8 == 4 && az % 8 == 4) yield s(Blocks.SEA_LANTERN);
					//#if MC >= 26.2
					if (ax % 4 == 0 || az % 4 == 0) yield color(Blocks.CONCRETE, DyeColor.LIGHT_GRAY);
					yield color(Blocks.CONCRETE, DyeColor.WHITE);
					//#else
					//$$ if (ax % 4 == 0 || az % 4 == 0) yield color("concrete", DyeColor.LIGHT_GRAY);
					//$$ yield color("concrete", DyeColor.WHITE);
					//#endif
				}
			};
		}

		/** Small walk-through things on the floor: flowers, grass, dead bushes, roots. */
		BlockState decor(int ax, int az) {
			int n = hash(az + 7, ax + 3, 21);
			double v = warped(ax + 20, az + 20, 5, 22);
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
					p.set(x, bottomY, z, s(Blocks.BEDROCK));
					for (int y = bottomY + 1; y < surf; y++) p.set(x, y, z, under(x, y, z, surf - y));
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
				//#if MC >= 26.2
				case TILES -> Math.floorMod(along, 4) == 0 ? s(Blocks.QUARTZ_PILLAR) : dy == 1 ? color(Blocks.CONCRETE, DyeColor.WHITE)
					: color(Blocks.STAINED_GLASS, DyeColor.LIGHT_GRAY);
				//#else
				//$$ case TILES -> Math.floorMod(along, 4) == 0 ? s(Blocks.QUARTZ_PILLAR) : dy == 1 ? color("concrete", DyeColor.WHITE)
				//$$ 	: color("stained_glass", DyeColor.LIGHT_GRAY);
				//#endif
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
					p.set(x, bottomY, z, s(Blocks.BEDROCK));
					// the top few blocks look like the ground; deeper down a barrier, so nobody digs out under the wall
					for (int y = bottomY + 1; y <= FLOOR_Y; y++) p.set(x, y, z, FLOOR_Y - y < 3 ? under(x, y, z, FLOOR_Y + 1 - y) : s(Blocks.BARRIER));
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
								column(x, bottomY, seatTop - 1, z, s(Blocks.SANDSTONE));
								//#if MC >= 26.2
								p.set(x, seatTop, z, d % 2 == 1 ? color(Blocks.DYED_TERRACOTTA, DyeColor.ORANGE) : s(Blocks.SMOOTH_SANDSTONE));
								//#else
								//$$ p.set(x, seatTop, z, d % 2 == 1 ? color("terracotta", DyeColor.ORANGE) : s(Blocks.SMOOTH_SANDSTONE));
								//#endif
							} else if (d == 7) {
								column(x, bottomY, FLOOR_Y + wh + 6, z, s(Blocks.CUT_SANDSTONE));
							} else if (Math.floorMod(along, 6) == 0 && !corner) {
								column(x, bottomY, FLOOR_Y + wh + 9, z, s(Blocks.SMOOTH_SANDSTONE));
								p.set(x, FLOOR_Y + wh + 10, z, s(Blocks.LANTERN));
							}
						}
						case CASTLE -> {
							p.set(x, bottomY, z, s(Blocks.STONE));
							if (d <= 2) { // the moat
								column(x, bottomY + 1, FLOOR_Y - 3, z, s(Blocks.DIRT));
								column(x, FLOOR_Y - 2, FLOOR_Y - 1, z, s(Blocks.WATER));
							} else {
								column(x, bottomY + 1, FLOOR_Y - 1, z, s(Blocks.DIRT));
								p.set(x, FLOOR_Y - 1 + (d >= 6 ? 1 : 0), z, s(Blocks.GRASS_BLOCK));
							}
						}
						case MEADOW, SNOW -> {
							boolean snow = t == Theme.SNOW;
							int g = FLOOR_Y + (int) Math.floor(4 * warped(ax, az, 9, 31) - 1 + d * 0.3);
							column(x, bottomY, g - 1, z, s(Blocks.DIRT));
							p.set(x, g, z, snow ? s(Blocks.SNOW_BLOCK) : s(Blocks.GRASS_BLOCK));
							if (!snow && hash(ax, az, 32) < 15) p.set(x, g + 1, z, s(Blocks.SHORT_GRASS));
						}
						case DESERT -> {
							int g = FLOOR_Y + (int) Math.floor(5 * ridged(ax * 0.7, az * 1.4, 10, 33) - 2 + d * 0.4);
							column(x, bottomY, g - 2, z, s(Blocks.SANDSTONE));
							column(x, g - 1, g, z, s(Blocks.SAND));
						}
						case NETHER -> {
							column(x, bottomY, FLOOR_Y - 1, z, s(Blocks.NETHERRACK));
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
							column(x, bottomY, seatTop - 1, z, s(Blocks.SMOOTH_STONE));
							//#if MC >= 26.2
							p.set(x, seatTop, z, d >= 7 ? s(Blocks.QUARTZ_BLOCK) : d % 2 == 1 ? color(Blocks.CONCRETE, DyeColor.GRAY)
							//#else
							//$$ p.set(x, seatTop, z, d >= 7 ? s(Blocks.QUARTZ_BLOCK) : d % 2 == 1 ? color("concrete", DyeColor.GRAY)
							//#endif
								: Math.floorMod(along, 8) == 0 ? s(Blocks.SEA_LANTERN) : s(Blocks.SMOOTH_QUARTZ));
							//#if MC >= 26.2
							if (d == OUTSIDE) p.set(x, seatTop + 1, z, color(Blocks.STAINED_GLASS, DyeColor.WHITE));
							//#else
							//$$ if (d == OUTSIDE) p.set(x, seatTop + 1, z, color("stained_glass", DyeColor.WHITE));
							//#endif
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
					// a wood outside the wall, Poisson-spaced
					for (double[] q : poisson(0, p.r - 2, 4.2, 9001L + c + t.ordinal())) {
						int ax = (int) Math.round(q[0]), az = (int) Math.round(q[1]);
						if (Math.max(ax, az) < wr + 2 || Math.min(ax, az) < 1 && Math.max(ax, az) < wr + 3) continue;
						int roll = hash(ax, az, 39);
						int h = 5 + roll % 3;
						boolean birch = roll < 35;
						sym(ax, az, (x, z) -> {
							int g = topSolid(x, z) + 1;
							if (snow) spruce(x, g, z, h + 1);
							else oak(x, g, z, h, birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG, birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES);
						});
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
			for (int y = p.top - 1; y > bottomY; y--) {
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
					column(x + dx, bottomY + 1, top, z + dz, hash(Math.abs(x + dx), Math.abs(z + dz), 43) < 18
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

		/**
		 * Natural scatter: Poisson disk points (at least r apart) in one quarter of the arena, kept off the spawn pads,
		 * the lane between them, the wall and the theme's landmarks, then mirrored into the other quarters.
		 * place gets the spot and a roll 0..99 (the same for all four mirror images) to pick what grows there.
		 */
		void scatter(double r, int seed, java.util.function.BiPredicate<Integer, Integer> landmarkFree, Placer place) {
			// the big arenas (mace, crystal, long range) stay open: objects further apart
			double spacing = r * (c >= 32 ? 1.6 : c >= 22 ? 1.25 : 1.0);
			for (double[] q : poisson(3, c - 3, spacing, seed * 1_000_003L + c * 31L + t.ordinal())) {
				int ax = (int) Math.round(q[0]), az = (int) Math.round(q[1]);
				if (az < 5 || ax < 3 || ax > c - 3 || az > c - 3) continue;
				if (Math.hypot(ax - (c - 4), az) < 7) continue;          // the spawn pad
				if (!landmarkFree.test(ax, az)) continue;
				int roll = hash(ax, az, seed);
				sym(ax, az, (x, z) -> place.at(x, z, roll));
			}
		}

		interface Placer {
			void at(int x, int z, int roll);
		}

		/** Away from the middle (dais, temple, keep, plaza, arch) by at least r blocks. */
		static java.util.function.BiPredicate<Integer, Integer> awayFromCentre(double r) {
			return (ax, az) -> Math.hypot(ax, az) > r;
		}

		/** A forest mask: where trees grow in groups rather than one by one. */
		boolean wooded(int ax, int az, int seed) {
			return warped(ax, az, c * 0.5, seed) > (c >= 32 ? 0.56 : 0.47);
		}

		void bush(int x, int z, Block leaf, int roll) {
			int y = groundY(x, z);
			p.set(x, y, z, leaves(leaf));
			if (roll % 3 == 0) p.set(x, y + 1, z, leaves(leaf));
			int sx = x > 0 ? 1 : -1;
			if (roll % 2 == 0) p.set(x + sx, groundY(x + sx, z), z, leaves(leaf));
		}

		void features() {
			switch (t) {
				case COLOSSEUM -> {
					// a ring of columns: tall ones and broken ones, a fallen drum beside each broken one
					int rc = f(0.62);
					int tx = (int) Math.round(rc * Math.cos(Math.toRadians(22.5))), tz = (int) Math.round(rc * Math.sin(Math.toRadians(22.5)));
					sym(tx, tz, (x, z) -> pillar(x, z, 5, s(Blocks.CHISELED_SANDSTONE), s(Blocks.SMOOTH_SANDSTONE), s(Blocks.CUT_SANDSTONE)));
					sym(tz, tx, (x, z) -> pillar(x, z, 2, s(Blocks.CHISELED_SANDSTONE), s(Blocks.SMOOTH_SANDSTONE), null));
					sym(tz + 2, tx - 1, (x, z) -> pillar(x, z, 1, null, s(Blocks.SMOOTH_SANDSTONE), null));
					// fallen drums and sand heaps scattered across the floor
					scatter(7, 47, (ax, az) -> Math.abs(Math.hypot(ax, az) - rc) > 2.5 && Math.hypot(ax, az) > c * 0.25, (x, z, roll) -> {
						if (roll < 45) pillar(x, z, 1, null, s(Blocks.SMOOTH_SANDSTONE), null);
						else if (roll < 70) {
							pillar(x, z, 1, null, s(Blocks.SAND), null);
							pillar(x + (x > 0 ? 1 : -1), z, 1, null, s(Blocks.SAND), null);
						}
					});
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
					// rubble and broken stretches of wall lying about the courtyard
					int kk = k;
					scatter(7, 48, (ax, az) -> Math.max(ax, az) > kk + 3 && Math.hypot(ax, az - f(0.72)) > 4 && !(ax >= c - 6 && az >= c - 6)
						&& Math.hypot(ax - f(0.55), az - f(0.5)) > 3, (x, z, roll) -> {
						if (roll < 40) wallColumn(x, z, 1 + roll % 2);
						else if (roll < 65) pillar(x, z, 1, null, s(Blocks.MOSSY_COBBLESTONE), null);
					});
				}
				case MEADOW -> {
					sym(0, f(0.5), (x, z) -> pond(x, z, Math.max(2, c * 0.14), false));
					// trees in groves (forest mask), rocks and bushes in the open, all Poisson-spaced
					int pz = f(0.5);
					double pr = Math.max(2, c * 0.14) + 3;
					scatter(6, 49, (ax, az) -> Math.hypot(ax, az - pz) > pr, (x, z, roll) -> {
						int ax = Math.abs(x), az = Math.abs(z);
						if (wooded(ax, az, 70)) {
							boolean birch = roll < 30;
							oak(x, groundY(x, z), z, 4 + roll % 3, birch ? Blocks.BIRCH_LOG : Blocks.OAK_LOG, birch ? Blocks.BIRCH_LEAVES : Blocks.OAK_LEAVES);
						} else if (roll < 40) boulder(x, z, 49 + roll);
						else if (roll < 75) bush(x, z, Blocks.OAK_LEAVES, roll);
					});
					sym(f(0.4), 2, (x, z) -> boulder(x, z, 49));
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
					// half-buried ruins and dead bushes among the dunes
					int oz2 = oz;
					double orr = Math.max(2, c * 0.13) + 4;
					scatter(6.5, 51, (ax, az) -> Math.max(ax, az) > 6 && Math.hypot(ax, az - oz2) > orr, (x, z, roll) -> {
						if (roll < 30) pillar(x, z, 1 + roll % 3, null, roll % 2 == 0 ? s(Blocks.SANDSTONE) : s(Blocks.CUT_SANDSTONE), null);
						else if (roll < 50) {
							int sx = x > 0 ? 1 : -1;
							for (int i = 0; i < 3; i++) pillar(x + sx * i, z, i == 1 ? 2 : 1, null, s(Blocks.SANDSTONE), null);
						} else if (roll < 75) p.set(x, groundY(x, z), z, s(Blocks.DEAD_BUSH));
					});
				}
				case SNOW -> {
					// spruce woods, ice spikes and snowy rocks round the frozen lake
					double lake = c * 0.3 + 3;
					scatter(6, 53, awayFromCentre(lake), (x, z, roll) -> {
						int ax = Math.abs(x), az = Math.abs(z);
						if (wooded(ax, az, 71)) spruce(x, groundY(x, z), z, 5 + roll % 3);
						else if (roll < 40) iceSpike(x, z, 3 + roll % 5);
						else if (roll < 70) {
							boulder(x, z, 53 + roll);
							int sx = x > 0 ? 1 : -1, sz = z > 0 ? 1 : -1;
							for (int[] o : new int[][]{{0, 0}, {sx, 0}, {0, sz}}) p.set(x + o[0], topSolid(x + o[0], z + o[1]) + 1, z + o[1], s(Blocks.SNOW_BLOCK));
						}
					});
				}
				case NETHER -> {
					// crimson fungi in groves, basalt columns and blackstone rubble elsewhere
					scatter(6, 54, awayFromCentre(6), (x, z, roll) -> {
						int ax = Math.abs(x), az = Math.abs(z);
						if (wooded(ax, az, 72)) fungus(x, groundY(x, z), z, 4 + roll % 3, 2);
						else if (roll < 50) {
							pillar(x, z, 2 + roll % 3, null, s(Blocks.BASALT), null);
							pillar(x + (x > 0 ? 1 : -1), z, 1 + roll % 2, null, s(Blocks.BASALT), null);
						} else if (roll < 70) pillar(x, z, 1 + roll % 2, s(Blocks.POLISHED_BLACKSTONE_BRICKS), s(Blocks.GILDED_BLACKSTONE), null);
					});
					sym(f(0.38), 3, (x, z) -> {
						pillar(x, z, 3, null, s(Blocks.BASALT), null);
						pillar(x + (x > 0 ? 1 : -1), z, 2, null, s(Blocks.BASALT), null);
						pillar(x, z + (z > 0 ? 1 : -1), 4, null, s(Blocks.BASALT), null);
					});
					// posts round the centre with soul lanterns
					sym(3, 3, (x, z) -> {
						pillar(x, z, 2, null, s(Blocks.POLISHED_BLACKSTONE_BRICKS), null);
						p.set(x, groundY(x, z) + 2, z, s(Blocks.SOUL_LANTERN));
					});
				}
				case END -> {
					// obsidian spikes of different heights and chorus plants, Poisson-spaced
					scatter(7, 55, (ax, az) -> Math.hypot(ax, az) > 6 && ax > 3 && az > 4, (x, z, roll) -> {
						if (roll < 40) endSpike(x, groundY(x, z), z, 3 + roll % 5);
						else if (roll < 80) chorus(x, z, 3 + roll % 3);
					});
					// the purpur arch over the middle, across the path between the spawns
					sym(0, 3, (x, z) -> pillar(x, z, 4, null, s(Blocks.PURPUR_PILLAR), null));
					for (int z = -3; z <= 3; z++) p.set(0, groundY(0, z) + 4, z, s(Blocks.PURPUR_BLOCK));
					p.set(0, groundY(0, 0) + 3, 0, s(Blocks.END_ROD));
				}
				case TILES -> {
					// glass screens off the centre line, quartz pillars
					int gx = f(0.4);
					for (int q = 2; q <= 4; q++) {
						//#if MC >= 26.2
						sym(gx, q, (x, z) -> pillar(x, z, 2, null, color(Blocks.STAINED_GLASS, DyeColor.LIGHT_BLUE), null));
						//#else
						//$$ sym(gx, q, (x, z) -> pillar(x, z, 2, null, color("stained_glass", DyeColor.LIGHT_BLUE), null));
						//#endif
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
					for (int y = bottomY; y <= p.top; y++) {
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
