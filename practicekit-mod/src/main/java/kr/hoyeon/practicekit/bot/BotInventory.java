package kr.hoyeon.practicekit.bot;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.function.Predicate;

/**
 * The bot's backpack: a plain list of stacks kept in PracticeBot.Inventory (editable with /data).
 * Hands and armor stay in the mannequin's own equipment slots; these helpers move items between them.
 */
public final class BotInventory {
	public static final int CAPACITY = 54;

	private BotInventory() {
	}

	public static int count(List<ItemStack> inv, Predicate<ItemStack> match) {
		int n = 0;
		for (ItemStack s : inv) if (!s.isEmpty() && match.test(s)) n += s.getCount();
		return n;
	}

	public static int count(List<ItemStack> inv, Item item) {
		return count(inv, s -> s.is(item));
	}

	public static boolean has(List<ItemStack> inv, Item item) {
		return count(inv, item) > 0;
	}

	/** Removes up to n items and returns how many were removed. */
	public static int remove(List<ItemStack> inv, Predicate<ItemStack> match, int n) {
		int left = n;
		for (int i = 0; i < inv.size() && left > 0; i++) {
			ItemStack s = inv.get(i);
			if (s.isEmpty() || !match.test(s)) continue;
			int take = Math.min(left, s.getCount());
			s.shrink(take);
			left -= take;
		}
		inv.removeIf(ItemStack::isEmpty);
		return n - left;
	}

	public static int remove(List<ItemStack> inv, Item item, int n) {
		return remove(inv, s -> s.is(item), n);
	}

	/** Takes one matching item out as its own stack (keeps its components, e.g. potion contents). */
	public static ItemStack takeOne(List<ItemStack> inv, Predicate<ItemStack> match) {
		for (int i = 0; i < inv.size(); i++) {
			ItemStack s = inv.get(i);
			if (!s.isEmpty() && match.test(s)) {
				ItemStack one = s.split(1);
				if (s.isEmpty()) inv.remove(i);
				return one;
			}
		}
		return ItemStack.EMPTY;
	}

	/** Merges into existing stacks first; drops what does not fit. */
	public static void add(List<ItemStack> inv, ItemStack stack) {
		if (stack.isEmpty()) return;
		ItemStack rest = stack.copy();
		for (ItemStack s : inv) {
			if (rest.isEmpty()) return;
			if (ItemStack.isSameItemSameComponents(s, rest) && s.getCount() < s.getMaxStackSize()) {
				int move = Math.min(rest.getCount(), s.getMaxStackSize() - s.getCount());
				s.grow(move);
				rest.shrink(move);
			}
		}
		while (!rest.isEmpty() && inv.size() < CAPACITY) {
			inv.add(rest.split(Math.min(rest.getCount(), rest.getMaxStackSize())));
		}
	}

	/**
	 * Puts a matching item into the given hand slot, moving whatever was there into the backpack.
	 * Returns true if the hand now holds a matching item.
	 */
	public static boolean hold(LivingEntity bot, List<ItemStack> inv, EquipmentSlot hand, Predicate<ItemStack> match) {
		ItemStack current = bot.getItemBySlot(hand);
		if (!current.isEmpty() && match.test(current)) return true;
		for (int i = 0; i < inv.size(); i++) {
			ItemStack s = inv.get(i);
			if (s.isEmpty() || !match.test(s)) continue;
			ItemStack picked = s.copy();
			inv.remove(i);
			bot.setItemSlot(hand, picked);
			if (!current.isEmpty()) add(inv, current);
			return true;
		}
		return false;
	}

	public static boolean holds(LivingEntity bot, EquipmentSlot hand, Item item) {
		return bot.getItemBySlot(hand).is(item);
	}

	/** Arrows a bow or crossbow can shoot: plain, tipped and spectral. */
	public static boolean isArrow(ItemStack st) {
		return st.is(net.minecraft.tags.ItemTags.ARROWS);
	}

	public static boolean hasArrows(List<ItemStack> inv) {
		return count(inv, BotInventory::isArrow) > 0;
	}

	/** A shulker box with something in it (MCPVP refill boxes: potions, TNT carts). */
	public static boolean isFullShulker(ItemStack st) {
		return st.getItem() instanceof net.minecraft.world.item.BlockItem bi
			&& bi.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock
			&& st.getOrDefault(net.minecraft.core.component.DataComponents.CONTAINER,
			//#if MC >= 26.1
			net.minecraft.world.item.component.ItemContainerContents.EMPTY).nonEmptyItemCopyStream().findAny().isPresent();
			//#else
			//$$ net.minecraft.world.item.component.ItemContainerContents.EMPTY).nonEmptyStream().map(ItemStack::copy).findAny().isPresent();
			//#endif
	}

	/**
	 * Empties one refill shulker box into the backpack once everything in it fits (the way a player opens the box
	 * when the inventory has room again). The emptied box is put away. True when a box was opened.
	 */
	public static boolean unpackShulker(List<ItemStack> inv) {
		for (int i = 0; i < inv.size(); i++) {
			ItemStack box = inv.get(i);
			if (!isFullShulker(box)) continue;
			//#if MC >= 26.1
			List<ItemStack> contents = box.get(net.minecraft.core.component.DataComponents.CONTAINER).nonEmptyItemCopyStream().toList();
			//#else
			//$$ List<ItemStack> contents = box.get(net.minecraft.core.component.DataComponents.CONTAINER).nonEmptyStream().map(ItemStack::copy).toList();
			//#endif
			// try it on a copy first: nothing may be dropped
			List<ItemStack> trial = new java.util.ArrayList<>();
			for (int j = 0; j < inv.size(); j++) if (j != i) trial.add(inv.get(j).copy());
			int before = 0;
			for (ItemStack c : contents) before += c.getCount();
			for (ItemStack c : trial) before += c.getCount();
			for (ItemStack c : contents) add(trial, c);
			int after = 0;
			for (ItemStack c : trial) after += c.getCount();
			if (after != before) continue;
			inv.clear();
			inv.addAll(trial);
			return true;
		}
		return false;
	}
}
