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
 * Level (0-400, 1.9: re-divided from 0-100) sets every combat value at once. Values equal to the level's preset are not written,
 * so changing only Level re-applies the preset while keeping any value you set yourself.
 * Made by Claude (Anthropic) for hoyeon-lyu.
 */
public final class BotSettings {
	public static final String TAG = "PracticeBot";
	public static final int MIN_LEVEL = 0, MAX_LEVEL = 400;
	/**
	 * Word aliases. 0 sits between easy and normal, 400 is the strongest players of the 1.9 video study. The ten
	 * tier names map to ten bands of 40 (LT5 0-39 ... LT1 320-359, HT1 360-400), the way tier lists rank players.
	 */
	public static final Map<String, Integer> LEVEL_NAMES = Map.ofEntries(
		Map.entry("beginner", 0), Map.entry("easy", 0), Map.entry("normal", 80), Map.entry("hard", 200),
		Map.entry("veryhard", 320), Map.entry("expert", 320), Map.entry("max", 400),
		Map.entry("lt5", 0), Map.entry("ht5", 40), Map.entry("lt4", 80), Map.entry("ht4", 120), Map.entry("lt3", 160),
		Map.entry("ht3", 200), Map.entry("lt2", 240), Map.entry("ht2", 280), Map.entry("lt1", 320), Map.entry("ht1", 380));

	/** 0 below level 320, rising to 1 at level 400: the extra edge of the top band (1.9). */
	public static float elite(int lv) {
		return Math.max(0F, Math.min(1F, (lv - 320) / 80F));
	}

	/**
	 * Skill fraction for a level: 0.05 at level 0, 1.0 at level 400. (1.9: was 0.25 at 0 - the bottom is much easier
	 * now, so level 0 and level 400 are far apart: a real beginner against the players of the video study.)
	 */
	public static float skill(int lv) {
		return 0.05F + 0.95F * Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, lv)) / (float) MAX_LEVEL;
	}

	/** Level as a 0..1 fraction of the scale. */
	public static float frac(int lv) {
		return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, lv)) / (float) MAX_LEVEL;
	}

	/** A level saved on the 1-20 scale (1.2-1.4) mapped to the same skill on 0-400. */
	public static int fromOldLevel(int old) {
		float t = (Math.max(1, Math.min(20, old)) - 1) / 19F;
		return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, Math.round((t - 0.05F) / 0.95F * MAX_LEVEL)));
	}

	/** A level saved on the 0-100 scale (1.5 - 1.9 before the re-division) mapped to the same skill on 0-400. */
	public static int from100(int old) {
		return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, old * 4));
	}

	public int level = 40;
	public String kit = "diamond";
	/** Fighting style (which tactic runs): the kit id, or inferred from the items for a saved "custom:" kit. */
	public String style = "diamond";
	/** Unstable SMP character this bot plays as (Persona id), or null. */
	public String persona;
	/** Learn which stance works against the player (see Learner). */
	public boolean learn = true;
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

	/**
	 * 1.9: techniques are tried a little more readily than the raw chances say (x1.2, at every level), so the bot
	 * shows its moves more often; the level still decides which moves it knows and how cleanly it does them.
	 */
	public static final float TECH_BOOST = 1.2F;

	public static boolean tech(net.minecraft.util.RandomSource r, float chance) {
		return r.nextFloat() < Math.min(1F, chance * TECH_BOOST);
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

	/** "0".."400" or a word alias; returns -1 when it is neither. */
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
	 * Level curve (1.5, re-divided to 0-400 in 1.9): t = skill(level), 0.25 at level 0 (between easy and normal)
	 * to 1.0 at level 400 (the tier-1 players of the 2026 video study). Continuous values scale with t;
	 * techniques unlock by tier band; the style's video profile (KitProfile) sets the top end per kit.
	 */
	public void applyLevel(int lv) {
		lv = Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, lv));
		this.level = lv;
		float t = skill(lv);
		// 1.9: the top band (320-400) gets an extra push toward the tier-1 players of the 2026 video study
		// (yaw p99 ~355 deg/s, ~20 flicks/min, ~3 direction changes/s), which Lv100 fell short of
		float e = elite(lv);
		// 1.9: the low end goes well below the old one (level 0: 2.6 reach, 62% clean clicks, 400 ms reactions,
		// 7.6 degrees of wobble, early swings, few tricks); level 400 is unchanged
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
		this.jumpReset = lv >= 30;
		this.axeSwap = lv >= 50;
		this.dodge = lv >= 70;
		this.usePearls = lv >= 70;
		this.spacing = lv >= 80;
		this.hitSelect = lv >= 120;
		this.blockOff = lv >= 160;
		this.eatBelow = round2(6F + 8F * t);
		this.actionDelay = Math.max(2, Math.round(7 - 5 * t)); // 2 ticks = 10 actions/s, about the fastest humans click
		this.utility = round2(0.25F + 0.75F * t);
		// mistakes happen at every level, less often the higher it is: 40% clean at 0, 98% at 400
		this.precision = round2(0.4F + 0.58F * frac(lv));
		KitProfile.apply(this);
		Persona.apply(this);
	}

	private static float round2(float v) {
		return Math.round(v * 100F) / 100F;
	}

	public void write(ValueOutput out) {
		ValueOutput o = out.child(TAG);
		BotSettings p = forLevel(level, style, kit, persona);
		o.putInt("Level", level);
		if (persona != null) o.putString("Persona", persona);
		o.putInt("LevelScale", MAX_LEVEL);
		o.putString("Kit", kit);
		o.putString("Style", style);
		if (!learn) o.putBoolean("Learn", false);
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
		if (lv < 0) lv = parseLevel(i.getStringOr("Difficulty", "normal")); // saves from PracticeKit 1.0
		if (lv < 0) lv = 80;
		String kit = i.getStringOr("Kit", "diamond").toLowerCase(Locale.ROOT);
		String persona = i.getStringOr("Persona", "");
		BotSettings s = forLevel(lv, Kits.exists(kit) ? Kits.styleOf(kit) : i.getStringOr("Style", "diamond").toLowerCase(Locale.ROOT),
			kit, persona.isEmpty() ? null : persona);
		s.learn = i.getBooleanOr("Learn", true);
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
