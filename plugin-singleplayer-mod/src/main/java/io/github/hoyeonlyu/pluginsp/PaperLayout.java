package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/**
 * Paper 26.1+ keeps a few world-wide save files under {@code dimensions/minecraft/overworld/data/minecraft/} while
 * vanilla (singleplayer) reads them from {@code data/minecraft/}. After Paper has run, singleplayer finds an unusable
 * or missing {@code world_gen_settings.dat} and refuses to load ("Overworld settings missing" → "Failed to load world
 * in Safe Mode"). These helpers keep both places in step:
 * <ul>
 * <li>{@link #toVanilla}: after the server stops, and before singleplayer opens the world (also repairs worlds that
 * were already broken by an older version of this mod)</li>
 * <li>{@link #toPaper}: before Paper starts, hands over what singleplayer changed meanwhile (game rules, weather…)</li>
 * </ul>
 */
public final class PaperLayout {
	/** the files Paper moves (see PaperMC's 26.1 notes) */
	static final List<String> FILES = List.of("world_gen_settings.dat", "game_rules.dat", "weather.dat", "scheduled_events.dat", "wandering_trader.dat");

	private PaperLayout() {}

	private static Path paperData(Path worldDir) {
		return worldDir.resolve("dimensions").resolve("minecraft").resolve("overworld").resolve("data");
	}

	/** Paper has run on this world (it keeps its own files next to the moved ones) */
	public static boolean touchedByPaper(Path worldDir) {
		return Files.isDirectory(paperData(worldDir).resolve("paper"))
			|| Files.isRegularFile(paperData(worldDir).resolve("minecraft").resolve("world_gen_settings.dat"));
	}

	/** Paper's copies → the place singleplayer reads. Keeps a one-time backup of what was there before. */
	public static void toVanilla(Path worldDir) {
		if (!touchedByPaper(worldDir)) return;
		Path from = paperData(worldDir).resolve("minecraft");
		Path to = worldDir.resolve("data").resolve("minecraft");
		Path backup = worldDir.resolve("pluginsp").resolve("backup").resolve("data-minecraft-before-paper");
		for (String name : FILES) {
			Path src = from.resolve(name);
			Path dst = to.resolve(name);
			try {
				if (!Files.isRegularFile(src)) continue;
				boolean broken = name.equals("world_gen_settings.dat") && Files.isRegularFile(dst) && !hasOverworld(dst);
				// singleplayer's own copy is as new or newer: keep it (unless it is the unusable one)
				if (!broken && Files.isRegularFile(dst) && !newer(src, dst)) continue;
				if (name.equals("world_gen_settings.dat") && !hasOverworld(src)) continue; // never replace with something just as bad
				if (Files.isRegularFile(dst) && !Files.exists(backup.resolve(name))) {
					Files.createDirectories(backup);
					Files.copy(dst, backup.resolve(name), StandardCopyOption.COPY_ATTRIBUTES);
				}
				copyAtomic(src, dst);
				PluginSp.LOGGER.info("Paper → singleplayer: {}", name);
			} catch (IOException e) {
				PluginSp.LOGGER.warn("Could not hand {} back to singleplayer", name, e);
			}
		}
	}

	/** Singleplayer's newer copies → where Paper reads them. Only files Paper already has (it converts the rest itself). */
	public static void toPaper(Path worldDir) {
		if (!touchedByPaper(worldDir)) return;
		Path from = worldDir.resolve("data").resolve("minecraft");
		Path to = paperData(worldDir).resolve("minecraft");
		for (String name : FILES) {
			Path src = from.resolve(name);
			Path dst = to.resolve(name);
			try {
				if (!Files.isRegularFile(src) || !Files.isRegularFile(dst)) continue;
				if (!newer(src, dst)) continue;
				if (name.equals("world_gen_settings.dat") && !hasOverworld(src)) continue;
				copyAtomic(src, dst);
				PluginSp.LOGGER.info("singleplayer → Paper: {}", name);
			} catch (IOException e) {
				PluginSp.LOGGER.warn("Could not hand {} to Paper", name, e);
			}
		}
	}

	/** a is newer than b by more than the 2 s some file systems round to */
	private static boolean newer(Path a, Path b) throws IOException {
		FileTime ta = Files.getLastModifiedTime(a), tb = Files.getLastModifiedTime(b);
		return ta.toMillis() - tb.toMillis() > 2000;
	}

	/** what singleplayer needs: a readable world_gen_settings.dat whose dimensions include the overworld */
	static boolean hasOverworld(Path file) {
		try {
			CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			return root.getCompoundOrEmpty("data").getCompoundOrEmpty("dimensions").contains("minecraft:overworld");
		} catch (Exception e) {
			return false;
		}
	}

	/** copy to a temp file next to the target, then swap it in, so a crash never leaves half a file */
	private static void copyAtomic(Path src, Path dst) throws IOException {
		Files.createDirectories(dst.getParent());
		Path tmp = dst.resolveSibling(dst.getFileName() + ".pluginsp-tmp");
		Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
		try {
			Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
