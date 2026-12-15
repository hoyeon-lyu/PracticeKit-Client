package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Picks a heap size for the server from what it will actually have to hold:
 * the server itself, each enabled plugin / mod (heavier for big jars and known memory-hungry ones),
 * datapacks, and the chunks every player keeps loaded (view distance², times the players who can be online).
 * The result gets GC headroom and is capped so the game and the OS still fit in this computer's RAM.
 */
public final class MemoryEstimator {
	/** Plugins/mods that are known to need a lot more than their jar size suggests (maps, world editing, big content). */
	private static final List<String> HEAVY = List.of(
		"dynmap", "bluemap", "squaremap", "pl3xmap", "worldedit", "fastasyncworldedit", "fawe", "worldguard",
		"mythicmobs", "modelengine", "citizens", "geyser", "floodgate", "itemsadder", "oraxen", "nexo", "coreprotect",
		"distanthorizons", "c2me", "chunky", "spark", "create", "terralith", "tectonic");

	public record Estimate(int mb, int base, int plugins, int pluginCount, int chunks, int players, int capMb, boolean capped) {}

	private MemoryEstimator() {}

	public static Estimate estimate(WorldRef world, WorldServerSettings s) {
		return compute(world, s, s.perfPreset.resolve(), s.allowLan ? Math.max(1, s.maxPlayers) : 1, 1.35, 1024);
	}

	/**
	 * The least that runs this world's server: lightest preset, one player, 10% headroom. Used the first time a
	 * world's server is opened ("가장 최소한의 사양"); never below 768 MB (Paper/Fabric themselves need about that).
	 */
	public static int minimum(WorldRef world, WorldServerSettings s) {
		return compute(world, s, PerfPreset.VERY_LOW, 1, 1.10, 768).mb();
	}

	private static Estimate compute(WorldRef world, WorldServerSettings s, PerfPreset preset, int players, double headroom, int floor) {
		int base = switch (s.serverType) {
			case PAPER -> 640;
			case FABRIC -> 512;
			case HYBRID -> 768; // Fabric + the Bukkit layer
		};

		// ---- plugins and/or mods
		int count = 0;
		double extMb = 0;
		if (s.usesPlugins()) {
			for (Path jar : jars(world.pluginsDir(s))) {
				count++;
				extMb += 24 + size(jar) / 1048576.0 * 2.5 + heavy(jar);
			}
		}
		if (s.usesMods()) {
			for (Path jar : jars(world.modsDir())) {
				count++;
				extMb += 32 + size(jar) / 1048576.0 * 3.0 + heavy(jar);
			}
		}
		extMb += dirSize(world.datapacksDir()) / 1048576.0 * 2;

		// ---- chunks: each player keeps (2·view + 1)² chunks loaded; simulation distance chunks also tick entities
		int view = preset.view, sim = Math.min(preset.simulation, view);
		double perPlayer = sq(2 * view + 1) * 0.11 + sq(2 * sim + 1) * 0.06 + 24;
		// players often stand near each other; count the 2nd+ player as 70%
		double chunkMb = perPlayer * (1 + (players - 1) * 0.7);

		double total = (base + extMb + chunkMb) * headroom;
		int mb = roundUp((int) Math.ceil(total), 256);
		mb = Math.max(floor, mb);

		int cap = capMb();
		boolean capped = mb > cap;
		if (capped) mb = Math.max(floor, cap);
		return new Estimate(mb, base, (int) Math.round(extMb), count, (int) Math.round(chunkMb), players, cap, capped);
	}

	private static int heavy(Path jar) {
		String name = jar.getFileName().toString().toLowerCase(Locale.ROOT);
		return HEAVY.stream().anyMatch(name::contains) ? 192 : 0;
	}

	/** Physical RAM minus what the running game may use minus ~2 GB for the OS, rounded down, at most 16 GB. */
	public static int capMb() {
		long total = 8L << 30;
		try {
			if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
				total = os.getTotalMemorySize();
			}
		} catch (Throwable ignored) {
		}
		long game = Runtime.getRuntime().maxMemory();
		long free = total - game - (2L << 30);
		int mb = (int) Math.max(1024, Math.min(16384, free >> 20));
		return mb / 256 * 256;
	}

	private static List<Path> jars(Path dir) {
		if (!Files.isDirectory(dir)) return List.of();
		try (Stream<Path> s = Files.list(dir)) {
			return s.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).toList();
		} catch (IOException e) {
			return List.of();
		}
	}

	private static long dirSize(Path dir) {
		if (!Files.isDirectory(dir)) return 0;
		try (Stream<Path> s = Files.walk(dir, 3)) {
			return s.filter(Files::isRegularFile).mapToLong(MemoryEstimator::size).sum();
		} catch (IOException e) {
			return 0;
		}
	}

	private static long size(Path p) {
		try {
			return Files.size(p);
		} catch (IOException e) {
			return 0;
		}
	}

	private static double sq(int x) {
		return (double) x * x;
	}

	private static int roundUp(int v, int step) {
		return (v + step - 1) / step * step;
	}
}
