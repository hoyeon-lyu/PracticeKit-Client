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
		// 1.6: MCPVP.CLUB kits first (as previewed in-game and copied by MCPVP/MCTiers-style duel configs),
		// then Hypixel Duels for kits MCPVP lacks, then the most common community loadout.
		DESCRIPTIONS.put("none", "맨손");
		DESCRIPTIONS.put("sword", "소드 [MCPVP Sword]: 보호 I 다이아 갑옷 + 날카 I 다이아 검");
		DESCRIPTIONS.put("axe", "도끼·방패 [MCPVP Shield]: 인챈트 없는 다이아 갑옷 + 다이아 도끼·검 + 방패 + 활·석궁 + 화살 6");
		DESCRIPTIONS.put("diamond_pot", "다이아팟 [MCPVP Pot]: 보호 IV 다이아 + 날카 V 검 + 치유 II 투척 26 + 신속·힘·재생 각 3 + 스테이크 5");
		DESCRIPTIONS.put("netherite_pot", "네더팟 [MCPVP Netherite Pot]: 보호 IV 네더 + 날카 V·화염 II 검 + 치유 II 21 + 힘·신속·화염저항 각 3 + 토템 3 + 황금사과 64");
		DESCRIPTIONS.put("netherite", "SMP [MCPVP SMP]: 보호 IV 네더 + 날카 V·화염 II 검 2(하나는 밀치기 I) + 도끼 + 방패 + 토템 1 + 진주 32 + 힘·신속 각 12");
		DESCRIPTIONS.put("diamond", "다이아 SMP [MCPVP Diamond SMP]: SMP 구성(다이아) + 거미줄 128 + 물 2·용암 1 + 조약돌 128 + 토템 1 + 힘·신속 각 9");
		DESCRIPTIONS.put("crystal", "크리스탈 [MCPVP Crystal]: 크리스탈·흑요석 128 + 앵커·발광석 64 + 토템 14 + 진주 112 + 석궁(느린 낙하 화살) + 메이스");
		DESCRIPTIONS.put("mace", "메이스 [MCPVP Mace]: 밀도·바람 폭발 / 관통 메이스 + 겉날개·폭죽 3 + 돌풍구 128 + 진주 64 + 토템 2 + 방패 (포션 없음)");
		DESCRIPTIONS.put("spear_mace", "스피어 [MCPVP Spear]: 돌진 III 창 + 밀도·바람 폭발 메이스 + 검·도끼·방패 + 돌풍구 256 + 진주 64 + 토템 2");
		DESCRIPTIONS.put("tnt_cart", "카트 [MCPVP Cart]: TNT 수레 128 + 레일 192 + 무한·화염 활 + 관통 IV 석궁 + 거미줄·판자 + 토템 2 + 진주 48");
		DESCRIPTIONS.put("creeper", "크리퍼 [MCPVP Creeper]: 크리퍼 알 128 + 부싯돌 2 + 검·도끼·방패 + 거미줄 128 + 토템 2 + 진주 48");
		DESCRIPTIONS.put("bow", "활 [MCPVP Bow]: 발사체 보호 II 철 갑옷 + 힘 V·밀치기 II 활 + 화살 64 (그 외 없음)");
		DESCRIPTIONS.put("early_game", "얼리 게임 [MCPVP Early Game, 1.6 신규]: 보호 II 철 갑옷 + 철 검·도끼·곡괭이·삽 + 방패 + 활·석궁 + 물 2·용암 1 + 블록");
		DESCRIPTIONS.put("late_game", "레이트 게임 [MCPVP Late Game, 1.6 신규]: 보호 II 다이아 + 날카 III 검 + 힘 III 활 + 관통 석궁 + 방패 + 물 4·용암 2 + 거미줄 8");
		DESCRIPTIONS.put("uhc", "UHC [하이픽셀 UHC Duels]: 보호 II 다이아(흉갑 발사체 보호 II) + 날카 III 검 + 힘 II 활 + 화살 16 + 낚싯대 + 황금사과 6 + 황금 머리 3 + 물·용암 2 + 판자 128");
		DESCRIPTIONS.put("classic", "클래식 [하이픽셀 Classic Duels]: 철 갑옷 + 철 검 + 활 + 화살 8 + 낚싯대 + 부싯돌");
		DESCRIPTIONS.put("trident", "삼지창 [일반적 구성]: 충성·집전 삼지창 + 급류 삼지창 + 물 양동이 2 + 다이아 검 + 방패");
		DESCRIPTIONS.put("iron", "철 [일반적 구성]: 보호 II 철 갑옷 + 날카 II 철 검·도끼 + 방패 + 황금사과 4");
	}

	/** The fighting style (tactic) a built-in kit uses. Early/Late Game fight like UHC. */
	public static String styleOf(String kit) {
		return switch (kit) {
			case "early_game", "late_game" -> "uhc";
			default -> kit;
		};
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
		s.style = styleOf(kit);
		s.inventory.clear();
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			if (slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR || slot.getType() == EquipmentSlot.Type.HAND) {
				bot.setItemSlot(slot, ItemStack.EMPTY);
			}
		}
		E e = new E(level);
		List<ItemStack> inv = s.inventory;
		// The kit's own pickaxe (if any) replaces the spare iron one.
		switch (kit) {
			case "sword" -> { // MCPVP / MCTiers Sword
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 1, false, 0, false, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 1), ItemStack.EMPTY);
			}
			case "axe" -> { // MCPVP Shield / MCTiers Axe: no enchantments
				wear(bot, e, DIAMOND, null, 0, false, 0, false, false);
				hands(bot, new ItemStack(Items.DIAMOND_AXE), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.DIAMOND_SWORD));
				inv.add(new ItemStack(Items.BOW));
				inv.add(new ItemStack(Items.CROSSBOW));
				add(inv, Items.ARROW, 6);
			}
			case "diamond_pot" -> { // MCPVP Pot
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, false, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3),
					ItemStack.EMPTY);
				potions(inv, Potions.STRONG_HEALING, 26);
				potions(inv, Potions.STRONG_SWIFTNESS, 3);
				potions(inv, Potions.STRONG_STRENGTH, 3);
				potions(inv, Potions.REGENERATION, 3);
				add(inv, Items.COOKED_BEEF, 5);
			}
			case "netherite_pot" -> { // MCPVP Netherite Pot
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1), new ItemStack(Items.TOTEM_OF_UNDYING));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				potions(inv, Potions.STRONG_HEALING, 21);
				potions(inv, Potions.STRONG_STRENGTH, 3);
				potions(inv, Potions.STRONG_SWIFTNESS, 3);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 3);
				add(inv, Items.GOLDEN_APPLE, 64);
				add(inv, Items.EXPERIENCE_BOTTLE, 128);
			}
			case "netherite" -> { // MCPVP SMP
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, true);
				smpWeapons(bot, inv, e, true);
				add(inv, Items.TOTEM_OF_UNDYING, 1);
				add(inv, Items.GOLDEN_APPLE, 128);
				add(inv, Items.ENDER_PEARL, 32);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
				potions(inv, Potions.STRONG_STRENGTH, 12);
				potions(inv, Potions.STRONG_SWIFTNESS, 12);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 3);
			}
			case "diamond" -> { // MCPVP Diamond SMP
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, true, true);
				smpWeapons(bot, inv, e, false);
				add(inv, Items.TOTEM_OF_UNDYING, 1);
				add(inv, Items.GOLDEN_APPLE, 128);
				add(inv, Items.ENDER_PEARL, 32);
				add(inv, Items.EXPERIENCE_BOTTLE, 64);
				add(inv, Items.COBWEB, 128);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.COBBLESTONE, 128);
				potions(inv, Potions.STRONG_STRENGTH, 9);
				potions(inv, Potions.STRONG_SWIFTNESS, 9);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 3);
			}
			case "crystal" -> { // MCPVP Crystal
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, true);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1), new ItemStack(Items.TOTEM_OF_UNDYING));
				add(inv, Items.TOTEM_OF_UNDYING, 13);
				add(inv, Items.END_CRYSTAL, 128);
				add(inv, Items.OBSIDIAN, 128);
				add(inv, Items.RESPAWN_ANCHOR, 64);
				add(inv, Items.GLOWSTONE, 64);
				add(inv, Items.ENDER_PEARL, 112);
				add(inv, Items.GOLDEN_APPLE, 64);
				add(inv, Items.EXPERIENCE_BOTTLE, 192);
				inv.add(e.of(Items.NETHERITE_PICKAXE, Enchantments.EFFICIENCY, 5, Enchantments.SILK_TOUCH, 1, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1));
				inv.add(e.of(Items.CROSSBOW, Enchantments.QUICK_CHARGE, 3, Enchantments.PIERCING, 4, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1));
				inv.add(tipped(Potions.LONG_SLOW_FALLING, 64));
				inv.add(shield(e));
				inv.add(e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				pickaxe = false;
			}
			case "mace" -> { // MCPVP Mace (no potions)
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1), shield(e));
				inv.add(e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				inv.add(e.of(Items.MACE, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				inv.add(e.of(Items.ELYTRA, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				add(inv, Items.FIREWORK_ROCKET, 3);
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.WIND_CHARGE, 128);
				add(inv, Items.ENDER_PEARL, 64);
				add(inv, Items.GOLDEN_APPLE, 128);
			}
			case "spear_mace" -> { // MCPVP Spear
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				hands(bot, e.of(Items.NETHERITE_SPEAR, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				inv.add(e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.ENDER_PEARL, 64);
				add(inv, Items.WIND_CHARGE, 256);
				add(inv, Items.GOLDEN_APPLE, 64);
				add(inv, Items.COOKED_BEEF, 64);
			}
			case "tnt_cart" -> { // MCPVP Cart
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, false);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1), shield(e));
				inv.add(e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.PUNCH, 2, Enchantments.INFINITY, 1,
					Enchantments.UNBREAKING, 3));
				add(inv, Items.ARROW, 1); // Infinity needs one arrow in the inventory
				inv.add(e.of(Items.CROSSBOW, Enchantments.PIERCING, 4, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3));
				ItemStack carts = new ItemStack(Items.TNT_MINECART, 64);
				carts.set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, 64);
				BotInventory.add(inv, carts);
				BotInventory.add(inv, carts.copy());
				add(inv, Items.RAIL, 192);
				add(inv, Items.OAK_PLANKS, 64);
				add(inv, Items.COBWEB, 64);
				inv.add(new ItemStack(Items.FLINT_AND_STEEL));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.GOLDEN_APPLE, 128);
				add(inv, Items.ENDER_PEARL, 48);
				add(inv, Items.EXPERIENCE_BOTTLE, 128);
				potions(inv, Potions.STRONG_STRENGTH, 4);
				potions(inv, Potions.STRONG_SWIFTNESS, 4);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 3);
			}
			case "creeper" -> { // MCPVP Creeper
				wear(bot, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, false);
				hands(bot, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1), shield(e));
				inv.add(e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
				add(inv, Items.CREEPER_SPAWN_EGG, 128);
				inv.add(new ItemStack(Items.FLINT_AND_STEEL));
				inv.add(new ItemStack(Items.FLINT_AND_STEEL));
				add(inv, Items.TOTEM_OF_UNDYING, 2);
				add(inv, Items.GOLDEN_APPLE, 128);
				add(inv, Items.ENDER_PEARL, 48);
				add(inv, Items.COBWEB, 128);
				add(inv, Items.OAK_PLANKS, 64);
				add(inv, Items.EXPERIENCE_BOTTLE, 128);
				potions(inv, Potions.STRONG_STRENGTH, 4);
				potions(inv, Potions.STRONG_SWIFTNESS, 4);
				potions(inv, Potions.LONG_FIRE_RESISTANCE, 2);
			}
			case "bow" -> { // MCPVP Bow: nothing but the bow and arrows
				wear(bot, e, IRON, Enchantments.PROJECTILE_PROTECTION, 2, false, 0, false, false);
				hands(bot, e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.PUNCH, 2), ItemStack.EMPTY);
				add(inv, Items.ARROW, 64);
			}
			case "early_game" -> { // MCPVP Early Game (new in 1.6)
				wear(bot, e, IRON, Enchantments.PROTECTION, 2, false, 0, false, false);
				hands(bot, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 1), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.IRON_AXE));
				inv.add(new ItemStack(Items.IRON_PICKAXE));
				inv.add(new ItemStack(Items.IRON_SHOVEL));
				inv.add(new ItemStack(Items.BOW));
				inv.add(new ItemStack(Items.CROSSBOW));
				add(inv, Items.ARROW, 16);
				add(inv, Items.GOLDEN_APPLE, 4);
				add(inv, Items.COOKED_BEEF, 16);
				add(inv, Items.OAK_PLANKS, 64);
				add(inv, Items.COBBLESTONE, 64);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				pickaxe = false;
			}
			case "late_game" -> { // MCPVP Late Game (new in 1.6): no pearls or totems
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 2, false, 0, false, false);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), new ItemStack(Items.SHIELD));
				inv.add(new ItemStack(Items.DIAMOND_AXE));
				inv.add(e.of(Items.BOW, Enchantments.POWER, 3));
				inv.add(e.of(Items.CROSSBOW, Enchantments.PIERCING, 1));
				inv.add(e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3));
				inv.add(e.of(Items.DIAMOND_SHOVEL, Enchantments.EFFICIENCY, 3));
				add(inv, Items.ARROW, 16);
				add(inv, Items.GOLDEN_APPLE, 8);
				add(inv, Items.COOKED_BEEF, 16);
				add(inv, Items.OAK_PLANKS, 64);
				add(inv, Items.COBBLESTONE, 64);
				add(inv, Items.COBWEB, 8);
				for (int k = 0; k < 4; k++) add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				pickaxe = false;
			}
			case "uhc" -> { // Hypixel UHC Duels (MCPVP has no UHC kit)
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 2, false, 0, false, false);
				ItemStack chest = new ItemStack(Items.DIAMOND_CHESTPLATE);
				e.add(chest, Enchantments.PROJECTILE_PROTECTION, 2);
				bot.setItemSlot(EquipmentSlot.CHEST, chest);
				hands(bot, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), ItemStack.EMPTY);
				inv.add(new ItemStack(Items.FISHING_ROD));
				inv.add(e.of(Items.BOW, Enchantments.POWER, 2));
				add(inv, Items.ARROW, 16);
				inv.add(new ItemStack(Items.DIAMOND_AXE));
				add(inv, Items.GOLDEN_APPLE, 6);
				ItemStack heads = new ItemStack(Items.GOLDEN_APPLE, 3);
				heads.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,
					net.minecraft.network.chat.Component.literal("Golden Head").withStyle(net.minecraft.ChatFormatting.GOLD));
				BotInventory.add(inv, heads);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.LAVA_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.OAK_PLANKS, 128);
				inv.add(e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 5));
				pickaxe = false;
			}
			case "classic" -> { // Hypixel Classic Duels
				wear(bot, e, IRON, null, 0, false, 0, false, false);
				hands(bot, new ItemStack(Items.IRON_SWORD), ItemStack.EMPTY);
				inv.add(new ItemStack(Items.FISHING_ROD));
				inv.add(new ItemStack(Items.BOW));
				add(inv, Items.ARROW, 8);
				inv.add(new ItemStack(Items.FLINT_AND_STEEL));
			}
			case "trident" -> { // no MCPVP/Hypixel kit: the usual loyalty + riptide trident loadout
				wear(bot, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, false, false);
				hands(bot, e.of(Items.TRIDENT, Enchantments.LOYALTY, 3, Enchantments.CHANNELING, 1, Enchantments.IMPALING, 5,
					Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.TRIDENT, Enchantments.RIPTIDE, 3, Enchantments.UNBREAKING, 3));
				inv.add(e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.WATER_BUCKET, 1);
				add(inv, Items.GOLDEN_APPLE, 8);
				potions(inv, Potions.STRONG_SWIFTNESS, 1);
				potions(inv, Potions.STRONG_STRENGTH, 1);
			}
			case "iron" -> { // no MCPVP/Hypixel kit: the usual iron practice loadout
				wear(bot, e, IRON, Enchantments.PROTECTION, 2, false, 0, false, false);
				hands(bot, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 2, Enchantments.UNBREAKING, 3), shield(e));
				inv.add(e.of(Items.IRON_AXE, Enchantments.SHARPNESS, 2));
				add(inv, Items.GOLDEN_APPLE, 4);
				add(inv, Items.COOKED_BEEF, 16);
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
	 * on any enchanted piece; ff: Feather Falling IV boots; blast: Blast Protection IV instead on 1 = leggings,
	 * 2 = leggings and boots; mending: Mending too; utility: SMP extras (Respiration III + Aqua Affinity helmet,
	 * Swift Sneak III leggings, Depth Strider III boots). Only enchantment combinations vanilla allows.
	 */
	private static void wear(LivingEntity bot, E e, Item[] set, ResourceKey<Enchantment> type, int lvl, boolean ff, int blast,
							 boolean mending, boolean utility) {
		EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
		for (int i = 0; i < 4; i++) {
			ItemStack st = new ItemStack(set[i]);
			boolean enchanted = false;
			if ((i == 2 && blast >= 1) || (i == 3 && blast >= 2)) {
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
			if (utility) {
				if (i == 0) {
					e.add(st, Enchantments.RESPIRATION, 3);
					e.add(st, Enchantments.AQUA_AFFINITY, 1);
				} else if (i == 2) {
					e.add(st, Enchantments.SWIFT_SNEAK, 3);
				} else if (i == 3) {
					e.add(st, Enchantments.DEPTH_STRIDER, 3);
				}
			}
			if (enchanted && (lvl >= 4 || blast > 0 || mending)) e.add(st, Enchantments.UNBREAKING, 3);
			if (mending) e.add(st, Enchantments.MENDING, 1);
			bot.setItemSlot(slots[i], st);
		}
	}

	/** SMP / Diamond SMP hands: Sharp V + Fire Aspect II sword, a second one with Knockback I, an axe and a shield. */
	private static void smpWeapons(LivingEntity bot, List<ItemStack> inv, E e, boolean netherite) {
		Item sword = netherite ? Items.NETHERITE_SWORD : Items.DIAMOND_SWORD;
		Item axe = netherite ? Items.NETHERITE_AXE : Items.DIAMOND_AXE;
		hands(bot, e.of(sword, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1),
			shield(e));
		inv.add(e.of(sword, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.KNOCKBACK, 1, Enchantments.UNBREAKING, 3,
			Enchantments.MENDING, 1));
		inv.add(e.of(axe, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
	}

	private static ItemStack tipped(Holder<net.minecraft.world.item.alchemy.Potion> potion, int count) {
		ItemStack st = PotionContents.createItemStack(Items.TIPPED_ARROW, potion);
		st.setCount(count);
		return st;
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
