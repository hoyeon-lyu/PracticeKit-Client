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
	Phase phase = Phase.WAITING;
	int timer;                    // countdown / ending ticks left
	@Nullable Mannequin bot;
	@Nullable String result;      // shown when the match ends
	int roundNo, ownerRounds, opponentRounds; // the series in progress
	@Nullable ResolvableProfile botSkin; // kept for every round of a series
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

	/** The built arena (only for the built maps). */
	Arena arena() {
		Arena.Theme t = Arena.Theme.byName(map);
		return Arena.of(type, t != null ? t : Arena.defaultTheme(type, name), seed);
	}

	/** "3판 2선승"-style summary of the series rule. */
	String ruleText() {
		return rounds == 1 ? "1" : rounds + "/" + winsNeeded;
	}

	/** "Bot Lv50" or the opponent's player name. */
	String opponentLabel() {
		if (opponent == null) {
			kr.hoyeon.practicekit.bot.Persona.P p = kr.hoyeon.practicekit.bot.Persona.find(persona);
			return (p != null ? p.name() + " " : "Bot ") + "Lv" + botLevel;
		}
		return opponentName;
	}

	boolean isBotBattle() {
		return opponent == null;
	}

	/** Everybody who has to join before the match starts: the owner, plus the opponent in a player battle. */
	List<UUID> participants() {
		return opponent == null ? List.of(owner) : List.of(owner, opponent);
	}

	boolean isParticipant(UUID id) {
		return owner.equals(id) || id.equals(opponent);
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
				if (Wilds.isNatural(map) || Arena.BUILT.contains(map)) bf.map = map;
				if (t.contains("SpawnA")) bf.spawnA = BlockPos.of(t.getLongOr("SpawnA", 0));
				if (t.contains("SpawnB")) bf.spawnB = BlockPos.of(t.getLongOr("SpawnB", 0));
			}
			return bf;
		} catch (IllegalArgumentException e) { // a broken UUID: skip this entry
			return null;
		}
	}
}
