package kr.hoyeon.practicekit.kit;

import com.mojang.serialization.Codec;
import kr.hoyeon.practicekit.bot.BotInventory;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Kits;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Kits saved by the player with /kit save. One file per kit under <world>/practicekit/kits/<name>.dat holding
 * every inventory slot (hotbar, backpack, armor, off hand) and the selected hotbar slot.
 */
public final class PlayerKits {
	private static final Codec<Map<String, ItemStack>> SLOTS = Codec.unboundedMap(Codec.STRING, ItemStack.CODEC);

	private PlayerKits() {
	}

	/** Kit names: letters, digits, _ and -, at most 32 characters. */
	public static boolean validName(String name) {
		return name.matches("[a-z0-9_\\-]{1,32}");
	}

	static Path dir(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("kits");
	}

	static Path file(MinecraftServer server, String name) {
		return dir(server).resolve(name.toLowerCase(Locale.ROOT) + ".dat");
	}

	public static boolean exists(MinecraftServer server, String name) {
		return validName(name) && Files.isRegularFile(file(server, name));
	}

	public static List<String> list(MinecraftServer server) {
		Path d = dir(server);
		if (!Files.isDirectory(d)) return List.of();
		try (Stream<Path> files = Files.list(d)) {
			return files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".dat"))
				.map(n -> n.substring(0, n.length() - 4)).sorted().toList();
		} catch (IOException e) {
			return List.of();
		}
	}

	public static void save(ServerPlayer player, String name) throws IOException {
		MinecraftServer server = player.level().getServer();
		Inventory inv = player.getInventory();
		Map<String, ItemStack> slots = new TreeMap<>();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty()) slots.put(Integer.toString(i), st.copy());
		}
		RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		CompoundTag tag = new CompoundTag();
		tag.put("Slots", SLOTS.encodeStart(ops, slots).getOrThrow());
		tag.putInt("Selected", inv.getSelectedSlot());
		tag.putString("Owner", player.getStringUUID()); // 1.18: 20 kits per player
		Files.createDirectories(dir(server));
		NbtIo.writeCompressed(tag, file(server, name));
	}

	/** 1.18: kits one player may keep. */
	public static final int MAX_PER_PLAYER = 20;

	/** Who saved the kit (empty for kits saved before 1.18). */
	public static String ownerOf(MinecraftServer server, String name) {
		try {
			return NbtIo.readCompressed(file(server, name), NbtAccounter.unlimitedHeap()).getStringOr("Owner", "");
		} catch (IOException | RuntimeException e) {
			return "";
		}
	}

	/** How many kits this player has saved. */
	public static int countOwnedBy(MinecraftServer server, String uuid) {
		int n = 0;
		for (String k : list(server)) if (uuid.equals(ownerOf(server, k))) n++;
		return n;
	}

	public static boolean delete(MinecraftServer server, String name) throws IOException {
		return validName(name) && Files.deleteIfExists(file(server, name));
	}

	/** Slot -> stack, plus the selected hotbar slot under key "selected". */
	record Loadout(Map<Integer, ItemStack> slots, int selected) {
	}

	static Loadout read(MinecraftServer server, String name) throws IOException {
		CompoundTag tag = NbtIo.readCompressed(file(server, name), NbtAccounter.unlimitedHeap());
		RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		Map<Integer, ItemStack> slots = new TreeMap<>();
		Tag raw = tag.get("Slots");
		if (raw != null) {
			SLOTS.parse(ops, raw).result().ifPresent(m -> m.forEach((k, v) -> {
				try {
					slots.put(Integer.parseInt(k), v);
				} catch (NumberFormatException ignored) {
				}
			}));
		}
		return new Loadout(slots, tag.getIntOr("Selected", 0));
	}

	public static void load(ServerPlayer player, String name) throws IOException {
		Loadout l = read(player.level().getServer(), name);
		Inventory inv = player.getInventory();
		inv.clearContent();
		l.slots.forEach((slot, st) -> {
			if (slot >= 0 && slot < inv.getContainerSize()) inv.setItem(slot, st.copy());
		});
		inv.setSelectedSlot(Math.max(0, Math.min(8, l.selected)));
		player.inventoryMenu.broadcastChanges();
	}

	/**
	 * Equips a bot with a saved kit: armor and off hand from their slots, the selected hotbar item in the main
	 * hand, the rest in its backpack. The fighting style is inferred from the items.
	 */
	public static void applyToBot(MinecraftServer server, LivingEntity bot, BotSettings s, String name) throws IOException {
		Loadout l = read(server, name);
		s.kit = "custom:" + name;
		s.inventory.clear();
		s.kitCounts.clear();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR || slot.getType() == EquipmentSlot.Type.HAND) {
				bot.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		List<ItemStack> rest = new ArrayList<>();
		l.slots.forEach((slot, st) -> {
			EquipmentSlot eq = Inventory.EQUIPMENT_SLOT_MAPPING.get((int) slot);
			if (eq != null) bot.setItemSlot(eq, st.copy());
			else if (slot == l.selected) bot.setItemSlot(EquipmentSlot.MAINHAND, st.copy());
			else rest.add(st.copy());
		});
		for (ItemStack st : rest) BotInventory.add(s.inventory, st);
		s.style = Kits.inferStyle(bot, s.inventory);
		s.restyle();
	}
}
