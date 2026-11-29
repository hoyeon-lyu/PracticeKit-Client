package kr.hoyeon.practicekit.battlefield;

import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import kr.hoyeon.practicekit.bot.Skins;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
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
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import xyz.nucleoid.fantasy.Fantasy;
import xyz.nucleoid.fantasy.RuntimeLevelConfig;
import xyz.nucleoid.fantasy.RuntimeLevelHandle;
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
	static final int MAX_PER_OWNER = 5;
	static final int MAX_TOTAL = 32;
	private static final int COUNTDOWN_TICKS = 60;
	private static final int ENDING_TICKS = 60;

	private static final Map<String, Battlefield> ALL = new TreeMap<>();
	private static final Map<String, RuntimeLevelHandle> LEVELS = new HashMap<>();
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
		ServerTickEvents.END_SERVER_TICK.register(s -> tick());
		ServerLivingEntityEvents.ALLOW_DEATH.register(Battlefields::allowDeath);
		ServerLivingEntityEvents.AFTER_DEATH.register(Battlefields::afterDeath);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> onLogout(handler.getPlayer()));
	}

	// ------------------------------------------------------------------ lookup

	static boolean isArenaDimension(Identifier id) {
		return id.getNamespace().equals(NAMESPACE) && id.getPath().startsWith(DIM_PREFIX);
	}

	static Identifier dimensionId(String name) {
		return Identifier.fromNamespaceAndPath(NAMESPACE, DIM_PREFIX + name);
	}

	static @Nullable Battlefield get(String name) {
		return ALL.get(name);
	}

	static Collection<Battlefield> all() {
		return ALL.values();
	}

	static long ownedBy(UUID id) {
		return ALL.values().stream().filter(b -> b.owner.equals(id)).count();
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
		RuntimeLevelHandle h = LEVELS.get(bf.name);
		return h == null ? null : h.asLevel();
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
				Arena.forType(bf.type).forceLoad(openLevel(bf), false);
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

	/** Opens (or re-opens after a restart) the arena's own dimension: an empty void world, always noon, no mobs. */
	private static ServerLevel openLevel(Battlefield bf) {
		MinecraftServer s = java.util.Objects.requireNonNull(server);
		RuntimeLevelConfig cfg = new RuntimeLevelConfig()
			.setDimensionType(Fantasy.DEFAULT_OVERWORLD_DIM_TYPE)
			.setGenerator(new VoidChunkGenerator(s))
			.setClockTime(net.minecraft.world.clock.WorldClocks.OVERWORLD, 6000, true) // the clock this dimension type runs on: noon, stopped
			.setShouldTickTime(false)
			.setDifficulty(Difficulty.NORMAL)
			.setGameRule(GameRules.ADVANCE_WEATHER, false)
			.setGameRule(GameRules.SPAWN_MOBS, false)
			.setGameRule(GameRules.SPAWN_MONSTERS, false)
			.setGameRule(GameRules.SPAWN_PHANTOMS, false)
			.setGameRule(GameRules.SPAWN_PATROLS, false)
			.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false)
			.setGameRule(GameRules.SPAWN_WARDENS, false);
		RuntimeLevelHandle h = Fantasy.get(s).getOrOpenPersistentLevel(dimensionId(bf.name), cfg);
		LEVELS.put(bf.name, h);
		return h.asLevel();
	}

	static Battlefield create(String name, String type, ServerPlayer owner, @Nullable ServerPlayer opponent, int botLevel) {
		Battlefield bf = new Battlefield(name, type, owner.getUUID(), owner.getName().getString(),
			opponent == null ? null : opponent.getUUID(), opponent == null ? "bot" : opponent.getName().getString(), botLevel);
		ServerLevel level = openLevel(bf);
		Arena.forType(type).build(level);
		ALL.put(name, bf);
		save();
		return bf;
	}

	/** Stops a match without a result (everyone goes back at once), then deletes the dimension and its files. */
	static void delete(Battlefield bf) {
		abort(bf);
		RuntimeLevelHandle h = LEVELS.remove(bf.name);
		ALL.remove(bf.name);
		save();
		if (h != null) h.delete(); // Fantasy also moves anybody still inside to the world spawn
	}

	// ------------------------------------------------------------------ joining and the match

	/** Marks the player ready; starts the match once every participant has joined. */
	static void join(Battlefield bf, ServerPlayer p) {
		bf.joined.add(p.getUUID());
		refreshCommands(p);
		List<UUID> need = bf.participants();
		List<String> missing = new ArrayList<>();
		for (UUID id : need) {
			if (!bf.joined.contains(id)) missing.add(id.equals(bf.owner) ? bf.ownerName : bf.opponentName);
		}
		if (missing.isEmpty()) {
			start(bf);
			return;
		}
		p.sendSystemMessage(Component.translatable("battlefield.practicekit.waiting", bf.joined.size(), need.size(), String.join(", ", missing), bf.name));
		for (UUID id : need) {
			ServerPlayer other = online(id);
			if (other != null && other != p && !bf.joined.contains(id)) {
				other.sendSystemMessage(Component.translatable("battlefield.practicekit.ready_other", p.getName(), bf.name, bf.name));
			}
		}
	}

	/** Leaves the waiting list, or gives up a running match. */
	static void leave(Battlefield bf, ServerPlayer p) {
		if (!bf.inMatch()) {
			bf.joined.remove(p.getUUID());
			refreshCommands(p);
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.left", bf.name));
		} else if (bf.phase != Battlefield.Phase.ENDING) {
			lose(bf, p.getUUID(), "battlefield.practicekit.reason.forfeit");
		}
	}

	private static void start(Battlefield bf) {
		ServerLevel level = level(bf);
		if (level == null) return;
		List<ServerPlayer> players = new ArrayList<>();
		for (UUID id : bf.participants()) {
			ServerPlayer p = online(id);
			if (p == null) { // joined, then logged out before the other one joined
				bf.joined.remove(id);
				return;
			}
			players.add(p);
		}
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
		Arena arena = Arena.forType(bf.type);
		arena.forceLoad(level, true); // the whole arena stays loaded: a bot far from the player must not unload
		clearEntities(level);
		arena.build(level);
		for (int i = 0; i < players.size(); i++) {
			ServerPlayer p = players.get(i);
			Vec3 at = arena.spawn(i);
			p.stopUsingItem();
			p.setGameMode(GameType.SURVIVAL);
			p.teleportTo(level, at.x, at.y, at.z, Set.of(), arena.spawnYaw(i), 0F, true);
			resetBody(p);
			p.setExperienceLevels(0); // the arena kit's own XP bottles only (the player's levels come back afterwards)
			p.experienceProgress = 0F;
			p.totalExperience = 0;
			Kits.giveTo(level, p, bf.type);
		}
		if (bf.isBotBattle()) bf.bot = spawnBot(bf, level, arena);
		bf.phase = Battlefield.Phase.COUNTDOWN;
		bf.timer = COUNTDOWN_TICKS;
		bf.result = null;
		for (ServerPlayer p : players) {
			p.connection.send(new ClientboundSetTitlesAnimationPacket(0, 25, 5));
			refreshCommands(p);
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

	private static Mannequin spawnBot(Battlefield bf, ServerLevel level, Arena arena) {
		Mannequin bot = EntityTypes.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
		if (bot == null) return null;
		Vec3 at = arena.spawn(1);
		bot.snapTo(at.x, at.y, at.z, arena.spawnYaw(1), 0F);
		bot.setYHeadRot(arena.spawnYaw(1));
		bot.setYBodyRot(arena.spawnYaw(1));
		BotSettings s = BotSettings.forLevel(bf.botLevel);
		Kits.apply(level, bot, s, bf.type);
		s.followRange = 128F;  // the whole arena is the fight: never wander off to farm a tracker
		s.enabled = false;     // frozen until the countdown ends
		((PracticeBotHolder) bot).practicekit$setSettings(s);
		bot.setCustomName(Component.literal("PvP Bot [Lv" + bf.botLevel + " " + bf.type + "]"));
		bot.setCustomNameVisible(true);
		bot.addTag(BOT_TAG);
		level.addFreshEntity(bot);
		MinecraftServer s0 = level.getServer();
		Skins.apply(s0, s0.createCommandSourceStack().withSuppressedOutput(), List.of(bot), null);
		return bot;
	}

	/** Items, arrows, crystals, carts, creepers, old bots... everything but players. */
	private static void clearEntities(ServerLevel level) {
		List<Entity> gone = new ArrayList<>();
		for (Entity e : level.getAllEntities()) if (!(e instanceof Player)) gone.add(e);
		gone.forEach(Entity::discard);
	}

	/** The player with this id lost (died, fell, left, logged out, gave up). */
	private static void lose(Battlefield bf, UUID loser, String reasonKey) {
		String loserName = loser.equals(bf.owner) ? bf.ownerName : bf.opponentName;
		UUID winner;
		if (bf.isBotBattle()) winner = loser.equals(bf.owner) ? null : bf.owner;
		else winner = loser.equals(bf.owner) ? bf.opponent : bf.owner;
		end(bf, winner, Component.translatable(reasonKey, loserName));
	}

	/** winner: a player's id, or null when the bot won. */
	private static void end(Battlefield bf, @Nullable UUID winner, Component reason) {
		if (bf.phase == Battlefield.Phase.ENDING || bf.phase == Battlefield.Phase.WAITING) return;
		bf.phase = Battlefield.Phase.ENDING;
		bf.timer = ENDING_TICKS;
		if (bf.owner.equals(winner)) bf.ownerWins++;
		else bf.opponentWins++;
		String winnerName = winner == null ? bf.opponentLabel() : winner.equals(bf.owner) ? bf.ownerName : bf.opponentName;
		Component msg = Component.translatable("battlefield.practicekit.result", winnerName, reason,
			bf.ownerName, bf.ownerWins, bf.opponentWins, bf.opponentLabel());
		if (bf.bot != null) {
			bf.bot.discard();
			bf.bot = null;
		}
		ServerLevel level = level(bf);
		Arena arena = Arena.forType(bf.type);
		int i = 0;
		for (UUID id : bf.participants()) {
			ServerPlayer p = online(id);
			int slot = i++;
			if (p == null) continue;
			p.sendSystemMessage(msg);
			p.connection.send(new ClientboundSetTitlesAnimationPacket(0, 40, 10));
			p.connection.send(new ClientboundSetTitleTextPacket(Component.translatable(
				winner != null && winner.equals(id) ? "battlefield.practicekit.title.win" : "battlefield.practicekit.title.lose")));
			// a few seconds to read the result: nobody can be hurt or keep falling into the void meanwhile
			if (level != null && p.level() == level) {
				p.stopUsingItem();
				resetBody(p);
				Vec3 at = arena.spawn(slot);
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
		for (UUID id : bf.participants()) {
			ServerPlayer p = online(id);
			if (p != null && bf.joined.contains(id)) {
				if (!restore(p) && p.level() == level(bf)) {
					// no readable snapshot (should not happen): never leave anyone stuck in the arena as a spectator
					ServerLevel spawn = p.level().getServer().findRespawnDimension();
					Vec3 at = Vec3.atBottomCenterOf(p.level().getServer().getRespawnData().pos());
					p.teleportTo(spawn, at.x, at.y, at.z, Set.of(), p.getYRot(), p.getXRot(), true);
					p.setGameMode(p.level().getServer().getDefaultGameType());
				}
			}
		}
		if (bf.bot != null) {
			bf.bot.discard();
			bf.bot = null;
		}
		ServerLevel level = level(bf);
		if (level != null) {
			clearEntities(level);
			Arena.forType(bf.type).forceLoad(level, false);
		}
		bf.phase = Battlefield.Phase.WAITING;
		List<UUID> was = new ArrayList<>(bf.joined);
		bf.joined.clear();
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
			for (UUID id : was) refreshCommands(online(id));
		}
	}

	private static void stopAll() {
		for (Battlefield bf : ALL.values()) abort(bf);
		save();
	}

	private static void tick() {
		if (server == null) return;
		// back from a disconnect or a crash mid-match: give the things back once the player has been in the world for a
		// few ticks. Not at the login event itself: some mods (Carpet's fake players) load the saved player data after
		// it, which would write the arena kit back over the restored inventory.
		if (!PENDING.isEmpty()) {
			for (UUID id : List.copyOf(PENDING)) {
				ServerPlayer p = online(id);
				if (p != null && p.tickCount >= 5 && !isJoined(p)) restore(p);
			}
		}
		for (Battlefield bf : ALL.values()) {
			if (!bf.inMatch()) continue;
			ServerLevel level = level(bf);
			if (level == null) {
				abort(bf);
				continue;
			}
			if (bf.phase == Battlefield.Phase.ENDING) {
				if (--bf.timer <= 0) finish(bf);
				continue;
			}
			// somebody gone (logged out, /tp, nether portal...) loses
			UUID gone = null;
			for (UUID id : bf.participants()) {
				ServerPlayer p = online(id);
				if (p == null || p.level() != level || p.isSpectator()) {
					gone = id;
					break;
				}
			}
			if (gone != null) {
				lose(bf, gone, online(gone) == null ? "battlefield.practicekit.reason.disconnect" : "battlefield.practicekit.reason.left");
				continue;
			}
			if (bf.phase == Battlefield.Phase.COUNTDOWN) countdown(bf, level);
			else if (bf.isBotBattle() && (bf.bot == null || bf.bot.isRemoved())) {
				end(bf, bf.owner, Component.translatable("battlefield.practicekit.reason.bot_gone"));
			}
		}
	}

	private static void countdown(Battlefield bf, ServerLevel level) {
		Arena arena = Arena.forType(bf.type);
		List<UUID> ids = bf.participants();
		for (int i = 0; i < ids.size(); i++) {
			ServerPlayer p = online(ids.get(i));
			if (p == null) continue;
			Vec3 at = arena.spawn(i);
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
			if (bf.bot != null && ((PracticeBotHolder) bf.bot).practicekit$getSettings() != null) {
				((PracticeBotHolder) bf.bot).practicekit$getSettings().enabled = true;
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
		if (bf.phase != Battlefield.Phase.ENDING) {
			lose(bf, p.getUUID(), source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
				? "battlefield.practicekit.reason.void" : "battlefield.practicekit.reason.killed");
		}
		return false;
	}

	private static void afterDeath(LivingEntity e, DamageSource source) {
		if (!(e instanceof Mannequin m) || !m.entityTags().contains(BOT_TAG)) return;
		for (Battlefield bf : ALL.values()) {
			if (bf.bot == m && bf.inMatch()) {
				bf.bot = null;
				end(bf, bf.owner, Component.translatable("battlefield.practicekit.reason.bot_killed"));
			}
		}
	}

	private static void onLogout(ServerPlayer p) {
		Battlefield bf = joinedBy(p.getUUID());
		if (bf == null) return;
		if (!bf.inMatch()) bf.joined.remove(p.getUUID());
		else if (bf.phase != Battlefield.Phase.ENDING) lose(bf, p.getUUID(), "battlefield.practicekit.reason.disconnect");
		// the snapshot stays on disk until the next login
	}
}
