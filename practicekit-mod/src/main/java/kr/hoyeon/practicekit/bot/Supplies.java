package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Saving consumables (1.16): the fewer of an item are left (against what the kit started with), the fewer uses
 * are allowed for it - a player who has 2 pearls left keeps them for when they matter.
 *
 * <ul>
 * <li>EMERGENCY - void, lava, a long fall: whatever is left.</li>
 * <li>NEEDED - getting away to heal, the pearl out after a totem pop: everything but a small reserve.</li>
 * <li>COMBAT - pearl in, wind jumps, mace launches, rockets, cobwebs: only while a quarter or more is left
 * (or the kit only had a few), never the reserve.</li>
 * <li>CONVENIENCE - out of water, chasing, climbing, getting unstuck: only with half or more left, reserve kept.</li>
 * </ul>
 */
final class Supplies {
	enum Use { EMERGENCY, NEEDED, COMBAT, CONVENIENCE }

	private Supplies() {
	}

	/** How many the bot carries now: backpack, both hands, refill shulker boxes not counted. */
	static int have(Mannequin self, BotSettings s, Item item) {
		int n = BotInventory.count(s.inventory, st -> st.is(item));
		ItemStack main = self.getMainHandItem(), off = self.getOffhandItem();
		if (main.is(item)) n += main.getCount();
		if (off.is(item)) n += off.getCount();
		return n;
	}

	/** What the kit started with (first seen count when the kit came from somewhere else). */
	static int start(Mannequin self, BotSettings s, Item item) {
		int have = have(self, s, item);
		Integer start = s.kitCounts.get(item);
		if (start == null || start < have) {
			s.kitCounts.put(item, have);
			return have;
		}
		return start;
	}

	/** The share still left, 0..1. */
	static float left(Mannequin self, BotSettings s, Item item) {
		int start = start(self, s, item);
		return start <= 0 ? 0F : have(self, s, item) / (float) start;
	}

	/** Kept back for emergencies. */
	static int reserve(Item item, int start) {
		if (item == Items.ENDER_PEARL) return start >= 8 ? 2 : start >= 3 ? 1 : 0;
		if (item == Items.WIND_CHARGE) return Math.min(4, start / 8);
		return 0;
	}

	static boolean spare(Mannequin self, BotSettings s, Item item, Use use) {
		int have = have(self, s, item);
		if (have <= 0) return false;
		if (use == Use.EMERGENCY) return true;
		int start = start(self, s, item);
		int reserve = reserve(item, start);
		if (have <= reserve) return false;
		float left = have / (float) Math.max(1, start);
		return switch (use) {
			case NEEDED -> true;
			// a kit with only a handful (2 pearls) may still use them in the fight
			case COMBAT -> left >= 0.25F || start <= 4;
			case CONVENIENCE -> left >= 0.5F && have > reserve + 1;
			default -> true;
		};
	}

	/** True when that many uses still leave enough (for a use that takes several at once, e.g. 3 wind charges). */
	static boolean spare(Mannequin self, BotSettings s, Item item, Use use, int n) {
		if (have(self, s, item) < n) return false;
		if (use == Use.EMERGENCY) return true;
		int start = start(self, s, item);
		int after = have(self, s, item) - n + 1;
		if (after <= reserve(item, start)) return false;
		float left = after / (float) Math.max(1, start);
		return switch (use) {
			case NEEDED -> true;
			case COMBAT -> left >= 0.25F || start <= 4;
			case CONVENIENCE -> left >= 0.5F;
			default -> true;
		};
	}
}
