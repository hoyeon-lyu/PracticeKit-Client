package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.item.ModItems;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
//#if MC >= 26.2
import net.minecraft.world.entity.EntityTypes;
//#else
//$$ import net.minecraft.world.entity.EntityType;
//#endif
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in kits for /practicebot spawn, /kit and the battlefields.
 *
 * <p>1.15: every kit is the one in the MCPVP.CLUB kit editor (/kits, read slot by slot on 2026-11-30: Main Kits and
 * Subtiers pages), then onlysword.xyz for the kits MCPVP doesn't have (OnlySword, Shieldless UHC), then Hypixel
 * Duels / the common loadout for the old extra kits. Slots: hotbar 0-8, inventory rows TOP (9-17, the top row in the
 * inventory screen), MID (18-26) and LOW (27-35, right above the hotbar), offhand and armor. Players get the exact
 * slots (or their own order from the /kit layout editor); bots hold slot 0 and the offhand and carry the rest.
 */
public final class Kits {
	/** kit id -> Korean description shown in /practicebot kits and the /kit menu */
	public static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();
	/** Old kit ids that now mean another kit. */
	// before 1.21.11 there are no spears: the spear mace kit stands for the plain mace kit there (compat/Spears)
	private static final Map<String, String> ALIASES = kr.hoyeon.practicekit.compat.Spears.AVAILABLE
		? Map.of("elytra_mace", "mace") : Map.of("elytra_mace", "mace", "spear_mace", "mace");

	/** Tag on kit TNT: placed already lit (see KitItems). */
	public static final String LIT_TNT_TAG = "practicekit_lit";
	/**
	 * 1.15.2: kit TNT explodes 2 seconds after it is placed (vanilla TNT: 4 s) - a little after a lit creeper (1.5 s),
	 * within the 2-3 s players remember from onlysword.xyz creeper PvP (1.15.1 used 1 s, practice-plugin style).
	 */
	public static final int LIT_TNT_FUSE = 40;

	static {
		DESCRIPTIONS.put("none", "맨손");
		// MCPVP main kits
		DESCRIPTIONS.put("sword", "소드 [MCPVP Sword]: 보호 IV/III 다이아 + 내구성 III 다이아 검");
		DESCRIPTIONS.put("axe", "도끼 [MCPVP Axe]: 인챈트 없는 다이아 장비, 검·도끼·활·석궁·화살 6, 왼손 방패");
		DESCRIPTIONS.put("mace", "메이스 [MCPVP Mace]: 검·도끼·관통/밀도 메이스·겉날개, 돌풍구 128, 진주 48, 사과 128, 힘·신속 (+힘 상자 27), 토템 2");
		DESCRIPTIONS.put("firework_mace", "폭죽 메이스: MCPVP 메이스에서 맨 윗줄 돌풍구 64 대신 폭죽 64 (폭죽으로 올라가 급강하)");
		DESCRIPTIONS.put("uhc", "UHC [MCPVP UHC]: 날카 III 검, 효율 III 도끼, 사과 8·황금 머리 2, 물 4·용암 2, 석궁·활·화살 10, 거미줄 8, 왼손 방패");
		DESCRIPTIONS.put("netherite_pot", "네더라이트 OP [MCPVP Netherite OP]: 날카 V 검, 치유 II 18, 힘·신속 각 6, 경험치 128, 토템 3, 왼손 황금사과");
		DESCRIPTIONS.put("diamond_pot", "팟 [MCPVP Pot]: 날카 V 다이아 검, 치유 II 26, 신속·힘·재생 각 3, 왼손 스테이크 5");
		DESCRIPTIONS.put("netherite", "SMP [MCPVP SMP]: 검 2·도끼, 진주 32·사과 128·경험치 64, 힘 12·신속 12·화염저항 3, 토템 1, 왼손 방패");
		DESCRIPTIONS.put("crystal", "바닐라 [MCPVP Vanilla 기본]: 흑요석·크리스탈 128, 앵커·발광석 64, 진주 112, 토템 14, 느린 낙하 다중발사 석궁");
		if (kr.hoyeon.practicekit.compat.Spears.AVAILABLE) DESCRIPTIONS.put("spear_mace", "스피어 메이스 [MCPVP Spear Mace]: 검·도끼·돌진 III 창·밀도 메이스, 돌풍구 192, 진주 64, 스테이크·사과, 힘·신속 (+힘 상자 27)");
		// MCPVP subtiers
		DESCRIPTIONS.put("tnt_cart", "카트 [MCPVP Cart]: 화염 무한 활, TNT 수레 11 + 상자 2개(54), 레일 64, 원목 128, 거미줄 64, 진주 64");
		DESCRIPTIONS.put("diamond", "다이아 SMP [MCPVP Diamond SMP]: 화염 검·도끼, 거미줄 48, 진주 12, 물 4, 힘 14·신속 3·화염저항 3, 후렴과 3, 왼손 방패");
		DESCRIPTIONS.put("creeper", "크리퍼 [MCPVP Creeper]: 사슬 갑옷, 돌 검, 불붙은 크리퍼 알 256·2초 만에 터지는 TNT 32, 활·석궁·구속/고통 화살, 바람 충전 포션");
		DESCRIPTIONS.put("bow", "활 [MCPVP Bow]: 발사체 보호 I 철 + 무한 활·화살 1");
		DESCRIPTIONS.put("elytra", "겉날개 [MCPVP Elytra]: 겉날개만 착용, 검·고통 화살 장전 석궁 2·화염 무한 활, 폭죽 52, 돌풍구, 토템 4, 힘 10");
		DESCRIPTIONS.put("debuff", "디버프 [MCPVP Debuff]: 보라 가죽 갑옷, 나무 검·석궁, 투척 고통·독·구속, 마시는 치유·재생·신속, 왼손 황금 당근");
		DESCRIPTIONS.put("trident", "삼지창 [MCPVP Trident]: 거북 등딱지·금 갑옷, 충성·급류 삼지창, 밀치기 금 괭이, 복어 양동이 3, 물 4, 스펀지");
		DESCRIPTIONS.put("og_vanilla", "OG 바닐라 [MCPVP OG Vanilla]: 다이아 장비 + 예비 한 벌, 화염 검·화염 무한 활, 진주 80, 힘·신속, 왼손 황금사과");
		// onlysword.xyz
		DESCRIPTIONS.put("onlysword", "온리소드 [onlysword.xyz]: 보호 III 다이아 + 인챈트 없는 다이아 검");
		DESCRIPTIONS.put("shieldless_uhc", "방패 없는 UHC [onlysword.xyz 심드리스 UHC]: 날카 III 검·활·화살 16, 황금 머리 2·사과 6, 물 3·용암 2, 거미줄 8");
		// older extra kits
		DESCRIPTIONS.put("early_game", "얼리 게임: 철 장비, 활·석궁, 물 2·용암 1, 블록, 왼손 방패");
		DESCRIPTIONS.put("late_game", "레이트 게임: 다이아 장비, 날카 III 검, 힘 III 활, 물 4·용암 2, 거미줄 8, 왼손 방패");
		DESCRIPTIONS.put("classic", "클래식 [하이픽셀 Classic Duels]: 철 갑옷, 철 검·낚싯대·활·화살 8·부싯돌");
		DESCRIPTIONS.put("iron", "철 [일반적 구성]: 보호 II 철, 날카 II 철 검·도끼, 사과 4, 왼손 방패");
	}

	/** Inventory rows by their first slot: the top row, the middle row and the row right above the hotbar. */
	private static final int TOP = 9, MID = 18, LOW = 27;

	/** A kit as it sits in a player inventory: 36 main slots (0-8 hotbar), offhand and armor (head..feet). */
	public static final class Layout {
		public final ItemStack[] slots = new ItemStack[36];
		public final ItemStack[] armor = {ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY};
		public ItemStack offhand = ItemStack.EMPTY;

		Layout() {
			java.util.Arrays.fill(slots, ItemStack.EMPTY);
		}

		/** Puts the stacks into consecutive slots starting at {@code first}; null leaves a slot empty. */
		Layout row(int first, ItemStack... stacks) {
			for (int i = 0; i < stacks.length; i++) if (stacks[i] != null) put(first + i, stacks[i]);
			return this;
		}

		Layout put(int slot, ItemStack stack) {
			if (!slots[slot].isEmpty()) throw new IllegalStateException("kit slot " + slot + " used twice");
			slots[slot] = stack;
			return this;
		}

		Layout off(ItemStack stack) {
			offhand = stack;
			return this;
		}

		boolean has(Item item) {
			for (ItemStack s : slots) if (s.is(item)) return true;
			return offhand.is(item);
		}
	}

	/** The kit an old id stands for (elytra_mace is the MCPVP mace now, which carries the elytra). */
	public static String canonical(String kit) {
		return ALIASES.getOrDefault(kit, kit);
	}

	/** The fighting style (tactic) a built-in kit uses. */
	public static String styleOf(String kit) {
		return switch (canonical(kit)) {
			case "early_game", "late_game", "shieldless_uhc" -> "uhc";
			case "onlysword" -> "sword";
			default -> canonical(kit);
		};
	}

	private Kits() {
	}

	public static boolean exists(String kit) {
		return DESCRIPTIONS.containsKey(kit) || ALIASES.containsKey(kit);
	}

	/** The kit exactly as a player gets it (1.9: no spare pickaxe - bot and player start the same). */
	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit) {
		apply(level, bot, s, kit, false);
	}

	/**
	 * Equips a bot: armor, slot 0 in the main hand, the offhand, and the rest of the layout in slot order in its
	 * backpack. pickaxe=true adds a spare iron pickaxe (for digging after a far-away player) when the kit has none.
	 */
	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit, boolean pickaxe) {
		kit = canonical(kit);
		s.kit = kit;
		s.style = styleOf(kit);
		s.restyle();
		s.inventory.clear();
		s.kitCounts.clear();
		Hunger.fill(s); // a fresh kit comes with a full food bar, like the player's
		Layout l = layout(level, kit);
		EquipmentSlot[] armorSlots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
		for (int i = 0; i < 4; i++) bot.setItemSlot(armorSlots[i], l.armor[i].copy());
		bot.setItemSlot(EquipmentSlot.MAINHAND, l.slots[0].copy());
		bot.setItemSlot(EquipmentSlot.OFFHAND, l.offhand.copy());
		for (int i = 1; i < 36; i++) if (!l.slots[i].isEmpty()) BotInventory.add(s.inventory, l.slots[i].copy());
		boolean ownPick = false;
		for (ItemStack st : l.slots) ownPick |= st.is(net.minecraft.tags.ItemTags.PICKAXES);
		if (pickaxe && !ownPick) s.inventory.add(new E(level).of(Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 2));
	}

	/** Gives a built-in kit to a player in its exact slots, in the player's own order when they saved one (/kit). */
	public static void giveTo(ServerLevel level, ServerPlayer player, String kit) {
		kit = canonical(kit);
		Layout l = kr.hoyeon.practicekit.kit.KitLayouts.arrange(player, kit, layout(level, kit));
		var inv = player.getInventory();
		inv.clearContent();
		for (int i = 0; i < 36; i++) inv.setItem(i, l.slots[i].copy());
		player.setItemSlot(EquipmentSlot.OFFHAND, l.offhand.copy());
		player.setItemSlot(EquipmentSlot.HEAD, l.armor[0].copy());
		player.setItemSlot(EquipmentSlot.CHEST, l.armor[1].copy());
		player.setItemSlot(EquipmentSlot.LEGS, l.armor[2].copy());
		player.setItemSlot(EquipmentSlot.FEET, l.armor[3].copy());
		inv.setSelectedSlot(0);
		player.inventoryMenu.broadcastChanges();
	}

	/** Builds the slot layout of a built-in kit, slot for slot as in the MCPVP kit editor. */
	public static Layout layout(ServerLevel level, String kit) {
		E e = new E(level);
		Layout l = new Layout();
		switch (canonical(kit)) {
			case "sword" -> { // MCPVP Sword
				l.armor[0] = e.of(Items.DIAMOND_HELMET, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3);
				l.armor[1] = e.of(Items.DIAMOND_CHESTPLATE, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3);
				l.armor[2] = e.of(Items.DIAMOND_LEGGINGS, Enchantments.PROTECTION, 3, Enchantments.UNBREAKING, 3);
				l.armor[3] = e.of(Items.DIAMOND_BOOTS, Enchantments.PROTECTION, 3, Enchantments.UNBREAKING, 3);
				l.put(0, e.of(Items.DIAMOND_SWORD, Enchantments.UNBREAKING, 3));
			}
			case "onlysword" -> { // onlysword.xyz 온리소드
				armor(l, e, DIAMOND, 3, false);
				l.put(0, st(Items.DIAMOND_SWORD));
			}
			case "axe" -> { // MCPVP Axe: no enchantments anywhere
				for (int i = 0; i < 4; i++) l.armor[i] = st(DIAMOND[i]);
				l.row(0, st(Items.DIAMOND_SWORD), st(Items.DIAMOND_AXE), st(Items.BOW), st(Items.CROSSBOW));
				l.put(8, st(Items.ARROW, 6));
				l.off(st(Items.SHIELD));
			}
			case "mace", "firework_mace" -> { // MCPVP Mace: elytra in the kit, no rockets
				maceArmor(l, e);
				l.row(0, sharpSword(e), sharpAxe(e), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.WIND_CHARGE, 64),
					st(Items.ELYTRA), e.of(Items.MACE, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3), densityMace(e), shield(e));
				l.put(TOP, kit.equals("firework_mace") ? st(Items.FIREWORK_ROCKET, 64) : st(Items.WIND_CHARGE, 64));
				fill(l, TOP + 1, TOP + 7, Potions.STRONG_STRENGTH);
				l.put(TOP + 8, shulker(27, pot(Potions.STRONG_STRENGTH)));
				l.put(MID, st(Items.ENDER_PEARL, 16));
				fill(l, MID + 1, MID + 7, Potions.STRONG_SWIFTNESS);
				l.put(MID + 8, st(Items.GOLDEN_APPLE, 64));
				l.put(LOW, st(Items.ENDER_PEARL, 16));
				fill(l, LOW + 1, LOW + 4, Potions.STRONG_STRENGTH);
				fill(l, LOW + 5, LOW + 7, Potions.STRONG_SWIFTNESS);
				l.put(LOW + 8, st(Items.TOTEM_OF_UNDYING));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "spear_mace" -> { // MCPVP Spear Mace: no breach mace, no elytra
				maceArmor(l, e);
				l.row(0, sharpSword(e), sharpAxe(e), e.of(Items.NETHERITE_SPEAR, Enchantments.LUNGE, 3, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3),
					densityMace(e), st(Items.COOKED_BEEF, 64), st(Items.GOLDEN_APPLE, 64), st(Items.ENDER_PEARL, 16), st(Items.WIND_CHARGE, 64), shield(e));
				fill(l, TOP, TOP + 5, Potions.STRONG_STRENGTH);
				l.row(TOP + 6, st(Items.ENDER_PEARL, 16), st(Items.TOTEM_OF_UNDYING), pot(Potions.STRONG_STRENGTH));
				fill(l, MID, MID + 2, Potions.STRONG_STRENGTH);
				fill(l, MID + 3, MID + 5, Potions.STRONG_SWIFTNESS);
				l.row(MID + 6, st(Items.ENDER_PEARL, 16), st(Items.WIND_CHARGE, 64), pot(Potions.STRONG_SWIFTNESS));
				fill(l, LOW, LOW + 5, Potions.STRONG_SWIFTNESS);
				l.row(LOW + 6, st(Items.ENDER_PEARL, 16), st(Items.WIND_CHARGE, 64), shulker(27, pot(Potions.STRONG_STRENGTH)));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "uhc" -> { // MCPVP UHC
				l.armor[0] = e.of(Items.DIAMOND_HELMET, Enchantments.PROTECTION, 3);
				l.armor[1] = e.of(Items.DIAMOND_CHESTPLATE, Enchantments.PROTECTION, 2);
				l.armor[2] = e.of(Items.DIAMOND_LEGGINGS, Enchantments.PROTECTION, 2);
				l.armor[3] = e.of(Items.DIAMOND_BOOTS, Enchantments.PROTECTION, 3);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), e.of(Items.DIAMOND_AXE, Enchantments.EFFICIENCY, 3),
					st(Items.GOLDEN_APPLE, 8), new ItemStack(ModItems.GOLDEN_HEAD, 2), st(Items.OAK_PLANKS, 64), st(Items.WATER_BUCKET),
					st(Items.LAVA_BUCKET), e.of(Items.CROSSBOW, Enchantments.PIERCING, 1), st(Items.COBWEB, 8));
				l.row(TOP + 3, st(Items.WATER_BUCKET), st(Items.WATER_BUCKET), st(Items.WATER_BUCKET));
				l.put(TOP + 8, st(Items.ARROW, 10));
				l.put(MID + 4, st(Items.LAVA_BUCKET));
				l.put(MID + 8, e.of(Items.BOW, Enchantments.POWER, 1));
				l.put(LOW + 4, e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3));
				l.put(LOW + 8, st(Items.OAK_PLANKS, 64));
				l.off(st(Items.SHIELD));
			}
			case "shieldless_uhc" -> { // onlysword.xyz 심드리스 UHC
				armor(l, e, DIAMOND, 2, true);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3, Enchantments.UNBREAKING, 3), st(Items.BOW), st(Items.WATER_BUCKET),
					new ItemStack(ModItems.GOLDEN_HEAD, 2), st(Items.GOLDEN_APPLE, 6), st(Items.COBWEB, 8), st(Items.LAVA_BUCKET),
					st(Items.WATER_BUCKET), st(Items.COBBLESTONE, 64));
				l.put(TOP, st(Items.ARROW, 16));
				l.row(LOW, st(Items.DIAMOND_PICKAXE), st(Items.DIAMOND_AXE));
				l.row(LOW + 6, st(Items.LAVA_BUCKET), st(Items.WATER_BUCKET), st(Items.OAK_PLANKS, 64));
			}
			case "netherite_pot" -> { // MCPVP Netherite OP: healing 18, strength 6, swiftness 6, totem 3, xp 128, no fire resistance
				armor(l, e, NETHERITE, 4, true);
				for (ItemStack a : l.armor) e.add(a, Enchantments.MENDING, 1);
				l.put(0, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3));
				fill(l, 1, 5, Potions.STRONG_HEALING);
				l.row(6, pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS), st(Items.TOTEM_OF_UNDYING));
				fill(l, TOP, TOP + 3, Potions.STRONG_HEALING);
				fill(l, TOP + 4, TOP + 8, Potions.STRONG_STRENGTH);
				fill(l, MID, MID + 3, Potions.STRONG_HEALING);
				fill(l, MID + 4, MID + 8, Potions.STRONG_SWIFTNESS);
				fill(l, LOW, LOW + 4, Potions.STRONG_HEALING);
				l.row(LOW + 5, st(Items.EXPERIENCE_BOTTLE, 64), st(Items.EXPERIENCE_BOTTLE, 64), st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING));
				l.off(st(Items.GOLDEN_APPLE, 64));
			}
			case "diamond_pot" -> { // MCPVP Pot: healing 26, swiftness/strength/regeneration 3 each, steak 5
				armor(l, e, DIAMOND, 4, true);
				l.put(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3));
				fill(l, 1, 8, Potions.STRONG_HEALING);
				for (int row : new int[]{TOP, MID, LOW}) {
					fill(l, row, row + 5, Potions.STRONG_HEALING);
					l.row(row + 6, pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH), pot(Potions.LONG_REGENERATION));
				}
				l.off(st(Items.COOKED_BEEF, 5));
			}
			case "netherite" -> { // MCPVP SMP
				armor(l, e, NETHERITE, 4, true);
				for (ItemStack a : l.armor) e.add(a, Enchantments.MENDING, 1);
				e.add(l.armor[0], Enchantments.RESPIRATION, 3);
				e.add(l.armor[0], Enchantments.AQUA_AFFINITY, 1);
				e.add(l.armor[3], Enchantments.FEATHER_FALLING, 4);
				e.add(l.armor[3], Enchantments.SOUL_SPEED, 3);
				e.add(l.armor[3], Enchantments.DEPTH_STRIDER, 3);
				l.row(0, smpSword(e, true, true), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), smpAxe(e),
					st(Items.EXPERIENCE_BOTTLE, 64), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE), st(Items.TOTEM_OF_UNDYING));
				l.row(LOW, smpSword(e, true, false), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), pot(Potions.STRONG_STRENGTH),
					pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE), pot(Potions.LONG_FIRE_RESISTANCE));
				fill(l, MID, MID + 8, Potions.STRONG_SWIFTNESS);
				fill(l, TOP, TOP + 8, Potions.STRONG_STRENGTH);
				l.off(shield(e));
			}
			case "diamond" -> { // MCPVP Diamond SMP
				armor(l, e, DIAMOND, 4, true);
				for (ItemStack a : l.armor) e.add(a, Enchantments.MENDING, 1);
				e.add(l.armor[3], Enchantments.FEATHER_FALLING, 4);
				e.add(l.armor[3], Enchantments.DEPTH_STRIDER, 3);
				l.row(0, smpSword(e, false, false), e.of(Items.DIAMOND_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3),
					st(Items.COBWEB, 48), st(Items.ENDER_PEARL, 12), st(Items.GOLDEN_APPLE, 64), pot(Potions.STRONG_STRENGTH),
					st(Items.TOTEM_OF_UNDYING), pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE));
				l.row(TOP, e.of(Items.NETHERITE_PICKAXE, Enchantments.SILK_TOUCH, 1, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3,
						Enchantments.MENDING, 1), st(Items.OAK_LOG, 64), st(Items.WATER_BUCKET), st(Items.WATER_BUCKET), st(Items.WATER_BUCKET),
					st(Items.WATER_BUCKET));
				fill(l, TOP + 6, TOP + 8, Potions.STRONG_STRENGTH);
				fill(l, MID, MID + 6, Potions.STRONG_STRENGTH);
				l.row(MID + 7, pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE));
				l.row(LOW, st(Items.EXPERIENCE_BOTTLE, 64), st(Items.CHORUS_FRUIT, 3), pot(Potions.STRONG_STRENGTH), st(Items.GOLDEN_APPLE, 64));
				fill(l, LOW + 4, LOW + 6, Potions.STRONG_STRENGTH);
				l.row(LOW + 7, pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE));
				l.off(shield(e));
			}
			case "crystal" -> { // MCPVP Vanilla: the starter loadout of a new player kit
				crystalArmor(l, e);
				l.row(0, crystalSword(e), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.OBSIDIAN, 64),
					st(Items.END_CRYSTAL, 64), st(Items.RESPAWN_ANCHOR, 64), st(Items.GLOWSTONE, 64),
					loaded(e.of(Items.CROSSBOW, Enchantments.MULTISHOT, 1, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3),
						tipped(Potions.LONG_SLOW_FALLING, 1), 3),
					st(Items.TOTEM_OF_UNDYING));
				for (int row : new int[]{TOP, MID}) {
					l.row(row, st(Items.ENDER_PEARL, 16), st(Items.ENDER_PEARL, 16));
					for (int i = 2; i < 8; i++) l.put(row + i, st(Items.TOTEM_OF_UNDYING));
				}
				l.put(TOP + 8, e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3));
				l.put(MID + 8, netheritePick(e));
				l.row(LOW, st(Items.ENDER_PEARL, 16), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.OBSIDIAN, 64),
					st(Items.END_CRYSTAL, 64), st(Items.EXPERIENCE_BOTTLE, 64), st(Items.EXPERIENCE_BOTTLE, 64),
					tipped(Potions.LONG_SLOW_FALLING, 64), shield(e));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "tnt_cart" -> { // MCPVP Cart: 11 loose TNT carts + two shulker boxes of 27
				crystalArmor(l, e);
				l.row(0, crystalSword(e), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64),
					e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.PUNCH, 1, Enchantments.UNBREAKING, 3, Enchantments.INFINITY, 1),
					st(Items.OAK_LOG, 64), st(Items.COBWEB, 64), st(Items.RAIL, 64), carts(), carts());
				l.row(TOP, st(Items.ARROW, 64), st(Items.ENDER_PEARL, 16), st(Items.OAK_LOG, 64), st(Items.EXPERIENCE_BOTTLE, 64),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH), carts(), carts(), carts());
				l.row(MID, netheritePick(e), st(Items.ENDER_PEARL, 16), shulker(27, carts()), shulker(27, carts()),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH), carts(), carts(), carts());
				l.row(LOW, e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3),
					st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), pot(Potions.LONG_FIRE_RESISTANCE), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.STRONG_STRENGTH), carts(), carts(), carts());
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "creeper" -> { // MCPVP Creeper: chainmail, stone sword, lit creepers and TNT, wind charging potions
				for (int i = 0; i < 4; i++) l.armor[i] = e.of(CHAINMAIL[i], Enchantments.PROTECTION, 3);
				e.add(l.armor[3], Enchantments.FEATHER_FALLING, 4);
				l.row(0, e.of(Items.STONE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.KNOCKBACK, 2, Enchantments.UNBREAKING, 3),
					litEggs(64), litTnt(32), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.COBBLESTONE, 64), st(Items.SHIELD),
					st(Items.COBWEB, 32), e.of(Items.BOW, Enchantments.POWER, 1, Enchantments.PUNCH, 2));
				l.row(TOP, tipped(Potions.STRONG_SLOWNESS, 10), litEggs(64), pot(Potions.WIND_CHARGED), pot(Potions.WIND_CHARGED),
					st(Items.TOTEM_OF_UNDYING));
				fill(l, TOP + 5, TOP + 8, Potions.WIND_CHARGED);
				l.row(MID, tipped(Potions.STRONG_HARMING, 10), litEggs(64));
				fill(l, MID + 2, MID + 8, Potions.WIND_CHARGED);
				l.row(LOW, st(Items.WATER_BUCKET), litEggs(64), pot(Potions.WIND_CHARGED),
					e.of(Items.GOLDEN_PICKAXE, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3), e.of(Items.CROSSBOW, Enchantments.QUICK_CHARGE, 1),
					st(Items.ENDER_PEARL, 16), e.of(Items.STONE_AXE, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3),
					pot(Potions.WIND_CHARGED), st(Items.COBBLESTONE, 64));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "bow" -> { // MCPVP Bow: an Infinity bow and its one arrow
				for (int i = 0; i < 4; i++) l.armor[i] = e.of(IRON[i], Enchantments.PROJECTILE_PROTECTION, 1, Enchantments.UNBREAKING, 3);
				l.put(0, e.of(Items.BOW, Enchantments.UNBREAKING, 3, Enchantments.INFINITY, 1));
				l.put(8, st(Items.ARROW));
			}
			case "elytra" -> { // MCPVP Elytra: nothing worn but an unbreakable elytra
				ItemStack wings = st(Items.ELYTRA);
				wings.set(DataComponents.UNBREAKABLE, net.minecraft.util.Unit.INSTANCE);
				l.armor[1] = wings;
				l.row(0, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3),
					loaded(e.of(Items.CROSSBOW, Enchantments.PIERCING, 4, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3), tipped(Potions.STRONG_HARMING, 1), 1),
					loaded(e.of(Items.CROSSBOW, Enchantments.MULTISHOT, 1, Enchantments.QUICK_CHARGE, 3), tipped(Potions.STRONG_HARMING, 1), 3),
					st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64),
					e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.PUNCH, 2, Enchantments.UNBREAKING, 3, Enchantments.INFINITY, 1),
					st(Items.SHIELD), st(Items.FIREWORK_ROCKET, 24), st(Items.WIND_CHARGE, 64));
				l.row(TOP, tipped(Potions.STRONG_HARMING, 64), st(Items.ARROW), null, st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING),
					st(Items.TOTEM_OF_UNDYING));
				fill(l, TOP + 6, TOP + 8, Potions.STRONG_STRENGTH);
				l.row(MID + 3, pot(Potions.STRONG_STRENGTH), st(Items.FIREWORK_ROCKET, 12), st(Items.COBWEB, 64));
				fill(l, MID + 6, MID + 8, Potions.STRONG_STRENGTH);
				l.put(LOW, e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3));
				l.row(LOW + 4, st(Items.FIREWORK_ROCKET, 16), st(Items.OAK_PLANKS, 64));
				fill(l, LOW + 6, LOW + 8, Potions.STRONG_STRENGTH);
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "debuff" -> { // MCPVP Debuff (read from the kit overview: the exact inventory slots are ours)
				for (int i = 0; i < 4; i++) {
					ItemStack a = e.of(LEATHER[i], Enchantments.PROTECTION, 2);
					a.set(DataComponents.DYED_COLOR, new DyedItemColor(0x8932B8));
					l.armor[i] = a;
				}
				l.row(0, st(Items.WOODEN_SWORD), st(Items.CROSSBOW), drink(Potions.STRONG_SWIFTNESS), st(Items.ENDER_PEARL, 16),
					pot(Potions.STRONG_HARMING), pot(Potions.STRONG_POISON), pot(Potions.STRONG_SLOWNESS), drink(Potions.STRONG_HEALING),
					drink(Potions.LONG_REGENERATION));
				for (int row : new int[]{TOP, LOW}) {
					fill(l, row, row + 2, Potions.STRONG_HARMING);
					fill(l, row + 3, row + 4, Potions.STRONG_POISON);
					fill(l, row + 5, row + 6, Potions.STRONG_SLOWNESS);
					fill(l, row + 7, row + 8, Potions.STRONG_REGENERATION);
				}
				l.row(MID, drink(Potions.STRONG_HEALING), drink(Potions.STRONG_HEALING), drink(Potions.STRONG_HEALING), drink(Potions.STRONG_HEALING),
					drink(Potions.LONG_REGENERATION), drink(Potions.LONG_REGENERATION), drink(Potions.STRONG_SWIFTNESS),
					drink(Potions.STRONG_SWIFTNESS), st(Items.ARROW, 8));
				l.off(st(Items.GOLDEN_CARROT, 5));
			}
			case "trident" -> { // MCPVP Trident: turtle shell and gold armor, no sword, no shield
				l.armor[0] = st(Items.TURTLE_HELMET);
				l.armor[1] = e.of(Items.GOLDEN_CHESTPLATE, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3);
				l.armor[2] = e.of(Items.GOLDEN_LEGGINGS, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3);
				l.armor[3] = e.of(Items.GOLDEN_BOOTS, Enchantments.PROTECTION, 4, Enchantments.DEPTH_STRIDER, 3, Enchantments.UNBREAKING, 3);
				l.row(0, e.of(Items.TRIDENT, Enchantments.LOYALTY, 1, Enchantments.UNBREAKING, 3), e.of(Items.TRIDENT, Enchantments.RIPTIDE, 3, Enchantments.UNBREAKING, 3),
					st(Items.COBWEB, 8), goldHoe(e), st(Items.GOLDEN_APPLE, 6), st(Items.COBBLESTONE, 64), st(Items.SPONGE, 6),
					st(Items.PUFFERFISH_BUCKET), st(Items.WATER_BUCKET));
				l.row(TOP + 3, st(Items.WATER_BUCKET), st(Items.TOTEM_OF_UNDYING), st(Items.PUFFERFISH_BUCKET));
				l.row(MID + 3, st(Items.WATER_BUCKET), st(Items.WATER_BUCKET), st(Items.PUFFERFISH_BUCKET));
				l.row(LOW + 3, goldHoe(e), e.of(Items.SHEARS, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "og_vanilla" -> { // MCPVP OG Vanilla: diamond gear with a spare set, Infinity bow, 80 pearls, no healing
				armor(l, e, DIAMOND, 4, true);
				e.add(l.armor[0], Enchantments.RESPIRATION, 3);
				e.add(l.armor[0], Enchantments.AQUA_AFFINITY, 1);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3),
					e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.PUNCH, 2, Enchantments.INFINITY, 1),
					st(Items.DIAMOND_PICKAXE), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.ARROW),
					pot(Potions.LONG_FIRE_RESISTANCE), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH));
				for (int i = 0; i < 4; i++) l.put(TOP + i, l.armor[i].copy());
				l.row(TOP + 4, st(Items.ENDER_PEARL, 16), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_STRENGTH),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS));
				l.put(MID, st(Items.ENDER_PEARL, 16));
				fill(l, MID + 1, MID + 4, Potions.STRONG_STRENGTH);
				fill(l, MID + 5, MID + 8, Potions.STRONG_SWIFTNESS);
				l.row(LOW, st(Items.ENDER_PEARL, 16), st(Items.ENDER_PEARL, 16));
				fill(l, LOW + 2, LOW + 4, Potions.STRONG_STRENGTH);
				fill(l, LOW + 5, LOW + 7, Potions.STRONG_SWIFTNESS);
				l.put(LOW + 8, pot(Potions.LONG_FIRE_RESISTANCE));
				l.off(st(Items.GOLDEN_APPLE, 64));
			}
			case "early_game" -> {
				for (int i = 0; i < 4; i++) l.armor[i] = e.of(IRON[i], Enchantments.PROTECTION, 2);
				l.row(0, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 1), st(Items.IRON_AXE), st(Items.BOW), st(Items.CROSSBOW),
					st(Items.GOLDEN_APPLE, 4), st(Items.OAK_PLANKS, 64), st(Items.WATER_BUCKET), st(Items.LAVA_BUCKET),
					st(Items.COOKED_BEEF, 16));
				l.row(LOW, st(Items.IRON_PICKAXE), st(Items.IRON_SHOVEL), st(Items.ARROW, 16), null, null, st(Items.COBBLESTONE, 64),
					st(Items.WATER_BUCKET));
				l.off(st(Items.SHIELD));
			}
			case "late_game" -> {
				for (int i = 0; i < 4; i++) l.armor[i] = e.of(DIAMOND[i], Enchantments.PROTECTION, 2);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), st(Items.DIAMOND_AXE), e.of(Items.BOW, Enchantments.POWER, 3),
					e.of(Items.CROSSBOW, Enchantments.PIERCING, 1), st(Items.GOLDEN_APPLE, 8), st(Items.OAK_PLANKS, 64),
					st(Items.WATER_BUCKET), st(Items.LAVA_BUCKET), st(Items.COBWEB, 8));
				l.row(LOW, e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 3), e.of(Items.DIAMOND_SHOVEL, Enchantments.EFFICIENCY, 3),
					st(Items.ARROW, 16), st(Items.COOKED_BEEF, 16), null, st(Items.COBBLESTONE, 64), st(Items.WATER_BUCKET),
					st(Items.LAVA_BUCKET));
				l.put(MID + 6, st(Items.WATER_BUCKET));
				l.put(TOP + 6, st(Items.WATER_BUCKET));
				l.off(st(Items.SHIELD));
			}
			case "classic" -> { // Hypixel Classic Duels
				for (int i = 0; i < 4; i++) l.armor[i] = st(IRON[i]);
				l.row(0, st(Items.IRON_SWORD), st(Items.FISHING_ROD), st(Items.BOW), st(Items.ARROW, 8), st(Items.FLINT_AND_STEEL));
			}
			case "iron" -> {
				for (int i = 0; i < 4; i++) l.armor[i] = e.of(IRON[i], Enchantments.PROTECTION, 2);
				l.row(0, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 2, Enchantments.UNBREAKING, 3), e.of(Items.IRON_AXE, Enchantments.SHARPNESS, 2),
					st(Items.GOLDEN_APPLE, 4), st(Items.COOKED_BEEF, 16));
				l.off(shield(e));
			}
			default -> {
				// "none": bare hands
			}
		}
		return l;
	}

	private static ItemStack st(Item item) {
		return new ItemStack(item);
	}

	private static ItemStack st(Item item, int count) {
		return new ItemStack(item, count);
	}

	/** A splash potion (what every MCPVP pot kit uses). */
	private static ItemStack pot(Holder<Potion> potion) {
		return PotionContents.createItemStack(Items.SPLASH_POTION, potion);
	}

	/** A drinkable potion (Debuff). */
	private static ItemStack drink(Holder<Potion> potion) {
		return PotionContents.createItemStack(Items.POTION, potion);
	}

	/** One splash potion in each slot from {@code first} to {@code last} inclusive. */
	private static void fill(Layout l, int first, int last, Holder<Potion> potion) {
		for (int i = first; i <= last; i++) l.put(i, pot(potion));
	}

	/** One TNT minecart: they don't stack. */
	private static ItemStack carts() {
		return new ItemStack(Items.TNT_MINECART);
	}

	/** A shulker box holding {@code n} copies of a stack (MCPVP refill boxes). */
	private static ItemStack shulker(int n, ItemStack each) {
		List<ItemStack> in = new ArrayList<>();
		for (int i = 0; i < n; i++) in.add(each.copy());
		ItemStack box = st(Items.SHULKER_BOX);
		box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(in));
		return box;
	}

	/** A crossbow that is already loaded: {@code copies} of the arrow (3 for Multishot, like vanilla loading). */
	private static ItemStack loaded(ItemStack crossbow, ItemStack arrow, int copies) {
		List<ItemStack> ammo = new ArrayList<>();
		for (int i = 0; i < copies; i++) {
			ItemStack one = arrow.copyWithCount(1);
			// the extra Multishot arrows can't be picked up again (vanilla useAmmo)
			if (i > 0) one.set(DataComponents.INTANGIBLE_PROJECTILE, net.minecraft.util.Unit.INSTANCE);
			ammo.add(one);
		}
		//#if MC >= 26.1
		crossbow.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(ammo));
		//#else
		//$$ crossbow.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.of(ammo));
		//#endif
		return crossbow;
	}

	/** Creeper spawn eggs whose creeper comes out already lit (the egg's entity data: ignited). */
	public static ItemStack litEggs(int count) {
		ItemStack egg = st(Items.CREEPER_SPAWN_EGG, count);
		CompoundTag tag = new CompoundTag();
		tag.putBoolean("ignited", true);
		//#if MC >= 26.2
		egg.set(DataComponents.ENTITY_DATA, TypedEntityData.of(EntityTypes.CREEPER, tag));
		//#else
		//$$ egg.set(DataComponents.ENTITY_DATA, TypedEntityData.of(EntityType.CREEPER, tag));
		//#endif
		return egg;
	}

	/** TNT that is placed already lit (primed), see KitItems. */
	public static ItemStack litTnt(int count) {
		ItemStack tnt = st(Items.TNT, count);
		CompoundTag tag = new CompoundTag();
		tag.putBoolean(LIT_TNT_TAG, true);
		tnt.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
		return tnt;
	}

	public static boolean isLitTnt(ItemStack st) {
		return st.is(Items.TNT) && st.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBooleanOr(LIT_TNT_TAG, false);
	}

	private static ItemStack sharpSword(E e) {
		return e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack sharpAxe(E e) {
		return e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack densityMace(E e) {
		return e.of(Items.MACE, Enchantments.WIND_BURST, 1, Enchantments.DENSITY, 5, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack crystalSword(E e) {
		return e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.KNOCKBACK, 1, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack netheritePick(E e) {
		return e.of(Items.NETHERITE_PICKAXE, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack goldHoe(E e) {
		return e.of(Items.GOLDEN_HOE, Enchantments.KNOCKBACK, 2, Enchantments.EFFICIENCY, 5);
	}

	/** SMP sword: Sharpness V, Sweeping Edge III, Fire Aspect II, Unbreaking III (+ Knockback I on the first one). */
	private static ItemStack smpSword(E e, boolean netherite, boolean knockback) {
		ItemStack s = netherite
			? e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3)
			: e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3);
		if (knockback) e.add(s, Enchantments.KNOCKBACK, 1);
		return s;
	}

	private static ItemStack smpAxe(E e) {
		return e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.EFFICIENCY, 5, Enchantments.UNBREAKING, 3);
	}

	private static ItemStack tipped(Holder<Potion> potion, int count) {
		ItemStack st = PotionContents.createItemStack(Items.TIPPED_ARROW, potion);
		st.setCount(count);
		return st;
	}

	private static ItemStack shield(E e) {
		return e.of(Items.SHIELD, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	private static final Item[] LEATHER = {Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS};
	private static final Item[] CHAINMAIL = {Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS};
	private static final Item[] IRON = {Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
	private static final Item[] DIAMOND = {Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};
	private static final Item[] NETHERITE = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};

	/** A set with Protection {@code prot} on every piece (+ Unbreaking III). */
	private static void armor(Layout l, E e, Item[] set, int prot, boolean unbreaking) {
		for (int i = 0; i < 4; i++) {
			l.armor[i] = unbreaking ? e.of(set[i], Enchantments.PROTECTION, prot, Enchantments.UNBREAKING, 3) : e.of(set[i], Enchantments.PROTECTION, prot);
		}
	}

	/** Mace kits: netherite Protection IV only, Feather Falling IV boots. */
	private static void maceArmor(Layout l, E e) {
		armor(l, e, NETHERITE, 4, false);
		e.add(l.armor[3], Enchantments.FEATHER_FALLING, 4);
	}

	/** Crystal (MCPVP Vanilla) armor: Blast Protection IV + Swift Sneak leggings, utility helmet and boots. */
	private static void crystalArmor(Layout l, E e) {
		l.armor[0] = e.of(Items.NETHERITE_HELMET, Enchantments.PROTECTION, 4, Enchantments.RESPIRATION, 3, Enchantments.AQUA_AFFINITY, 1,
			Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
		l.armor[1] = e.of(Items.NETHERITE_CHESTPLATE, Enchantments.PROTECTION, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
		l.armor[2] = e.of(Items.NETHERITE_LEGGINGS, Enchantments.BLAST_PROTECTION, 4, Enchantments.SWIFT_SNEAK, 3, Enchantments.UNBREAKING, 3,
			Enchantments.MENDING, 1);
		l.armor[3] = e.of(Items.NETHERITE_BOOTS, Enchantments.PROTECTION, 4, Enchantments.FEATHER_FALLING, 4, Enchantments.SOUL_SPEED, 3,
			Enchantments.DEPTH_STRIDER, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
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
		if (has.test(Items.MACE)) {
			if (has.test(Items.NETHERITE_SPEAR) || has.test(Items.DIAMOND_SPEAR)) return "spear_mace";
			return has.test(Items.ELYTRA) && has.test(Items.FIREWORK_ROCKET) ? "firework_mace" : "mace";
		}
		// 1.15: an elytra worn as the only armor with rockets to fly on (MCPVP Elytra)
		if (bot.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA) && has.test(Items.FIREWORK_ROCKET)) return "elytra";
		// 1.15: splash harming / poison / slowness to throw at them (MCPVP Debuff)
		long debuffs = inv.stream().filter(st -> st.is(Items.SPLASH_POTION) && harmful(st)).count();
		if (debuffs >= 4) return "debuff";
		if (has.test(Items.LAVA_BUCKET) || has.test(Items.COBWEB) || has.test(ModItems.GOLDEN_HEAD)) return "uhc";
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
			case "elytra_mace" -> s.is(net.minecraft.tags.ItemTags.SWORDS);
			case "custom" -> s.is(net.minecraft.tags.ItemTags.SWORDS) || s.is(net.minecraft.tags.ItemTags.AXES)
				|| s.has(net.minecraft.core.component.DataComponents.PIERCING_WEAPON);
			// 1.13: the sword is the close-range weapon, the spear one for its reach band (see BotBrain#pickMelee)
			case "spear_mace" -> s.is(Items.NETHERITE_SPEAR) || s.is(net.minecraft.tags.ItemTags.SWORDS);
			case "none" -> false;
			default -> s.is(net.minecraft.tags.ItemTags.SWORDS);
		};
	}

	/** A potion with an effect that hurts whoever it lands on (harming, poison, slowness, weakness...). */
	public static boolean harmful(ItemStack st) {
		for (var inst : st.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
			if (inst.getEffect().value().getCategory() == net.minecraft.world.effect.MobEffectCategory.HARMFUL) return true;
		}
		return false;
	}

	/** The level of an enchantment on an item (0 when it has none). */
	public static int enchLevel(ItemStack s, ResourceKey<Enchantment> key) {
		var ench = s.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY);
		for (Holder<Enchantment> h : ench.keySet()) {
			if (h.is(key)) return ench.getLevel(h);
		}
		return 0;
	}

	public static boolean hasEnch(ItemStack s, ResourceKey<Enchantment> key) {
		for (Holder<Enchantment> h : s.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS,
			net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).keySet()) {
			if (h.is(key)) return true;
		}
		return false;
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
