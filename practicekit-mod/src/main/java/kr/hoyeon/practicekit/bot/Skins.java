package kr.hoyeon.practicekit.bot;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.JsonOps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.StringUtil;
import net.minecraft.util.Util;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bot skins.
 * - Bundled: skins of well-known Minecraft YouTubers, downloaded from Mojang's official API on 2026-11-28 (every
 *   username verified to exist) and shipped in the mod, so they work offline. A bot gets a random one.
 * - By name: /practicebot spawn ... <kit> <player>. If the game can reach Mojang, the player's current skin is
 *   fetched (server profile resolver); offline or unknown names fall back to the bundled copy or a random one.
 */
public final class Skins {
	/** display name -> slim model */
	public static final Map<String, Boolean> BUNDLED = new LinkedHashMap<>();

	static {
		add("Technoblade", false);
		add("Dream", true);
		add("GeorgeNotFound", false);
		add("Sapnap", true);
		add("TommyInnit", false);
		add("Tubbo", false);
		add("Ph1LzA", false);
		add("Quackity", false);
		add("Skeppy", false);
		add("BadBoyHalo", false);
		add("Grian", true);
		add("MumboJumbo", false);
		add("Marlowww", true);
		add("fruitberries", false);
		add("Purpled", true);
		add("xNestorio", false);
		add("Ranboo", false);
		add("TapL", false);
		add("Fundy", false);
		add("Punz", true);
		add("CaptainSparklez", false);
		add("Xisuma", false);
		add("Etho", false);
		add("LDShadowLady", true);
		add("Smallishbeans", false);
		add("Huahwi", false);
		add("Couriway", false);
		add("Antfrost", false);
		add("awesamdude", false);
		// Unstable SMP protagonists (personas, "as <Name>"), fetched from Mojang's API on 2026-11-30
		add("ParrotX2", true);
		add("Wemmbu", false);
		add("SpokeIsHere", true);
		add("FlameFrags", true);
	}

	private Skins() {
	}

	private static void add(String name, boolean slim) {
		BUNDLED.put(name, slim);
	}

	public static List<String> names() {
		return new ArrayList<>(BUNDLED.keySet());
	}

	public static String bundledName(String name) {
		for (String n : BUNDLED.keySet()) if (n.equalsIgnoreCase(name)) return n;
		return null;
	}

	/** A profile that only carries a texture from the mod's assets (no network lookup at all). */
	public static ResolvableProfile bundled(String name) {
		String n = bundledName(name);
		if (n == null) n = names().get(0);
		JsonObject o = new JsonObject();
		o.addProperty("texture", "practicekit:entity/skins/" + n.toLowerCase(Locale.ROOT));
		o.addProperty("model", BUNDLED.get(n) ? "slim" : "wide");
		return ResolvableProfile.CODEC.parse(JsonOps.INSTANCE, o).getOrThrow();
	}

	public static String randomName() {
		List<String> n = names();
		return n.get(ThreadLocalRandom.current().nextInt(n.size()));
	}

	public static void set(Mannequin bot, ResolvableProfile profile) {
		bot.setComponent(DataComponents.PROFILE, profile);
	}

	/**
	 * Applies a skin. name == null: random bundled skin. Otherwise tries Mojang first (in the background, then
	 * back on the server thread) and falls back when offline or not found.
	 */
	public static String apply(MinecraftServer server, CommandSourceStack src, List<Mannequin> bots, String name) {
		if (name == null || name.isEmpty()) {
			for (Mannequin bot : bots) set(bot, bundled(randomName()));
			return "random";
		}
		// 1.18: a skin added from the menu is used as saved (no network)
		ResolvableProfile saved = bundledName(name) == null ? SkinLibrary.saved(server, name) : null;
		if (saved != null) {
			for (Mannequin bot : bots) set(bot, saved);
			return name;
		}
		String bundledName = bundledName(name);
		// show something right away; the online skin replaces it when it arrives
		for (Mannequin bot : bots) set(bot, bundled(bundledName != null ? bundledName : randomName()));
		if (!StringUtil.isValidPlayerName(name)) {
			src.sendFailure(Component.translatable("command.practicekit.skin.invalid", name));
			return "random";
		}
		CompletableFuture.supplyAsync(() -> {
			try {
				return server.services().profileResolver().fetchByName(name);
			} catch (RuntimeException e) {
				return Optional.<GameProfile>empty();
			}
		}, Util.nonCriticalIoPool()).thenAcceptAsync(found -> {
			if (found.isPresent() && !found.get().properties().get("textures").isEmpty()) {
				ResolvableProfile online = ResolvableProfile.createResolved(found.get());
				for (Mannequin bot : bots) if (bot.isAlive()) set(bot, online);
				src.sendSuccess(() -> Component.translatable("command.practicekit.skin.online", found.get().name()), false);
			} else if (bundledName != null) {
				src.sendSuccess(() -> Component.translatable("command.practicekit.skin.bundled", bundledName), false);
			} else {
				src.sendSuccess(() -> Component.translatable("command.practicekit.skin.fallback", name), false);
			}
		}, server);
		return name;
	}
}
