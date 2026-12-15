package io.github.hoyeonlyu.pluginsp;

import java.lang.management.ManagementFactory;

/**
 * Server performance presets. Each sets the view / simulation distance, how far entities are sent to players,
 * and (on Paper) the mob spawn limits. AUTO picks one from this computer's CPU cores and RAM.
 */
public enum PerfPreset {
	VERY_LOW(4, 3, 50, 0.5),
	LOW(6, 4, 75, 0.7),
	MID(8, 6, 100, 1.0),
	HIGH(12, 8, 100, 1.0),
	VERY_HIGH(16, 10, 150, 1.0),
	AUTO(0, 0, 0, 0);

	/** chunks sent to players */
	public final int view;
	/** chunks around players where mobs, crops, redstone etc. run */
	public final int simulation;
	/** % of the vanilla distance at which entities are sent to players */
	public final int entityRange;
	/** multiplier for the vanilla mob spawn limits (monsters 70, animals 10, …) */
	public final double spawnScale;

	PerfPreset(int view, int simulation, int entityRange, double spawnScale) {
		this.view = view;
		this.simulation = simulation;
		this.entityRange = entityRange;
		this.spawnScale = spawnScale;
	}

	/** The concrete preset (AUTO resolved for this computer). */
	public PerfPreset resolve() {
		return this == AUTO ? forThisComputer() : this;
	}

	public static int cores() {
		return Runtime.getRuntime().availableProcessors();
	}

	public static long ramGb() {
		try {
			if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
				return Math.round(os.getTotalMemorySize() / (1024.0 * 1024 * 1024));
			}
		} catch (Throwable ignored) {
		}
		return 8;
	}

	/**
	 * The game and the server share this computer, so the server gets the lower of what the CPU and the RAM allow:
	 * ≤4 cores or ≤6 GB → very low, ≤6 cores or ≤10 GB → low, ≤8 cores or ≤18 GB → mid, ≤12 cores or ≤34 GB → high, else very high.
	 */
	public static PerfPreset forThisComputer() {
		int c = cores();
		long r = ramGb();
		int byCpu = c <= 4 ? 0 : c <= 6 ? 1 : c <= 8 ? 2 : c <= 12 ? 3 : 4;
		int byRam = r <= 6 ? 0 : r <= 10 ? 1 : r <= 18 ? 2 : r <= 34 ? 3 : 4;
		return values()[Math.min(byCpu, byRam)];
	}

	/** Bukkit spawn-limits keys and their vanilla values. */
	public static final String[] SPAWN_KEYS = {"monsters", "animals", "water-animals", "water-ambient", "water-underground-creature", "axolotls", "ambient"};
	public static final int[] SPAWN_VANILLA = {70, 10, 5, 20, 5, 5, 15};

	public int spawnLimit(int i) {
		return Math.max(1, (int) Math.round(SPAWN_VANILLA[i] * spawnScale));
	}
}
