package kr.hoyeon.practicekit.battlefield;

import kr.hoyeon.practicekit.PracticeKit;

import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import kr.hoyeon.practicekit.bot.Skins;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import xyz.nucleoid.fantasy.Fantasy;
//#if MC >= 26.1
import xyz.nucleoid.fantasy.RuntimeLevelConfig;
import xyz.nucleoid.fantasy.RuntimeLevelHandle;
//#else
//$$ import xyz.nucleoid.fantasy.RuntimeWorldConfig;
//$$ import xyz.nucleoid.fantasy.RuntimeWorldHandle;
//#endif
import xyz.nucleoid.fantasy.util.VoidChunkGenerator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * All battlefields of the running server: their dimensions (opened through Fantasy, kept between restarts), the
 * saved list, and the matches. A match: everybody who has to be there runs /battlefield join; then each player's
 * state is saved (see {@link PlayerSnapshot}), they are put on their spawn with the arena's kit, a 3 second
 * countdown runs, and the fight lasts until somebody loses (a death without a totem in hand, the void, leaving the
 * arena, logging out, /battlefield leave) or the bot dies. Three seconds later everyone goes back as they were.
 */
public final class Battlefields {
	static final String NAMESPACE = "practicekit";
	private static final String DIM_PREFIX = "bf_";
	static final String BOT_TAG = "practicekit.battlefield_bot";
	public static final int MAX_PER_OWNER = 15; // 1.18: was 5
	static final int MAX_TOTAL = 32;
	private static final int ENDING_TICKS = 60;

	private static final Map<String, Battlefield> ALL = new TreeMap<>();
	//#if MC >= 26.1
	private static final Map<String, RuntimeLevelHandle> LEVELS = new HashMap<>();
	//#else
	//$$ private static final Map<String, RuntimeWorldHandle> LEVELS = new HashMap<>();
	//#endif
	/** Players with a snapshot on disk (their things are still to be given back). */
	private static final Set<UUID> PENDING = new java.util.HashSet<>();
	private static @Nullable MinecraftServer server;

	private Battlefields() {
	}

	public static void init() {
		ServerLifecycleEvents.SERVER_STARTED.register(Battlefields::load);
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> stopAll());
		ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
			ALL.clear();
			PENDING.clear();
			LEVELS.clear();
			server = null;
		});
		// 1.10: every hook is guarded - a bug in a battlefield stops that match, never the server
		ServerTickEvents.END_SERVER_TICK.register(s -> guarded("tick", Battlefields::tick));
		ServerLivingEntityEvents.ALLOW_DEATH.register((e, source, amount) -> {
			try {
				return allowDeath(e, source, amount);
			} catch (RuntimeException ex) {
				PracticeKit.LOGGER.error("Battlefield death check failed; the death goes on as normal", ex);
				return true;
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((e, source) -> guarded("after death", () -> afterDeath(e, source)));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> guarded("logout", () -> {
			CHECKED.remove(handler.getPlayer().getUUID());
			onLogout(handler.getPlayer());
		}));
	}

	// ------------------------------------------------------------------ lookup

	public static boolean isArenaDimension(Identifier id) {
		return id.getNamespace().equals(NAMESPACE) && id.getPath().startsWith(DIM_PREFIX);
	}

	static Identifier dimensionId(Battlefield bf) {
		// a map change makes a fresh world under a new id (1.9); the first one keeps the 1.8 id
		return Identifier.fromNamespaceAndPath(NAMESPACE, DIM_PREFIX + bf.name + (bf.dimGen == 0 ? "" : "_" + bf.dimGen));
	}

	static @Nullable Battlefield get(String name) {
		return ALL.get(name);
	}

	/** What the menus (/pk) show of an arena: read-only. */
	public record View(String name, String type, UUID owner, String ownerName, @Nullable UUID opponent, String opponentLabel, int botLevel,
		@Nullable String persona, int rounds, int wins, boolean customKits, String map, String phase, int joined, int ownerWins, int opponentWins,
		int bots, int countdown, List<String> botLines, boolean withBots, String access, List<String> accessEntries, List<UUID> joinedIds,
		List<String> joinedNames, String record, List<String> joinedKits, List<UUID> readyIds) {
		public boolean botBattle() {
			return withBots;
		}

		/** 2.6: may this player join (the owner always; others by the access list)? */
		public boolean canJoin(UUID id) {
			if (owner.equals(id)) return true;
			boolean listed = accessEntries.stream().anyMatch(e -> e.startsWith(id.toString() + "|"));
			return switch (access) {
				case "allow" -> listed;
				case "deny" -> !listed;
				default -> true;
			};
		}

		public boolean isParticipant(UUID id) {
			return joinedIds.contains(id);
		}

		/** 2.6.2: with 2+ players waiting, "play now" becomes "ready": the match starts when all are ready. */
		public boolean needsReady() {
			return joinedIds.size() >= 2;
		}

		public boolean isReady(UUID id) {
			return readyIds.contains(id);
		}
	}

	public static java.util.List<View> views() {
		java.util.List<View> out = new java.util.ArrayList<>();
		for (Battlefield bf : ALL.values()) {
			List<String> lines = new java.util.ArrayList<>();
			if (bf.isBotBattle()) {
				for (Battlefield.BotSpec b : bf.specs()) {
					lines.add((b.kit != null ? b.kit : bf.type) + "|" + b.level + "|" + (b.persona != null ? b.persona : "") + "|" + b.target + "|" + (b.skin != null ? b.skin : ""));
				}
			}
			List<String> acc = new java.util.ArrayList<>();
			for (java.util.Map.Entry<UUID, String> e : bf.accessList.entrySet()) acc.add(e.getKey() + "|" + e.getValue());
			List<UUID> ids = new java.util.ArrayList<>(bf.joined);
			List<String> names = new java.util.ArrayList<>(), kits = new java.util.ArrayList<>();
			for (UUID id : ids) {
				ServerPlayer p = online(id);
				names.add(p != null ? p.getName().getString() : bf.nameOf(id));
				kits.add(bf.kits.getOrDefault(id, ""));
			}
			out.add(new View(bf.name, bf.type, bf.owner, bf.ownerName, bf.opponent, bf.opponentLabel(), bf.botLevel, bf.persona, bf.rounds,
				bf.winsNeeded, bf.customKits, bf.map, bf.phase.name(), bf.joined.size(), bf.ownerWins, bf.opponentWins,
				bf.isBotBattle() ? bf.specs().size() : 0, bf.countdown, lines, bf.withBots, bf.access, acc, ids, names, bf.recordText(), kits,
				bf.ready.stream().filter(bf.joined::contains).toList()));
		}
		return out;
	}

	public static java.util.List<String> mapNames() {
		return Wilds.allNames();
	}

	/** The arena this player has joined (waiting or fighting), or null. */
	public static @Nullable String joinedName(UUID id) {
		Battlefield bf = joinedBy(id);
		return bf == null ? null : bf.name;
	}

	static Collection<Battlefield> all() {
		return ALL.values();
	}

	static long ownedBy(UUID id) {
		return ALL.values().stream().filter(b -> b.owner.equals(id)).count();
	}

	/**
	 * 2.6.5 (measurement, read only): the arena an entity fights in - a bot of its match or a player who joined -
	 * as {name, type, phase, round, with_bots, roster size}; null when none.
	 */
	public static com.google.gson.@Nullable JsonObject describeFor(UUID id) {
		for (Battlefield b : ALL.values()) {
			boolean mine = b.joined.contains(id) || b.roster.contains(id);
			if (!mine) for (net.minecraft.world.entity.decoration.Mannequin m : b.bots) if (m.getUUID().equals(id)) mine = true;
			if (!mine) continue;
			com.google.gson.JsonObject o = new com.google.gson.JsonObject();
			o.addProperty("name", b.name);
			o.addProperty("type", b.type);
			o.addProperty("phase", b.phase.name());
			o.addProperty("round", b.roundNo);
			o.addProperty("with_bots", b.withBots);
			o.addProperty("roster", b.roster.size());
			return o;
		}
		return null;
	}

	/** The battlefield the player has joined (waiting or fighting), if any. */
	static @Nullable Battlefield joinedBy(UUID id) {
		for (Battlefield b : ALL.values()) if (b.joined.contains(id)) return b;
		return null;
	}

	public static boolean isJoined(ServerPlayer p) {
		return joinedBy(p.getUUID()) != null;
	}

	static @Nullable ServerLevel level(Battlefield bf) {
		//#if MC >= 26.1
		RuntimeLevelHandle h = LEVELS.get(bf.name);
		return h == null ? null : h.asLevel();
		//#else
		//$$ RuntimeWorldHandle h = LEVELS.get(bf.name);
		//$$ return h == null ? null : h.asWorld();
		//#endif
	}

	private static @Nullable ServerPlayer online(UUID id) {
		return server == null ? null : server.getPlayerList().getPlayer(id);
	}

	/** Resends the command tree, so /battlefield join disappears for a player who has joined (and comes back). */
	static void refreshCommands(@Nullable ServerPlayer p) {
		if (p != null && server != null) server.getCommands().sendCommands(p);
	}

	// ------------------------------------------------------------------ dimensions and the saved list

	private static Path file(MinecraftServer s) {
		return s.getWorldPath(LevelResource.ROOT).resolve("practicekit").resolve("battlefield").resolve("battlefields.dat");
	}

	private static void load(MinecraftServer s) {
		server = s;
		ALL.clear();
		LEVELS.clear();
		PENDING.clear();
		CHECKED.clear();
		PENDING.addAll(PlayerSnapshot.saved(s));
		Path f = file(s);
		if (!Files.isRegularFile(f)) return;
		try {
			CompoundTag root = NbtIo.readCompressed(f, NbtAccounter.unlimitedHeap());
			ListTag list = root.getListOrEmpty("Battlefields");
			for (int i = 0; i < list.size(); i++) {
				Battlefield bf = Battlefield.load(list.getCompoundOrEmpty(i));
				if (bf == null || ALL.containsKey(bf.name)) continue;
				ALL.put(bf.name, bf);
				// no match survives a restart; chunks force-loaded by a match cut short by a crash are let go
				// an arena from 1.8 becomes a natural world of the same kind on its first match (not here: generating
				// a world takes seconds and would hold up opening the save)
				if (bf.needsNewWorld) continue;
				if (!bf.natural()) bf.arena().forceLoad(openLevel(bf), false);
				else openLevel(bf);
			}
		} catch (IOException | RuntimeException e) {
			s.sendSystemMessage(Component.literal("[PracticeKit] battlefields.dat could not be read: " + e));
		}
	}

	static void save() {
		if (server == null) return;
		CompoundTag root = new CompoundTag();
		ListTag list = new ListTag();
		for (Battlefield bf : ALL.values()) list.add(bf.save());
		root.put("Battlefields", list);
		Path f = file(server);
		try {
			Files.createDirectories(f.getParent());
			Path tmp = f.resolveSibling("battlefields.dat.tmp");
			NbtIo.writeCompressed(root, tmp);
			Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			server.sendSystemMessage(Component.literal("[PracticeKit] battlefields.dat could not be saved: " + e));
		}
	}

	/**
	 * Opens (or re-opens after a restart) the battlefield's own dimension, always noon, no mob spawning: a natural
	 * world (1.9) or an empty void world for the built arenas.
	 */
	private static ServerLevel openLevel(Battlefield bf) {
		MinecraftServer s = java.util.Objects.requireNonNull(server);
		//#if MC >= 26.1
		RuntimeLevelConfig cfg = new RuntimeLevelConfig();
		//#else
		//$$ RuntimeWorldConfig cfg = new RuntimeWorldConfig();
		//#endif
		if (bf.natural()) {
			// 1.9: a real world from Minecraft's own generator, seeded per battlefield
			Wilds.Spec spec = Wilds.MAPS.get(bf.map);
			cfg.setDimensionType(Wilds.dimensionType(spec)).setGenerator(Wilds.generator(s, spec)).setSeed(bf.seed);
		} else {
			//#if MC >= 26.2
			cfg.setDimensionType(Fantasy.DEFAULT_OVERWORLD_DIM_TYPE).setGenerator(new VoidChunkGenerator(s));
			//#else
			//$$ cfg.setDimensionType(Fantasy.DEFAULT_DIM_TYPE).setGenerator(new VoidChunkGenerator(s));
			//#endif
		}
		cfg
			//#if MC >= 26.2
			.setClockTime(net.minecraft.world.clock.WorldClocks.OVERWORLD, 6000, true) // the clock this dimension type runs on: noon, stopped
			//#else
			//#endif
			.setShouldTickTime(false)
			//#if MC >= 26.1
			//#else
			//$$ .setTimeOfDay(6000) // noon, stopped
			//#endif
			.setDifficulty(Difficulty.NORMAL)
			.setGameRule(GameRules.ADVANCE_WEATHER, false)
			.setGameRule(GameRules.SPAWN_MOBS, false)
			.setGameRule(GameRules.SPAWN_MONSTERS, false)
			.setGameRule(GameRules.SPAWN_PHANTOMS, false)
			.setGameRule(GameRules.SPAWN_PATROLS, false)
			.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false)
			.setGameRule(GameRules.SPAWN_WARDENS, false);
		//#if MC >= 26.1
		RuntimeLevelHandle h = Fantasy.get(s).getOrOpenPersistentLevel(dimensionId(bf), cfg);
		//#else
		//$$ RuntimeWorldHandle h = Fantasy.get(s).getOrOpenPersistentWorld(dimensionId(bf), cfg);
		//#endif
		LEVELS.put(bf.name, h);
		//#if MC >= 26.1
		if (bf.natural()) Wilds.applyBorder(h.asLevel(), bf);
		return h.asLevel();
		//#else
		//$$ if (bf.natural()) Wilds.applyBorder(h.asWorld(), bf);
		//$$ return h.asWorld();
		//#endif
	}

	static Battlefield create(String name, String type, ServerPlayer owner, @Nullable ServerPlayer opponent, int botLevel,
							  int rounds, int winsNeeded, boolean customKits, @Nullable String persona, @Nullable Long seed,
							  @Nullable String map, int countdown) {
		Battlefield bf = new Battlefield(name, type, owner.getUUID(), owner.getName().getString(), null, "bot", botLevel);
		if (opponent != null) {
			// 2.6: "against a player" = an arena without bots that only that player may join
			bf.withBots = false;
			bf.access = "allow";
			bf.accessList.put(opponent.getUUID(), opponent.getName().getString());
		}
		bf.persona = persona;
		if (seed != null) bf.seed = seed;
		bf.rounds = rounds;
		bf.winsNeeded = winsNeeded;
		bf.customKits = customKits;
		if (map != null) bf.map = map;
		bf.countdown = countdown;
		ServerLevel level = openLevel(bf);
		prepare(bf, level);
		ALL.put(name, bf);
		save();
		return bf;
	}

	/** After /battlefield modify ... map: the old dimension goes, a new one is made for the new map. */
	static void rebuild(Battlefield bf) {
		newWorld(bf, null);
		save();
	}

	/** After /battlefield modify ... seed: a new world (or arena) from that seed, same map. */
	static void reseed(Battlefield bf, long seed) {
		newWorld(bf, seed);
		save();
	}

	private static void newWorld(Battlefield bf) {
		newWorld(bf, null);
	}

	/** Deletes the battlefield's dimension and opens a fresh one for its current map: a new random seed, or the given one. */
	private static void newWorld(Battlefield bf, @Nullable Long seed) {
		//#if MC >= 26.1
		RuntimeLevelHandle old = LEVELS.remove(bf.name);
		//#else
		//$$ RuntimeWorldHandle old = LEVELS.remove(bf.name);
		//#endif
		if (old == null) {
			openLevel(bf); // the old dimension of a battlefield from an older version: open it to delete it
			old = LEVELS.remove(bf.name);
		}
		if (old != null) old.delete();
		bf.dimGen++;
		bf.seed = seed != null ? seed : new java.util.Random().nextLong();
		bf.spawnA = bf.spawnB = null;
		bf.needsNewWorld = false;
		prepare(bf, openLevel(bf));
	}

	/** Builds the built arena, or finds the centre, border and spawns in a natural world (generating that part). */
	private static void prepare(Battlefield bf, ServerLevel level) {
		long t0 = System.nanoTime();
		if (bf.natural()) Wilds.prepare(level, bf);
		else bf.arena().build(level);
		PracticeKit.LOGGER.info("Battlefield {}: map {} ready in {} ms", bf.name, bf.map, (System.nanoTime() - t0) / 1_000_000);
	}

	/** Stops a match without a result (everyone goes back at once), then deletes the dimension and its files. */
	static void delete(Battlefield bf) {
		abort(bf);
		//#if MC >= 26.1
		RuntimeLevelHandle h = LEVELS.remove(bf.name);
		//#else
		//$$ RuntimeWorldHandle h = LEVELS.remove(bf.name);
		//#endif
		if (h == null) { // never opened this session (an arena from 1.8 waiting for its new world): open it to delete it
			openLevel(bf);
			h = LEVELS.remove(bf.name);
		}
		ALL.remove(bf.name);
		save();
		if (h != null) h.delete(); // Fantasy also moves anybody still inside to the world spawn
	}

	// ------------------------------------------------------------------ joining and the match

	/**
	 * 2.6: the player waits in the arena's lobby. Nothing starts yet: other players may join, and the match begins
	 * when one of the waiting players presses "play" (the menu, the chat button, or /battlefield play).
	 * kit: a kit saved with /kit save that this player brings, or null for the type's built-in kit.
	 */
	static void join(Battlefield bf, ServerPlayer p, @Nullable String kit) {
		bf.joined.add(p.getUUID());
		bf.names.put(p.getUUID(), p.getName().getString());
		if (kit != null) bf.kits.put(p.getUUID(), kit);
		else bf.kits.remove(p.getUUID());
		refreshCommands(p);
		for (UUID id : bf.joined) {
			ServerPlayer q = online(id);
			if (q != null && q != p) {
				q.sendSystemMessage(Component.translatable("battlefield.practicekit.lobby_joined", p.getName(), bf.name, bf.joined.size()));
				if (bf.joined.size() == 2) q.sendSystemMessage(lobbyMessage(bf, id)); // play now -> ready
			}
		}
		p.sendSystemMessage(lobbyMessage(bf, p.getUUID()));
		refreshLobbies(bf);
	}

	/** 2.6: a waiting player changes the kit they bring (null: the arena's built-in kit). */
	static void setKit(Battlefield bf, ServerPlayer p, @Nullable String kit) {
		if (kit != null) bf.kits.put(p.getUUID(), kit);
		else bf.kits.remove(p.getUUID());
	}

	/** "[arena] waiting 2: Steve, Alex  [play] [leave]" with buttons ([ready] once others are waiting). */
	static Component lobbyMessage(Battlefield bf, UUID viewer) {
		List<String> names = new ArrayList<>();
		for (UUID id : bf.joined) {
			ServerPlayer q = online(id);
			names.add(q != null ? q.getName().getString() : bf.nameOf(id));
		}
		net.minecraft.network.chat.MutableComponent m = Component.translatable("battlefield.practicekit.lobby", bf.name, bf.joined.size(),
			String.join(", ", names), bf.withBots ? bf.opponentLabel() : Component.translatable("battlefield.practicekit.no_bots").getString());
		m.append(" ");
		if (bf.joined.size() >= 2) {
			bf.ready.retainAll(bf.joined);
			m.append(Component.translatable("battlefield.practicekit.ready_count", bf.ready.size(), bf.joined.size()));
			m.append(" ");
			m.append(readyButton(bf.ready.contains(viewer)));
		} else {
			m.append(Component.translatable("battlefield.practicekit.play_button").withStyle(st -> st.withColor(net.minecraft.ChatFormatting.GREEN)
				.withBold(true).withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/battlefield play"))
				.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.translatable("battlefield.practicekit.play_hover")))));
		}
		m.append(" ");
		m.append(Component.translatable("battlefield.practicekit.leave_button").withStyle(st -> st.withColor(net.minecraft.ChatFormatting.RED)
			.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/battlefield leave"))));
		return m;
	}

	/** 2.6.2: the chat button: [ready], or [cancel ready] for a player already ready. */
	private static Component readyButton(boolean isReady) {
		return Component.translatable(isReady ? "battlefield.practicekit.unready_button" : "battlefield.practicekit.ready_button")
			.withStyle(st -> st.withColor(isReady ? net.minecraft.ChatFormatting.GOLD : net.minecraft.ChatFormatting.GREEN).withBold(true)
				.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/battlefield ready"))
				.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.translatable("battlefield.practicekit.ready_hover"))));
	}

	/** 2.6.2: the waiting-room menus open for this arena show the new state (who joined, who is ready). */
	private static void refreshLobbies(Battlefield bf) {
		for (UUID id : bf.joined) {
			ServerPlayer q = online(id);
			if (q != null) kr.hoyeon.practicekit.ui.PracticeMenu.refreshLobby(q);
		}
	}

	/** 2.6.2: someone left the lobby: the others may all be ready now (then the match starts), else their menus update. */
	private static void lobbyChanged(Battlefield bf) {
		bf.ready.retainAll(bf.joined);
		if (!startIfAllReady(bf)) refreshLobbies(bf);
	}

	/** 2.6.2: 2+ players waiting and every one of them ready: the match starts. */
	private static boolean startIfAllReady(Battlefield bf) {
		if (bf.inMatch() || bf.joined.size() < 2 || !bf.ready.containsAll(bf.joined)) return false;
		Component who = Component.translatable("battlefield.practicekit.all_ready", bf.name, bf.joined.size(),
			bf.withBots ? bf.opponentLabel() : Component.translatable("battlefield.practicekit.no_bots").getString());
		for (UUID id : bf.joined) {
			ServerPlayer q = online(id);
			if (q != null) {
				q.closeContainer(); // the waiting room menu, if open
				q.sendSystemMessage(who);
			}
		}
		start(bf);
		return true;
	}

	/** 2.6: after the access list changed, players waiting who may no longer join are sent out of the lobby. */
	static void dropDisallowed(Battlefield bf) {
		if (bf.inMatch()) return;
		for (UUID id : new ArrayList<>(bf.joined)) {
			if (bf.canJoin(id)) continue;
			bf.joined.remove(id);
			bf.kits.remove(id);
			ServerPlayer q = online(id);
			if (q != null) {
				refreshCommands(q);
				q.sendSystemMessage(Component.translatable("battlefield.practicekit.not_allowed", bf.name, bf.ownerName));
			}
		}
		lobbyChanged(bf);
	}

	/**
	 * 2.6: "play" pressed by a waiting player. Alone: the match starts at once (with the bots). 2.6.2: with others
	 * waiting it is "ready" instead (pressed again: not ready); the match starts once everybody waiting is ready.
	 */
	static boolean play(Battlefield bf, ServerPlayer p) {
		if (bf.inMatch() || !bf.joined.contains(p.getUUID())) return false;
		bf.joined.removeIf(id -> online(id) == null); // logged out while waiting
		bf.ready.retainAll(bf.joined);
		if (bf.joined.size() >= 2) {
			boolean on = bf.ready.add(p.getUUID());
			if (!on) bf.ready.remove(p.getUUID());
			Component msg = Component.translatable(on ? "battlefield.practicekit.ready_on" : "battlefield.practicekit.ready_off",
				p.getName(), bf.ready.size(), bf.joined.size());
			boolean starts = bf.ready.containsAll(bf.joined);
			for (UUID id : bf.joined) {
				ServerPlayer q = online(id);
				if (q == null) continue;
				net.minecraft.network.chat.MutableComponent m = msg.copy();
				if (!starts && !bf.ready.contains(id)) m.append(" ").append(readyButton(false));
				q.sendSystemMessage(m);
			}
			if (!startIfAllReady(bf)) refreshLobbies(bf);
			return true;
		}
		if (!bf.withBots && bf.joined.size() < 2) {
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.need_players", bf.joined.size()));
			return false;
		}
		Component who = Component.translatable("battlefield.practicekit.started_by", p.getName(), bf.name, bf.joined.size(),
			bf.withBots ? bf.opponentLabel() : Component.translatable("battlefield.practicekit.no_bots").getString());
		for (UUID id : bf.joined) {
			ServerPlayer q = online(id);
			if (q != null) {
				q.closeContainer(); // the waiting room menu, if open
				q.sendSystemMessage(who);
			}
		}
		start(bf);
		return true;
	}

	/** Leaves the waiting list, or gives up a running match (the others play on). */
	static void leave(Battlefield bf, ServerPlayer p) {
		if (!bf.inMatch()) {
			bf.joined.remove(p.getUUID());
			bf.kits.remove(p.getUUID());
			refreshCommands(p);
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.left", bf.name));
			for (UUID id : bf.joined) {
				ServerPlayer q = online(id);
				if (q != null) q.sendSystemMessage(Component.translatable("battlefield.practicekit.lobby_left", p.getName(), bf.name, bf.joined.size()));
			}
			lobbyChanged(bf);
		} else {
			withdraw(bf, p.getUUID(), "battlefield.practicekit.reason.forfeit");
		}
	}

	private static void start(Battlefield bf) {
		if (bf.needsNewWorld) newWorld(bf); // first match of an arena from 1.8: its natural world is made now
		ServerLevel level = level(bf);
		if (level == null) return;
		List<ServerPlayer> players = new ArrayList<>();
		for (UUID id : new ArrayList<>(bf.joined)) {
			ServerPlayer p = online(id);
			if (p == null) { // joined, then logged out while waiting
				bf.joined.remove(id);
				continue;
			}
			players.add(p);
		}
		if (players.isEmpty()) return;
		// save everybody first: if one save fails, nobody has lost anything yet
		for (ServerPlayer p : players) {
			try {
				PlayerSnapshot.save(p);
				PENDING.add(p.getUUID());
			} catch (IOException e) {
				for (ServerPlayer q : players) {
					q.sendSystemMessage(Component.translatable("battlefield.practicekit.error", e.toString()));
					bf.joined.remove(q.getUUID());
					refreshCommands(q);
				}
				return;
			}
		}
		bf.ready.clear();
		bf.roundNo = 0;
		bf.botSkins.clear(); // a new series picks new skins
		bf.ownerRounds = 0;
		bf.opponentRounds = 0;
		bf.roster.clear();
		bf.roundWins.clear();
		for (ServerPlayer p : players) {
			bf.roster.add(p.getUUID());
			bf.names.put(p.getUUID(), p.getName().getString());
		}
		bf.phase = Battlefield.Phase.COUNTDOWN; // in a match from here on (participants() = the roster)
		for (ServerPlayer p : players) refreshCommands(p);
		startRound(bf);
	}

	/** One round: the arena put back, everyone on their spawn with a fresh kit, a 3 second countdown. */
	private static void startRound(Battlefield bf) {
		ServerLevel level = level(bf);
		if (level == null) return;
		bf.lastInside.clear();
		bf.out.clear();
		List<ServerPlayer> players = new ArrayList<>();
		for (UUID id : new ArrayList<>(bf.roster)) {
			ServerPlayer p = online(id);
			if (p == null) {
				bf.roster.remove(id); // gone during the break: out of the series (restored at the next login)
				continue;
			}
			players.add(p);
		}
		if (players.isEmpty() || !bf.withBots && players.size() < 2) {
			finish(bf);
			return;
		}
		bf.roundNo++;
		long t0 = System.nanoTime();
		int changed;
		if (bf.natural()) {
			if (bf.spawnA == null || bf.spawnB == null) Wilds.prepare(level, bf);
			// put back whatever the last round broke, placed or burnt, then keep recording
			changed = ChangeLog.restore(level);
			ChangeLog.start(level);
			forceAround(bf, level, bf.spawn(0), bf.spawn(1));
			// nobody starts inside a wall, a tree or a liquid: a spawn that went bad moves to the nearest safe spot
			if (Wilds.ensureSafeSpawns(level, bf)) {
				forceAround(bf, level, bf.spawn(0), bf.spawn(1));
				save();
			}
			clearEntities(level);
		} else {
			Layout arena = bf.arena();
			arena.forceLoad(level, true); // the whole arena stays loaded: a bot far from the player must not unload
			clearEntities(level);
			changed = arena.build(level);
		}
		PracticeKit.LOGGER.info("Battlefield {} round {}: map reset ({} blocks, {} ms)", bf.name, bf.roundNo, changed,
			(System.nanoTime() - t0) / 1_000_000);
		// 2.2: everyone starts on a circle round the edge of the map, evenly apart, facing the middle
		circleSlots(bf, level, players.size() + (bf.isBotBattle() ? bf.specs().size() : 0));
		if (bf.natural()) forceAround(bf, level, bf.slots.toArray(Vec3[]::new));
		for (int i = 0; i < players.size(); i++) {
			ServerPlayer p = players.get(i);
			Vec3 at = bf.slot(i);
			p.stopUsingItem();
			p.setGameMode(GameType.SURVIVAL);
			p.teleportTo(level, at.x, at.y, at.z, Set.of(), bf.slotYaw(i), 0F, true);
			resetBody(p);
			p.setExperienceLevels(0); // the arena kit's own XP bottles only (the player's levels come back afterwards)
			p.experienceProgress = 0F;
			p.totalExperience = 0;
			if (!giveKit(bf, level, p)) return;
		}
		discardBots(bf);
		if (bf.isBotBattle()) {
			List<Battlefield.BotSpec> specs = bf.specs();
			java.util.Set<String> taken = new java.util.HashSet<>();
			for (int i = 0; i < specs.size(); i++) {
				Mannequin b = spawnBot(bf, level, i, players.size() + i, taken);
				if (b != null) bf.bots.add(b);
			}
		}
		bf.phase = Battlefield.Phase.COUNTDOWN;
		bf.timer = bf.countdown * 20; // 1.18: set per arena (default 5 s)
		bf.result = null;
		Component round = Component.translatable("battlefield.practicekit.round_ffa", bf.roundNo, bf.standings(), bf.rounds, bf.winsNeeded);
		for (ServerPlayer p : players) {
			p.connection.send(new ClientboundSetTitlesAnimationPacket(0, 25, 5));
			if (bf.rounds > 1) p.sendSystemMessage(round);
		}
	}

	/** The kit this player brought with /battlefield join (when custom kits are on), or the type's built-in kit. */
	private static @Nullable String kitOf(Battlefield bf, UUID id) {
		return bf.customKits ? bf.kits.get(id) : null;
	}

	private static boolean giveKit(Battlefield bf, ServerLevel level, ServerPlayer p) {
		String kit = kitOf(bf, p.getUUID());
		if (kit == null) {
			Kits.giveTo(level, p, bf.type);
			return true;
		}
		try {
			kr.hoyeon.practicekit.kit.PlayerKits.load(p, kit);
			return true;
		} catch (IOException | RuntimeException e) {
			for (UUID id : bf.participants()) {
				ServerPlayer q = online(id);
				if (q != null) q.sendSystemMessage(Component.translatable("battlefield.practicekit.kit_failed", kit, e.toString()));
			}
			abort(bf);
			return false;
		}
	}

	private static void resetBody(ServerPlayer p) {
		p.removeAllEffects();
		p.clearFire();
		p.resetFallDistance();
		p.setDeltaMovement(Vec3.ZERO);
		p.setHealth(p.getMaxHealth());
		p.getFoodData().setFoodLevel(20);
		p.getFoodData().setSaturation(5F);
	}

	private static void discardBots(Battlefield bf) {
		for (Mannequin b : bf.bots) b.discard();
		bf.bots.clear();
	}

	/**
	 * Bot i of n (1.18: a bot battle may have up to 10, each with its own kit, level, character and target), side by
	 * side on the far spawn, 1.6 blocks apart.
	 */
	private static Mannequin spawnBot(Battlefield bf, ServerLevel level, int i, int slot, java.util.Set<String> taken) {
		Battlefield.BotSpec spec = bf.specs().get(i);
		//#if MC >= 26.2
		Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		//#else
		//$$ Mannequin bot = EntityType.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		//#endif
		if (bot == null) return null;
		Vec3 at = bf.slot(slot);
		float yaw = bf.slotYaw(slot);
		bot.snapTo(at.x, at.y, at.z, yaw, 0F);
		bot.setYHeadRot(yaw);
		bot.setYBodyRot(yaw);
		BotSettings s = BotSettings.forLevel(spec.level);
		// the arena's kit unless this bot was given its own (built-in) kit
		String kit = spec.kit != null && Kits.exists(spec.kit) ? spec.kit : bf.type;
		Kits.apply(level, bot, s, kit);
		kr.hoyeon.practicekit.bot.Persona.P persona = kr.hoyeon.practicekit.bot.Persona.find(spec.persona);
		if (persona != null) s.setPersona(persona.id()); // "as <Name>": an Unstable SMP character
		s.followRange = 4096F; // the whole battlefield is the fight: never wander off to farm a tracker
		s.enabled = false;     // frozen until the countdown ends
		s.owner = bf.owner;    // "this" = the arena's owner
		// 2.6: the owner may not be playing this match: "this" then goes for the nearest player
		s.targetMode = spec.target.equals("this") && !bf.roster.contains(bf.owner) ? "nearest_player" : spec.target;
		s.name = kr.hoyeon.practicekit.bot.BotTargets.freeName(level.getServer(), persona != null ? persona.name() : "Bot", taken);
		taken.add(s.name.toLowerCase(java.util.Locale.ROOT));
		((PracticeBotHolder) bot).practicekit$setSettings(s);
		bot.setCustomName(Component.literal(s.name + " [Lv" + spec.level + " " + kit + "]"));
		bot.setCustomNameVisible(true);
		bot.addTag(BOT_TAG);
		level.addFreshEntity(bot);
		if (persona != null) {
			Skins.set(bot, Skins.bundled(persona.name())); // the character's own skin, shipped with the mod
		} else if (spec.skin != null) {
			// 2.5: the skin picked for this bot (a saved skin is used as is; a player's name is fetched each time)
			MinecraftServer s0 = level.getServer();
			Skins.apply(s0, s0.createCommandSourceStack().withSuppressedOutput(), List.of(bot), spec.skin);
		} else if (bf.botSkins.containsKey(i)) {
			Skins.set(bot, bf.botSkins.get(i)); // 1.9: the same face for every round of the series
		} else {
			MinecraftServer s0 = level.getServer();
			Skins.apply(s0, s0.createCommandSourceStack().withSuppressedOutput(), List.of(bot), null);
			bf.botSkins.put(i, bot.get(net.minecraft.core.component.DataComponents.PROFILE));
		}
		return bot;
	}

	/** Force-loads the 5x5 chunks round each point (and lets go of the ones forced before that are no longer needed). */
	/**
	 * 2.2: n starting spots evenly round a circle at the edge of the map (the owner where its old spawn was, at
	 * the -x end), each on safe ground and facing the middle. Built maps: the ring's or square arena's own edge;
	 * natural maps: the circle through the two spawns found for the map.
	 */
	private static void circleSlots(Battlefield bf, ServerLevel level, int n) {
		bf.slots.clear();
		bf.slotYaws.clear();
		if (n <= 0) return;
		double cx, cz, r;
		if (bf.natural()) {
			Vec3 a = bf.spawn(0), b = bf.spawn(1);
			cx = (a.x + b.x) / 2;
			cz = (a.z + b.z) / 2;
			r = Math.max(8, a.distanceTo(b) / 2);
		} else {
			Layout l = bf.arena();
			cx = 0.5;
			cz = 0.5;
			r = l instanceof Ring ring ? ring.radius() - 8 : ((Arena) l).half() - 4;
		}
		Vec3 a0 = bf.spawn(0);
		double base = Math.atan2(a0.z - cz, a0.x - cx);
		Wilds.Spec spec = bf.natural() ? Wilds.MAPS.get(bf.map) : null;
		for (int k = 0; k < n; k++) {
			double ang = base + 2 * Math.PI * k / n;
			int x = Mth.floor(cx + r * Math.cos(ang)), z = Mth.floor(cz + r * Math.sin(ang));
			Vec3 at;
			if (k == 0) {
				at = a0;
			} else if (n == 2 && k == 1) {
				at = bf.spawn(1); // two fighters: the map's own two spawns, as before
			} else if (spec != null) {
				at = Vec3.atBottomCenterOf(Wilds.safeSpot(level, spec.kind(), x, z, 8));
			} else {
				at = Vec3.atBottomCenterOf(standY(level, bf.arena(), x, z));
			}
			bf.slots.add(at);
			bf.slotYaws.add((float) (Mth.atan2(cz - at.z, cx - at.x) * Mth.RAD_TO_DEG) - 90F);
		}
	}

	/** The highest spot to stand on at (x, z) inside a built map (under its roof, if it has one). */
	private static BlockPos standY(ServerLevel level, Layout l, int x, int z) {
		int top = l instanceof Arena a ? a.roofY() - 2 : Arena.FLOOR_Y + 40;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, top, z);
		for (int y = top; y > level.getMinY() + 1; y--) {
			p.setY(y);
			BlockPos below = p.below();
			if (level.getBlockState(p).getCollisionShape(level, p).isEmpty() && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
				&& level.getFluidState(p).isEmpty() && !level.getBlockState(below).getCollisionShape(level, below).isEmpty()
				&& !level.getBlockState(below).is(net.minecraft.world.level.block.Blocks.BARRIER)) {
				return p.immutable();
			}
		}
		return new BlockPos(x, Arena.STAND_Y, z);
	}

	private static void forceAround(Battlefield bf, ServerLevel level, Vec3... points) {
		Set<Long> want = new java.util.HashSet<>();
		for (Vec3 at : points) {
			int cx = Mth.floor(at.x) >> 4, cz = Mth.floor(at.z) >> 4;
			//#if MC >= 26.1
			for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) want.add(ChunkPos.pack(cx + dx, cz + dz));
			//#else
			//$$ for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) want.add(ChunkPos.asLong(cx + dx, cz + dz));
			//#endif
		}
		if (points.length == 1) want.addAll(bf.spawnChunks); // the spawns stay loaded for the whole match
		else bf.spawnChunks = new java.util.HashSet<>(want);
		//#if MC >= 26.2
		for (long c : bf.forced) if (!want.contains(c)) level.setChunkForced(ChunkPos.unpack(c).x(), ChunkPos.unpack(c).z(), false);
		for (long c : want) if (!bf.forced.contains(c)) level.setChunkForced(ChunkPos.unpack(c).x(), ChunkPos.unpack(c).z(), true);
		//#else
		//$$ for (long c : bf.forced) if (!want.contains(c)) level.setChunkForced(ChunkPos.getX(c), ChunkPos.getZ(c), false);
		//$$ for (long c : want) if (!bf.forced.contains(c)) level.setChunkForced(ChunkPos.getX(c), ChunkPos.getZ(c), true);
		//#endif
		bf.forced = want;
	}

	private static void unforce(Battlefield bf, ServerLevel level) {
		//#if MC >= 26.2
		for (long c : bf.forced) level.setChunkForced(ChunkPos.unpack(c).x(), ChunkPos.unpack(c).z(), false);
		//#else
		//$$ for (long c : bf.forced) level.setChunkForced(ChunkPos.getX(c), ChunkPos.getZ(c), false);
		//#endif
		bf.forced = new java.util.HashSet<>();
		bf.spawnChunks = new java.util.HashSet<>();
	}

	/** Items, arrows, crystals, carts, creepers, old bots... everything but players. */
	private static void clearEntities(ServerLevel level) {
		List<Entity> gone = new ArrayList<>();
		for (Entity e : level.getAllEntities()) if (!(e instanceof Player)) gone.add(e);
		gone.forEach(Entity::discard);
	}

	/**
	 * 2.6: a player went down (or fell out) in this round: watches as a spectator until the round is over. The round
	 * ends when one player is left and every bot is down, or when every player is down (the bots win).
	 */
	private static void eliminate(Battlefield bf, UUID id, String reasonKey) {
		if (bf.phase == Battlefield.Phase.ENDING || bf.phase == Battlefield.Phase.WAITING || bf.out.contains(id)) return;
		bf.out.add(id);
		ServerPlayer p = online(id);
		ServerLevel level = level(bf);
		Component reason = Component.translatable(reasonKey, bf.nameOf(id));
		if (!checkRound(bf, reason)) {
			// still going: everybody hears who is out, the fallen one watches the rest
			int left = alive(bf).size();
			for (UUID q : bf.roster) {
				ServerPlayer o = online(q);
				if (o != null) o.sendSystemMessage(Component.translatable("battlefield.practicekit.eliminated", reason, left));
			}
			if (p != null && level != null && p.level() == level) {
				p.stopUsingItem();
				resetBody(p);
				p.setGameMode(GameType.SPECTATOR);
				p.connection.send(new ClientboundSetTitleTextPacket(Component.translatable("battlefield.practicekit.title.out")));
			}
		}
	}

	/** The players still fighting in this round. */
	private static List<UUID> alive(Battlefield bf) {
		List<UUID> a = new ArrayList<>();
		for (UUID id : bf.roster) if (!bf.out.contains(id)) a.add(id);
		return a;
	}

	/** Ends the round if it is decided; true when it ended. */
	private static boolean checkRound(Battlefield bf, Component reason) {
		if (bf.phase == Battlefield.Phase.ENDING || bf.phase == Battlefield.Phase.WAITING) return true;
		List<UUID> alive = alive(bf);
		boolean botsUp = bf.withBots && !bf.bots.isEmpty();
		if (alive.isEmpty()) {
			end(bf, bf.withBots ? Battlefield.BOTS : null, reason, false);
			return true;
		}
		if (alive.size() == 1 && !botsUp) {
			end(bf, alive.get(0), reason, false);
			return true;
		}
		return false;
	}

	/**
	 * 2.6: a player leaves the match for good (gave up, logged out, left the arena): out of the series and, when
	 * still here, put back as they were right away. The others play on; with nobody (or, without bots, one player)
	 * left the series is over.
	 */
	private static void withdraw(Battlefield bf, UUID id, String reasonKey) {
		if (!bf.roster.contains(id)) return;
		Component reason = Component.translatable(reasonKey, bf.nameOf(id));
		bf.roster.remove(id);
		bf.out.remove(id);
		bf.joined.remove(id);
		bf.kits.remove(id);
		ServerPlayer p = online(id);
		if (p != null) {
			if (!restore(p)) sendHome(p);
			refreshCommands(p);
		}
		for (UUID q : bf.roster) {
			ServerPlayer o = online(q);
			if (o != null) o.sendSystemMessage(Component.translatable("battlefield.practicekit.withdrew", reason, bf.roster.size()));
		}
		boolean enough = bf.withBots ? !bf.roster.isEmpty() : bf.roster.size() >= 2;
		if (!enough) {
			if (bf.phase == Battlefield.Phase.ENDING) {
				bf.seriesOver = true;
				return;
			}
			if (bf.roster.isEmpty()) {
				finish(bf);
				return;
			}
			// one player left in an arena without bots: they take the series
			end(bf, bf.roster.get(0), reason, true);
			return;
		}
		if (bf.phase != Battlefield.Phase.ENDING) checkRound(bf, reason);
	}

	/** Nowhere to go back to (no snapshot): the world spawn, in the default game mode. */
	private static void sendHome(ServerPlayer p) {
		ServerLevel spawn = p.level().getServer().findRespawnDimension();
		Vec3 at = Vec3.atBottomCenterOf(p.level().getServer().getRespawnData().pos());
		p.teleportTo(spawn, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
		p.setGameMode(p.level().getServer().getDefaultGameType());
	}

	/**
	 * A round is over. winner: a player's id, {@link Battlefield#BOTS} when the bots won, or null for nobody (the last
	 * two went down together). The series goes on with the next round a few seconds later, unless somebody has the
	 * wins it takes, all rounds are played, or {@code forced}.
	 */
	private static void end(Battlefield bf, @Nullable UUID winner, Component reason, boolean forced) {
		if (bf.phase == Battlefield.Phase.ENDING || bf.phase == Battlefield.Phase.WAITING) return;
		bf.phase = Battlefield.Phase.ENDING;
		bf.timer = ENDING_TICKS;
		if (winner != null) bf.roundWins.merge(winner, 1, Integer::sum);
		int top = 0;
		for (int w : bf.roundWins.values()) top = Math.max(top, w);
		boolean over = forced || top >= bf.winsNeeded || bf.roundNo >= bf.rounds;
		bf.seriesOver = over;
		Component winnerName = winner == null ? Component.translatable("battlefield.practicekit.nobody") : Component.literal(bf.nameOf(winner));
		Component msg;
		UUID champion = null;
		if (!over) {
			msg = Component.translatable("battlefield.practicekit.round_result_ffa", bf.roundNo, winnerName, reason, bf.standings());
		} else {
			// the series: by reaching the wins, or (all rounds played) by the most round wins; a tie at the top is a draw
			if (forced) {
				champion = winner;
			} else {
				int best = -1;
				boolean tie = false;
				for (java.util.Map.Entry<UUID, Integer> e : bf.roundWins.entrySet()) {
					if (e.getValue() > best) {
						best = e.getValue();
						champion = e.getKey();
						tie = false;
					} else if (e.getValue() == best) {
						tie = true;
					}
				}
				if (tie) champion = null;
			}
			if (champion != null) {
				if (champion.equals(Battlefield.BOTS)) bf.botRecord++;
				else bf.records.merge(bf.nameOf(champion), 1, Integer::sum);
				if (champion.equals(bf.owner)) bf.ownerWins++;
				else bf.opponentWins++;
			}
			msg = champion == null
				? Component.translatable("battlefield.practicekit.result_ffa_draw", reason, bf.standings(), bf.recordText())
				: Component.translatable("battlefield.practicekit.result_ffa", bf.nameOf(champion), reason, bf.standings(), bf.recordText());
		}
		discardBots(bf);
		ServerLevel level = level(bf);
		int i = 0;
		for (UUID id : bf.roster) {
			ServerPlayer p = online(id);
			int slot = i++;
			if (p == null) continue;
			p.sendSystemMessage(msg);
			p.connection.send(new ClientboundSetTitlesAnimationPacket(0, 40, 10));
			Component t;
			if (!over) {
				t = Component.translatable(id.equals(winner) ? "battlefield.practicekit.title.round_win" : "battlefield.practicekit.title.round_lose");
			} else {
				t = Component.translatable(champion == null ? "battlefield.practicekit.title.draw"
					: champion.equals(id) ? "battlefield.practicekit.title.win" : "battlefield.practicekit.title.lose");
			}
			p.connection.send(new ClientboundSetTitleTextPacket(t));
			// a few seconds to read the result: nobody can be hurt or keep falling into the void meanwhile
			if (level != null && p.level() == level) {
				p.stopUsingItem();
				resetBody(p);
				Vec3 at = bf.slot(slot);
				p.teleportTo(level, at.x, at.y + 1, at.z, Set.of(), p.getYRot(), p.getXRot(), false);
				p.setGameMode(GameType.SPECTATOR);
			}
		}
		save();
	}

	private static boolean restore(ServerPlayer p) {
		boolean ok = PlayerSnapshot.restore(p);
		if (ok) {
			PENDING.remove(p.getUUID());
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.restored"));
		}
		return ok;
	}

	/** Everyone back as they were; the arena waits for the next /battlefield join. */
	private static void finish(Battlefield bf) {
		for (UUID id : new ArrayList<>(bf.roster)) {
			ServerPlayer p = online(id);
			if (p != null) {
				// no readable snapshot (should not happen): never leave anyone stuck in the arena as a spectator
				if (!restore(p) && p.level() == level(bf)) sendHome(p);
			}
		}
		discardBots(bf);
		ServerLevel level = level(bf);
		if (level != null) {
			clearEntities(level);
			if (bf.natural()) {
				ChangeLog.restore(level); // the world as it was before the match
				ChangeLog.stop(level);
				unforce(bf, level);
			} else {
				bf.arena().forceLoad(level, false);
			}
		}
		bf.phase = Battlefield.Phase.WAITING;
		List<UUID> was = new ArrayList<>(bf.joined);
		bf.joined.clear();
		bf.kits.clear();
		bf.roster.clear();
		bf.out.clear();
		for (UUID id : was) refreshCommands(online(id));
	}

	/** Stops a match with no result (arena deleted, server stopping): players go back right away. */
	private static void abort(Battlefield bf) {
		if (bf.inMatch()) {
			for (UUID id : bf.participants()) {
				ServerPlayer p = online(id);
				if (p != null) p.sendSystemMessage(Component.translatable("battlefield.practicekit.aborted", bf.name));
			}
			finish(bf);
		} else {
			List<UUID> was = new ArrayList<>(bf.joined);
			bf.joined.clear();
			bf.kits.clear();
			for (UUID id : was) refreshCommands(online(id));
		}
	}

	private static void stopAll() {
		PracticeKit.LOGGER.info("Battlefield: server stopping, ending {} match(es)", ALL.values().stream().filter(Battlefield::inMatch).count());
		// 2.6.1: one arena failing to stop must not leave the players of the others inside
		for (Battlefield bf : ALL.values()) {
			try {
				abort(bf);
			} catch (RuntimeException e) {
				PracticeKit.LOGGER.error("Battlefield {}: stopping it at shutdown failed", bf.name, e);
			}
		}
		// and nobody stays in an arena world when the server goes down: whoever is still in one is put back now
		if (server != null) {
			for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
				try {
					if (inArenaWorld(p)) rescue(p);
				} catch (RuntimeException e) {
					PracticeKit.LOGGER.error("Battlefield: moving {} out at shutdown failed", p.getName().getString(), e);
				}
			}
		}
		save();
	}

	/** In one of the arenas' own dimensions. */
	private static boolean inArenaWorld(ServerPlayer p) {
		return isArenaDimension(p.level().dimension().identifier());
	}

	/** 2.6.1: players already looked at since they logged in (the name lookup reads the snapshot files). */
	private static final Set<UUID> CHECKED = new java.util.HashSet<>();

	/**
	 * 2.6.1: a player who is in an arena world (or has a snapshot) but is not in a match there - the server stopped or
	 * crashed mid-match, or the world was opened somewhere else (singleplayer after a server: maybe another UUID).
	 * Put back from their snapshot (by UUID, else by name); with none, sent to the world spawn. Never left inside.
	 */
	private static void rescue(ServerPlayer p) {
		UUID id = p.getUUID();
		if (Files.isRegularFile(PlayerSnapshot.file(server, id)) && restore(p)) return;
		UUID other = PlayerSnapshot.findByName(server, p.getName().getString());
		if (other != null && PlayerSnapshot.restore(p, other)) {
			PENDING.remove(other);
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.restored"));
			PracticeKit.LOGGER.info("Battlefield: restored {} from the snapshot of {}", p.getName().getString(), other);
			return;
		}
		if (inArenaWorld(p)) {
			sendHome(p);
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.rescued"));
			PracticeKit.LOGGER.info("Battlefield: {} was left in an arena world with no snapshot; sent to spawn", p.getName().getString());
		}
	}

	private static void tick() {
		if (server == null) return;
		// back from a disconnect or a crash mid-match: give the things back once the player has been in the world for a
		// few ticks. Not at the login event itself: some mods (Carpet's fake players) load the saved player data after
		// it, which would write the arena kit back over the restored inventory.
		// 2.6.1: anyone in an arena world, or back with a snapshot under another UUID, who is not in a match there
		if (server.getTickCount() % 10 == 0) {
			for (ServerPlayer p : List.copyOf(server.getPlayerList().getPlayers())) {
				// creative players may go and look round an arena on purpose (nobody is left in a match in creative)
				if (p.tickCount < 5 || isJoined(p) || PENDING.contains(p.getUUID()) || p.isCreative()) continue;
				boolean first = CHECKED.add(p.getUUID());
				if (inArenaWorld(p) || first && PlayerSnapshot.findByName(server, p.getName().getString()) != null) {
					try {
						rescue(p);
					} catch (RuntimeException e) {
						PracticeKit.LOGGER.error("Battlefield: moving {} out of the arena failed", p.getName().getString(), e);
					}
				}
			}
		}
		if (!PENDING.isEmpty()) {
			for (UUID id : List.copyOf(PENDING)) {
				ServerPlayer p = online(id);
				if (p != null && p.tickCount >= 5 && !isJoined(p)) {
					try {
						restore(p);
					} catch (RuntimeException e) {
						PENDING.remove(id); // don't fail on it every tick; the backup file stays for the next login
						PracticeKit.LOGGER.error("Battlefield: restoring {} failed", p.getName().getString(), e);
					}
				}
			}
		}
		for (Battlefield bf : List.copyOf(ALL.values())) {
			if (!bf.inMatch()) continue;
			try {
				tickMatch(bf);
			} catch (RuntimeException e) {
				failed(bf, e);
			}
		}
	}

	/** Runs a hook; an error is logged instead of taking the server down. */
	private static void guarded(String what, Runnable r) {
		try {
			r.run();
		} catch (RuntimeException e) {
			PracticeKit.LOGGER.error("Battlefield {} failed", what, e);
		}
	}

	/** A match hit a bug: it is stopped without a result and everyone goes back as before (1.10). */
	private static void failed(Battlefield bf, RuntimeException e) {
		PracticeKit.LOGGER.error("Battlefield {}: the match stopped after an error", bf.name, e);
		List<ServerPlayer> told = new ArrayList<>();
		for (UUID id : bf.participants()) {
			ServerPlayer p = online(id);
			if (p != null) told.add(p);
		}
		try {
			abort(bf);
		} catch (RuntimeException e2) {
			PracticeKit.LOGGER.error("Battlefield {}: stopping it failed too", bf.name, e2);
			bf.phase = Battlefield.Phase.WAITING;
		}
		for (ServerPlayer p : told) p.sendSystemMessage(Component.translatable("battlefield.practicekit.crashed", e.toString()));
	}

	private static void tickMatch(Battlefield bf) {
		{
			ServerLevel level = level(bf);
			if (level == null) {
				abort(bf);
				return;
			}
			if (bf.phase == Battlefield.Phase.ENDING) {
				if (--bf.timer <= 0) {
					if (bf.seriesOver) finish(bf);
					else startRound(bf);
				}
				return;
			}
			// somebody gone (logged out, /tp, nether portal...) is out of the match
			for (UUID id : new ArrayList<>(bf.roster)) {
				ServerPlayer p = online(id);
				boolean watching = bf.out.contains(id);
				if (p == null || p.level() != level || p.isSpectator() && !watching) {
					withdraw(bf, id, p == null ? "battlefield.practicekit.reason.disconnect" : "battlefield.practicekit.reason.left");
					return;
				}
			}
			bf.bots.removeIf(net.minecraft.world.entity.Entity::isRemoved);
			if (bf.natural() && !bf.bots.isEmpty() && level.getGameTime() % 20 == 0) {
				// a natural world is too big to keep loaded: the chunks round the bots (players load their own)
				forceAround(bf, level, bf.bots.stream().map(net.minecraft.world.entity.Entity::position).toArray(Vec3[]::new));
			}
			if (bf.phase == Battlefield.Phase.FIGHT && Ring.is(bf.map) && bf.arena() instanceof Ring ring) ring.pushProjectiles(level);
			if (bf.phase == Battlefield.Phase.FIGHT) keepInside(bf, level);
			if (bf.phase == Battlefield.Phase.COUNTDOWN) countdown(bf, level);
			else if (bf.isBotBattle() && bf.bots.isEmpty()) {
				checkRound(bf, Component.translatable("battlefield.practicekit.reason.bot_gone"));
			}
		}
	}

	/**
	 * Nobody leaves the map (1.9): a pearl thrown into the corner of the wall and the barrier roof, or any other way
	 * through, out past the world border of a natural map, or below the bottom - the fighter (player or bot) is put
	 * straight back on the last spot it stood inside, with its momentum gone.
	 */
	private static void keepInside(Battlefield bf, ServerLevel level) {
		List<net.minecraft.world.entity.LivingEntity> who = new java.util.ArrayList<>();
		for (UUID id : bf.roster) {
			ServerPlayer p = online(id);
			if (p != null && !bf.out.contains(id)) who.add(p);
		}
		for (Mannequin b : bf.bots) if (!b.isRemoved()) who.add(b);
		for (net.minecraft.world.entity.LivingEntity e : who) {
			if (!e.isAlive()) continue;
			boolean inside = inside(bf, level, e);
			if (inside) {
				if (!e.isInWall()) bf.lastInside.put(e.getUUID(), e.position());
				continue;
			}
			Vec3 back = bf.lastInside.get(e.getUUID());
			if (back == null) back = bf.slot(bf.bots.contains(e) ? bf.participants().size() + bf.bots.indexOf(e) : Math.max(0, bf.participants().indexOf(e.getUUID())));
			e.setDeltaMovement(Vec3.ZERO);
			e.resetFallDistance();
			if (e instanceof ServerPlayer p) {
				p.teleportTo(level, back.x, back.y, back.z, Set.of(), p.getYRot(), p.getXRot(), false);
				p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(
					Component.translatable("battlefield.practicekit.out_of_bounds")));
			} else {
				e.teleportTo(back.x, back.y, back.z);
			}
		}
	}

	/** Inside the map: within the arena's wall, floor and roof, or the world border of a natural map. */
	static boolean inside(Battlefield bf, ServerLevel level, net.minecraft.world.entity.Entity e) {
		if (bf.natural()) {
			return level.getWorldBorder().isWithinBounds(e.getBoundingBox()) && e.getY() > level.getMinY();
		}
		return bf.arena().inside(e);
	}

	private static void countdown(Battlefield bf, ServerLevel level) {
		List<UUID> ids = bf.participants();
		for (int i = 0; i < ids.size(); i++) {
			ServerPlayer p = online(ids.get(i));
			if (p == null) continue;
			Vec3 at = bf.slot(i);
			// stay on the spawn until the fight starts (looking around is fine)
			if (p.position().distanceToSqr(at) > 0.09) p.teleportTo(level, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), false);
			if (bf.timer % 20 == 0) {
				int left = bf.timer / 20;
				p.connection.send(new ClientboundSetTitleTextPacket(left > 0 ? Component.literal(Integer.toString(left))
					: Component.translatable("battlefield.practicekit.title.fight")));
			}
		}
		if (--bf.timer < 0) {
			bf.phase = Battlefield.Phase.FIGHT;
			for (Mannequin b : bf.bots) {
				if (((PracticeBotHolder) b).practicekit$getSettings() != null) ((PracticeBotHolder) b).practicekit$getSettings().enabled = true;
			}
		}
	}

	// ------------------------------------------------------------------ events

	private static @Nullable Battlefield matchOf(ServerPlayer p) {
		Battlefield bf = joinedBy(p.getUUID());
		return bf != null && bf.inMatch() ? bf : null;
	}

	private static boolean holdsTotem(LivingEntity e) {
		for (InteractionHand h : InteractionHand.values()) {
			if (e.getItemInHand(h).has(DataComponents.DEATH_PROTECTION)) return true;
		}
		return false;
	}

	/**
	 * Fatal damage to a player in a match. Fabric asks before vanilla checks for a totem, so a player holding one is
	 * let through (the totem pops as usual). Otherwise the death is cancelled and counts as the loss: no death
	 * screen, no dropped kit, and the player's own items were never in the arena anyway.
	 */
	private static boolean allowDeath(LivingEntity e, DamageSource source, float amount) {
		if (!(e instanceof ServerPlayer p)) return true;
		Battlefield bf = matchOf(p);
		if (bf == null || p.level() != level(bf)) return true;
		if (bf.phase != Battlefield.Phase.ENDING && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && holdsTotem(p)) return true;
		p.setHealth(p.getMaxHealth());
		// 2.2: everything the fighter carried falls where it died (the player's own items come back from the
		// snapshot when the match is over; the next round clears the arena and hands out the kit again)
		if (bf.phase != Battlefield.Phase.ENDING) p.getInventory().dropAll();
		if (bf.phase != Battlefield.Phase.ENDING) {
			eliminate(bf, p.getUUID(), source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
				? "battlefield.practicekit.reason.void" : "battlefield.practicekit.reason.killed");
		}
		return false;
	}

	private static void afterDeath(LivingEntity e, DamageSource source) {
		//#if MC >= 26.1
		if (!(e instanceof Mannequin m) || !m.entityTags().contains(BOT_TAG)) return;
		//#else
		//$$ if (!(e instanceof Mannequin m) || !m.getTags().contains(BOT_TAG)) return;
		//#endif
		dropAll(m);
		for (Battlefield bf : ALL.values()) {
			// 1.18: the round is won when the last bot of a bot battle goes down
			if (bf.bots.remove(m) && bf.inMatch() && bf.bots.isEmpty() && bf.phase != Battlefield.Phase.ENDING) {
				checkRound(bf, Component.translatable("battlefield.practicekit.reason.bot_killed"));
			}
		}
	}

	/** 2.2: a battlefield bot drops everything it had - worn, held and in its backpack - where it died. */
	private static void dropAll(Mannequin m) {
		if (!(m.level() instanceof ServerLevel level)) return;
		java.util.List<ItemStack> all = new java.util.ArrayList<>();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			ItemStack st = m.getItemBySlot(slot);
			if (!st.isEmpty()) {
				all.add(st.copy());
				m.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		BotSettings s = ((PracticeBotHolder) m).practicekit$getSettings();
		if (s != null) {
			for (ItemStack st : s.inventory) if (!st.isEmpty()) all.add(st.copy());
			s.inventory.clear();
		}
		for (ItemStack st : all) {
			net.minecraft.world.entity.item.ItemEntity item = new net.minecraft.world.entity.item.ItemEntity(level, m.getX(), m.getY() + 0.5, m.getZ(), st);
			item.setDeltaMovement((level.getRandom().nextDouble() - 0.5) * 0.3, 0.2 + level.getRandom().nextDouble() * 0.2,
				(level.getRandom().nextDouble() - 0.5) * 0.3);
			item.setDefaultPickUpDelay();
			level.addFreshEntity(item);
		}
	}

	private static void onLogout(ServerPlayer p) {
		Battlefield bf = joinedBy(p.getUUID());
		if (bf == null) return;
		// 2.6.1: while the server shuts down the logout can come from the network thread: never touch the world from
		// there. The snapshot stays on disk and the player is put back at the next login (by UUID or by name).
		MinecraftServer srv = p.level().getServer();
		if (!srv.isSameThread() || !srv.isRunning()) {
			PracticeKit.LOGGER.info("Battlefield: {} left during shutdown; restored at the next login", p.getName().getString());
			return;
		}
		if (!bf.inMatch()) {
			bf.joined.remove(p.getUUID());
			bf.kits.remove(p.getUUID());
			for (UUID id : bf.joined) {
				ServerPlayer q = online(id);
				if (q != null && q != p) q.sendSystemMessage(Component.translatable("battlefield.practicekit.lobby_left", p.getName(), bf.name, bf.joined.size()));
			}
			lobbyChanged(bf);
			return;
		}
		// out of the match; the snapshot stays on disk until the next login
		bf.out.remove(p.getUUID());
		boolean had = bf.roster.remove(p.getUUID());
		bf.joined.remove(p.getUUID());
		bf.kits.remove(p.getUUID());
		if (!had) return;
		Component reason = Component.translatable("battlefield.practicekit.reason.disconnect", p.getName().getString());
		for (UUID id : bf.roster) {
			ServerPlayer q = online(id);
			if (q != null && q != p) q.sendSystemMessage(Component.translatable("battlefield.practicekit.withdrew", reason, bf.roster.size()));
		}
		boolean enough = bf.withBots ? !bf.roster.isEmpty() : bf.roster.size() >= 2;
		if (bf.phase == Battlefield.Phase.ENDING) {
			if (!enough) bf.seriesOver = true;
		} else if (!enough) {
			if (bf.roster.isEmpty()) finish(bf);
			else end(bf, bf.roster.get(0), reason, true);
		} else {
			checkRound(bf, reason);
		}
	}
}
