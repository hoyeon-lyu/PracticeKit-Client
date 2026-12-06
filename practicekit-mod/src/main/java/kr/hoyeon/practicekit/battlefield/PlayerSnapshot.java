package kr.hoyeon.practicekit.battlefield;

import com.mojang.serialization.Codec;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Everything a player had before entering an arena: where they stood, game mode, the whole inventory (hotbar,
 * backpack, armor, off hand), health, food, experience and effects. It is written to
 * <world>/practicekit/battlefield/backup/<uuid>.dat before the arena kit replaces the inventory, so a crash, a
 * disconnect or a server stop mid-match never loses it: the next login puts everything back.
 */
final class PlayerSnapshot {
	private static final Codec<Map<String, ItemStack>> SLOTS = Codec.unboundedMap(Codec.STRING, ItemStack.CODEC);
	private static final Codec<List<MobEffectInstance>> EFFECTS = MobEffectInstance.CODEC.listOf();

	private PlayerSnapshot() {
	}

	static Path dir(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("battlefield").resolve("backup");
	}

	static Path file(MinecraftServer server, UUID id) {
		return dir(server).resolve(id + ".dat");
	}

	/** 2.6.1: the snapshot saved for this player name under another UUID, or null. */
	static @Nullable UUID findByName(MinecraftServer server, String name) {
		for (UUID id : saved(server)) {
			try {
				CompoundTag t = NbtIo.readCompressed(file(server, id), NbtAccounter.unlimitedHeap());
				if (name.equalsIgnoreCase(t.getStringOr("Name", ""))) return id;
			} catch (IOException ignored) {
			}
		}
		return null;
	}

	/** Everyone with a snapshot on disk. */
	static Set<UUID> saved(MinecraftServer server) {
		Set<UUID> ids = new java.util.HashSet<>();
		Path d = dir(server);
		if (!Files.isDirectory(d)) return ids;
		try (var files = Files.list(d)) {
			files.map(f -> f.getFileName().toString()).filter(n -> n.endsWith(".dat")).forEach(n -> {
				try {
					ids.add(UUID.fromString(n.substring(0, n.length() - 4)));
				} catch (IllegalArgumentException ignored) {
				}
			});
		} catch (IOException ignored) {
		}
		return ids;
	}

	/** Saves the player's state. An existing snapshot is kept (it is the older, real one). */
	static void save(ServerPlayer p) throws IOException {
		MinecraftServer server = p.level().getServer();
		Path f = file(server, p.getUUID());
		if (Files.isRegularFile(f)) return;
		RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);
		CompoundTag t = new CompoundTag();
		// 2.6.1: the name too, so the snapshot is found when the same player comes back with another UUID
		// (a world played on an offline-mode server, opened later in singleplayer)
		t.putString("Name", p.getName().getString());
		t.putString("Dim", p.level().dimension().identifier().toString());
		t.putDouble("X", p.getX());
		t.putDouble("Y", p.getY());
		t.putDouble("Z", p.getZ());
		t.putFloat("Yaw", p.getYRot());
		t.putFloat("Pitch", p.getXRot());
		t.putString("GameMode", p.gameMode.getGameModeForPlayer().getName());
		Inventory inv = p.getInventory();
		Map<String, ItemStack> slots = new TreeMap<>();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty()) slots.put(Integer.toString(i), st.copy());
		}
		t.put("Slots", SLOTS.encodeStart(ops, slots).getOrThrow());
		t.putInt("Selected", inv.getSelectedSlot());
		t.putFloat("Health", p.getHealth());
		t.putInt("Food", p.getFoodData().getFoodLevel());
		t.putFloat("Saturation", p.getFoodData().getSaturationLevel());
		t.putInt("XpLevel", p.experienceLevel);
		t.putFloat("XpProgress", p.experienceProgress);
		t.putInt("XpTotal", p.totalExperience);
		List<MobEffectInstance> effects = new ArrayList<>();
		for (MobEffectInstance e : p.getActiveEffects()) effects.add(new MobEffectInstance(e));
		t.put("Effects", EFFECTS.encodeStart(ops, effects).getOrThrow());
		Files.createDirectories(dir(server));
		// write to a temp file first: a half-written snapshot must never replace nothing
		Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
		NbtIo.writeCompressed(t, tmp);
		Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
	}

	/**
	 * Puts the saved state back and deletes the snapshot. Returns false (and keeps the file) when it cannot be read.
	 * A position in a dimension that no longer exists (a deleted arena) becomes the world spawn.
	 */
	static boolean restore(ServerPlayer p) {
		return restore(p, p.getUUID());
	}

	/** The snapshot saved under {@code id} (normally the player's own UUID) put back on this player. */
	static boolean restore(ServerPlayer p, UUID id) {
		MinecraftServer server = p.level().getServer();
		Path f = file(server, id);
		if (!Files.isRegularFile(f)) return false;
		CompoundTag t;
		try {
			t = NbtIo.readCompressed(f, NbtAccounter.unlimitedHeap());
		} catch (IOException e) {
			return false;
		}
		RegistryOps<Tag> ops = server.registryAccess().createSerializationContext(NbtOps.INSTANCE);

		ServerLevel level = null;
		Identifier dimId = Identifier.tryParse(t.getStringOr("Dim", "minecraft:overworld"));
		if (dimId != null && !Battlefields.isArenaDimension(dimId)) {
			level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
		}
		Vec3 pos;
		float yaw = t.getFloatOr("Yaw", 0F), pitch = t.getFloatOr("Pitch", 0F);
		if (level == null) {
			level = server.findRespawnDimension();
			pos = Vec3.atBottomCenterOf(server.getRespawnData().pos());
		} else {
			pos = new Vec3(t.getDoubleOr("X", 0), t.getDoubleOr("Y", 64), t.getDoubleOr("Z", 0));
		}

		p.stopUsingItem();
		p.removeAllEffects();
		p.clearFire();
		p.resetFallDistance();
		p.setDeltaMovement(Vec3.ZERO);
		p.teleportTo(level, pos.x, pos.y, pos.z, Set.of(), yaw, pitch, true);
		p.setGameMode(GameType.byName(t.getStringOr("GameMode", "survival")));

		Inventory inv = p.getInventory();
		inv.clearContent();
		Tag raw = t.get("Slots");
		if (raw != null) {
			SLOTS.parse(ops, raw).result().ifPresent(m -> m.forEach((k, v) -> {
				try {
					int slot = Integer.parseInt(k);
					if (slot >= 0 && slot < inv.getContainerSize()) inv.setItem(slot, v.copy());
				} catch (NumberFormatException ignored) {
				}
			}));
		}
		inv.setSelectedSlot(Math.max(0, Math.min(8, t.getIntOr("Selected", 0))));
		p.containerMenu.broadcastChanges();
		p.inventoryMenu.broadcastChanges();

		p.setHealth(Math.max(1F, Math.min(p.getMaxHealth(), t.getFloatOr("Health", p.getMaxHealth()))));
		p.getFoodData().setFoodLevel(t.getIntOr("Food", 20));
		p.getFoodData().setSaturation(t.getFloatOr("Saturation", 5F));
		p.setExperienceLevels(t.getIntOr("XpLevel", 0)); // also makes the server resend the experience bar
		p.experienceProgress = t.getFloatOr("XpProgress", 0F);
		p.totalExperience = t.getIntOr("XpTotal", 0);
		Tag fx = t.get("Effects");
		if (fx != null) EFFECTS.parse(ops, fx).result().ifPresent(list -> list.forEach(e -> p.addEffect(new MobEffectInstance(e))));

		try {
			Files.deleteIfExists(f);
		} catch (IOException ignored) {
			// restored anyway; a stale file is only read again if the player enters an arena (and then kept as is)
		}
		return true;
	}
}
