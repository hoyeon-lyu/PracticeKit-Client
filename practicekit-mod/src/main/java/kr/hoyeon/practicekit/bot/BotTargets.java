package kr.hoyeon.practicekit.bot;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Whom a bot fights (1.18). A target spec is one of the modes below, or the name of a player or of a bot:
 * <ul>
 * <li>this - the player who spawned it</li>
 * <li>nearest_player, random_player, most_damaged_player (least health left), most_dangerous_player,
 * least_dangerous_player - among players</li>
 * <li>nearest_bot, random_bot - among the other bots</li>
 * <li>random, nearest, most_damaged, most_dangerous, least_dangerous - among players and bots</li>
 * <li>a player's name, a bot's name - that one only</li>
 * </ul>
 * "Dangerous" is how hard it hits and how much it can take: attack damage, armor and health (bots: also level).
 * A random pick sticks until that one is gone; the "most/least" picks are looked at again once a second.
 */
public final class BotTargets {
	public static final String DEFAULT = "nearest_player";
	public static final List<String> MODES = List.of("this", "nearest_player", "random_player", "most_damaged_player",
		"most_dangerous_player", "least_dangerous_player", "nearest_bot", "random_bot", "random", "nearest", "most_damaged",
		"most_dangerous", "least_dangerous");

	private BotTargets() {
	}

	public static boolean isMode(String spec) {
		return MODES.contains(spec);
	}

	/** A mode, or something that can be a player or bot name. */
	public static boolean validSpec(String spec) {
		return spec != null && (isMode(spec.toLowerCase(Locale.ROOT)) || spec.matches("[A-Za-z0-9_]{1,16}"));
	}

	public static String normalize(String spec) {
		String low = spec.toLowerCase(Locale.ROOT);
		return isMode(low) ? low : spec;
	}

	/** Living bots (any level). */
	public static List<Mannequin> allBots(MinecraftServer server) {
		List<Mannequin> out = new ArrayList<>();
		for (ServerLevel l : server.getAllLevels()) {
			out.addAll(l.getEntities(EntityTypeTest.forClass(Mannequin.class), m -> m.isAlive() && ((PracticeBotHolder) m).practicekit$isBot()));
		}
		return out;
	}

	public static Mannequin botByName(MinecraftServer server, String name) {
		if (name == null) return null;
		for (Mannequin m : allBots(server)) {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			if (n != null && n.equalsIgnoreCase(name)) return m;
		}
		return null;
	}

	public static String nameOf(LivingEntity e) {
		if (e instanceof PracticeBotHolder h && h.practicekit$isBot() && h.practicekit$getSettings().name != null) return h.practicekit$getSettings().name;
		return e.getName().getString();
	}

	private static boolean validPlayer(Mannequin self, Player p, BotSettings s) {
		return p.isAlive() && !p.isSpectator() && p.level() == self.level() && (s.targetCreative || !p.isCreative());
	}

	private static boolean validBot(Mannequin self, LivingEntity e) {
		return e != self && e.isAlive() && e.level() == self.level() && e instanceof PracticeBotHolder h && h.practicekit$isBot()
			&& h.practicekit$getSettings().enabled;
	}

	static boolean stillValid(Mannequin self, BotSettings s, LivingEntity e) {
		if (e == null || e.isRemoved()) return false;
		return e instanceof Player p ? validPlayer(self, p, s) : validBot(self, e);
	}

	private static List<LivingEntity> candidates(ServerLevel level, Mannequin self, BotSettings s, boolean players, boolean bots) {
		List<LivingEntity> out = new ArrayList<>();
		double range = Math.max(64, s.followRange * 2);
		if (players) for (Player p : level.players()) if (validPlayer(self, p, s) && self.distanceTo(p) < 512) out.add(p);
		if (bots) {
			for (Mannequin m : level.getEntities(EntityTypeTest.forClass(Mannequin.class), self.getBoundingBox().inflate(range), m -> validBot(self, m))) {
				out.add(m);
			}
		}
		return out;
	}

	/** Higher: hits harder and takes more. */
	public static float danger(LivingEntity e) {
		float d = (float) e.getAttributeValue(Attributes.ATTACK_DAMAGE) * 2F + e.getArmorValue() * 0.5F + (e.getHealth() + e.getAbsorptionAmount()) * 0.3F;
		if (e instanceof PracticeBotHolder h && h.practicekit$isBot()) d += h.practicekit$getSettings().level / 100F;
		return d;
	}

	/**
	 * Picks the target for this tick. {@code current} is kept while it still fits (random picks until it is gone,
	 * the others until the once-a-second look again in {@code recheck}).
	 */
	static LivingEntity choose(ServerLevel level, Mannequin self, BotSettings s, LivingEntity current, boolean recheck) {
		LivingEntity e = chooseSpec(level, self, s, current, recheck);
		if (e != null) return e;
		// 2.8.5: an evaluation bot fights only the opponent it was given (EvalRunner), never a fallback
		//#if MC >= 26.1
		if (self.entityTags().contains(EvalRunner.TAG) || self.entityTags().contains(EvalRunner.TRAIN_TAG)) return null; // 2.8.6: trainer too
		//#else
		//$$ if (self.getTags().contains(EvalRunner.TAG) || self.getTags().contains(EvalRunner.TRAIN_TAG)) return null; // 2.8.6: trainer too
		//#endif
		// the fallback, too, keeps its pick between looks
		if (self.tickCount % 10 != 0 && stillValid(self, s, current)) return current;
		// 2.2: nobody left that fits the target spec (the one it was told to fight is gone, offline or dead): the
		// nearest player or bot instead, until the spec's own target is back. Bots of the same battlefield are on
		// the same side and are left alone.
		//#if MC >= 26.1
		boolean arena = self.entityTags().contains(ARENA_TAG);
		//#else
		//$$ boolean arena = self.getTags().contains(ARENA_TAG);
		//#endif
		LivingEntity best = null;
		double bestD = Double.MAX_VALUE;
		for (LivingEntity c : candidates(level, self, s, true, true)) {
			//#if MC >= 26.1
			if (arena && c.entityTags().contains(ARENA_TAG)) continue;
			//#else
			//$$ if (arena && c.getTags().contains(ARENA_TAG)) continue;
			//#endif
			double d = self.distanceToSqr(c);
			if (d < bestD) {
				bestD = d;
				best = c;
			}
		}
		return best;
	}

	/** The tag battlefield bots carry (Battlefields.BOT_TAG). */
	private static final String ARENA_TAG = "practicekit.battlefield_bot";

	private static LivingEntity chooseSpec(ServerLevel level, Mannequin self, BotSettings s, LivingEntity current, boolean recheck) {
		String spec = s.targetMode == null ? DEFAULT : s.targetMode;
		// 2.2: "nearest" picks are looked at again twice a second (not every tick) while the current one still fits
		if (spec.startsWith("nearest") && self.tickCount % 10 != 0 && stillValid(self, s, current)
			&& (spec.equals("nearest") || (current instanceof Player) == spec.equals("nearest_player"))) return current;
		RandomSource r = self.getRandom();
		switch (spec) {
			case "this" -> {
				if (s.owner == null) return null;
				ServerPlayer p = level.getServer().getPlayerList().getPlayer(s.owner);
				return p != null && validPlayer(self, p, s) ? p : null;
			}
			case "nearest_player" -> {
				return nearest(self, candidates(level, self, s, true, false));
			}
			case "nearest_bot" -> {
				return nearest(self, candidates(level, self, s, false, true));
			}
			case "nearest" -> {
				return nearest(self, candidates(level, self, s, true, true));
			}
			case "random_player", "random_bot", "random" -> {
				boolean players = !spec.equals("random_bot"), bots = !spec.equals("random_player");
				if (stillValid(self, s, current) && (current instanceof Player ? players : bots)) return current;
				List<LivingEntity> c = candidates(level, self, s, players, bots);
				return c.isEmpty() ? null : c.get(r.nextInt(c.size()));
			}
			default -> {
			}
		}
		if (spec.startsWith("most_") || spec.startsWith("least_")) {
			boolean players = !spec.endsWith("_bot"), bots = !spec.endsWith("_player");
			if (!recheck && stillValid(self, s, current)) return current;
			List<LivingEntity> c = candidates(level, self, s, players, bots);
			LivingEntity best = null;
			float bestV = 0;
			for (LivingEntity e : c) {
				float v = spec.startsWith("most_damaged") ? -(e.getHealth() + e.getAbsorptionAmount())
					: spec.startsWith("most_dangerous") ? danger(e) : -danger(e);
				// small preference for nearer ones on a tie
				v -= (float) self.distanceTo(e) * 0.01F;
				if (best == null || v > bestV) {
					best = e;
					bestV = v;
				}
			}
			return best;
		}
		// a name: a player first, then a bot
		ServerPlayer p = level.getServer().getPlayerList().getPlayerByName(spec);
		if (p != null) return validPlayer(self, p, s) ? p : null;
		Mannequin b = botByName(level.getServer(), spec);
		return b != null && validBot(self, b) ? b : null;
	}

	private static LivingEntity nearest(Mannequin self, List<LivingEntity> c) {
		LivingEntity best = null;
		double bestD = Double.MAX_VALUE;
		for (LivingEntity e : c) {
			double d = self.distanceToSqr(e);
			if (d < bestD) {
				bestD = d;
				best = e;
			}
		}
		return best;
	}

	/** Every spec a menu or command can offer: the modes, then the players online, then the living bots. */
	public static List<String> suggestions(MinecraftServer server) {
		List<String> out = new ArrayList<>(MODES);
		for (ServerPlayer p : server.getPlayerList().getPlayers()) out.add(p.getName().getString());
		for (Mannequin m : allBots(server)) {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			if (n != null) out.add(n);
		}
		return out;
	}

	/** A free bot name like base, base2, base3... */
	public static String freeName(MinecraftServer server, String base, java.util.Set<String> taken) {
		String b = base.replaceAll("[^A-Za-z0-9_]", "");
		if (b.isEmpty()) b = "Bot";
		if (b.length() > 14) b = b.substring(0, 14);
		for (int i = 1; ; i++) {
			String n = i == 1 ? b : b + i;
			if (botByName(server, n) == null && !taken.contains(n.toLowerCase(Locale.ROOT))) return n;
		}
	}

	public static boolean ownedBy(Mannequin m, UUID player) {
		BotSettings s = ((PracticeBotHolder) m).practicekit$getSettings();
		return s != null && player.equals(s.owner);
	}
}
