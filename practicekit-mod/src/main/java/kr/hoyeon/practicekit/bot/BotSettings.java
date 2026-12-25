package kr.hoyeon.practicekit.bot;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Every tunable property of a practice bot. Stored on the mannequin under the "PracticeBot" compound,
 * so it can be read and changed with /data, e.g.
 *   /data merge entity @n[type=mannequin] {PracticeBot:{Level:8}}
 *   /data modify entity @n[type=mannequin] PracticeBot.Reach set value 3.0f
 * Level (0-1000, 1.14: finer and wider than the 0-400 of 1.9 - old level L is now 100 + 2L, so 100-900 is the
 * old range, 0-100 is weaker than anything before and 900-1000 stronger) sets every combat value at once. Values equal to the level's preset are not written,
 * so changing only Level re-applies the preset while keeping any value you set yourself.
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class BotSettings {
	public static final String TAG = "PracticeBot";
	public static final int MIN_LEVEL = 0, MAX_LEVEL = 1000;
	/**
	 * 2.3: every bot plays this many levels above the number it shows (reactions, aim, clicks, which techniques it
	 * knows and how cleanly it pulls them off) - the bots were too easy across the board. Capped at 1000.
	 */
	public static final int HARDER = 150;
	/** Where the 0-400 scale of 1.9-1.13 sits now: its 0 is 100, its 400 is 900. */
	public static final int OLD_BOTTOM = 100, OLD_TOP = 900;
	/**
	 * Word aliases. 100 sits between easy and normal (the old 0), 900 is the strongest players of the 1.9 video
	 * study (the old 400), 1000 is past them. The ten tier names map to ten bands of 80 from 100 (LT5 100-179 ...
	 * LT1 740-819, HT1 820-900), the way tier lists rank players.
	 */
	public static final Map<String, Integer> LEVEL_NAMES = Map.ofEntries(
		Map.entry("beginner", 0), Map.entry("easy", 60), Map.entry("normal", 260), Map.entry("hard", 500),
		Map.entry("veryhard", 740), Map.entry("expert", 740), Map.entry("pro", 900), Map.entry("max", 1000),
		Map.entry("lt5", 100), Map.entry("ht5", 180), Map.entry("lt4", 260), Map.entry("ht4", 340), Map.entry("lt3", 420),
		Map.entry("ht3", 500), Map.entry("lt2", 580), Map.entry("ht2", 660), Map.entry("lt1", 740), Map.entry("ht1", 860));

	/** 0 below level 740, rising to 1 at level 900: the extra edge of the top band (1.9's 320-400). */
	public static float elite(int lv) {
		return Math.max(0F, Math.min(1F, (lv - 740) / 160F));
	}

	/**
	 * Skill fraction for a level: 0.05 at level 100 (the old 0), 1.0 at level 900 (the old 400), held there below
	 * and above - the ends past them are pushed further by below()/beyond() in applyLevel.
	 */
	public static float skill(int lv) {
		return 0.05F + 0.95F * frac(lv);
	}

	/** Level as a 0..1 fraction of the old range (100 = 0, 900 = 1), held at the ends. */
	public static float frac(int lv) {
		return Math.max(0F, Math.min(1F, (lv - OLD_BOTTOM) / (float) (OLD_TOP - OLD_BOTTOM)));
	}

	/** How far below the old range a level is: 0 from 100 up, 1 at level 0 (1.14). */
	public static float below(int lv) {
		return Math.max(0F, Math.min(1F, (OLD_BOTTOM - lv) / (float) OLD_BOTTOM));
	}

	/** How far above the old range a level is: 0 up to 900, 1 at level 1000 (1.14). */
	public static float beyond(int lv) {
		return Math.max(0F, Math.min(1F, (lv - OLD_TOP) / (float) (MAX_LEVEL - OLD_TOP)));
	}

	/** A level of the 0-400 scale (1.9-1.13) on the 0-1000 one. */
	public static int from400(int old) {
		return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, OLD_BOTTOM + 2 * Math.max(0, Math.min(400, old))));
	}

	/** A level saved on the 1-20 scale (1.2-1.4) mapped to the same skill on 0-1000. */
	public static int fromOldLevel(int old) {
		float t = (Math.max(1, Math.min(20, old)) - 1) / 19F;
		return from400(Math.max(0, Math.min(400, Math.round((t - 0.05F) / 0.95F * 400))));
	}

	/** A level saved on the 0-100 scale (1.5 - 1.9 before the re-division) mapped to the same skill on 0-1000. */
	public static int from100(int old) {
		return from400(old * 4);
	}

	public int level = 180;
	public String kit = "diamond";
	/** Fighting style (which tactic runs): the kit id, or inferred from the items for a saved "custom:" kit. */
	public String style = "diamond";
	/** Unstable SMP character this bot plays as (Persona id), or null. */
	public String persona;
	/** 1.18: the bot's own name (unique among living bots; shown on its name tag, used by commands). */
	public String name;
	/** 1.18: who spawned it (list/clear/remove only touch your own bots); null: nobody (old saves, /summon). */
	public java.util.UUID owner;
	/** 1.18: whom it fights (BotTargets: this, nearest_player, random_bot, a player or bot name...). */
	public String targetMode = BotTargets.DEFAULT;
	/** Learn which stance works against the player (see Learner). */
	public boolean learn = true;
	/**
	 * 2.8.4, experiment (default off): when the intent resumes after other controllers had the bot and the own or the
	 * target's health band changed meanwhile, the intent option ends and a new intent is picked (BotBrain#resumeCheck).
	 * 2.8.5: resumeMinGap = the shortest suspension (not-executed ticks) that is checked; 0 = off. NBT ResumeMinGap
	 * (2.8.4's ResumeCheck:1b reads as 1).
	 */
	public int resumeMinGap;
	/**
	 * 2.8.12: the intents steer the close-range footwork themselves (IntentMask#steer: press in, hold the edge, back out
	 * and return) instead of only forbidding a direction. On for practice bots that know spacing; evaluation and
	 * trainer bots turn it off (EvalRunner), so their results stay comparable. NBT DirectIntent.
	 */
	public boolean directIntent = true;
	/**
	 * 2.8.15, "in and out" (on for the sword kit, 0 = off elsewhere): stays close while they cannot hit, leaves their reach while
	 * they can and its own swing recharges (this many blocks beyond it), and in a share of the swings goes in past the edge of
	 * its reach before it hits - how deep is drawn from the hit distances of the video players (BotBrain#STRIKE). NBT Dive.
	 */
	public float dive;
	/** 2.8.15: with dive, how many ticks before their swing is ready it stops staying close, unless its own is ready first. NBT DiveLead. */
	public int diveLead;
	/** 2.8.15: with dive, the share of swings it goes in for even when they could hit first, and the most ticks it holds a ready swing. NBT DiveRisk, DiveWait. */
	public float diveRisk;
	public int diveWait = 5;
	/** 2.8.15: the share follows the opponent's reaction instead of diveRisk (BotBrain#risk). NBT DiveAdapt. */
	public boolean diveAdapt;
	/**
	 * 2.8.16, sword kits: the nearest it goes in on purpose for a hit (with dive). Hits from under 2 blocks are answered far more
	 * often (video study 25: 35% of the players' hits there stay without one back within half a second, 46-48% from 2 to 4). NBT DiveFloor.
	 */
	public float diveFloor;
	/**
	 * 2.8.16, sword and pot kits: how many blocks it may give up in a row by backing off (net, walking in takes them back, 0.6 a
	 * second are forgiven; knockback does not count). Then it goes around the target instead, until most of it is made up: backing
	 * off without end is bad manners and no practice. 0: no limit. NBT RetreatMax.
	 */
	public float retreatMax;
	/**
	 * 2.8.16: how it fights near the target. 0 the usual footwork and jumps.
	 * 2 clean crits, the pot kits' setting: the usual footwork, but no sprint from the crit jump to the hit (a hit while sprinting is no crit; before,
	 * it began to sprint again in the air and lost most of them). Crits 8% to 27%, 0.76 against the bot without on diamond_pot; with the sword kit it loses (0.09).
	 * 1 both: 2, and sprint hits that keep them flying once two in a row went unanswered (BotBrain#watchWays); 0.60 on diamond_pot.
	 * For trials: 3 always combo, 4 the control, 5 the footwork of 0 without the sprint. NBT Ways.
	 */
	public int ways;
	/** 2.8.15, eval only (never saved): ticks between a hit becoming possible and the swing, an opponent with a human's reaction. */
	public int hitDelay;
	public boolean enabled = true;     // set to false to freeze the bot

	// combat feel, all derived from level
	public float reach;          // attack distance from the bot's eyes to the target's hitbox (player: 3.0)
	public float hitChance;      // chance that a swing lands
	public float turnSpeed;      // max degrees turned per tick
	public int reactionTicks;    // delay before fighting a newly found target
	public float aimError;       // degrees of wobble in its aim
	public float swingTiming;    // fraction of the attack cooldown it waits before swinging (1 = full charge)
	public boolean sprint, strafe, wTap, jumpCrits, useShield, usePearls;
	// techniques (see BotBrain#melee): knockback reduction, spacing, punishing, shield breaking, dodging
	public boolean jumpReset, spacing, hitSelect, axeSwap, dodge, blockOff;
	public float eatBelow;       // heal (golden apple / healing potion) at or below this health
	public int actionDelay;      // ticks between utility actions (crystals, potions, lava, carts...)
	public float utility;        // 0..1, how readily it uses kit tricks (lava, cobwebs, wind charges)
	// 1.9 video study (KitProfile): per-kit camera, hand speed, healing and totem timing
	public int totemTicks = 2;   // ticks to re-equip a totem after a pop
	/** 0..1, how cleanly it pulls off moves that can go wrong: pearl throws, water/wind landings, climbing pearls. */
	public float precision = 0.8F;
	public float flickBack = 0.65F; // share of big turns that overshoot and get pulled back
	// 1.10: the food bar (see Hunger) - runtime state, saved with the bot
	public int food = 20;
	public float saturation = 5F;
	public float exhaustion = 0F;
	/** Spare iron tools already taken out (bits: pickaxe, axe, shovel) - once per kit (1.12). */
	public int spareTools;
	/** Camera targets at this level: yaw p90 (deg/s), direction changes/s, pitch p90 (AimTuner), flicks/min (BotBrain#aim); null = off. */
	public float[] aimTargets;

	// chasing and gathering
	public float followRange = 32F;   // within this distance it fights; beyond it, it hunts
	public boolean targetCreative = false;
	public boolean canMine = true;    // may dig and mine (also needs the mobGriefing game rule)
	public int farmTimeout = 2400;    // ticks of fruitless gathering before it improvises a tracker (0 = never)

	public final List<ItemStack> inventory = new ArrayList<>();
	/** 2.1: this bot's own draw of which techniques it has picked up at its level (see {@link #knows}); saved. */
	public int techSeed = java.util.concurrent.ThreadLocalRandom.current().nextInt();
	/** 1.16: how many of each consumable the kit started with (Supplies: the fewer left, the more it saves them). */
	public final java.util.Map<net.minecraft.world.item.Item, Integer> kitCounts = new java.util.HashMap<>();

	/**
	 * 1.9: techniques are tried a little more readily than the raw chances say (x1.2, at every level), so the bot
	 * shows its moves more often; the level still decides which moves it knows and how cleanly it does them.
	 */
	public static final float TECH_BOOST = 1.2F;

	public static boolean tech(net.minecraft.util.RandomSource r, float chance) {
		return r.nextFloat() < Math.min(1F, chance * TECH_BOOST);
	}

	/**
	 * 2.1: whether this bot knows a technique. Each technique is learned somewhere in a span of levels around
	 * {@code center} instead of at one fixed level: every bot has its own point in that span (from its UUID and the
	 * technique's name, so the answer never changes for that bot), the way real players pick up moves at different
	 * skill levels. Common techniques ({@code common}) spread over a wider span and start lower.
	 * <ul>
	 * <li>common: from center - 300 (none below) to center + 200 (everyone)</li>
	 * <li>other: from center - 180 to center + 140</li>
	 * </ul>
	 */
	public static boolean knows(net.minecraft.world.entity.Entity self, BotSettings s, String tech, int center, boolean common) {
		return knowsAt(s.techSeed, s.power(), tech, center, common);
	}

	/**
	 * 2.2: how often a technique the bot knows comes off cleanly: about 20% right where it starts being learned,
	 * rising to 97% at {@code master} (common techniques: center + 450, others center + 380).
	 */
	public static float execution(BotSettings s, int center, boolean common) {
		int from = Math.max(0, center - (common ? 300 : 180));
		return execution(s, from, Math.min(1000, center + (common ? 450 : 380)));
	}

	/** The same with its own span: 20% at {@code easy}, 97% at {@code master}. */
	public static float execution(BotSettings s, int easy, int master) {
		float x = Math.max(0F, Math.min(1F, (s.power() - easy) / (float) Math.max(1, master - easy)));
		return 0.2F + 0.77F * x;
	}

	static boolean knowsAt(int seed, int level, String tech, int center, boolean common) {
		int from = Math.max(0, center - (common ? 300 : 180)), full = Math.min(1000, center + (common ? 200 : 140));
		if (level >= full) return true;
		if (level < from) return false;
		long h = seed * 0x9E3779B97F4A7C15L ^ tech.hashCode() * 0xC2B2AE3D27D4EB4FL;
		h ^= h >>> 31;
		h *= 0xBF58476D1CE4E5B9L;
		h ^= h >>> 29;
		double u = (h >>> 11) / (double) (1L << 53); // 0..1, this bot's point in the span
		return level >= from + u * (full - from);
	}

	/** Kit id for weapon choice ("custom" for saved kits). */
	public String weaponKit() {
		return kit.startsWith("custom:") ? "custom" : kit;
	}

	public BotSettings() {
		applyLevel(80);
	}

	public static BotSettings forLevel(int level) {
		BotSettings s = new BotSettings();
		s.applyLevel(level);
		return s;
	}

	/** The level's preset for a fighting style (the style's video profile changes the top end). */
	public static BotSettings forLevel(int level, String style) {
		return forLevel(level, style, null, null);
	}

	/** The level's preset for a kit, style and persona (all three shape the values). */
	public static BotSettings forLevel(int level, String style, String kit, String persona) {
		BotSettings s = new BotSettings();
		s.style = style;
		if (kit != null) s.kit = kit;
		s.persona = persona;
		s.applyLevel(level);
		return s;
	}

	/** Plays as an Unstable SMP character from now on (null: none) and re-applies the level. */
	public void setPersona(String id) {
		this.persona = id;
		applyLevel(level);
	}

	/** After the kit (and so the style) changed: the level's preset again, now with this style's profile. */
	public void restyle() {
		applyLevel(level);
	}

	/** "0".."1000" or a word alias; returns -1 when it is neither. */
	public static int parseLevel(String text) {
		if (text == null) return -1;
		String t = text.toLowerCase(Locale.ROOT);
		if (LEVEL_NAMES.containsKey(t)) return LEVEL_NAMES.get(t);
		try {
			int v = Integer.parseInt(t);
			return v >= MIN_LEVEL && v <= MAX_LEVEL ? v : -1;
		} catch (NumberFormatException e) {
			return -1;
		}
	}

	/**
	 * Level curve (1.5, re-divided to 0-400 in 1.9, stretched to 0-1000 in 1.14): t = skill(level) runs from level
	 * 100 (the old 0, between easy and normal) to level 900 (the old 400, the tier-1 players of the 2026 video study)
	 * in steps twice as fine as before; below() and beyond() carry it on down to 0 and up to 1000. Continuous values
	 * scale with t; techniques unlock by tier band; the style's video profile (KitProfile) sets the top end per kit.
	 */
	/** 2.3: the level the bot actually plays at (its shown level + HARDER, at most 1000). */
	public int power() {
		return Math.min(MAX_LEVEL, level + HARDER);
	}

	public void applyLevel(int lv) {
		lv = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, lv));
		this.level = lv;
		lv = power(); // 2.3: plays harder than the level it shows
		float t = skill(lv);
		// 1.9: the top band (now 740-900) gets an extra push toward the tier-1 players of the 2026 video study
		// (yaw p99 ~355 deg/s, ~20 flicks/min, ~3 direction changes/s), which Lv100 fell short of
		float e = elite(lv);
		// 1.9: the low end goes well below the old one (level 0: 2.6 reach, 62% clean clicks, 400 ms reactions,
		// 7.6 degrees of wobble, early swings, few tricks); level 400 is unchanged (now levels 100 and 900)
		this.reach = round2(2.6F + 0.4F * t);
		this.hitChance = round2(0.60F + 0.36F * t + 0.025F * e); // clean clicks; never 100% (1.6): 98.5% at 400
		this.turnSpeed = round2(30F + 50F * t + 15F * e); // max deg/tick: 42 at 0 .. 95 (1900 deg/s) at 400
		// average reaction: 8 ticks (400 ms) at 0, 4 ticks (200 ms) at 320, 2 ticks (100 ms) at 400
		this.reactionTicks = Math.max(2, Math.round(8.5F - 5.5F * t - 1.0F * e));
		this.aimError = round2(0.7F + 7.3F * (1 - t) - 0.35F * e); // some wobble even at 400 (0.35 deg)
		this.swingTiming = round2(0.80F + 0.20F * t);
		this.sprint = true;
		// techniques by tier band (tier-test videos and guides): the basics from 0, jump resets from HT5,
		// attribute swaps from LT4, then dodging, spacing, pearls, hit selecting and blocking off holes
		// (gates are the 0-100 ones x4)
		this.strafe = true;
		this.wTap = true;
		this.useShield = true;
		this.jumpCrits = true;
		// 1.9: unlocked earlier (a level 200 bot fought like a beginner with pearls and wind charges); the pearl,
		// wind charge and cobweb techniques in Mobility unlock at 100-220, all of them by 220
		// (1.9 later: each one 20 levels sooner again, so they show up a little more)
		// (1.14: on the 0-1000 scale, old gate x2 + 100)
		// (2.1: each one learned somewhere in a wide span of levels, a different point for every bot - these are
		// the common techniques, so the span is the wide one)
		this.jumpReset = knowsAt(techSeed, lv, "jump_reset", 160, true);
		this.axeSwap = knowsAt(techSeed, lv, "axe_swap", 200, true);
		this.dodge = knowsAt(techSeed, lv, "dodge", 240, true);
		this.usePearls = knowsAt(techSeed, lv, "pearls", 240, true);
		this.spacing = knowsAt(techSeed, lv, "spacing", 260, true);
		this.hitSelect = knowsAt(techSeed, lv, "hit_select", 340, true);
		this.blockOff = knowsAt(techSeed, lv, "block_off", 420, true);
		this.eatBelow = round2(6F + 8F * t);
		this.actionDelay = Math.max(2, Math.round(7 - 5 * t)); // 2 ticks = 10 actions/s, about the fastest humans click
		this.utility = round2(0.25F + 0.75F * t);
		// mistakes happen at every level, less often the higher it is: 40% clean at 0, 98% at 400
		this.precision = round2(0.4F + 0.58F * frac(lv));
		// 1.14: past the old ends. Under 100 a real first-timer (shorter reach, many missed clicks, half-second
		// reactions, a lot of wobble, slow hands, few tricks, many mistakes); over 900 past the video players
		// (one-tick reactions, 99.5% clean clicks, almost no wobble, faster hands, hardly a mistake)
		float lo = below(lv), hi = beyond(lv);
		this.reach = round2(Math.min(3.0F, reach - 0.2F * lo));
		this.hitChance = round2(Math.min(0.995F, hitChance - 0.14F * lo + 0.01F * hi));
		this.turnSpeed = round2(turnSpeed - 12F * lo + 15F * hi);
		this.reactionTicks = Math.max(1, Math.round(reactionTicks + 3F * lo - 1F * hi));
		this.aimError = round2(Math.max(0.12F, aimError + 4F * lo - 0.22F * hi));
		this.swingTiming = round2(Math.min(1F, swingTiming - 0.08F * lo));
		this.utility = round2(Math.max(0.1F, utility - 0.12F * lo));
		this.precision = round2(Math.min(0.995F, Math.max(0.25F, precision - 0.15F * lo + 0.015F * hi)));
		this.eatBelow = round2(eatBelow + 1F * hi);
		this.actionDelay = Math.max(1, Math.round(actionDelay + 2F * lo - 1F * hi));
		KitProfile.apply(this);
		// 2.8.15: the sword kit goes in and out like the players in the videos (see dive), as deep as the opponent lets it
		boolean dives = "sword".equals(style) || "iron".equals(style);
		this.dive = dives ? 1F : 0F;
		this.diveLead = 4;
		this.diveRisk = 0.4F;
		this.diveWait = 5;
		this.diveAdapt = dives;
		// 2.8.16: every kit its own way (the kits are not fought alike): sword keeps the distance only it can hit from, pots land clean crits
		boolean pots = "diamond_pot".equals(style) || "netherite_pot".equals(style);
		boolean sword = "sword".equals(style); // not iron: never tried there
		this.diveFloor = sword ? 2F : 0F;
		this.retreatMax = sword || pots ? 3F : 0F;
		this.ways = pots ? 2 : 0;
		Persona.apply(this);
	}

	private static float round2(float v) {
		return Math.round(v * 100F) / 100F;
	}

	public void write(ValueOutput out) {
		ValueOutput o = out.child(TAG);
		BotSettings p = forLevel(level, style, kit, persona);
		p.techSeed = techSeed;
		p.applyLevel(level);
		o.putInt("Level", level);
		o.putInt("TechSeed", techSeed);
		if (persona != null) o.putString("Persona", persona);
		o.putInt("LevelScale", MAX_LEVEL); // 1000 since 1.14
		o.putString("Kit", kit);
		o.putString("Style", style);
		if (name != null) o.putString("Name", name);
		if (owner != null) o.putString("Owner", owner.toString());
		if (!BotTargets.DEFAULT.equals(targetMode)) o.putString("Target", targetMode);
		if (!learn) o.putBoolean("Learn", false);
		if (resumeMinGap > 0) o.putInt("ResumeMinGap", resumeMinGap);
		if (!directIntent) o.putBoolean("DirectIntent", false);
		if (dive != p.dive || diveLead != p.diveLead || diveRisk != p.diveRisk || diveWait != p.diveWait || diveAdapt != p.diveAdapt) {
			o.putFloat("Dive", dive);
			o.putInt("DiveLead", diveLead);
			o.putFloat("DiveRisk", diveRisk);
			o.putInt("DiveWait", diveWait);
			o.putBoolean("DiveAdapt", diveAdapt);
		}
		if (diveFloor != p.diveFloor) o.putFloat("DiveFloor", diveFloor);
		if (retreatMax != p.retreatMax) o.putFloat("RetreatMax", retreatMax);
		if (ways != p.ways) o.putInt("Ways", ways);
		o.putBoolean("Enabled", enabled);
		if (reach != p.reach) o.putFloat("Reach", reach);
		if (hitChance != p.hitChance) o.putFloat("HitChance", hitChance);
		if (turnSpeed != p.turnSpeed) o.putFloat("TurnSpeed", turnSpeed);
		if (reactionTicks != p.reactionTicks) o.putInt("ReactionTicks", reactionTicks);
		if (aimError != p.aimError) o.putFloat("AimError", aimError);
		if (swingTiming != p.swingTiming) o.putFloat("SwingTiming", swingTiming);
		if (sprint != p.sprint) o.putBoolean("Sprint", sprint);
		if (strafe != p.strafe) o.putBoolean("Strafe", strafe);
		if (wTap != p.wTap) o.putBoolean("WTap", wTap);
		if (jumpCrits != p.jumpCrits) o.putBoolean("JumpCrits", jumpCrits);
		if (useShield != p.useShield) o.putBoolean("UseShield", useShield);
		if (usePearls != p.usePearls) o.putBoolean("UsePearls", usePearls);
		if (jumpReset != p.jumpReset) o.putBoolean("JumpReset", jumpReset);
		if (spacing != p.spacing) o.putBoolean("Spacing", spacing);
		if (hitSelect != p.hitSelect) o.putBoolean("HitSelect", hitSelect);
		if (axeSwap != p.axeSwap) o.putBoolean("AxeSwap", axeSwap);
		if (dodge != p.dodge) o.putBoolean("Dodge", dodge);
		if (blockOff != p.blockOff) o.putBoolean("BlockOff", blockOff);
		if (eatBelow != p.eatBelow) o.putFloat("EatBelow", eatBelow);
		if (actionDelay != p.actionDelay) o.putInt("ActionDelay", actionDelay);
		if (utility != p.utility) o.putFloat("Utility", utility);
		if (totemTicks != p.totemTicks) o.putInt("TotemTicks", totemTicks);
		if (precision != p.precision) o.putFloat("Precision", precision);
		o.putInt("Food", food);
		o.putFloat("Saturation", saturation);
		o.putFloat("Exhaustion", exhaustion);
		if (spareTools != 0) o.putInt("SpareTools", spareTools);
		if (followRange != p.followRange) o.putFloat("FollowRange", followRange);
		if (targetCreative != p.targetCreative) o.putBoolean("TargetCreative", targetCreative);
		if (canMine != p.canMine) o.putBoolean("CanMine", canMine);
		if (farmTimeout != p.farmTimeout) o.putInt("FarmTimeout", farmTimeout);
		List<ItemStack> items = new ArrayList<>();
		for (ItemStack s : inventory) if (!s.isEmpty()) items.add(s);
		o.store("Inventory", ItemStack.CODEC.listOf(), items);
	}

	/** Returns null when the entity has no PracticeBot data (an ordinary mannequin). */
	public static BotSettings read(ValueInput in) {
		var child = in.child(TAG);
		if (child.isEmpty()) return null;
		ValueInput i = child.get();
		int lv = i.getIntOr("Level", -1);
		int scale = i.getIntOr("LevelScale", 10);
		if (lv > 0 && scale == 10) { // 1.1.x saves used 1-10
			lv = Math.min(20, lv * 2);
			scale = 20;
		}
		if (lv > 0 && scale == 20) lv = fromOldLevel(lv); // 1.2-1.4 saves used 1-20
		else if (lv >= 0 && scale == 100) lv = from100(lv); // 1.5-1.9 (before the re-division) used 0-100
		else if (lv >= 0 && scale == 400) lv = from400(lv); // 1.9-1.13 used 0-400
		if (lv < 0) lv = parseLevel(i.getStringOr("Difficulty", "normal")); // saves from PracticeKit 1.0
		if (lv < 0) lv = 260;
		String kit = i.getStringOr("Kit", "diamond").toLowerCase(Locale.ROOT);
		String persona = i.getStringOr("Persona", "");
		BotSettings s = forLevel(lv, Kits.exists(kit) ? Kits.styleOf(kit) : i.getStringOr("Style", "diamond").toLowerCase(Locale.ROOT),
			kit, persona.isEmpty() ? null : persona);
		if (i.getInt("TechSeed").isPresent()) {
			s.techSeed = i.getIntOr("TechSeed", 0);
			s.applyLevel(lv); // the same techniques as before the save
		}
		s.learn = i.getBooleanOr("Learn", true);
		s.resumeMinGap = Math.max(0, i.getIntOr("ResumeMinGap", i.getBooleanOr("ResumeCheck", false) ? 1 : 0));
		s.directIntent = i.getBooleanOr("DirectIntent", true);
		s.dive = clamp(i.getFloatOr("Dive", s.dive), 0F, 4F);
		s.diveLead = Math.max(0, i.getIntOr("DiveLead", s.diveLead));
		s.diveRisk = clamp(i.getFloatOr("DiveRisk", s.diveRisk), 0F, 1F);
		s.diveWait = Math.max(0, i.getIntOr("DiveWait", s.diveWait));
		s.diveAdapt = i.getBooleanOr("DiveAdapt", s.diveAdapt);
		s.diveFloor = clamp(i.getFloatOr("DiveFloor", s.diveFloor), 0F, 3F);
		s.retreatMax = clamp(i.getFloatOr("RetreatMax", s.retreatMax), 0F, 64F);
		s.ways = Math.max(0, Math.min(5, i.getIntOr("Ways", s.ways)));
		String nm = i.getStringOr("Name", "");
		s.name = nm.isEmpty() ? null : nm;
		try {
			String ow = i.getStringOr("Owner", "");
			s.owner = ow.isEmpty() ? null : java.util.UUID.fromString(ow);
		} catch (IllegalArgumentException e) {
			s.owner = null;
		}
		s.targetMode = i.getStringOr("Target", BotTargets.DEFAULT);
		s.enabled = i.getBooleanOr("Enabled", true);
		s.reach = clamp(i.getFloatOr("Reach", s.reach), 0.5F, 6.0F);
		s.hitChance = clamp(i.getFloatOr("HitChance", s.hitChance), 0F, 1F);
		s.turnSpeed = clamp(i.getFloatOr("TurnSpeed", s.turnSpeed), 1F, 180F);
		s.reactionTicks = Math.max(0, i.getIntOr("ReactionTicks", s.reactionTicks));
		s.aimError = clamp(i.getFloatOr("AimError", s.aimError), 0F, 45F);
		s.swingTiming = clamp(i.getFloatOr("SwingTiming", s.swingTiming), 0.1F, 1.5F);
		s.sprint = i.getBooleanOr("Sprint", s.sprint);
		s.strafe = i.getBooleanOr("Strafe", s.strafe);
		s.wTap = i.getBooleanOr("WTap", s.wTap);
		s.jumpCrits = i.getBooleanOr("JumpCrits", s.jumpCrits);
		s.useShield = i.getBooleanOr("UseShield", s.useShield);
		s.usePearls = i.getBooleanOr("UsePearls", s.usePearls);
		s.jumpReset = i.getBooleanOr("JumpReset", s.jumpReset);
		s.spacing = i.getBooleanOr("Spacing", s.spacing);
		s.hitSelect = i.getBooleanOr("HitSelect", s.hitSelect);
		s.axeSwap = i.getBooleanOr("AxeSwap", s.axeSwap);
		s.dodge = i.getBooleanOr("Dodge", s.dodge);
		s.blockOff = i.getBooleanOr("BlockOff", s.blockOff);
		s.eatBelow = clamp(i.getFloatOr("EatBelow", s.eatBelow), 0F, 1024F);
		s.actionDelay = Math.max(1, i.getIntOr("ActionDelay", s.actionDelay));
		s.utility = clamp(i.getFloatOr("Utility", s.utility), 0F, 1F);
		s.totemTicks = Math.max(1, i.getIntOr("TotemTicks", s.totemTicks));
		s.precision = clamp(i.getFloatOr("Precision", s.precision), 0F, 1F);
		s.food = Math.max(0, Math.min(20, i.getIntOr("Food", s.food)));
		s.saturation = clamp(i.getFloatOr("Saturation", s.saturation), 0F, 20F);
		s.exhaustion = clamp(i.getFloatOr("Exhaustion", s.exhaustion), 0F, 40F);
		s.spareTools = i.getIntOr("SpareTools", 0);
		s.followRange = clamp(i.getFloatOr("FollowRange", s.followRange), 2F, 128F);
		s.targetCreative = i.getBooleanOr("TargetCreative", s.targetCreative);
		s.canMine = i.getBooleanOr("CanMine", s.canMine);
		s.farmTimeout = Math.max(0, i.getIntOr("FarmTimeout", s.farmTimeout));
		i.read("Inventory", ItemStack.CODEC.listOf()).ifPresent(list -> {
			for (ItemStack st : list) if (!st.isEmpty()) s.inventory.add(st.copy());
		});
		int oldApples = i.getIntOr("GoldenApples", 0); // PracticeKit 1.0 kept a plain counter
		if (oldApples > 0 && i.read("Inventory", ItemStack.CODEC.listOf()).isEmpty()) {
			s.inventory.add(new ItemStack(net.minecraft.world.item.Items.GOLDEN_APPLE, Math.min(64, oldApples)));
		}
		return s;
	}

	private static float clamp(float v, float lo, float hi) {
		return Float.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
	}
}
