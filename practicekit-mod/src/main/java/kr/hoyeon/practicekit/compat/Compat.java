package kr.hoyeon.practicekit.compat;

//#if MC >= 26.3
//$$ import net.minecraft.core.component.DataComponents;
//#endif
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
//#if MC >= 26.3
//$$ import net.minecraft.world.item.component.SwingAnimation;
//#endif

/**
 * The few game calls that differ between Minecraft versions. Other version differences are //#if MC blocks in the
 * files that need them (tools/mcver/preprocess.py picks the live branch for each build; the source in git is the 26.2
 * form). 26.3 takes the swing animation from the held item's attack_animation component and renamed the entity
 * velocity-sync flag to needsSync.
 */
public final class Compat {
	/**
	 * Minecraft 26.3 and later: teleporting with an ender pearl resets the thrower's momentum (26.2 and before kept it).
	 * The bot's emulated pearl catches follow the same rule, so they land the way a player's would on this version.
	 */
	public static final boolean PEARL_RESETS_MOMENTUM =
		//#if MC >= 26.3
		//$$ true;
		//#else
		false;
		//#endif

	private Compat() {
	}

	/** Arm swing animation, sent to watching players. */
	public static void swing(LivingEntity e, InteractionHand hand) {
		//#if MC >= 26.3
		//$$ e.swing(hand, e.getItemInHand(hand).getOrDefault(DataComponents.ATTACK_ANIMATION, SwingAnimation.DEFAULT), false);
		//#else
		e.swing(hand);
		//#endif
	}

	/** Makes the server send this entity's new velocity to clients right away (after knockback we apply). */
	public static void markVelocityChanged(Entity e) {
		//#if MC >= 26.3
		//$$ e.needsSync = true;
		//#else
		e.hurtMarked = true;
		//#endif
	}

	/** A chorus-fruit style teleport to (about) this spot; false when there is nowhere safe to stand. */
	public static boolean randomTeleport(LivingEntity e, double x, double y, double z) {
		//#if MC >= 26.3
		//$$ return e.randomTeleport(x, y, z, true, net.minecraft.tags.BlockTags.CONSUMABLE_DOES_NOT_TELEPORT_TO);
		//#else
		return e.randomTeleport(x, y, z, true);
		//#endif
	}

	/** Mth.clamp (gone in 26.4): below min gives min, above max gives max; never throws when min > max. */
	public static float clamp(float v, float min, float max) {
		return v < min ? min : Math.min(v, max);
	}

	public static double clamp(double v, double min, double max) {
		return v < min ? min : Math.min(v, max);
	}

	public static int clamp(int v, int min, int max) {
		return Math.min(Math.max(v, min), max);
	}

	/**
	 * Command suggestions from a list of words, as SharedSuggestionProvider.suggest did (gone in 26.4): offers each word
	 * in which what was typed so far starts the word or a part after '_' or '.', ignoring case.
	 */
	public static CompletableFuture<Suggestions> suggest(Iterable<String> words, SuggestionsBuilder b) {
		String typed = b.getRemaining().toLowerCase(Locale.ROOT);
		for (String w : words) if (matchesPart(typed, w.toLowerCase(Locale.ROOT))) b.suggest(w);
		return b.buildFuture();
	}

	/** SharedSuggestionProvider.matchesSubStr: the typed text at the start or right after a '.', '_' or '/'. */
	private static boolean matchesPart(String typed, String word) {
		for (int i = 0; !word.startsWith(typed, i); ) {
			int next = -1;
			for (int j = i; j < word.length(); j++) {
				char c = word.charAt(j);
				if (c == '.' || c == '_' || c == '/') {
					next = j;
					break;
				}
			}
			if (next < 0) return false;
			i = next + 1;
		}
		return true;
	}

	public static CompletableFuture<Suggestions> suggest(String[] words, SuggestionsBuilder b) {
		return suggest(Arrays.asList(words), b);
	}

	/** Names of the players on the server (CommandSourceStack.getOnlinePlayerNames is gone in 26.4). */
	public static Collection<String> onlinePlayerNames(CommandSourceStack src) {
		return Arrays.asList(src.getServer().getPlayerList().getPlayerNamesArray());
	}
}
