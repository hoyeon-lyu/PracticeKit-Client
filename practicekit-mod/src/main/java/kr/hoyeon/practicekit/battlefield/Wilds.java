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
		add("nether", Kind.NETHER, Biomes.CRIMSON_FOREST, Biomes.NETHER_WASTES, Biomes.WARPED_FOREST);
		add("end", Kind.END);
	}

	@SafeVarargs
	private static void add(String id, Kind kind, ResourceKey<Biome>... biomes) {
		MAPS.put(id, new Spec(id, kind, Set.of(biomes)));
	}

	static boolean isNatural(String map) {
		return MAPS.containsKey(map);
	}

	/** Every map name, natural ones first, then the three built arenas. */
	static List<String> allNames() {
		List<String> names = new java.util.ArrayList<>(MAPS.keySet());
		names.addAll(Arena.BUILT);
		return names;
	}

	/** Width of the world border. 768 to 2048 blocks: 200 to 600 times the area of the 1.8 arenas. */
	static int borderSize(String type) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace" -> 2048;
			case "crystal", "bow", "tnt_cart", "uhc", "classic", "early_game", "late_game", "creeper", "trident" -> 1024;
			default -> 768;
		};
	}

	/** How far apart the two players start. */
	static int spawnGap(String type) {
		return switch (type) {
			case "mace", "elytra_mace", "firework_mace", "spear_mace", "bow", "tnt_cart" -> 40;
			case "crystal", "uhc", "classic", "early_game", "late_game", "creeper", "trident" -> 28;
			default -> 20;
		};
	}

	/** The map a new battlefield gets: one that suits the kit, picked by the battlefield's name when several do. */
	static String defaultMap(String type, String name) {
		String[] pool = switch (type) {
			case "crystal" -> new String[]{"plains", "desert", "snowy", "badlands"};          // wide, flat, deep ground
			case "mace", "elytra_mace", "firework_mace", "spear_mace" -> new String[]{"meadow", "mountains", "badlands", "savanna"}; // heights
			case "bow", "tnt_cart" -> new String[]{"plains", "savanna", "desert"};
			case "uhc", "classic", "early_game", "late_game" -> new String[]{"forest", "taiga", "plains", "jungle"};
			case "trident" -> new String[]{"taiga", "plains", "jungle"};
			default -> new String[]{"forest", "plains", "cherry", "taiga", "snowy"};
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
		if (spec.kind() != Kind.END && !spec.biomes().isEmpty()) {
			// start the search at a spot of its own for each battlefield, so two "forest" maps differ
			int ox = (int) (bf.seed % 4000), oz = (int) ((bf.seed / 4000) % 4000);
			Pair<BlockPos, Holder<Biome>> found = level.findClosestBiome3d(
				h -> spec.biomes().stream().anyMatch(h::is), new BlockPos(ox, 64, oz), 4000, 48, 64);
			if (found != null) centre = found.getFirst();
		}
		int size = borderSize(bf.type);
		level.getWorldBorder().setCenter(centre.getX() + 0.5, centre.getZ() + 0.5);
		level.getWorldBorder().setSize(size);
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

	/** A dry, solid, open spot near (x, z), searched outward in rings; the given spot if nothing better. */
	static BlockPos safeSpot(ServerLevel level, Kind kind, int x, int z, int search) {
		for (int r = 0; r <= search; r += 2) {
			for (int dx = -r; dx <= r; dx += 2) {
				for (int dz = -r; dz <= r; dz += 2) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
					BlockPos p = standAt(level, kind, x + dx, z + dz);
					if (p != null) return p;
				}
			}
		}
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		return new BlockPos(x, Math.max(y, level.getMinY() + 1), z);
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

	/** Two blocks of air (no liquid) over a solid block that is not a liquid, ice to slide on or powder snow. */
	private static boolean good(ServerLevel level, BlockPos p) {
		BlockState below = level.getBlockState(p.below());
		BlockState at = level.getBlockState(p), above = level.getBlockState(p.above());
		if (!at.isAir() && !at.canBeReplaced() || !above.isAir() && !above.canBeReplaced()) return false;
		if (!at.getFluidState().isEmpty() || !above.getFluidState().isEmpty()) return false;
		if (!below.getFluidState().isEmpty() || below.getFluidState().is(FluidTags.LAVA)) return false;
		if (below.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) || below.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
			|| below.is(net.minecraft.tags.BlockTags.LEAVES)) return false;
		return below.isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP);
	}
}
