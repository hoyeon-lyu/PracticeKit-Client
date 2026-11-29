package kr.hoyeon.practicekit.battlefield;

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
	int ownerWins, opponentWins;   // series won (the record shown by /battlefield list)
	// 1.9: a match is a series: up to `rounds` rounds, the first to `winsNeeded` round wins takes it
	int rounds = 1, winsNeeded = 1;
	boolean customKits = true;     // players may bring a kit saved with /kit save: /battlefield join <name> <kit>
	final Map<UUID, String> kits = new HashMap<>(); // the kit each joined player brought (runtime only)
	String map;                    // arena theme (Arena.Theme id)

	// ---- runtime only
	final Set<UUID> joined = new LinkedHashSet<>(); // players who ran /battlefield join and are waiting or fighting
	Phase phase = Phase.WAITING;
	int timer;                    // countdown / ending ticks left
	@Nullable Mannequin bot;
	@Nullable String result;      // shown when the match ends
	int roundNo, ownerRounds, opponentRounds; // the series in progress
	boolean seriesOver;           // the round that just ended also ended the series
	@Nullable Boolean seriesOwnerTakes; // who took the series that just ended (null = a draw)

	Battlefield(String name, String type, UUID owner, String ownerName, @Nullable UUID opponent, String opponentName, int botLevel) {
		this.name = name;
		this.type = type;
		this.owner = owner;
		this.ownerName = ownerName;
		this.opponent = opponent;
		this.opponentName = opponentName;
		this.botLevel = botLevel;
		this.map = Arena.defaultTheme(type, name).id();
	}

	Arena arena() {
		Arena.Theme t = Arena.Theme.byName(map);
		return Arena.of(type, t != null ? t : Arena.defaultTheme(type, name));
	}

	/** "3판 2선승"-style summary of the series rule. */
	String ruleText() {
		return rounds == 1 ? "1" : rounds + "/" + winsNeeded;
	}

	/** "Bot Lv50" or the opponent's player name. */
	String opponentLabel() {
		return opponent == null ? "Bot Lv" + botLevel : opponentName;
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
		t.putInt("OwnerWins", ownerWins);
		t.putInt("OpponentWins", opponentWins);
		t.putInt("Rounds", rounds);
		t.putInt("WinsNeeded", winsNeeded);
		t.putBoolean("CustomKits", customKits);
		t.putString("Map", map);
		return t;
	}

	static @Nullable Battlefield load(CompoundTag t) {
		try {
			String name = t.getStringOr("Name", "");
			String type = t.getStringOr("Type", "");
			if (!name.matches(NAME_PATTERN) || type.isEmpty()) return null;
			String opp = t.getStringOr("Opponent", "");
			Battlefield bf = new Battlefield(name, type, UUID.fromString(t.getStringOr("Owner", "")), t.getStringOr("OwnerName", "?"),
				opp.isEmpty() ? null : UUID.fromString(opp), t.getStringOr("OpponentName", "bot"), t.getIntOr("BotLevel", 50));
			bf.ownerWins = t.getIntOr("OwnerWins", 0);
			bf.opponentWins = t.getIntOr("OpponentWins", 0);
			bf.rounds = Math.max(1, t.getIntOr("Rounds", 1));
			bf.winsNeeded = Math.max(1, Math.min(bf.rounds, t.getIntOr("WinsNeeded", 1)));
			bf.customKits = t.getBooleanOr("CustomKits", true);
			String map = t.getStringOr("Map", "");
			if (Arena.Theme.byName(map) != null) bf.map = map; // arenas from 1.8 keep the theme picked for them
			return bf;
		} catch (IllegalArgumentException e) { // a broken UUID: skip this entry
			return null;
		}
	}
}
