package kr.hoyeon.practicekit.battlefield;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.biome.TheEndBiomeSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Natural battlefields (1.9): instead of a small built arena, a piece of a real world made by Minecraft's own world
 * generation (the overworld, nether or end noise generators with their biome sources, seeded per battlefield),
 * centred on the nearest spot of the chosen biome and closed in by a world border hundreds of blocks across.
 * Mountains to drop a mace from, deep ground for crystals, forests, deserts, badlands, snow and ice — real terrain,
 * caves, rivers and structures included. Between rounds the blocks the match changed are put back (ChangeLog),
 * because a world this size can't be rebuilt.
 */
final class Wilds {
	enum Kind { OVERWORLD, NETHER, END }

	record Spec(String id, Kind kind, Set<ResourceKey<Biome>> biomes) {
	}

	static final Map<String, Spec> MAPS = new LinkedHashMap<>();

	static {
		add("plains", Kind.OVERWORLD, Biomes.PLAINS, Biomes.SUNFLOWER_PLAINS);
		add("forest", Kind.OVERWORLD, Biomes.FOREST, Biomes.FLOWER_FOREST, Biomes.BIRCH_FOREST);
		add("dark_forest", Kind.OVERWORLD, Biomes.DARK_FOREST);
		add("meadow", Kind.OVERWORLD, Biomes.MEADOW, Biomes.CHERRY_GROVE);
		add("cherry", Kind.OVERWORLD, Biomes.CHERRY_GROVE);
		add("mountains", Kind.OVERWORLD, Biomes.JAGGED_PEAKS, Biomes.STONY_PEAKS, Biomes.WINDSWEPT_HILLS);
		add("taiga", Kind.OVERWORLD, Biomes.TAIGA, Biomes.OLD_GROWTH_SPRUCE_TAIGA);
		add("snowy", Kind.OVERWORLD, Biomes.SNOWY_PLAINS, Biomes.ICE_SPIKES);
		add("desert", Kind.OVERWORLD, Biomes.DESERT);
		add("badlands", Kind.OVERWORLD, Biomes.BADLANDS, Biomes.WOODED_BADLANDS, Biomes.ERODED_BADLANDS);
		add("savanna", Kind.OVERWORLD, Biomes.SAVANNA, Biomes.SAVANNA_PLATEAU);
		add("jungle", Kind.OVERWORLD, Biomes.JUNGLE, Biomes.SPARSE_JUNGLE);
		// 1.9: more terrain
		add("birch", Kind.OVERWORLD, Biomes.BIRCH_FOREST, Biomes.OLD_GROWTH_BIRCH_FOREST);
		add("pale_garden", Kind.OVERWORLD, Biomes.PALE_GARDEN);
		add("swamp", Kind.OVERWORLD, Biomes.SWAMP, Biomes.MANGROVE_SWAMP);
		add("bamboo", Kind.OVERWORLD, Biomes.BAMBOO_JUNGLE);
		add("snowy_taiga", Kind.OVERWORLD, Biomes.SNOWY_TAIGA, Biomes.GROVE);
		add("peaks", Kind.OVERWORLD, Biomes.FROZEN_PEAKS, Biomes.SNOWY_SLOPES, Biomes.JAGGED_PEAKS);
		add("windswept", Kind.OVERWORLD, Biomes.WINDSWEPT_GRAVELLY_HILLS, Biomes.WINDSWEPT_FOREST, Biomes.WINDSWEPT_SAVANNA);
		add("nether", Kind.NETHER, Biomes.CRIMSON_FOREST, Biomes.NETHER_WASTES, Biomes.WARPED_FOREST);
		add("crimson", Kind.NETHER, Biomes.CRIMSON_FOREST);
		add("warped", Kind.NETHER, Biomes.WARPED_FOREST);
		add("soul_valley", Kind.NETHER, Biomes.SOUL_SAND_VALLEY);
		add("basalt", Kind.NETHER, Biomes.BASALT_DELTAS);
		add("end", Kind.END);
	}

	@SafeVarargs
	private static void add(String id, Kind kind, ResourceKey<Biome>... biomes) {
		MAPS.put(id, new Spec(id, kind, Set.of(biomes)));
	}

	static boolean isNatural(String map) {
		return MAPS.containsKey(map);
	}

	/** Every map name, natural ones first, then the three built arenas and the round maps (1.18). */
	static List<String> allNames() {
		List<String> names = new java.util.ArrayList<>(MAPS.keySet());
		names.addAll(Arena.BUILT);
		names.addAll(Ring.NAMES);
		return names;
	}

	/** Width of the world border. 768 to 2048 blocks: 200 to 600 times the area of the 1.8 arenas. */
	static int borderSize(String type) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra" -> 2048;
			case "crystal", "bow", "tnt_cart", "uhc", "shieldless_uhc", "classic", "early_game", "late_game", "creeper", "trident", "og_vanilla" -> 1024;
			default -> 768;
		};
	}

	/** How far apart the two players start. */
	static int spawnGap(String type) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra", "bow", "tnt_cart" -> 40;
			case "crystal", "uhc", "shieldless_uhc", "classic", "early_game", "late_game", "creeper", "trident", "og_vanilla" -> 28;
			default -> 20;
		};
	}

	/** The map a new battlefield gets: one that suits the kit, picked by the battlefield's name when several do. */
	static String defaultMap(String type, String name) {
		String[] pool = switch (type) {
			case "crystal" -> new String[]{"plains", "desert", "snowy", "badlands"};          // wide, flat, deep ground
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "elytra" -> new String[]{"meadow", "mountains", "badlands", "savanna", "peaks", "windswept"}; // heights
			case "bow", "tnt_cart" -> new String[]{"plains", "savanna", "desert"};
			case "uhc", "shieldless_uhc", "classic", "early_game", "late_game", "og_vanilla" -> new String[]{"forest", "taiga", "plains", "jungle", "birch", "snowy_taiga"};
			case "trident" -> new String[]{"taiga", "plains", "jungle", "swamp"};
			default -> new String[]{"forest", "plains", "cherry", "taiga", "snowy", "birch", "pale_garden"};
		};
		return pool[Math.floorMod(name.hashCode(), pool.length)];
	}

	// ------------------------------------------------------------------ the dimension

	static ResourceKey<DimensionType> dimensionType(Spec spec) {
		return switch (spec.kind()) {
			case OVERWORLD -> BuiltinDimensionTypes.OVERWORLD;
			case NETHER -> BuiltinDimensionTypes.NETHER;
			case END -> BuiltinDimensionTypes.END;
		};
	}

	/** Minecraft's own noise generator for the kind of world, with its normal biome source. */
	static ChunkGenerator generator(MinecraftServer s, Spec spec) {
		var reg = s.registryAccess();
		var noise = reg.lookupOrThrow(Registries.NOISE_SETTINGS);
		var lists = reg.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);
		return switch (spec.kind()) {
			case OVERWORLD -> new NoiseBasedChunkGenerator(MultiNoiseBiomeSource.createFromPreset(lists.getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD)),
				noise.getOrThrow(NoiseGeneratorSettings.OVERWORLD));
			case NETHER -> new NoiseBasedChunkGenerator(MultiNoiseBiomeSource.createFromPreset(lists.getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER)),
				noise.getOrThrow(NoiseGeneratorSettings.NETHER));
			case END -> new NoiseBasedChunkGenerator(TheEndBiomeSource.create(reg.lookupOrThrow(Registries.BIOME)),
				noise.getOrThrow(NoiseGeneratorSettings.END));
		};
	}

	// ------------------------------------------------------------------ placing the battlefield in that world

	/**
	 * Finds the centre (the nearest spot of the map's biome; the main island for the end), puts the world border
	 * round it and picks two safe spawns facing each other. Generates the chunks round the spawns.
	 */
	static void prepare(ServerLevel level, Battlefield bf) {
		Spec spec = MAPS.get(bf.map);
		BlockPos centre = BlockPos.ZERO;
		int size = borderSize(bf.type);
		if (spec.kind() == Kind.OVERWORLD && !spec.biomes().isEmpty()) {
			// 1.9: no sea inside the border. Up to 16 places of the map's biome (each search starts somewhere of its
			// own, so two "forest" maps differ) are tried; the first with no ocean biome within the border wins,
			// else the one whose nearest ocean is farthest, and the border shrinks to stay short of that ocean
			int ox = (int) (bf.seed % 4000), oz = (int) ((bf.seed / 4000) % 4000);
			int half = size / 2, bestClear = -1;
			for (int k = 0; k < 16 && bestClear < half; k++) {
				BlockPos origin = new BlockPos(ox + (k % 4) * 3000, 64, oz + (k / 4) * 3000);
				Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
					h -> spec.biomes().stream().anyMatch(h::is), origin, 4000, 48, 64);
				if (found == null) continue;
				int clear = oceanFree(level, found.getFirst(), half);
				if (clear > bestClear) {
					bestClear = clear;
					centre = found.getFirst();
				}
			}
			if (bestClear >= 0 && bestClear < half) size = Math.max(160, bestClear * 2);
		} else if (spec.kind() == Kind.NETHER) {
			// 1.9: the nether's landmarks inside the border - the nearest nether fortress as the centre, and a
			// bastion remnant near it moves the centre halfway so both fit
			int ox = (int) (bf.seed % 4000), oz = (int) ((bf.seed / 4000) % 4000);
			BlockPos origin = new BlockPos(ox, 64, oz);
			if (!bf.map.equals("nether")) {
				// one nether biome (crimson, warped, soul sand valley, basalt deltas): centred on it, with the
				// nearest fortress pulled in when it is close enough to fit inside the border too
				Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
					h -> spec.biomes().stream().anyMatch(h::is), origin, 6000, 48, 64);
				if (found != null) {
					BlockPos at = found.getFirst();
					centre = at;
					BlockPos f = nearestStructure(level, net.minecraft.world.level.levelgen.structure.BuiltinStructures.FORTRESS, at, 16);
					if (f != null && Math.hypot(f.getX() - at.getX(), f.getZ() - at.getZ()) <= size * 0.5) {
						centre = new BlockPos((f.getX() + at.getX()) / 2, 64, (f.getZ() + at.getZ()) / 2);
					}
					origin = null;
				}
			}
			BlockPos fort = origin == null ? null : nearestStructure(level, net.minecraft.world.level.levelgen.structure.BuiltinStructures.FORTRESS, origin, 100);
			if (fort != null) {
				centre = fort;
				BlockPos bastion = nearestStructure(level, net.minecraft.world.level.levelgen.structure.BuiltinStructures.BASTION_REMNANT, fort, 12);
				if (bastion != null && Math.hypot(bastion.getX() - fort.getX(), bastion.getZ() - fort.getZ()) <= size * 0.6) {
					centre = new BlockPos((fort.getX() + bastion.getX()) / 2, 64, (fort.getZ() + bastion.getZ()) / 2);
				}
			} else if (origin != null && !spec.biomes().isEmpty()) {
				Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
					h -> spec.biomes().stream().anyMatch(h::is), origin, 4000, 48, 64);
				if (found != null) centre = found.getFirst();
			}
		}
		bf.borderX = centre.getX() + 0.5;
		bf.borderZ = centre.getZ() + 0.5;
		bf.borderSize = size;
		applyBorder(level, bf);
		int half = spawnGap(bf.type) / 2;
		BlockPos a = safeSpot(level, spec.kind(), centre.getX() - half, centre.getZ(), 40);
		BlockPos b = safeSpot(level, spec.kind(), centre.getX() + half, centre.getZ(), 40);
		bf.spawnA = a;
		bf.spawnB = b;
		// generate the ground round both spawns now, so starting a round never waits for world generation
		for (BlockPos p : new BlockPos[]{a, b}) {
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) level.getChunk((p.getX() >> 4) + dx, (p.getZ() >> 4) + dz);
			}
		}
	}

	/** Where the nearest structure of a kind starts (like /locate), or null. */
	private static BlockPos nearestStructure(ServerLevel level, ResourceKey<net.minecraft.world.level.levelgen.structure.Structure> key,
											 BlockPos from, int radius) {
		var reg = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
		var holder = reg.get(key);
		if (holder.isEmpty()) return null;
		var found = level.getChunkSource().getGenerator().findNearestMapStructure(level,
			net.minecraft.core.HolderSet.direct(holder.get()), from, radius, false);
		return found != null ? found.getFirst() : null;
	}

	/** The world border of a natural battlefield (also re-applied whenever its world is opened again). */
	static void applyBorder(ServerLevel level, Battlefield bf) {
		if (bf.borderSize <= 0 && bf.spawnA != null && bf.spawnB != null) {
			// made before the border was saved: centred between the spawns, the kit's size
			bf.borderX = (bf.spawnA.getX() + bf.spawnB.getX()) / 2.0 + 0.5;
			bf.borderZ = (bf.spawnA.getZ() + bf.spawnB.getZ()) / 2.0 + 0.5;
			bf.borderSize = borderSize(bf.type);
		}
		if (bf.borderSize <= 0) return;
		level.getWorldBorder().setCenter(bf.borderX, bf.borderZ);
		level.getWorldBorder().setSize(bf.borderSize);
	}

	/**
	 * How far from the centre the land goes before the first ocean biome (sampled every 24 blocks on growing
	 * squares, straight from the biome source, so nothing has to be generated). `max` when there is none.
	 */
	static int oceanFree(ServerLevel level, BlockPos c, int max) {
		for (int r = 24; r <= max + 24; r += 24) {
			for (int i = -r; i <= r; i += 24) {
				int[][] pts = {{c.getX() + i, c.getZ() - r}, {c.getX() + i, c.getZ() + r}, {c.getX() - r, c.getZ() + i}, {c.getX() + r, c.getZ() + i}};
				for (int[] q : pts) {
					//#if MC >= 26.4
					//$$ Holder<Biome> b = level.getUncachedBiome(net.minecraft.core.QuartPos.fromBlock(q[0]),
					//#else
					Holder<Biome> b = level.getUncachedNoiseBiome(net.minecraft.core.QuartPos.fromBlock(q[0]),
					//#endif
						net.minecraft.core.QuartPos.fromBlock(62), net.minecraft.core.QuartPos.fromBlock(q[1]));
					if (b.is(net.minecraft.tags.BiomeTags.IS_OCEAN) || b.is(net.minecraft.tags.BiomeTags.IS_DEEP_OCEAN)) return Math.min(max, r - 24);
				}
			}
		}
		return max;
	}

	/**
	 * A dry, solid, open spot near (x, z), searched outward in rings (1 block apart, 1.9). If there is none at all,
	 * the spot is made safe: the two blocks of the body cleared and a stone block put under the feet, so nobody ever
	 * starts inside a wall, a tree or a liquid.
	 */
	static BlockPos safeSpot(ServerLevel level, Kind kind, int x, int z, int search) {
		for (int r = 0; r <= search; r++) {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
					BlockPos p = standAt(level, kind, x + dx, z + dz);
					if (p != null) return p;
				}
			}
		}
		int y = kind == Kind.NETHER ? 70 : level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		BlockPos p = new BlockPos(x, Math.max(y, level.getMinY() + 2), z);
		makeSafe(level, p);
		return p;
	}

	/** Clears the body's two blocks (and the one over the head) and puts stone under the feet. */
	private static void makeSafe(ServerLevel level, BlockPos p) {
		for (int dy = 0; dy <= 2; dy++) level.setBlockAndUpdate(p.above(dy), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
		if (!good(level, p)) level.setBlockAndUpdate(p.below(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
	}

	/**
	 * Before every round (after the map was put back): both spawns are checked again, and a spawn that is no longer
	 * safe (a block placed there, a tree, water) moves to the nearest safe spot. Returns true when one moved.
	 */
	static boolean ensureSafeSpawns(ServerLevel level, Battlefield bf) {
		Spec spec = MAPS.get(bf.map);
		if (spec == null) return false;
		boolean moved = false;
		if (bf.spawnA != null && !good(level, bf.spawnA)) {
			bf.spawnA = safeSpot(level, spec.kind(), bf.spawnA.getX(), bf.spawnA.getZ(), 24);
			moved = true;
		}
		if (bf.spawnB != null && !good(level, bf.spawnB)) {
			bf.spawnB = safeSpot(level, spec.kind(), bf.spawnB.getX(), bf.spawnB.getZ(), 24);
			moved = true;
		}
		return moved;
	}

	private static BlockPos standAt(ServerLevel level, Kind kind, int x, int z) {
		if (kind == Kind.NETHER) {
			// under the bedrock roof: the first open pocket from y 100 down, on solid ground, not over lava
			for (int y = 100; y > 32; y--) {
				BlockPos p = new BlockPos(x, y, z);
				if (good(level, p)) return p;
			}
			return null;
		}
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		BlockPos p = new BlockPos(x, y, z);
		return good(level, p) ? p : null;
	}

	/**
	 * Safe to stand on: two blocks with nothing to collide with (air, grass or flowers - no leaves, logs, walls,
	 * liquids, fire, berry bushes or cactus) over a sturdy block that is not a liquid, powder snow, magma, leaves,
	 * cactus or a campfire; and nothing solid right over the head either.
	 */
	static boolean good(ServerLevel level, BlockPos p) {
		BlockState below = level.getBlockState(p.below());
		BlockState at = level.getBlockState(p), above = level.getBlockState(p.above());
		if (!at.isAir() && !at.canBeReplaced() || !above.isAir() && !above.canBeReplaced()) return false;
		if (!at.getCollisionShape(level, p).isEmpty() || !above.getCollisionShape(level, p.above()).isEmpty()) return false;
		for (BlockState b : new BlockState[]{at, above}) {
			if (b.is(net.minecraft.tags.BlockTags.FIRE) || b.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
				|| b.is(net.minecraft.world.level.block.Blocks.CACTUS) || b.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)) return false;
		}
		if (below.is(net.minecraft.world.level.block.Blocks.CACTUS) || below.is(net.minecraft.tags.BlockTags.CAMPFIRES)
			|| below.is(net.minecraft.world.level.block.Blocks.POINTED_DRIPSTONE)) return false;
		if (!at.getFluidState().isEmpty() || !above.getFluidState().isEmpty()) return false;
		if (!below.getFluidState().isEmpty() || below.getFluidState().is(FluidTags.LAVA)) return false;
		if (below.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) || below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
			|| below.is(net.minecraft.tags.BlockTags.LEAVES)) return false;
		return below.isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP);
	}
}
