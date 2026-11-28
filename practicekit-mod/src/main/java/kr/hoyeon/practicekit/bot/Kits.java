package kr.hoyeon.practicekit.bot;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loadouts for /practicebot spawn ... <kit>. Each kit equips armor and hands and fills the bot's backpack.
 * Every kit also carries an iron pickaxe so the bot can mine when it has to hunt a far-away player.
 */
public final class Kits {
	/** kit id -> Korean description shown in /practicebot kits */
	public static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();

	static {
		DESCRIPTIONS.put("none", "맨손");
		DESCRIPTIONS.put("iron", "철 갑옷 + 철 검 + 방패");
		DESCRIPTIONS.put("diamond", "다이아 갑옷 + 다이아 검 + 방패");
		DESCRIPTIONS.put("netherite", "네더라이트 갑옷 + 네더라이트 검 + 방패");
		DESCRIPTIONS.put("sword", "온소(온리 소드): 다이아 갑옷 + 다이아 검만");
		DESCRIPTIONS.put("axe", "도끼 + 방패 (방패 깨기)");
		DESCRIPTIONS.put("uhc", "UHC: 검·도끼·활·용암·물·거미줄·황금사과");
		DESCRIPTIONS.put("diamond_pot", "다이아팟: 치유 투척 포션·신속·엔더 진주");
		DESCRIPTIONS.put("netherite_pot", "네더라이트팟: 치유·신속·힘 투척 포션·엔더 진주");
		DESCRIPTIONS.put("mace", "메이스: 돌풍구 점프 + 메이스 내려찍기");
		DESCRIPTIONS.put("spear_mace", "스피어-메이스: 창 돌진·찌르기 + 메이스 콤보");
		DESCRIPTIONS.put("crystal", "크리스탈: 흑요석 + 엔드 크리스탈 + 정박기(리스폰 앵커) + 불사의 토템");
		DESCRIPTIONS.put("tnt_cart", "TNT 카트: 레일 + TNT 광산 수레 + 화염 활");
	}

	private Kits() {
	}

	public static boolean exists(String kit) {
		return DESCRIPTIONS.containsKey(kit);
	}

	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit) {
		s.kit = kit;
		s.inventory.clear();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR || slot.getType() == EquipmentSlot.Type.HAND) {
				bot.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		E e = new E(level);
		List<ItemStack> inv = s.inventory;
		switch (kit) {
			case "iron" -> {
				armor(bot, Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS, e, 0, null);
				hands(bot, new ItemStack(Items.IRON_SWORD), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.IRON_AXE));
				add(inv, Items.GOLDEN_APPLE, 4);
			}
			case "diamond" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 0, null);
				hands(bot, new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.DIAMOND_AXE));
				add(inv, Items.GOLDEN_APPLE, 6);
			}
			case "netherite" -> {
				armor(bot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, e, 0, null);
				hands(bot, new ItemStack(Items.NETHERITE_SWORD), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.NETHERITE_AXE));
				add(inv, Items.GOLDEN_APPLE, 8);
			}
			case "sword" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 2, null);
				hands(bot, e.ench(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), ItemStack.EMPTY);
			}
			case "axe" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 2, null);
				hands(bot, e.ench(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 2), new ItemStack(Items.SHIELD));
				inv.add(e.ench(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 2));
				add(inv, Items.GOLDEN_APPLE, 6);
			}
			case "uhc" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 2, null);
				hands(bot, e.ench(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 2), new ItemStack(Items.SHIELD));
				inv.add(e.ench(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 1));
				inv.add(e.ench(Items.BOW, Enchantments.POWER, 2));
				add(inv, Items.ARROW, 32);
				add(inv, Items.GOLDEN_APPLE, 6);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 2);
				add(inv, Items.COBWEB, 8);
				add(inv, Items.COBBLESTONE, 64);
			}
			case "diamond_pot" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 3, null);
				hands(bot, e.ench(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), ItemStack.EMPTY);
				for (int i = 0; i < 24; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
				for (int i = 0; i < 2; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
				add(inv, Items.ENDER_PEARL, 16);
			}
			case "netherite_pot" -> {
				armor(bot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, e, 4, null);
				hands(bot, e.ench(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5), ItemStack.EMPTY);
				for (int i = 0; i < 24; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING));
				for (int i = 0; i < 3; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS));
				for (int i = 0; i < 3; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_STRENGTH));
				add(inv, Items.ENDER_PEARL, 16);
			}
			case "mace" -> {
				armor(bot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, e, 4, Enchantments.FEATHER_FALLING);
				hands(bot, e.ench(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5), new ItemStack(Items.SHIELD));
				ItemStack mace = e.ench(Items.MACE, Enchantments.DENSITY, 5);
				e.add(mace, Enchantments.WIND_BURST, 1);
				inv.add(mace);
				inv.add(e.ench(Items.MACE, Enchantments.BREACH, 4));
				inv.add(e.ench(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5));
				add(inv, Items.WIND_CHARGE, 64);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.ENDER_PEARL, 8);
			}
			case "spear_mace" -> {
				armor(bot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, e, 4, Enchantments.FEATHER_FALLING);
				ItemStack spear = e.ench(Items.NETHERITE_SPEAR, Enchantments.SHARPNESS, 5);
				e.add(spear, Enchantments.LUNGE, 3);
				hands(bot, spear, new ItemStack(Items.SHIELD));
				ItemStack mace = e.ench(Items.MACE, Enchantments.DENSITY, 5);
				e.add(mace, Enchantments.WIND_BURST, 1);
				inv.add(mace);
				inv.add(e.ench(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5));
				add(inv, Items.WIND_CHARGE, 64);
				add(inv, Items.GOLDEN_APPLE, 8);
			}
			case "crystal" -> {
				armor(bot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS, e, 4, null);
				ItemStack legs = bot.getItemBySlot(EquipmentSlot.LEGS);
				legs.remove(net.minecraft.core.component.DataComponents.ENCHANTMENTS);
				e.add(legs, Enchantments.BLAST_PROTECTION, 4);
				hands(bot, e.ench(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5), new ItemStack(Items.TOTEM_OF_UNDYING));
				add(inv, Items.OBSIDIAN, 64);
				add(inv, Items.END_CRYSTAL, 64);
				add(inv, Items.END_CRYSTAL, 64);
				add(inv, Items.TOTEM_OF_UNDYING, 8);
				add(inv, Items.RESPAWN_ANCHOR, 32);
				add(inv, Items.GLOWSTONE, 64);
				add(inv, Items.GOLDEN_APPLE, 16);
				add(inv, Items.ENDER_PEARL, 16);
			}
			case "tnt_cart" -> {
				armor(bot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, e, 0, Enchantments.BLAST_PROTECTION);
				hands(bot, e.ench(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), ItemStack.EMPTY);
				ItemStack bow = e.ench(Items.BOW, Enchantments.FLAME, 1);
				e.add(bow, Enchantments.POWER, 3);
				inv.add(bow);
				add(inv, Items.ARROW, 64);
				add(inv, Items.RAIL, 64);
				for (int i = 0; i < 16; i++) add(inv, Items.TNT_MINECART, 1);
				add(inv, Items.GOLDEN_APPLE, 8);
			}
			default -> {
				// "none": bare hands
			}
		}
		inv.add(e.ench(Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 2));
	}

	/** Prefer the kit's main melee weapon when deciding what to hold in a fistfight. */
	public static boolean isPrimaryWeapon(String kit, ItemStack s) {
		return switch (kit) {
			case "axe" -> s.is(Items.DIAMOND_AXE);
			case "spear_mace" -> s.is(Items.NETHERITE_SPEAR);
			case "none" -> false;
			default -> s.is(net.minecraft.tags.ItemTags.SWORDS);
		};
	}

	/** True when the stack carries the given enchantment (any level). */
	public static boolean hasEnch(ItemStack s, ResourceKey<Enchantment> key) {
		for (Holder<Enchantment> h : s.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS,
			net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).keySet()) {
			if (h.is(key)) return true;
		}
		return false;
	}

	private static void armor(LivingEntity bot, Item h, Item c, Item l, Item b, E e, int protection, ResourceKey<Enchantment> extra) {
		Item[] items = {h, c, l, b};
		EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
		for (int i = 0; i < 4; i++) {
			ItemStack st = new ItemStack(items[i]);
			if (protection > 0) e.add(st, Enchantments.PROTECTION, protection);
			if (extra == Enchantments.FEATHER_FALLING && slots[i] == EquipmentSlot.FEET) e.add(st, extra, 4);
			if (extra == Enchantments.BLAST_PROTECTION) e.add(st, extra, 4);
			bot.setItemSlot(slots[i], st);
		}
	}

	private static void hands(LivingEntity bot, ItemStack main, ItemStack off) {
		bot.setItemSlot(EquipmentSlot.MAINHAND, main);
		bot.setItemSlot(EquipmentSlot.OFFHAND, off);
	}

	private static void add(List<ItemStack> inv, Item item, int count) {
		BotInventory.add(inv, new ItemStack(item, count));
	}

	/** Enchanting helper bound to the world's enchantment registry. */
	private static final class E {
		private final ServerLevel level;

		E(ServerLevel level) {
			this.level = level;
		}

		Holder<Enchantment> h(ResourceKey<Enchantment> key) {
			return level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
		}

		ItemStack ench(Item item, ResourceKey<Enchantment> key, int lvl) {
			ItemStack st = new ItemStack(item);
			add(st, key, lvl);
			return st;
		}

		void add(ItemStack st, ResourceKey<Enchantment> key, int lvl) {
			st.enchant(h(key), lvl);
		}
	}
}
