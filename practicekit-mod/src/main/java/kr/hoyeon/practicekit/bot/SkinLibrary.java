package kr.hoyeon.practicekit.bot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import kr.hoyeon.practicekit.PracticeKit;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.StringUtil;
import net.minecraft.util.Util;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The skins a player can pick for a bot (1.18): the skins shipped with the mod, then every skin added from the menu
 * (a player's skin fetched from Mojang once and saved in the world folder, practicekit/skins.json, so it keeps
 * working offline). A skin that can't be loaded, or a player that doesn't exist, is Steve.
 */
public final class SkinLibrary {
	public enum Sort { AZ, ADDED, ZA }

	/** A skin in the list: its name, when it was added (bundled ones first, in their order), its profile. */
	public record Entry(String name, int order, boolean bundled, ResolvableProfile profile) {
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Map<String, Entry> SAVED = new LinkedHashMap<>();
	private static MinecraftServer loadedFor;

	private SkinLibrary() {
	}

	private static Path file(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("skins.json");
	}

	/** Steve: a profile with no textures (the game draws the default skin). */
	public static ResolvableProfile steve() {
		JsonObject o = new JsonObject();
		o.addProperty("texture", "minecraft:entity/player/wide/steve");
		return ResolvableProfile.CODEC.parse(JsonOps.INSTANCE, o).result().orElseGet(() -> Skins.bundled(Skins.names().get(0)));
	}

	private static synchronized void ensure(MinecraftServer server) {
		if (loadedFor == server) return;
		loadedFor = server;
		SAVED.clear();
		Path f = file(server);
		if (!Files.isRegularFile(f)) return;
		try {
			JsonArray a = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonArray();
			int i = 0;
			for (JsonElement e : a) {
				JsonObject o = e.getAsJsonObject();
				String name = o.get("name").getAsString();
				ResolvableProfile prof = o.has("profile")
					? ResolvableProfile.CODEC.parse(JsonOps.INSTANCE, o.get("profile")).result().orElse(null) : null;
				if (prof == null) prof = steve();
				SAVED.put(name.toLowerCase(Locale.ROOT), new Entry(name, Skins.BUNDLED.size() + i++, false, prof));
			}
		} catch (IOException | RuntimeException e) {
			PracticeKit.LOGGER.warn("practicekit/skins.json could not be read", e);
		}
	}

	public static synchronized void save(MinecraftServer server) {
		ensure(server);
		JsonArray a = new JsonArray();
		for (Entry e : SAVED.values()) {
			JsonObject o = new JsonObject();
			o.addProperty("name", e.name());
			ResolvableProfile.CODEC.encodeStart(JsonOps.INSTANCE, e.profile()).result().ifPresent(j -> o.add("profile", j));
			a.add(o);
		}
		try {
			Path f = file(server);
			Files.createDirectories(f.getParent());
			Path tmp = f.resolveSibling("skins.json.tmp");
			Files.writeString(tmp, GSON.toJson(a), StandardCharsets.UTF_8);
			Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			PracticeKit.LOGGER.warn("practicekit/skins.json could not be saved", e);
		}
	}

	/** Every skin: the bundled ones, then the saved ones. */
	public static synchronized List<Entry> all(MinecraftServer server) {
		ensure(server);
		List<Entry> out = new ArrayList<>();
		int i = 0;
		for (String n : Skins.names()) out.add(new Entry(n, i++, true, Skins.bundled(n)));
		for (Entry e : SAVED.values()) if (Skins.bundledName(e.name()) == null) out.add(e);
		return out;
	}

	/** Sorted and filtered by a search word (part of the name, any case). */
	public static List<Entry> list(MinecraftServer server, Sort sort, String search) {
		List<Entry> l = new ArrayList<>(all(server));
		if (search != null && !search.isBlank()) {
			String q = search.toLowerCase(Locale.ROOT);
			l.removeIf(e -> !e.name().toLowerCase(Locale.ROOT).contains(q));
		}
		Comparator<Entry> byName = Comparator.comparing(e -> e.name().toLowerCase(Locale.ROOT));
		switch (sort) {
			case AZ -> l.sort(byName);
			case ZA -> l.sort(byName.reversed());
			case ADDED -> l.sort(Comparator.comparingInt(Entry::order));
		}
		return l;
	}

	/** A saved (added) skin by name, or null. */
	public static synchronized ResolvableProfile saved(MinecraftServer server, String name) {
		ensure(server);
		Entry e = SAVED.get(name.toLowerCase(Locale.ROOT));
		return e == null ? null : e.profile();
	}

	/** The profile to show for a skin name: bundled, saved, or Steve. */
	public static ResolvableProfile profile(MinecraftServer server, String name) {
		if (name == null) return steve();
		if (Skins.bundledName(name) != null) return Skins.bundled(name);
		ResolvableProfile p = saved(server, name);
		return p != null ? p : steve();
	}

	public static synchronized boolean remove(MinecraftServer server, String name) {
		ensure(server);
		boolean r = SAVED.remove(name.toLowerCase(Locale.ROOT)) != null;
		if (r) save(server);
		return r;
	}

	public static synchronized void put(MinecraftServer server, String name, ResolvableProfile profile) {
		ensure(server);
		Entry old = SAVED.remove(name.toLowerCase(Locale.ROOT));
		SAVED.put(name.toLowerCase(Locale.ROOT), new Entry(name, old != null ? old.order() : Skins.BUNDLED.size() + SAVED.size(), false, profile));
		save(server);
	}

	/**
	 * Whether Mojang's profile service answers right now (a known account looked up, at most 4 seconds). Runs off
	 * the server thread; the future completes there.
	 */
	public static CompletableFuture<Boolean> online(MinecraftServer server) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return server.services().profileResolver().fetchByName("Technoblade").isPresent();
			} catch (RuntimeException e) {
				return false;
			}
		}, Util.nonCriticalIoPool()).completeOnTimeout(false, 4, TimeUnit.SECONDS).exceptionally(t -> false);
	}

	/** Result of {@link #fetch}: found (with a skin), the player doesn't exist, or the lookup failed. */
	public enum Fetch { FOUND, NO_PLAYER, FAILED }

	/** Looks a player up on Mojang and saves their skin (Steve when they don't exist). */
	public static CompletableFuture<Fetch> fetch(MinecraftServer server, String name) {
		if (!StringUtil.isValidPlayerName(name)) return CompletableFuture.completedFuture(Fetch.NO_PLAYER);
		return CompletableFuture.supplyAsync(() -> {
			try {
				return server.services().profileResolver().fetchByName(name);
			} catch (RuntimeException e) {
				return null;
			}
		}, Util.nonCriticalIoPool()).completeOnTimeout(null, 8, TimeUnit.SECONDS).thenApplyAsync(found -> {
			if (found == null) return Fetch.FAILED;
			Optional<GameProfile> g = found;
			if (g.isEmpty()) {
				put(server, name, steve());
				return Fetch.NO_PLAYER;
			}
			ResolvableProfile p = g.get().properties().get("textures").isEmpty() ? steve() : ResolvableProfile.createResolved(g.get());
			put(server, g.get().name(), p);
			return Fetch.FOUND;
		}, server);
	}
}
