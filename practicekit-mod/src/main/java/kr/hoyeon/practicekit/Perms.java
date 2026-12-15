package kr.hoyeon.practicekit;

import kr.hoyeon.practicekit.compat.Compat;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 2.6.2: who may use the practice bots, the kit commands and the ping simulation. Each has its own setting:
 * "ops" (the default: operators, the singleplayer host and the players it was given to) or "all" (everybody).
 * Console and command blocks may always. A server with LuckPerms (fabric-permissions-api) can also give the nodes
 * practicekit.bot, practicekit.kit and practicekit.ping. Managed with /pkperm (operators) or the /pk menu.
 * Stored per world in practicekit/permissions.json.
 */
public final class Perms {
	public enum Feature {
		BOT("bot", "연습 봇"),
		KIT("kit", "키트"),
		PING("ping", "핑 흉내");

		public final String id, label;

		Feature(String id, String label) {
			this.id = id;
			this.label = label;
		}

		public static @Nullable Feature of(String id) {
			for (Feature f : values()) if (f.id.equals(id)) return f;
			return null;
		}
	}

	private static final class Setting {
		boolean everyone;
		final Map<UUID, String> granted = new LinkedHashMap<>();
	}

	private static final Map<Feature, Setting> SETTINGS = new EnumMap<>(Feature.class);
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static {
		for (Feature f : Feature.values()) SETTINGS.put(f, new Setting());
	}

	private Perms() {
	}

	public static void init() {
		ServerLifecycleEvents.SERVER_STARTED.register(Perms::load);
		ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
			for (Setting st : SETTINGS.values()) {
				st.everyone = false;
				st.granted.clear();
			}
		});
	}

	// ------------------------------------------------------------------ checks

	/** For a command's requires(): players by their permission, anything else (console, command blocks) always. */
	public static boolean allowed(CommandSourceStack src, Feature f) {
		if (src.getServer() == null) return false;
		if (src.getEntity() instanceof ServerPlayer p) return allowed(p, f);
		return true;
	}

	public static boolean allowed(ServerPlayer p, Feature f) {
		Setting st = SETTINGS.get(f);
		return isManager(p) || st.everyone || st.granted.containsKey(p.getUUID()) || luckPerms(p, "practicekit." + f.id);
	}

	/** Operators and the singleplayer host: may use everything and change who else may. */
	public static boolean isManager(ServerPlayer p) {
		MinecraftServer s = p.level().getServer();
		return s.isSingleplayerOwner(p.nameAndId()) || s.getPlayerList().isOp(p.nameAndId())
			//#if MC >= 26.4
			//$$ || net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS.check(p.permissions());
			//#elif MC >= 1.21.11
			|| Commands.LEVEL_GAMEMASTERS.check(p.permissions());
			//#else
			//$$ || p.hasPermissions(2);
			//#endif
	}

	public static boolean isManager(CommandSourceStack src) {
		if (src.getEntity() instanceof ServerPlayer p) return isManager(p);
		//#if MC >= 26.4
		//$$ return net.minecraft.commands.CommandPermissionLevels.LEVEL_GAMEMASTERS.check(src.permissions());
		//#elif MC >= 1.21.11
		return Commands.LEVEL_GAMEMASTERS.check(src.permissions());
		//#else
		//$$ return src.hasPermission(2);
		//#endif
	}

	public static boolean everyone(Feature f) {
		return SETTINGS.get(f).everyone;
	}

	public static boolean granted(Feature f, UUID id) {
		return SETTINGS.get(f).granted.containsKey(id);
	}

	/** Players the feature was given to (id, name). */
	public static Map<UUID, String> grantedList(Feature f) {
		return new LinkedHashMap<>(SETTINGS.get(f).granted);
	}

	// optional: fabric-permissions-api (LuckPerms), looked up once by reflection so it is never a dependency
	private static @Nullable Method lpCheck;
	private static boolean lpLooked;

	private static boolean luckPerms(ServerPlayer p, String node) {
		if (!lpLooked) {
			lpLooked = true;
			try {
				Class<?> c = Class.forName("me.lucko.fabric.api.permissions.v0.Permissions");
				for (Method m : c.getMethods()) {
					Class<?>[] t = m.getParameterTypes();
					if (m.getName().equals("check") && t.length == 3 && t[0].isAssignableFrom(ServerPlayer.class) && t[1] == String.class
						&& t[2] == boolean.class && m.getReturnType() == boolean.class) {
						lpCheck = m;
						break;
					}
				}
				if (lpCheck != null) PracticeKit.LOGGER.info("Permissions: fabric-permissions-api found (nodes practicekit.bot/kit/ping)");
			} catch (ClassNotFoundException | LinkageError e) {
				// not installed
			}
		}
		if (lpCheck == null) return false;
		try {
			return (boolean) lpCheck.invoke(null, p, node, false);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	// ------------------------------------------------------------------ changes

	public static void setEveryone(MinecraftServer s, Feature f, boolean on) {
		SETTINGS.get(f).everyone = on;
		changed(s);
	}

	/** Gives the feature to a player, or takes it back. */
	public static void setGranted(MinecraftServer s, Feature f, UUID id, String name, boolean on) {
		if (on) SETTINGS.get(f).granted.put(id, name);
		else SETTINGS.get(f).granted.remove(id);
		changed(s);
	}

	private static void changed(MinecraftServer s) {
		save(s);
		// the command lists change: /practicebot, /kit and /ping appear or disappear right away
		for (ServerPlayer p : s.getPlayerList().getPlayers()) s.getCommands().sendCommands(p);
	}

	// ------------------------------------------------------------------ storage

	private static Path file(MinecraftServer s) {
		return s.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("permissions.json");
	}

	private static void load(MinecraftServer s) {
		for (Setting st : SETTINGS.values()) {
			st.everyone = false;
			st.granted.clear();
		}
		Path f = file(s);
		if (!Files.isRegularFile(f)) return;
		try {
			JsonObject root = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), JsonObject.class);
			for (Feature ft : Feature.values()) {
				if (root == null || !root.has(ft.id)) continue;
				JsonObject o = root.getAsJsonObject(ft.id);
				Setting st = SETTINGS.get(ft);
				st.everyone = o.has("everyone") && o.get("everyone").getAsBoolean();
				if (o.has("granted")) {
					for (var e : o.getAsJsonObject("granted").entrySet()) {
						try {
							st.granted.put(UUID.fromString(e.getKey()), e.getValue().getAsString());
						} catch (IllegalArgumentException ignored) {
						}
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			PracticeKit.LOGGER.error("Permissions: could not read {}", f, e);
		}
	}

	private static void save(MinecraftServer s) {
		JsonObject root = new JsonObject();
		for (Feature ft : Feature.values()) {
			Setting st = SETTINGS.get(ft);
			JsonObject o = new JsonObject();
			o.addProperty("everyone", st.everyone);
			JsonObject g = new JsonObject();
			for (var e : st.granted.entrySet()) g.addProperty(e.getKey().toString(), e.getValue());
			o.add("granted", g);
			root.add(ft.id, o);
		}
		Path f = file(s);
		try {
			Files.createDirectories(f.getParent());
			Files.writeString(f, GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (IOException e) {
			PracticeKit.LOGGER.error("Permissions: could not save {}", f, e);
		}
	}

	// ------------------------------------------------------------------ /pkperm

	/**
	 * /pkperm                                   - who may use what
	 * /pkperm &lt;bot|kit|ping&gt; everyone|ops        - everybody, or only operators and the players given it
	 * /pkperm &lt;bot|kit|ping&gt; grant|revoke &lt;player&gt;
	 */
	public static void register(CommandDispatcher<CommandSourceStack> d) {
		LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("pkperm").requires(Perms::isManager).executes(Perms::list);
		for (Feature f : Feature.values()) {
			root.then(Commands.literal(f.id)
				.executes(ctx -> list(ctx))
				.then(Commands.literal("everyone").executes(ctx -> mode(ctx, f, true)))
				.then(Commands.literal("ops").executes(ctx -> mode(ctx, f, false)))
				.then(Commands.literal("grant")
					.then(Commands.argument("player", StringArgumentType.word())
						.suggests((c, b) -> Compat.suggest(Compat.onlinePlayerNames(c.getSource()), b))
						.executes(ctx -> grant(ctx, f, StringArgumentType.getString(ctx, "player"), true))))
				.then(Commands.literal("revoke")
					.then(Commands.argument("player", StringArgumentType.word())
						.suggests((c, b) -> Compat.suggest(SETTINGS.get(f).granted.values(), b))
						.executes(ctx -> grant(ctx, f, StringArgumentType.getString(ctx, "player"), false)))));
		}
		d.register(root);
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		for (Feature f : Feature.values()) {
			Setting st = SETTINGS.get(f);
			String who = st.everyone ? Component.translatable("perm.practicekit.everyone").getString()
				: Component.translatable("perm.practicekit.ops").getString();
			String names = st.granted.isEmpty() ? "-" : String.join(", ", st.granted.values());
			ctx.getSource().sendSuccess(() -> Component.translatable("perm.practicekit.line", f.id, who, names), false);
		}
		return 1;
	}

	private static int mode(CommandContext<CommandSourceStack> ctx, Feature f, boolean everyone) {
		setEveryone(ctx.getSource().getServer(), f, everyone);
		ctx.getSource().sendSuccess(() -> Component.translatable(everyone ? "perm.practicekit.set_everyone" : "perm.practicekit.set_ops", f.id), true);
		return 1;
	}

	private static int grant(CommandContext<CommandSourceStack> ctx, Feature f, String name, boolean on) {
		CommandSourceStack src = ctx.getSource();
		MinecraftServer s = src.getServer();
		UUID id = null;
		String pn = name;
		ServerPlayer online = s.getPlayerList().getPlayerByName(name);
		if (online != null) {
			id = online.getUUID();
			pn = online.getName().getString();
		} else if (!on) {
			for (var e : SETTINGS.get(f).granted.entrySet()) {
				if (e.getValue().equalsIgnoreCase(name)) {
					id = e.getKey();
					pn = e.getValue();
				}
			}
		}
		if (id == null) {
			var known = s.services().nameToIdCache().get(name);
			if (known.isPresent()) {
				id = known.get().id();
				pn = known.get().name();
			}
		}
		if (id == null) {
			src.sendFailure(Component.translatable("battlefield.practicekit.no_player", name));
			return 0;
		}
		setGranted(s, f, id, pn, on);
		String shown = pn;
		src.sendSuccess(() -> Component.translatable(on ? "perm.practicekit.granted" : "perm.practicekit.revoked", f.id, shown), true);
		if (online != null && online != src.getEntity()) {
			online.sendSystemMessage(Component.translatable(on ? "perm.practicekit.got" : "perm.practicekit.lost",
				Component.translatable("perm.practicekit.feature." + f.id)));
		}
		return 1;
	}

	/** For the menu: the online players and the players given the feature, ops last. */
	public static List<UUID> menuPlayers(MinecraftServer s, Feature f) {
		List<UUID> out = new ArrayList<>();
		for (ServerPlayer p : s.getPlayerList().getPlayers()) out.add(p.getUUID());
		for (UUID id : SETTINGS.get(f).granted.keySet()) if (!out.contains(id)) out.add(id);
		return out;
	}
}
