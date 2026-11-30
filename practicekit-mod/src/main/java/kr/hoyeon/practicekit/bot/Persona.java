package kr.hoyeon.practicekit.bot;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The four protagonists of the Unstable SMP (Unstable Universe): ParrotX2, Wemmbu, SpokeIsHere and FlameFrags.
 * "/practicebot spawn ... as <Name>" and "/battlefield new <type> bot as <Name> ..." make the bot play as one of
 * them: their skin (bundled, fetched from Mojang on 2026-11-30), their name, a default kit when none is given,
 * and fighting habits taken from how the series and its fan wikis describe them:
 *  - ParrotX2: the king with "incredible aim" who is "considered one of the weaker members" -> very accurate
 *    aim, fewer advanced techniques;
 *  - Wemmbu: "one of the strongest", the mace fighter of the series (elytra macing was popularized by him,
 *    per the mace guides of the 1.9 study) -> elytra mace by default, reckless: no spacing, heals late;
 *  - SpokeIsHere: "considered weak in PvP, relies on his exploits" -> every trick in the kit at full rate,
 *    plainer melee;
 *  - FlameFrags: the "Immortal Demon", a combat master -> faster reactions and totems, every melee technique on.
 * 1.14: each character also has its own level, read from the same descriptions, on the 0-1000 scale - used when the
 * command gives none, so "as Wemmbu" fights like Wemmbu would:
 *  - FlameFrags 930: the "Immortal Demon", the combat master - past the video players (900);
 *  - Wemmbu 860: "one of the strongest", HT1 - the top tier band;
 *  - ParrotX2 620: "incredible aim" but "one of the weaker members" - a mid-tier fighter (LT2-HT2) with top aim;
 *  - SpokeIsHere 460: "weak in PvP, relies on his exploits" - a low-mid tier fighter (HT3-) carried by tricks.
 * A level given in the command still wins (a level 300 Wemmbu is a level 300 bot); the persona then only shapes
 * how that level plays. The camera of Wemmbu and FlameFrags follows the persona fights of the 1.9 study.
 */
public final class Persona {
	public record P(String id, String name, String kit, String note, int level) {
	}

	private static final Map<String, P> BY_ID = new LinkedHashMap<>();
	private static final Map<String, String> ALIASES = new LinkedHashMap<>();

	static {
		add(new P("parrotx2", "ParrotX2", "netherite", "aim", 620), "parrot");
		add(new P("wemmbu", "Wemmbu", "elytra_mace", "mace", 860), "wemmbu");
		add(new P("spokeishere", "SpokeIsHere", "netherite", "exploits", 460), "spoke");
		add(new P("flamefrags", "FlameFrags", "netherite", "combat", 930), "flame");
	}

	private static void add(P p, String alias) {
		BY_ID.put(p.id(), p);
		ALIASES.put(alias, p.id());
	}

	private Persona() {
	}

	/** Display names for suggestions. */
	public static List<String> names() {
		List<String> out = new ArrayList<>();
		for (P p : BY_ID.values()) out.add(p.name());
		return out;
	}

	/** By name or alias, any case ("Wemmbu", "spoke", "ParrotX2"); null when unknown. */
	public static P find(String name) {
		if (name == null) return null;
		String k = name.toLowerCase(Locale.ROOT);
		P p = BY_ID.get(k);
		if (p != null) return p;
		String id = ALIASES.get(k);
		return id != null ? BY_ID.get(id) : null;
	}

	/** Called at the end of BotSettings#applyLevel (after KitProfile): the persona's habits on top of the level. */
	static void apply(BotSettings s) {
		P p = find(s.persona);
		if (p == null) return;
		switch (p.id()) {
			case "parrotx2" -> {
				// sharp aim: less wobble, cleaner clicks; weaker fighter: no hit selecting or blocking off
				s.aimError = round2(s.aimError * 0.4F);
				s.hitChance = Math.min(0.995F, round2(s.hitChance + 0.03F));
				s.hitSelect = false;
				s.blockOff = false;
				s.utility = round2(s.utility * 0.85F);
			}
			case "wemmbu" -> {
				// reckless: presses in instead of spacing, heals late, uses everything the kit has
				s.spacing = false;
				s.eatBelow = Math.max(4F, round2(s.eatBelow - 3F));
				s.utility = 1F;
				s.usePearls = true;
				if (s.aimTargets != null) s.aimTargets = camera(s, PERSONA_CAMERA_WEMMBU);
			}
			case "spokeishere" -> {
				// exploits over swordplay: every trick at full rate, plainer clicks and slower reactions
				s.utility = 1F;
				s.usePearls = true;
				s.dodge = true;
				s.blockOff = true;
				s.hitChance = Math.max(0.5F, round2(s.hitChance - 0.05F));
				s.reactionTicks = s.reactionTicks + 1;
			}
			case "flamefrags" -> {
				// combat master: faster reactions and totems, every melee technique on
				s.reactionTicks = Math.max(1, s.reactionTicks - 1);
				s.totemTicks = Math.max(1, s.totemTicks - 2);
				s.jumpReset = s.spacing = s.hitSelect = s.axeSwap = s.dodge = s.blockOff = true;
				s.utility = 1F;
				if (s.aimTargets != null) s.aimTargets = camera(s, PERSONA_CAMERA_FLAME);
			}
			default -> {
			}
		}
	}

	/**
	 * Camera of the persona fights in the 1.9 study (yaw p90 deg/s, direction changes/s, pitch p90 deg/s at
	 * 20 Hz, flicks per minute): Wemmbu vs Eggchan (8q3gc9r_M3w) and FlameFrags vs ClownPierce / Theobald (zvJ9Dr3Yp_k,
	 * 4Oh5aNXkJ40). They replace the kit's camera targets, scaled by level like KitProfile's.
	 */
	static final float[] PERSONA_CAMERA_WEMMBU = PersonaCamera.WEMMBU;
	static final float[] PERSONA_CAMERA_FLAME = PersonaCamera.FLAME;

	private static float[] camera(BotSettings s, float[] v) {
		float m = KitProfile.cameraScale(s.level);
		return new float[]{v[0] * m, v[1] * m, v[2] * m, v[3] * m};
	}

	private static float round2(float v) {
		return Math.round(v * 100F) / 100F;
	}
}
