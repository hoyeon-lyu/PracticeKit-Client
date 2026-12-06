package kr.hoyeon.practicekit.battlefield;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.phys.Vec3;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.decoration.Mannequin;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One arena made with /battlefield new: its own dimension, the owner ("주인장") who made it and may delete it, and the
 * opponent, either a practice bot or one named player. The saved part is written to the world folder; the match
 * state (who has joined, the running match) only lives while the server runs.
 */
public final class Battlefield {
	/** Arena names: lower-case letters, digits, _ and -, at most 24 characters (part of the dimension id). */
	public static final String NAME_PATTERN = "[a-z0-9_\\-]{1,24}";

	enum Phase { WAITING, COUNTDOWN, FIGHT, ENDING }

	/** 1.18: one bot of a bot battle. kit null: the arena's own kit. */
	static final class BotSpec {
		@Nullable String kit;
		int level;
		@Nullable String persona;
		String target = "this";
		@Nullable String skin; // 2.5: a chosen skin (saved, bundled or a player's name); null: random

		BotSpec(@Nullable String kit, int level, @Nullable String persona, String target) {
			this.kit = kit;
			this.level = level;
			this.persona = persona;
			this.target = target;
		}

		BotSpec copy() {
			BotSpec c = new BotSpec(kit, level, persona, target);
			c.skin = skin;
			return c;
		}

		CompoundTag save() {
			CompoundTag t = new CompoundTag();
			if (kit != null) t.putString("Kit", kit);
			t.putInt("Level", level);
			if (persona != null) t.putString("Persona", persona);
			t.putString("Target", target);
			if (skin != null) t.putString("Skin", skin);
			return t;
		}

		static BotSpec load(CompoundTag t) {
			String k = t.getStringOr("Kit", ""), p = t.getStringOr("Persona", "");
			BotSpec b = new BotSpec(k.isEmpty() ? null : k, t.getIntOr("Level", 500), p.isEmpty() ? null : p, t.getStringOr("Target", "this"));
			String sk = t.getStringOr("Skin", "");
			b.skin = sk.isEmpty() ? null : sk;
			return b;
		}
	}

	/** 1.18: the bots of a bot battle (at least one, at most MAX_BOTS). */
	static final int MAX_BOTS = 10;
	final List<BotSpec> botSpecs = new java.util.ArrayList<>();
	/** 1.18: seconds of countdown before a round starts (default 5). */
	int countdown = 5;

	// ---- 2.6: who may join, and fighting together
	/** "all": anybody; "allow": only the players in {@link #accessList}; "deny": anybody but them. The owner always may. */
	String access = "all";
	final Map<UUID, String> accessList = new java.util.LinkedHashMap<>();
	/** The arena has bots (off: the players who join fight each other). */
	boolean withBots = true;
	/** Series won, by player name (and by the bots), kept with the arena. */
	final Map<String, Integer> records = new java.util.LinkedHashMap<>();
	int botRecord;

	final String name;
	final String type;            // a built-in kit id: decides the arena size and the kit everyone gets
	final UUID owner;
	String ownerName;
	final @Nullable UUID opponent; // null = bot battle
	String opponentName;          // "bot" for a bot battle
	int botLevel;
	/** The Unstable SMP character the bot plays as ("as <Name>"), or null for an ordinary bot. */
	@Nullable String persona;
	int ownerWins, opponentWins;   // series won (the record shown by /battlefield list)
	// 1.9: a match is a series: up to `rounds` rounds, the first to `winsNeeded` round wins takes it
	int rounds = 1, winsNeeded = 1;
	boolean customKits = true;     // players may bring a kit saved with /kit save: /battlefield join <name> <kit>
	final Map<UUID, String> kits = new HashMap<>(); // the kit each joined player brought (runtime only)
	/** Last spot inside the map of each fighter (bot included), where it is put back when it gets out (runtime only). */
	final Map<UUID, Vec3> lastInside = new HashMap<>();
	String map;                    // a natural map (Wilds) or a built arena (Arena.BUILT)
	// 1.9 natural maps: the world's seed, which dimension generation is current (a map change makes a new one),
	// the layout version of the saved data and the two spawns found in that world
	long seed;
	/** World border of a natural map (centre and width), kept so it comes back when the world is opened again. */
	double borderX, borderZ;
	int borderSize;
	int dimGen;
	@Nullable BlockPos spawnA, spawnB;
	boolean needsNewWorld;        // loaded from an older version: the old dimension is replaced on first use

	// ---- runtime only
	final Set<UUID> joined = new LinkedHashSet<>(); // players who ran /battlefield join and are waiting or fighting
	final Set<UUID> ready = new LinkedHashSet<>();  // 2.6.2: waiting players who pressed "ready" (with 2+ waiting)
	Phase phase = Phase.WAITING;
	int timer;                    // countdown / ending ticks left
	/** 1.18: the bots of the running round (a bot battle may have several). */
	final List<Mannequin> bots = new java.util.ArrayList<>();
	@Nullable String result;      // shown when the match ends
	int roundNo, ownerRounds, opponentRounds; // the series in progress
	/** 2.6: who plays the running match (the players waiting when "play" was pressed), in spawn order. */
	final List<UUID> roster = new java.util.ArrayList<>();
	/** 2.6: players down in this round (watching as spectators until it ends). */
	final Set<UUID> out = new java.util.HashSet<>();
	/** 2.6: round wins in this series, per player; the bots' under {@link #BOTS}. */
	final Map<UUID, Integer> roundWins = new HashMap<>();
	static final UUID BOTS = new UUID(0, 0);
	/** 2.6: player names of this match (for messages after somebody has gone). */
	final Map<UUID, String> names = new HashMap<>();
	final Map<Integer, ResolvableProfile> botSkins = new HashMap<>(); // kept for every round of a series
	boolean seriesOver;           // the round that just ended also ended the series
	Set<Long> forced = new java.util.HashSet<>(), spawnChunks = new java.util.HashSet<>(); // natural maps: chunks kept loaded
	@Nullable Boolean seriesOwnerTakes; // who took the series that just ended (null = a draw)

	Battlefield(String name, String type, UUID owner, String ownerName, @Nullable UUID opponent, String opponentName, int botLevel) {
		this.name = name;
		this.type = type;
		this.owner = owner;
		this.ownerName = ownerName;
		this.opponent = opponent;
		this.opponentName = opponentName;
		this.botLevel = botLevel;
		this.map = Wilds.defaultMap(type, name);
		this.seed = new java.util.Random().nextLong();
	}

	boolean natural() {
		return Wilds.isNatural(map);
	}

	/**
	 * 2.2: this round's starting spots, one per fighter (players first, then the bots), spread evenly round a
	 * circle at the edge of the map, everyone facing the middle. Empty before the first round.
	 */
	final List<Vec3> slots = new java.util.ArrayList<>();
	final List<Float> slotYaws = new java.util.ArrayList<>();

	/** Starting spot k of this round (falls back to the old two spawns). */
	Vec3 slot(int k) {
		return k >= 0 && k < slots.size() ? slots.get(k) : spawn(Math.min(k, 1));
	}

	float slotYaw(int k) {
		return k >= 0 && k < slotYaws.size() ? slotYaws.get(k) : spawnYaw(Math.min(k, 1));
	}

	/** Where player i (0 = owner, 1 = opponent or bot) starts. */
	Vec3 spawn(int i) {
		if (!natural()) return arena().spawn(i);
		BlockPos p = i == 0 ? spawnA : spawnB;
		return p == null ? Vec3.ZERO : Vec3.atBottomCenterOf(p);
	}

	/** Facing the other spawn. */
	float spawnYaw(int i) {
		if (!natural()) return arena().spawnYaw(i);
		Vec3 from = spawn(i), to = spawn(1 - i);
		return (float) (Mth.atan2(to.z - from.z, to.x - from.x) * Mth.RAD_TO_DEG) - 90F;
	}

	/** The built map (only for the built arenas and the round maps). */
	Layout arena() {
		if (Ring.is(map)) return Ring.of(map, type, seed);
		Arena.Theme t = Arena.Theme.byName(map);
		return Arena.of(type, t != null ? t : Arena.defaultTheme(type, name), seed);
	}

	/** "3판 2선승"-style summary of the series rule. */
	String ruleText() {
		return rounds == 1 ? "1" : rounds + "/" + winsNeeded;
	}

	/** "Bot Lv50", "Bot x3 Lv500", or "players" when the arena has no bots. */
	String opponentLabel() {
		if (!withBots) return "PvP";
		{
			List<BotSpec> sp = specs();
			if (sp.size() > 1) return "Bot x" + sp.size() + " Lv" + sp.get(0).level;
			kr.hoyeon.practicekit.bot.Persona.P p = kr.hoyeon.practicekit.bot.Persona.find(sp.get(0).persona);
			return (p != null ? p.name() + " " : "Bot ") + "Lv" + sp.get(0).level;
		}
	}

	/** The bots of a bot battle (an arena from before 1.18 has one, from botLevel and persona). */
	/** 1.18: n bots; new ones copy the last one. */
	void setBotCount(int n) {
		List<BotSpec> sp = specs();
		n = Math.max(1, Math.min(MAX_BOTS, n));
		while (sp.size() < n) sp.add(sp.get(sp.size() - 1).copy());
		while (sp.size() > n) sp.remove(sp.size() - 1);
		botSkins.keySet().removeIf(k -> k >= sp.size());
	}

	List<BotSpec> specs() {
		if (botSpecs.isEmpty()) botSpecs.add(new BotSpec(null, botLevel, persona, "this"));
		return botSpecs;
	}

	boolean isBotBattle() {
		return withBots;
	}

	/** 2.6: the players of the match while one runs; before that, the ones waiting. */
	List<UUID> participants() {
		return inMatch() ? roster : List.copyOf(joined);
	}

	/** Waiting for, or playing, this arena. */
	boolean isParticipant(UUID id) {
		return joined.contains(id) || roster.contains(id);
	}

	/** 2.6: may this player join (the owner always; others by the arena's access list)? */
	boolean canJoin(UUID id) {
		if (owner.equals(id)) return true;
		return switch (access) {
			case "allow" -> accessList.containsKey(id);
			case "deny" -> !accessList.containsKey(id);
			default -> true;
		};
	}

	String nameOf(UUID id) {
		if (id.equals(BOTS)) return opponentLabel();
		String n = names.get(id);
		if (n != null) return n;
		return id.equals(owner) ? ownerName : accessList.getOrDefault(id, "?");
	}

	/** "Steve 2 · Alex 1 · Bot 0": this series' round wins. */
	String standings() {
		List<String> parts = new java.util.ArrayList<>();
		for (UUID id : roster) parts.add(nameOf(id) + " " + roundWins.getOrDefault(id, 0));
		for (Map.Entry<UUID, Integer> e : roundWins.entrySet()) {
			if (!e.getKey().equals(BOTS) && !roster.contains(e.getKey())) parts.add(nameOf(e.getKey()) + " " + e.getValue());
		}
		if (withBots) parts.add(opponentLabel() + " " + roundWins.getOrDefault(BOTS, 0));
		return String.join(" · ", parts);
	}

	/** "Steve 3 · Bot 2": the arena's series wins so far (empty: none yet). */
	String recordText() {
		List<String> parts = new java.util.ArrayList<>();
		records.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(4).forEach(e -> parts.add(e.getKey() + " " + e.getValue()));
		if (withBots && botRecord > 0) parts.add("Bot " + botRecord);
		return String.join(" · ", parts);
	}

	boolean inMatch() {
		return phase != Phase.WAITING;
	}

	CompoundTag save() {
		CompoundTag t = new CompoundTag();
		t.putString("Name", name);
		t.putString("Type", type);
		t.putString("Owner", owner.toString());
		t.putString("OwnerName", ownerName);
		if (opponent != null) t.putString("Opponent", opponent.toString());
		t.putString("OpponentName", opponentName);
		t.putInt("BotLevel", botLevel);
		t.putInt("BotLevelScale", kr.hoyeon.practicekit.bot.BotSettings.MAX_LEVEL);
		if (persona != null) t.putString("Persona", persona);
		t.putInt("OwnerWins", ownerWins);
		t.putInt("OpponentWins", opponentWins);
		t.putInt("Rounds", rounds);
		t.putInt("WinsNeeded", winsNeeded);
		t.putBoolean("CustomKits", customKits);
		t.putString("Map", map);
		t.putInt("Layout", 2);
		t.putLong("Seed", seed);
		if (borderSize > 0) {
			t.putDouble("BorderX", borderX);
			t.putDouble("BorderZ", borderZ);
			t.putInt("BorderSize", borderSize);
		}
		t.putInt("DimGen", dimGen);
		if (spawnA != null) t.putLong("SpawnA", spawnA.asLong());
		if (spawnB != null) t.putLong("SpawnB", spawnB.asLong());
		net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
		for (BotSpec b : botSpecs) list.add(b.save());
		t.put("Bots", list);
		t.putInt("Countdown", countdown);
		t.putString("Access", access);
		net.minecraft.nbt.ListTag acc = new net.minecraft.nbt.ListTag();
		for (Map.Entry<UUID, String> e : accessList.entrySet()) {
			CompoundTag a = new CompoundTag();
			a.putString("Id", e.getKey().toString());
			a.putString("Name", e.getValue());
			acc.add(a);
		}
		t.put("AccessList", acc);
		t.putBoolean("WithBots", withBots);
		CompoundTag rec = new CompoundTag();
		for (Map.Entry<String, Integer> e : records.entrySet()) rec.putInt(e.getKey(), e.getValue());
		t.put("Records", rec);
		t.putInt("BotRecord", botRecord);
		return t;
	}

	static @Nullable Battlefield load(CompoundTag t) {
		try {
			String name = t.getStringOr("Name", "");
			String type = t.getStringOr("Type", "");
			if (!name.matches(NAME_PATTERN) || type.isEmpty()) return null;
			String opp = t.getStringOr("Opponent", "");
			Battlefield bf = new Battlefield(name, type, UUID.fromString(t.getStringOr("Owner", "")), t.getStringOr("OwnerName", "?"),
				opp.isEmpty() ? null : UUID.fromString(opp), t.getStringOr("OpponentName", "bot"), t.getIntOr("BotLevel", 200));
			// saves from before the 0-400 re-division kept the bot's level on 0-100
			int scale = t.getIntOr("BotLevelScale", 100);
			if (scale == 100) bf.botLevel = kr.hoyeon.practicekit.bot.BotSettings.from100(bf.botLevel);
			else if (scale == 400) bf.botLevel = kr.hoyeon.practicekit.bot.BotSettings.from400(bf.botLevel); // 1.9-1.13
			String persona = t.getStringOr("Persona", "");
			bf.persona = persona.isEmpty() ? null : persona;
			bf.ownerWins = t.getIntOr("OwnerWins", 0);
			bf.opponentWins = t.getIntOr("OpponentWins", 0);
			bf.rounds = Math.max(1, t.getIntOr("Rounds", 1));
			bf.winsNeeded = Math.max(1, Math.min(bf.rounds, t.getIntOr("WinsNeeded", 1)));
			bf.customKits = t.getBooleanOr("CustomKits", true);
			bf.countdown = Math.max(0, Math.min(60, t.getIntOr("Countdown", 5)));
			for (net.minecraft.nbt.Tag e : t.getListOrEmpty("Bots")) {
				if (e instanceof CompoundTag c && bf.botSpecs.size() < MAX_BOTS) bf.botSpecs.add(BotSpec.load(c));
			}
			if (t.contains("Access")) {
				String a = t.getStringOr("Access", "all");
				bf.access = a.equals("allow") || a.equals("deny") ? a : "all";
				for (net.minecraft.nbt.Tag e : t.getListOrEmpty("AccessList")) {
					if (e instanceof CompoundTag c) {
						try {
							bf.accessList.put(UUID.fromString(c.getStringOr("Id", "")), c.getStringOr("Name", "?"));
						} catch (IllegalArgumentException ignored) {
						}
					}
				}
				bf.withBots = t.getBooleanOr("WithBots", true);
				CompoundTag rec = t.getCompoundOrEmpty("Records");
				for (String k : rec.keySet()) bf.records.put(k, rec.getIntOr(k, 0));
				bf.botRecord = t.getIntOr("BotRecord", 0);
			} else {
				// before 2.6: a player battle was the owner against one named player - now an arena without bots
				// that only that player may join; the old record carries over
				if (bf.opponent != null) {
					bf.withBots = false;
					bf.access = "allow";
					bf.accessList.put(bf.opponent, bf.opponentName);
					if (bf.ownerWins > 0) bf.records.put(bf.ownerName, bf.ownerWins);
					if (bf.opponentWins > 0) bf.records.put(bf.opponentName, bf.opponentWins);
				} else {
					if (bf.ownerWins > 0) bf.records.put(bf.ownerName, bf.ownerWins);
					bf.botRecord = bf.opponentWins;
				}
			}
			String map = t.getStringOr("Map", "");
			bf.seed = t.getLongOr("Seed", bf.seed);
			bf.borderX = t.getDoubleOr("BorderX", 0);
			bf.borderZ = t.getDoubleOr("BorderZ", 0);
			bf.borderSize = t.getIntOr("BorderSize", 0);
			bf.dimGen = t.getIntOr("DimGen", 0);
			if (t.getIntOr("Layout", 1) < 2) {
				// before the natural maps: the themed built arenas become real worlds of the same kind
				String now = switch (map) {
					case "colosseum", "castle", "tiles" -> map;
					case "meadow" -> "meadow";
					case "desert" -> "desert";
					case "snow" -> "snowy";
					case "nether" -> "nether";
					case "end" -> "end";
					default -> bf.map;
				};
				bf.map = now;
				bf.needsNewWorld = bf.natural();
			} else {
				if (Wilds.isNatural(map) || Arena.BUILT.contains(map) || Ring.is(map)) bf.map = map;
				if (t.contains("SpawnA")) bf.spawnA = BlockPos.of(t.getLongOr("SpawnA", 0));
				if (t.contains("SpawnB")) bf.spawnB = BlockPos.of(t.getLongOr("SpawnB", 0));
			}
			return bf;
		} catch (IllegalArgumentException e) { // a broken UUID: skip this entry
			return null;
		}
	}
}
