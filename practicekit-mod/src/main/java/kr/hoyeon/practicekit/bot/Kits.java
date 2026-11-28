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
		DESCRIPTIONS.put("iron", "철: 보호 II 철 갑옷 + 날카로움 II 철 검·도끼 + 방패");
		DESCRIPTIONS.put("diamond", "다이아 SMP: 보호 IV 다이아 갑옷 + 날카 V·화염 II 검 + 도끼 + 방패 + 토템 1 + 진주·포션");
		DESCRIPTIONS.put("netherite", "네더라이트 SMP: 보호 IV 네더 갑옷 + 날카 V·화염 II 검 + 도끼 + 방패 + 토템 2 + 치유·힘·신속");
		DESCRIPTIONS.put("sword", "소드: 날카 V 다이아 검 + 보호 IV 다이아 갑옷만");
		DESCRIPTIONS.put("axe", "도끼: 다이아 도끼·검 + 방패 + 보호 IV 갑옷 (방패 깨기)");
		DESCRIPTIONS.put("uhc", "UHC: 보호 II 갑옷 · 날카 I 검·도끼 · 활·석궁 · 낚싯대 · 용암·물 2 · 거미줄 · 황금사과");
		DESCRIPTIONS.put("diamond_pot", "다이아팟: 보호 IV 다이아 + 날카 V 검 + 치유 II 투척 27 + 힘·신속 + 토템 1 (진주·방패 없음)");
		DESCRIPTIONS.put("netherite_pot", "네더팟: 보호 IV 네더 + 날카 V 검 + 치유 II 투척 21 + 힘·신속·화염저항 + 토템 1 (진주·방패 없음)");
		DESCRIPTIONS.put("mace", "메이스: 밀도·바람 폭발/관통 메이스 2 + 겉날개·폭죽 + 돌풍구 + 진주 + 토템 3 + 방패");
		DESCRIPTIONS.put("spear_mace", "스피어-메이스: 돌진 III 창 + 메이스 + 돌풍구 + 엔더 진주 + 토템 3 + 방패");
		DESCRIPTIONS.put("crystal", "크리스탈: 흑요석 + 엔드 크리스탈 + 정박기(리스폰 앵커) + 토템 9 + 밀치기 검");
		DESCRIPTIONS.put("tnt_cart", "TNT 카트: 레일 + TNT 광산 수레 + 화염 V 활 + 다이아 검·도끼·방패 + 토템 1");
		DESCRIPTIONS.put("bow", "활: 발사체 보호 IV 갑옷 + 힘 V·밀치기·무한 활 + 철 검");
		DESCRIPTIONS.put("classic", "클래식(하이픽셀 클래식 듀얼 방식): 철 갑옷·철 검·활·화살 5·낚싯대");
		DESCRIPTIONS.put("trident", "삼지창: 충성·집전 삼지창(근접·투척) + 급류 삼지창 + 물 양동이 + 방패");
		DESCRIPTIONS.put("creeper", "크리퍼: 크리퍼 스폰알 + 부싯돌과 부시 + 날카 V 다이아 검 + 방패 + 토템 2");
	}

	private Kits() {
	}

	public static boolean exists(String kit) {
		return DESCRIPTIONS.containsKey(kit);
	}

	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit) {
		apply(level, bot, s, kit, true);
	}

	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit, boolean pickaxe) {
		s.kit = kit;
		s.style = kit;
		s.inventory.clear();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR || slot.getType() == EquipmentSlot.Type.HAND) {
				bot.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		E e = new E(level);
		List<ItemStack> inv = s.inventory;
		switch (kit) {
			// Loadouts follow the common tier-test / practice-server kits (Minecraft Wiki "PvP kit types",
			// PvPTiers-style layouts): Sharpness V weapons, Protection IV + Unbreaking III armor, Feather Falling IV boots.
			case "iron" -> {
				wear(bot, e, IRON, Enchantments.PROTECTION, 2, false, false, false);
				hands(bot, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 2, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.IRON_AXE, Enchantments.SHARPNESS, 2));
				add(inv, Items.GOLDEN_APPLE, 4);
				add(inv, Items.COOKED_BEEF, 16);
				potions(inv, Potions.STRONG_SWIFTNESS, 1);
				potions(inv, Potions.STRENGTH, 1);
			}
			case "diamond" -> { // Diamond SMP
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, false, true);
				smpExtras(bot, e);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3,
					Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.TOTEM_OF_UNDYING, 1);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.ENDER_PEARL, 8);
				inv.add(e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.PUNCH, 2, Enchantments.FLAME, 1, Enchantments.UNBREAKING, 3));
				add(inv, Items.ARROW, 16);
				potions(inv, Potions.STRONG_STRENGTH, 2);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
				potions(inv, Potions.FIRE_RESISTANCE, 1);
				add(inv, Items.EXPERIENCE_BOTTLE, 32);
			}
			case "netherite" -> { // Netherite SMP
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, false, true);
				smpExtras(bot, e);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3,
					Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.ENDER_PEARL, 8);
				inv.add(e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.PUNCH, 2, Enchantments.FLAME, 1, Enchantments.UNBREAKING, 3));
				add(inv, Items.ARROW, 16);
				potions(inv, Potions.STRONG_HEALING, 4);
				potions(inv, Potions.STRONG_STRENGTH, 3);
				potions(inv, Potions.STRONG_SWIFTNESS, 3);
				potions(inv, Potions.FIRE_RESISTANCE, 1);
				add(inv, Items.EXPERIENCE_BOTTLE, 32);
			}
			case "sword" -> { // Sword: the sword and the armor, nothing else
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, false, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3), ItemStack.EMPTY);
			}
			case "axe" -> { // Axe: shield play and shield breaks
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, false, false, false);
				hands(bot, e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 2), shield(e));
				inv.add(e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 2));
				inv.add(new ItemStack(Items.BOW));
				inv.add(new ItemStack(Items.CROSSBOW));
				add(inv, Items.ARROW, 16);
				add(inv, Items.GOLDEN_APPLE, 4);
				add(inv, Items.COOKED_BEEF, 16);
			}
			case "uhc" -> {
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 2, false, false, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 1), e.of(Items.SHIELD, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 1));
				inv.add(e.of(Items.BOW, Enchantments.POWER, 1));
				inv.add(e.of(Items.CROSSBOW, Enchantments.PIERCING, 1));
				add(inv, Items.ARROW, 16);
				inv.add(new ItemStack(Items.FISHING_ROD));
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.COBWEB, 8);
				add(inv, Items.COBBLESTONE, 64);
				add(inv, Items.OAK_PLANKS, 64);
				add(inv, Items.GOLDEN_APPLE, 6);
				add(inv, Items.COOKED_BEEF, 16);
				if (pickaxe) {
					inv.add(e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 5));
					pickaxe = false;
				}
			}
			case "diamond_pot" -> { // Diamond Pot: healing splashes, no pearls or shield
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, false, true);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3), new ItemStack(Items.TOTEM_OF_UNDYING));
				potions(inv, Potions.STRONG_HEALING, 27);
				potions(inv, Potions.STRONG_STRENGTH, 2);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
				add(inv, Items.COOKED_BEEF, 16);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
			}
			case "netherite_pot" -> { // NethPot: healing splashes, no pearls or shield
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, false, true);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3),
					new ItemStack(Items.TOTEM_OF_UNDYING));
				potions(inv, Potions.STRONG_HEALING, 21);
				potions(inv, Potions.STRONG_STRENGTH, 2);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 1);
				add(inv, Items.GOLDEN_APPLE, 16);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
			}
			case "mace" -> { // (Elytra) Mace
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, false, true);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 1, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.MACE, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.ELYTRA, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				add(inv, Items.FIREWORK_ROCKET, 64);
				add(inv, Items.WIND_CHARGE, 64);
				add(inv, Items.ENDER_PEARL, 16);
				add(inv, Items.TOTEM_OF_UNDYING, 3);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.ENCHANTED_GOLDEN_APPLE, 2);
				potions(inv, Potions.STRONG_STRENGTH, 2);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
				add(inv, Items.EXPERIENCE_BOTTLE, 32);
			}
			case "spear_mace" -> { // Spear + Mace
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, false, true);
				hands(bot, e.of(Items.NETHERITE_SPEAR, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 1, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.WIND_CHARGE, 64);
				add(inv, Items.ENDER_PEARL, 16);
				add(inv, Items.TOTEM_OF_UNDYING, 3);
				add(inv, Items.GOLDEN_APPLE, 8);
				potions(inv, Potions.STRONG_STRENGTH, 2);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
				add(inv, Items.EXPERIENCE_BOTTLE, 32);
			}
			case "crystal" -> { // Crystal (CPvP)
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, true, true);
				smpExtras(bot, e);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.KNOCKBACK, 1,
					Enchantments.UNBREAKING, 3), new ItemStack(Items.TOTEM_OF_UNDYING));
				add(inv, Items.TOTEM_OF_UNDYING, 8);
				add(inv, Items.OBSIDIAN, 64);
				add(inv, Items.END_CRYSTAL, 64);
				add(inv, Items.END_CRYSTAL, 64);
				add(inv, Items.RESPAWN_ANCHOR, 32);
				add(inv, Items.GLOWSTONE, 64);
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				inv.add(shield(e));
				add(inv, Items.ENDER_PEARL, 16);
				add(inv, Items.GOLDEN_APPLE, 16);
				potions(inv, Potions.STRONG_STRENGTH, 3);
				potions(inv, Potions.STRONG_SWIFTNESS, 3);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 2);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
				if (pickaxe) {
					inv.add(e.of(Items.NETHERITE_PICKAXE, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3));
					pickaxe = false;
				}
			}
			case "tnt_cart" -> { // Cart (Minecart PvP)
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, true, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3), e.of(Items.SHIELD, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.UNBREAKING, 3));
				add(inv, Items.ARROW, 64);
				add(inv, Items.RAIL, 64);
				for (int k = 0; k < 16; k++) add(inv, Items.TNT_MINECART, 1);
				add(inv, Items.ENDER_PEARL, 8);
				add(inv, Items.TOTEM_OF_UNDYING, 1);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.COOKED_BEEF, 16);
				add(inv, Items.OAK_LOG, 16);
				if (pickaxe) {
					inv.add(e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 5));
					pickaxe = false;
				}
			}
			case "bow" -> { // Bow duel
				wear(bot, e, DIAMOND, Enchantments.PROJECTILE_PROTECTION, 4, true, false, false);
				hands(bot, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 1), ItemStack.EMPTY);
				inv.add(e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.PUNCH, 1, Enchantments.INFINITY, 1, Enchantments.UNBREAKING, 3));
				add(inv, Items.ARROW, 64);
				add(inv, Items.GOLDEN_APPLE, 4);
				add(inv, Items.COOKED_BEEF, 16);
				potions(inv, Potions.STRONG_SWIFTNESS, 2);
			}
			case "classic" -> { // Classic duel: iron armor, iron sword, rod, bow and 5 arrows
				wear(bot, e, IRON, null, 0, false, false, false);
				hands(bot, new ItemStack(Items.IRON_SWORD), ItemStack.EMPTY);
				inv.add(new ItemStack(Items.FISHING_ROD));
				inv.add(new ItemStack(Items.BOW));
				add(inv, Items.ARROW, 5);
			}
			case "trident" -> {
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, false, false);
				hands(bot, e.of(Items.TRIDENT, Enchantments.LOYALTY, 3, Enchantments.CHANNELING, 1, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.TRIDENT, Enchantments.RIPTIDE, 3, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.GOLDEN_APPLE, 8);
				potions(inv, Potions.STRONG_SWIFTNESS, 1);
				potions(inv, Potions.STRONG_STRENGTH, 1);
			}
			case "creeper" -> {
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, true, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.CREEPER_SPAWN_EGG, 32);
				inv.add(new ItemStack(Items.FLINT_AND_STEEL));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.ENDER_PEARL, 8);
				add(inv, Items.GOLDEN_APPLE, 8);
				potions(inv, Potions.STRONG_SWIFTNESS, 1);
				potions(inv, Potions.FIRE_RESISTANCE, 1);
			}
			default -> {
				// "none": bare hands
			}
		}
		if (pickaxe) inv.add(e.of(Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 2));
	}

	private static void potions(List<ItemStack> inv, Holder<net.minecraft.world.item.alchemy.Potion> potion, int count) {
		for (int i = 0; i < count; i++) inv.add(PotionContents.createItemStack(Items.SPLASH_POTION, potion));
	}

	/** Gives a built-in kit to a player: clears their inventory, then armor, hands and the rest. */
	public static void giveTo(ServerLevel level, net.minecraft.server.level.ServerPlayer player, String kit) {
		player.getInventory().clearContent();
		BotSettings tmp = new BotSettings();
		apply(level, player, tmp, kit, false);
		for (ItemStack st : tmp.inventory) player.getInventory().add(st.copy());
		player.inventoryMenu.broadcastChanges();
	}

	/**
	 * Picks the fighting style for a custom (saved) loadout from what it carries, so a bot with a player's own
	 * kit still uses crystals, the mace, carts or pots the right way.
	 */
	public static String inferStyle(LivingEntity bot, List<ItemStack> inv) {
		java.util.function.Predicate<net.minecraft.world.item.Item> has = item ->
			bot.getMainHandItem().is(item) || bot.getOffhandItem().is(item) || inv.stream().anyMatch(st -> st.is(item));
		long heals = inv.stream().filter(st -> st.is(Items.SPLASH_POTION)
			&& st.getOrDefault(net.minecraft.core.component.DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()
			.iterator().hasNext()).count();
		if (has.test(Items.END_CRYSTAL) || has.test(Items.RESPAWN_ANCHOR)) return "crystal";
		if (has.test(Items.TNT_MINECART)) return "tnt_cart";
		if (has.test(Items.CREEPER_SPAWN_EGG)) return "creeper";
		if (has.test(Items.TRIDENT)) return "trident";
		if (has.test(Items.MACE)) return has.test(Items.NETHERITE_SPEAR) || has.test(Items.DIAMOND_SPEAR) ? "spear_mace" : "mace";
		if (has.test(Items.LAVA_BUCKET) || has.test(Items.COBWEB)) return "uhc";
		if (heals >= 8) return "netherite_pot";
		if (has.test(Items.FISHING_ROD)) return "classic";
		boolean bow = has.test(Items.BOW) || has.test(Items.CROSSBOW);
		boolean sword = bot.getMainHandItem().is(net.minecraft.tags.ItemTags.SWORDS) || inv.stream().anyMatch(st -> st.is(net.minecraft.tags.ItemTags.SWORDS));
		if (bow && !sword) return "bow";
		return "diamond";
	}

	/** Prefer the kit's main melee weapon when deciding what to hold in a fistfight. */
	public static boolean isPrimaryWeapon(String kit, ItemStack s) {
		return switch (kit) {
			case "axe" -> s.is(Items.DIAMOND_AXE);
			case "trident" -> s.is(Items.TRIDENT) && !hasEnch(s, Enchantments.RIPTIDE);
			case "custom" -> s.is(net.minecraft.tags.ItemTags.SWORDS) || s.is(net.minecraft.tags.ItemTags.AXES)
				|| s.has(net.minecraft.core.component.DataComponents.PIERCING_WEAPON);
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

	private static final Item[] IRON = {Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
	private static final Item[] DIAMOND = {Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};
	private static final Item[] NETHERITE = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};

	/**
	 * Armor set. type/lvl: the protection on every piece (Protection, or Projectile Protection for bow); Unbreaking III
	 * on any enchanted piece; ff: Feather Falling IV boots; blastLegs: Blast Protection IV leggings instead (crystal,
	 * cart, creeper); mending: Mending too. Only enchantment combinations vanilla allows.
	 */
	private static void wear(LivingEntity bot, E e, Item[] set, ResourceKey<Enchantment> type, int lvl, boolean ff, boolean blastLegs, boolean mending) {
		EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
		for (int i = 0; i < 4; i++) {
			ItemStack st = new ItemStack(set[i]);
			boolean enchanted = false;
			if (i == 2 && blastLegs) {
				e.add(st, Enchantments.BLAST_PROTECTION, 4);
				enchanted = true;
			} else if (type != null && lvl > 0) {
				e.add(st, type, lvl);
				enchanted = true;
			}
			if (i == 3 && ff) {
				e.add(st, Enchantments.FEATHER_FALLING, 4);
				enchanted = true;
			}
			if (enchanted) e.add(st, Enchantments.UNBREAKING, 3);
			if (mending) e.add(st, Enchantments.MENDING, 1);
			bot.setItemSlot(slots[i], st);
		}
	}

	/** SMP / crystal extras: Respiration III + Aqua Affinity helmet, Depth Strider III boots. */
	private static void smpExtras(LivingEntity bot, E e) {
		ItemStack helm = bot.getItemBySlot(EquipmentSlot.HEAD);
		e.add(helm, Enchantments.RESPIRATION, 3);
		e.add(helm, Enchantments.AQUA_AFFINITY, 1);
		e.add(bot.getItemBySlot(EquipmentSlot.FEET), Enchantments.DEPTH_STRIDER, 3);
	}

	private static ItemStack shield(E e) {
		return e.of(Items.SHIELD, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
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

		/** of(item, key1, lvl1, key2, lvl2, ...) */
		@SuppressWarnings("unchecked")
		ItemStack of(Item item, Object... pairs) {
			ItemStack st = new ItemStack(item);
			for (int i = 0; i + 1 < pairs.length; i += 2) add(st, (ResourceKey<Enchantment>) pairs[i], (Integer) pairs[i + 1]);
			return st;
		}

		void add(ItemStack st, ResourceKey<Enchantment> key, int lvl) {
			st.enchant(h(key), lvl);
		}
	}
}
