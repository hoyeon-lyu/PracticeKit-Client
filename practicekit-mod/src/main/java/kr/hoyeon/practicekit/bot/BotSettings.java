package kr.hoyeon.practicekit.bot;

import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import java.util.Locale;

/**
 * Every tunable property of a practice bot. Stored on the mannequin under the "PracticeBot" compound,
 * so it can be read and changed with /data, e.g.
 *   /data merge entity @n[type=mannequin] {PracticeBot:{Difficulty:"hard"}}
 *   /data modify entity @n[type=mannequin] PracticeBot.Reach set value 3.0f
 * Values that equal the current difficulty preset are not written, so changing only Difficulty
 * re-applies that preset while keeping any value you set yourself.
 */
public final class BotSettings {
	public static final String TAG = "PracticeBot";

	public String difficulty = "normal";
	public float reach;            // attack distance in blocks (vanilla player: 3.0)
	public float hitChance;        // 0..1, chance that a ready swing is aimed well enough to land
	public float turnSpeed;        // max degrees the bot can turn per tick
	public int reactionTicks;      // delay before it starts fighting a newly found target
	public boolean sprint;         // sprint toward the target
	public boolean strafe;         // circle-strafe while in range
	public boolean wTap;           // release sprint after each hit to deal sprint knockback again
	public boolean jumpCrits;      // jump to land critical hits
	public boolean useShield;      // raise an off-hand shield between swings
	public float eatBelow;         // eat a golden apple when health is at or below this (0 = never)
	public int goldenApples;       // golden apples left
	public float followRange;      // how far it looks for a player
	public boolean targetCreative; // also chase creative-mode players
	public boolean enabled = true; // set to false to freeze the bot's AI

	public BotSettings() {
		applyPreset("normal");
	}

	public static BotSettings preset(String difficulty) {
		BotSettings s = new BotSettings();
		s.applyPreset(difficulty);
		return s;
	}

	public void applyPreset(String name) {
		String d = name == null ? "normal" : name.toLowerCase(Locale.ROOT);
		switch (d) {
			case "easy" -> set(2.6F, 0.55F, 8F, 10, false, false, false, false, false, 0F, 2);
			case "hard" -> set(3.0F, 0.95F, 40F, 2, true, true, true, true, true, 10F, 6);
			case "expert" -> set(3.0F, 1.0F, 70F, 0, true, true, true, true, true, 12F, 8);
			default -> { d = "normal"; set(2.9F, 0.8F, 18F, 5, true, true, true, false, true, 8F, 4); }
		}
		this.difficulty = d;
		this.followRange = 32F;
		this.targetCreative = false;
	}

	private void set(float reach, float hit, float turn, int react, boolean sprint, boolean strafe, boolean wTap,
					 boolean crits, boolean shield, float eat, int apples) {
		this.reach = reach;
		this.hitChance = hit;
		this.turnSpeed = turn;
		this.reactionTicks = react;
		this.sprint = sprint;
		this.strafe = strafe;
		this.wTap = wTap;
		this.jumpCrits = crits;
		this.useShield = shield;
		this.eatBelow = eat;
		this.goldenApples = apples;
	}

	public void write(ValueOutput out) {
		ValueOutput o = out.child(TAG);
		BotSettings p = preset(difficulty);
		o.putString("Difficulty", difficulty);
		o.putBoolean("Enabled", enabled);
		o.putInt("GoldenApples", goldenApples);
		if (reach != p.reach) o.putFloat("Reach", reach);
		if (hitChance != p.hitChance) o.putFloat("HitChance", hitChance);
		if (turnSpeed != p.turnSpeed) o.putFloat("TurnSpeed", turnSpeed);
		if (reactionTicks != p.reactionTicks) o.putInt("ReactionTicks", reactionTicks);
		if (sprint != p.sprint) o.putBoolean("Sprint", sprint);
		if (strafe != p.strafe) o.putBoolean("Strafe", strafe);
		if (wTap != p.wTap) o.putBoolean("WTap", wTap);
		if (jumpCrits != p.jumpCrits) o.putBoolean("JumpCrits", jumpCrits);
		if (useShield != p.useShield) o.putBoolean("UseShield", useShield);
		if (eatBelow != p.eatBelow) o.putFloat("EatBelow", eatBelow);
		if (followRange != p.followRange) o.putFloat("FollowRange", followRange);
		if (targetCreative != p.targetCreative) o.putBoolean("TargetCreative", targetCreative);
	}

	/** Returns null when the entity has no PracticeBot data (an ordinary mannequin). */
	public static BotSettings read(ValueInput in) {
		var child = in.child(TAG);
		if (child.isEmpty()) return null;
		ValueInput i = child.get();
		BotSettings s = preset(i.getStringOr("Difficulty", "normal"));
		s.enabled = i.getBooleanOr("Enabled", true);
		s.goldenApples = Math.max(0, i.getIntOr("GoldenApples", s.goldenApples));
		s.reach = clamp(i.getFloatOr("Reach", s.reach), 0.5F, 6.0F);
		s.hitChance = clamp(i.getFloatOr("HitChance", s.hitChance), 0F, 1F);
		s.turnSpeed = clamp(i.getFloatOr("TurnSpeed", s.turnSpeed), 1F, 180F);
		s.reactionTicks = Math.max(0, i.getIntOr("ReactionTicks", s.reactionTicks));
		s.sprint = i.getBooleanOr("Sprint", s.sprint);
		s.strafe = i.getBooleanOr("Strafe", s.strafe);
		s.wTap = i.getBooleanOr("WTap", s.wTap);
		s.jumpCrits = i.getBooleanOr("JumpCrits", s.jumpCrits);
		s.useShield = i.getBooleanOr("UseShield", s.useShield);
		s.eatBelow = clamp(i.getFloatOr("EatBelow", s.eatBelow), 0F, 1024F);
		s.followRange = clamp(i.getFloatOr("FollowRange", s.followRange), 1F, 128F);
		s.targetCreative = i.getBooleanOr("TargetCreative", s.targetCreative);
		return s;
	}

	private static float clamp(float v, float lo, float hi) {
		return Float.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
	}
}
