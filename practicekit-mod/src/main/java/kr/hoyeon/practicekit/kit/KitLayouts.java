package kr.hoyeon.practicekit.kit;

import kr.hoyeon.practicekit.bot.Kits;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The order each player keeps a built-in kit in, set in the /kit layout editor (MCPVP "Edit Layout").
 * Stored per player and kit in <world>/practicekit/kit_layouts.dat as 37 numbers: for every position (36 inventory
 * slots, then the off hand) the kit slot whose item goes there, -1 for an empty position. Armor never moves.
 */
public final class KitLayouts {
	/** Positions: 0-35 inventory slots, 36 the off hand. */
	public static final int SIZE = 37, OFFHAND = 36;

	private static CompoundTag cache;
	private static Path cachePath;

	private KitLayouts() {
	}

	private static Path file(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("kit_layouts.dat");
	}

	private static CompoundTag all(MinecraftServer server) {
		Path f = file(server);
		if (cache == null || !f.equals(cachePath)) {
			cachePath = f;
			cache = new CompoundTag();
			if (Files.isRegularFile(f)) {
				try {
					cache = NbtIo.readCompressed(f, NbtAccounter.unlimitedHeap());
				} catch (IOException ignored) {
					// a broken file: start over with the kits' own order
				}
			}
		}
		return cache;
	}

	/** The saved order of a kit, or null when the player keeps the kit's own order. */
	public static int[] get(ServerPlayer player, String kit) {
		CompoundTag p = all(player.level().getServer()).getCompoundOrEmpty(player.getStringUUID());
		int[] perm = p.getIntArray(kit).orElse(null);
		return perm != null && perm.length == SIZE ? perm : null;
	}

	public static void set(ServerPlayer player, String kit, int[] perm) {
		MinecraftServer server = player.level().getServer();
		CompoundTag root = all(server);
		CompoundTag p = root.getCompoundOrEmpty(player.getStringUUID());
		if (perm == null) p.remove(kit);
		else p.putIntArray(kit, perm);
		root.put(player.getStringUUID(), p);
		try {
			Files.createDirectories(file(server).getParent());
			NbtIo.writeCompressed(root, file(server));
		} catch (IOException ignored) {
			// not saved: the kit comes in its own order
		}
	}

	/** The item a kit has at a position (36 = off hand). */
	public static ItemStack at(Kits.Layout l, int pos) {
		return pos == OFFHAND ? l.offhand : l.slots[pos];
	}

	/**
	 * Reorders a kit the way the player saved it. A saved order that no longer fits the kit (a later version
	 * changed the kit) is ignored, so no item is ever lost or doubled.
	 */
	public static Kits.Layout arrange(ServerPlayer player, String kit, Kits.Layout l) {
		int[] perm = get(player, kit);
		if (perm == null || !valid(l, perm)) return l;
		ItemStack[] slots = new ItemStack[36];
		for (int p = 0; p < 36; p++) slots[p] = perm[p] < 0 ? ItemStack.EMPTY : at(l, perm[p]);
		ItemStack off = perm[OFFHAND] < 0 ? ItemStack.EMPTY : at(l, perm[OFFHAND]);
		System.arraycopy(slots, 0, l.slots, 0, 36);
		l.offhand = off;
		return l;
	}

	/** Every kit item exactly once, nothing pointing at an empty kit slot. */
	public static boolean valid(Kits.Layout l, int[] perm) {
		if (perm.length != SIZE) return false;
		boolean[] seen = new boolean[SIZE];
		for (int src : perm) {
			if (src < 0) continue;
			if (src >= SIZE || seen[src] || at(l, src).isEmpty()) return false;
			seen[src] = true;
		}
		for (int i = 0; i < SIZE; i++) if (!seen[i] && !at(l, i).isEmpty()) return false;
		return true;
	}
}
