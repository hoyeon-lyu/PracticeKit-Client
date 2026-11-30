package kr.hoyeon.practicekit.bot;

import kr.hoyeon.practicekit.item.ModItems;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in kits for /practicebot spawn and /kit load default.
 *
 * <p>1.7: every kit is a slot-exact {@link Layout}: hotbar 0-8, inventory 9-35 (27-35 is the row right above the
 * hotbar), offhand and armor. Contents follow MCPVP.CLUB (then Hypixel Duels, then the common loadout); positions
 * come from about 330 hotbars read off tier-test / duel videos and one full MCPVP-style SMP inventory, using the
 * convention seen there: refill stacks sit directly above the hotbar slot they refill. Players get the exact slots;
 * bots hold slot 0 and the offhand and carry the rest in slot order.
 */
public final class Kits {
	/** kit id -> Korean description shown in /practicebot kits */
	public static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();

	static {
		DESCRIPTIONS.put("none", "맨손");
		DESCRIPTIONS.put("sword", "소드 [MCPVP Sword]: 보호 I 다이아 + 날카 I 다이아 검");
		DESCRIPTIONS.put("axe", "도끼·방패 [MCPVP Shield]: 인챈트 없음. 핫바 도끼·검·석궁·활·화살, 왼손 방패");
		DESCRIPTIONS.put("diamond_pot", "다이아팟 [MCPVP Pot]: 날카 V 검, 신속·힘·치유 II 26·재생, 왼손 스테이크");
		DESCRIPTIONS.put("netherite_pot", "네더팟 [MCPVP Netherite Pot]: 날카 V·화염 II 검, 치유 II 21, 힘·신속·화염저항, 토템 3, 왼손 황금사과");
		DESCRIPTIONS.put("netherite", "SMP [MCPVP SMP]: 검 2·도끼·사과 128·진주 32·경험치 64, 힘·신속 각 12·화염저항 3, 토템 1, 왼손 방패");
		DESCRIPTIONS.put("diamond", "다이아 SMP [MCPVP Diamond SMP]: 검·도끼·진주·사과, 거미줄·조약돌 128, 물 2·용암 1, 힘·신속 각 9, 토템 1, 왼손 방패");
		DESCRIPTIONS.put("crystal", "크리스탈 [MCPVP Crystal]: 흑요석 128, 크리스탈 192, 발광석·앵커 128, 경험치병 192, 토템 17, 진주 32, 석궁·섬세한 손길 곡괭이");
		DESCRIPTIONS.put("mace", "일반 메이스 [MCPVP Mace, 겉날개 없음]: 검·도끼·밀도/관통 메이스, 돌풍구 128, 진주 64, 토템 2, 왼손 방패");
		DESCRIPTIONS.put("elytra_mace", "겉날개 메이스 [MCPVP Mace + 겉날개, 폭죽 없음]: 일반 메이스 구성 + 겉날개·돌풍구 64 더 (돌풍구로 떠서 활공 급강하)");
		DESCRIPTIONS.put("firework_mace", "폭죽 메이스 [MCPVP Mace + 겉날개 + 폭죽]: 일반 메이스 구성 + 겉날개·폭죽 64 (폭죽으로 올라가 활공 급강하)");
		DESCRIPTIONS.put("spear_mace", "스피어 메이스 [MCPVP Spear]: 검·돌진 III 창·밀도 메이스·도끼, 돌풍구 256, 진주 64, 토템 2, 왼손 방패");
		DESCRIPTIONS.put("tnt_cart", "카트 [MCPVP Cart]: TNT 수레 8(한 칸에 1개씩, 겹쳐지지 않음)·레일 192, 무한 활·관통 석궁 + 화살 128, 거미줄·판자·부싯돌, 토템 2(왼손), 진주 48");
		DESCRIPTIONS.put("creeper", "크리퍼 [MCPVP Creeper]: 크리퍼 알 128·부싯돌 2, 검·도끼, 거미줄 128, 진주 48, 토템 2, 왼손 방패");
		DESCRIPTIONS.put("bow", "활 [MCPVP Bow]: 발사체 보호 II 철 + 힘 V·밀치기 II 활 + 화살 64");
		DESCRIPTIONS.put("early_game", "얼리 게임 [MCPVP Early Game]: 철 장비, 활·석궁, 물 2·용암 1, 블록, 왼손 방패");
		DESCRIPTIONS.put("late_game", "레이트 게임 [MCPVP Late Game]: 다이아 장비, 날카 III 검, 힘 III 활, 물 4·용암 2, 거미줄 8, 왼손 방패");
		DESCRIPTIONS.put("uhc", "UHC [하이픽셀 UHC Duels]: 날카 III 검·낚싯대·힘 II 활, 황금사과 6 + 황금 머리 3, 물·용암 2, 판자 128");
		DESCRIPTIONS.put("classic", "클래식 [하이픽셀 Classic Duels]: 철 갑옷, 철 검·낚싯대·활·화살 8·부싯돌");
		DESCRIPTIONS.put("trident", "삼지창 [일반적 구성]: 충성·급류 삼지창, 다이아 검, 물 양동이 2, 왼손 방패");
		DESCRIPTIONS.put("iron", "철 [일반적 구성]: 보호 II 철, 날카 II 철 검·도끼, 사과 4, 왼손 방패");
	}

	/** Inventory rows by their first slot: the top row, the middle row and the row right above the hotbar. */
	private static final int TOP = 9, MID = 18, LOW = 27;

	/** A kit as it sits in a player inventory: 36 main slots (0-8 hotbar), offhand and armor (head..feet). */
	public static final class Layout {
		final ItemStack[] slots = new ItemStack[36];
		final ItemStack[] armor = {ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY};
		ItemStack offhand = ItemStack.EMPTY;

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

	/** The kit exactly as a player gets it (1.9: no spare pickaxe - bot and player start the same). */
	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit) {
		apply(level, bot, s, kit, false);
	}

	/**
	 * Equips a bot: armor, slot 0 in the main hand, the offhand, and the rest of the layout in slot order in its
	 * backpack. pickaxe=true adds a spare iron pickaxe (for digging after a far-away player) when the kit has none.
	 */
	public static void apply(ServerLevel level, LivingEntity bot, BotSettings s, String kit, boolean pickaxe) {
		s.kit = kit;
		s.style = styleOf(kit);
		s.restyle();
		s.inventory.clear();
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

	/** Gives a built-in kit to a player in its exact slots (clears the inventory first). */
	public static void giveTo(ServerLevel level, ServerPlayer player, String kit) {
		Layout l = layout(level, kit);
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

	/** Builds the slot layout of a built-in kit. Counts in comments are the MCPVP totals they add up to. */
	public static Layout layout(ServerLevel level, String kit) {
		E e = new E(level);
		Layout l = new Layout();
		switch (kit) {
			case "sword" -> { // MCPVP / MCTiers Sword
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 1, false, 0, false, false);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 1));
			}
			case "axe" -> { // MCPVP Shield / MCTiers Axe: no enchantments
				armor(l, e, DIAMOND, null, 0, false, 0, false, false);
				l.row(0, st(Items.DIAMOND_AXE), st(Items.DIAMOND_SWORD), st(Items.CROSSBOW), st(Items.BOW), st(Items.ARROW, 6));
				l.off(st(Items.SHIELD));
			}
			case "diamond_pot" -> { // MCPVP Pot: heal 26, speed 3, strength 3, regen 3, steak 5
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, false, false);
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH));
				fill(l, 3, 8, Potions.STRONG_HEALING);
				fill(l, LOW, LOW + 8, Potions.STRONG_HEALING);
				fill(l, MID, MID + 8, Potions.STRONG_HEALING);
				l.row(TOP, pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH),
					pot(Potions.STRONG_STRENGTH), pot(Potions.REGENERATION), pot(Potions.REGENERATION), pot(Potions.REGENERATION),
					pot(Potions.STRONG_HEALING), pot(Potions.STRONG_HEALING));
				l.off(st(Items.COOKED_BEEF, 5));
			}
			case "netherite_pot" -> { // MCPVP Netherite Pot: heal 21, str/speed/fire 3 each, totem 3, gapple 64, xp 128
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				l.row(0, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2, Enchantments.UNBREAKING, 3,
					Enchantments.MENDING, 1), st(Items.TOTEM_OF_UNDYING));
				fill(l, 2, 6, Potions.STRONG_HEALING);
				l.row(7, st(Items.EXPERIENCE_BOTTLE, 64), st(Items.TOTEM_OF_UNDYING));
				l.row(LOW, pot(Potions.STRONG_HEALING), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE));
				fill(l, LOW + 4, LOW + 7, Potions.STRONG_HEALING);
				l.put(LOW + 8, st(Items.TOTEM_OF_UNDYING));
				fill(l, MID, MID + 8, Potions.STRONG_HEALING);
				l.row(TOP, pot(Potions.STRONG_HEALING), pot(Potions.STRONG_HEALING), pot(Potions.STRONG_STRENGTH),
					pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE), pot(Potions.LONG_FIRE_RESISTANCE), st(Items.EXPERIENCE_BOTTLE, 64));
				l.off(st(Items.GOLDEN_APPLE, 64));
			}
			case "netherite" -> { // MCPVP SMP, slot for slot as in the in-game kit preview
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, true);
				l.row(0, smpSword(e, true, false), st(Items.GOLDEN_APPLE, 64), st(Items.ENDER_PEARL, 16), smpAxe(e, true),
					st(Items.EXPERIENCE_BOTTLE, 64), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE), st(Items.TOTEM_OF_UNDYING));
				l.row(LOW, smpSword(e, true, true), st(Items.GOLDEN_APPLE, 64), st(Items.ENDER_PEARL, 16), pot(Potions.STRONG_STRENGTH),
					pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.LONG_FIRE_RESISTANCE), pot(Potions.LONG_FIRE_RESISTANCE));
				fill(l, MID, MID + 8, Potions.STRONG_SWIFTNESS);
				fill(l, TOP, TOP + 8, Potions.STRONG_STRENGTH);
				l.off(shield(e));
			}
			case "diamond" -> { // MCPVP Diamond SMP (36 slots: no second sword so everything fits)
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, true, true);
				l.row(0, smpSword(e, false, false), st(Items.ENDER_PEARL, 16), smpAxe(e, false), st(Items.GOLDEN_APPLE, 64),
					st(Items.COBBLESTONE, 64), pot(Potions.STRONG_STRENGTH), st(Items.WATER_BUCKET), st(Items.COBWEB, 64),
					st(Items.TOTEM_OF_UNDYING));
				l.row(LOW, pot(Potions.STRONG_STRENGTH), st(Items.ENDER_PEARL, 16), st(Items.LAVA_BUCKET), st(Items.GOLDEN_APPLE, 64),
					st(Items.COBBLESTONE, 64), pot(Potions.STRONG_SWIFTNESS), st(Items.WATER_BUCKET), st(Items.COBWEB, 64),
					pot(Potions.LONG_FIRE_RESISTANCE));
				l.put(MID, st(Items.EXPERIENCE_BOTTLE, 64));
				fill(l, MID + 1, MID + 4, Potions.STRONG_STRENGTH);
				fill(l, MID + 5, MID + 8, Potions.STRONG_SWIFTNESS);
				fill(l, TOP, TOP + 2, Potions.STRONG_STRENGTH);
				fill(l, TOP + 3, TOP + 6, Potions.STRONG_SWIFTNESS);
				fill(l, TOP + 7, TOP + 8, Potions.LONG_FIRE_RESISTANCE);
				l.off(shield(e));
			}
			case "crystal" -> { // MCPVP Crystal (no mace, pearls 32, no empty slots): totem 17, xp 192, obsidian 128, crystal 192, anchor/glowstone 128, gapple 64
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, true);
				l.row(0, e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3,
						Enchantments.MENDING, 1), st(Items.OBSIDIAN, 64), st(Items.END_CRYSTAL, 64), st(Items.GLOWSTONE, 64),
					st(Items.TOTEM_OF_UNDYING), st(Items.RESPAWN_ANCHOR, 64), st(Items.GOLDEN_APPLE, 64), st(Items.ENDER_PEARL, 16),
					st(Items.EXPERIENCE_BOTTLE, 64));
				l.row(LOW, e.of(Items.CROSSBOW, Enchantments.QUICK_CHARGE, 3, Enchantments.PIERCING, 4, Enchantments.UNBREAKING, 3,
						Enchantments.MENDING, 1), st(Items.OBSIDIAN, 64), st(Items.END_CRYSTAL, 64), st(Items.TOTEM_OF_UNDYING),
					st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING), st(Items.ENDER_PEARL, 16),
					st(Items.EXPERIENCE_BOTTLE, 64));
				l.row(MID, st(Items.TOTEM_OF_UNDYING), tipped(Potions.LONG_SLOW_FALLING, 64), shield(e), st(Items.TOTEM_OF_UNDYING),
					st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING), st(Items.END_CRYSTAL, 64),
					st(Items.EXPERIENCE_BOTTLE, 64));
				l.row(TOP, e.of(Items.NETHERITE_PICKAXE, Enchantments.EFFICIENCY, 5, Enchantments.SILK_TOUCH, 1, Enchantments.UNBREAKING, 3,
						Enchantments.MENDING, 1), st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING), st(Items.TOTEM_OF_UNDYING),
					st(Items.TOTEM_OF_UNDYING), st(Items.RESPAWN_ANCHOR, 64), st(Items.TOTEM_OF_UNDYING), st(Items.GLOWSTONE, 64),
					st(Items.TOTEM_OF_UNDYING));
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "mace", "elytra_mace", "firework_mace" -> { // MCPVP Mace; the regular mace kit leaves out the elytra
				boolean elytra = !kit.equals("mace");
				boolean rockets = kit.equals("firework_mace");
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				ItemStack breach = e.of(Items.MACE, Enchantments.BREACH, 4, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
				l.row(0, netheriteSword(e), netheriteAxe(e), densityMace(e), st(Items.WIND_CHARGE, 64), st(Items.GOLDEN_APPLE, 64),
					st(Items.ENDER_PEARL, 16));
				if (elytra) {
					// no rockets: a second stack of wind charges in their place (they are what gets it into the air)
					l.row(6, st(rockets ? Items.FIREWORK_ROCKET : Items.WIND_CHARGE, 64),
						e.of(Items.ELYTRA, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1));
					l.put(LOW, breach);
				} else {
					l.put(6, breach);
				}
				l.put(8, st(Items.TOTEM_OF_UNDYING));
				l.row(LOW + 3, st(Items.WIND_CHARGE, 64), st(Items.GOLDEN_APPLE, 64), st(Items.ENDER_PEARL, 16));
				l.put(LOW + 8, st(Items.TOTEM_OF_UNDYING));
				l.put(MID + 5, st(Items.ENDER_PEARL, 16));
				l.put(TOP + 5, st(Items.ENDER_PEARL, 16));
				l.off(shield(e));
			}
			case "spear_mace" -> { // MCPVP Spear: wind 256, pearl 64, totem 2, gapple 64, steak 64
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 0, true, false);
				l.row(0, netheriteSword(e), e.of(Items.NETHERITE_SPEAR, Enchantments.SHARPNESS, 5, Enchantments.LUNGE, 3, Enchantments.UNBREAKING, 3),
					densityMace(e), st(Items.WIND_CHARGE, 64), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), netheriteAxe(e),
					st(Items.COOKED_BEEF, 64), st(Items.TOTEM_OF_UNDYING));
				for (int row : new int[]{LOW, MID, TOP}) l.row(row + 3, st(Items.WIND_CHARGE, 64), st(Items.ENDER_PEARL, 16));
				l.put(LOW + 8, st(Items.TOTEM_OF_UNDYING));
				l.off(shield(e));
			}
			case "tnt_cart" -> { // MCPVP Cart: totem in the offhand, rails 192, 8 single TNT carts, pearls 48, arrows 128
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, false);
				l.row(0, netheriteSword(e), e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.FLAME, 1, Enchantments.PUNCH, 2,
						Enchantments.INFINITY, 1, Enchantments.UNBREAKING, 3),
					e.of(Items.CROSSBOW, Enchantments.PIERCING, 4, Enchantments.QUICK_CHARGE, 3, Enchantments.UNBREAKING, 3),
					st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64), st(Items.RAIL, 64), carts(), st(Items.COBWEB, 64),
					st(Items.FLINT_AND_STEEL));
				// arrows for the crossbow (the Infinity bow needs only one): 64 right above the crossbow, 64 more beside
				l.row(LOW, st(Items.ARROW, 64), st(Items.EXPERIENCE_BOTTLE, 64), st(Items.ARROW, 64), st(Items.ENDER_PEARL, 16), st(Items.GOLDEN_APPLE, 64),
					st(Items.RAIL, 64), carts(), st(Items.OAK_PLANKS, 64), st(Items.TOTEM_OF_UNDYING));
				l.row(MID, pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_STRENGTH),
					st(Items.ENDER_PEARL, 16), st(Items.EXPERIENCE_BOTTLE, 64), st(Items.RAIL, 64), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_SWIFTNESS));
				// the carts don't stack: one per slot, the rest of the top row
				l.row(TOP, pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE),
					carts(), carts(), carts(), carts(), carts(), carts());
				l.off(st(Items.TOTEM_OF_UNDYING));
			}
			case "creeper" -> { // MCPVP Creeper: eggs 128, cobweb 128, pearls 48, gapple 128, xp 128
				armor(l, e, NETHERITE, Enchantments.PROTECTION, 4, true, 2, true, false);
				l.row(0, netheriteSword(e), st(Items.CREEPER_SPAWN_EGG, 64), st(Items.FLINT_AND_STEEL), st(Items.ENDER_PEARL, 16),
					st(Items.GOLDEN_APPLE, 64), st(Items.COBWEB, 64), st(Items.OAK_PLANKS, 64), netheriteAxe(e), st(Items.TOTEM_OF_UNDYING));
				l.row(LOW + 1, st(Items.CREEPER_SPAWN_EGG, 64), st(Items.FLINT_AND_STEEL), st(Items.ENDER_PEARL, 16),
					st(Items.GOLDEN_APPLE, 64), st(Items.COBWEB, 64));
				l.put(LOW + 8, st(Items.TOTEM_OF_UNDYING));
				l.row(MID, st(Items.EXPERIENCE_BOTTLE, 64), st(Items.EXPERIENCE_BOTTLE, 64), null, st(Items.ENDER_PEARL, 16),
					pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE));
				l.row(TOP + 4, pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_STRENGTH), pot(Potions.STRONG_SWIFTNESS),
					pot(Potions.STRONG_SWIFTNESS), pot(Potions.LONG_FIRE_RESISTANCE));
				l.off(shield(e));
			}
			case "bow" -> { // MCPVP Bow: nothing but the bow and arrows
				armor(l, e, IRON, Enchantments.PROJECTILE_PROTECTION, 2, false, 0, false, false);
				l.row(0, e.of(Items.BOW, Enchantments.POWER, 5, Enchantments.PUNCH, 2), st(Items.ARROW, 64));
			}
			case "early_game" -> { // MCPVP Early Game
				armor(l, e, IRON, Enchantments.PROTECTION, 2, false, 0, false, false);
				l.row(0, e.of(Items.IRON_SWORD, Enchantments.SHARPNESS, 1), st(Items.IRON_AXE), st(Items.BOW), st(Items.CROSSBOW),
					st(Items.GOLDEN_APPLE, 4), st(Items.OAK_PLANKS, 64), st(Items.WATER_BUCKET), st(Items.LAVA_BUCKET),
					st(Items.COOKED_BEEF, 16));
				l.row(LOW, st(Items.IRON_PICKAXE), st(Items.IRON_SHOVEL), st(Items.ARROW, 16), null, null, st(Items.COBBLESTONE, 64),
					st(Items.WATER_BUCKET));
				l.off(st(Items.SHIELD));
			}
			case "late_game" -> { // MCPVP Late Game: water 4, lava 2, no pearls or totems
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 2, false, 0, false, false);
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
			case "uhc" -> { // Hypixel UHC Duels (MCPVP has no UHC kit)
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 2, false, 0, false, false);
				ItemStack chest = st(Items.DIAMOND_CHESTPLATE);
				e.add(chest, Enchantments.PROJECTILE_PROTECTION, 2);
				l.armor[1] = chest;
				l.row(0, e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 3), st(Items.FISHING_ROD), e.of(Items.BOW, Enchantments.POWER, 2),
					new ItemStack(ModItems.GOLDEN_HEAD, 3), st(Items.GOLDEN_APPLE, 6), st(Items.OAK_PLANKS, 64), st(Items.WATER_BUCKET),
					st(Items.LAVA_BUCKET), st(Items.DIAMOND_AXE));
				l.row(LOW, e.of(Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 5), st(Items.ARROW, 16), null, null, null,
					st(Items.OAK_PLANKS, 64), st(Items.WATER_BUCKET), st(Items.LAVA_BUCKET));
			}
			case "classic" -> { // Hypixel Classic Duels
				armor(l, e, IRON, null, 0, false, 0, false, false);
				l.row(0, st(Items.IRON_SWORD), st(Items.FISHING_ROD), st(Items.BOW), st(Items.ARROW, 8), st(Items.FLINT_AND_STEEL));
			}
			case "trident" -> { // no MCPVP/Hypixel kit: the usual loyalty + riptide loadout
				armor(l, e, DIAMOND, Enchantments.PROTECTION, 4, true, 0, false, false);
				l.row(0, e.of(Items.TRIDENT, Enchantments.LOYALTY, 3, Enchantments.CHANNELING, 1, Enchantments.IMPALING, 5, Enchantments.UNBREAKING, 3),
					e.of(Items.TRIDENT, Enchantments.RIPTIDE, 3, Enchantments.UNBREAKING, 3),
					e.of(Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3), st(Items.WATER_BUCKET),
					st(Items.WATER_BUCKET), st(Items.GOLDEN_APPLE, 8), pot(Potions.STRONG_SWIFTNESS), pot(Potions.STRONG_STRENGTH));
				l.off(shield(e));
			}
			case "iron" -> { // no MCPVP/Hypixel kit: the usual iron practice loadout
				armor(l, e, IRON, Enchantments.PROTECTION, 2, false, 0, false, false);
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

	private static ItemStack pot(Holder<Potion> potion) {
		return PotionContents.createItemStack(Items.SPLASH_POTION, potion);
	}

	/** One splash potion in each slot from {@code first} to {@code last} inclusive. */
	private static void fill(Layout l, int first, int last, Holder<Potion> potion) {
		for (int i = first; i <= last; i++) l.put(i, pot(potion));
	}

	/** TNT minecarts don't stack in vanilla; MCPVP hands them out in 64s, so this stack allows 64. */
	/** One TNT minecart: they don't stack (1.9; before, the kit made them stack to 64, which the game never does). */
	private static ItemStack carts() {
		return new ItemStack(Items.TNT_MINECART);
	}

	private static ItemStack netheriteSword(E e) {
		return e.of(Items.NETHERITE_SWORD, Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	private static ItemStack netheriteAxe(E e) {
		return e.of(Items.NETHERITE_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	private static ItemStack densityMace(E e) {
		return e.of(Items.MACE, Enchantments.DENSITY, 5, Enchantments.WIND_BURST, 3, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	/** SMP sword: Sharpness V + Fire Aspect II (+ Knockback I on the second one). */
	private static ItemStack smpSword(E e, boolean netherite, boolean knockback) {
		ItemStack s = e.of(netherite ? Items.NETHERITE_SWORD : Items.DIAMOND_SWORD, Enchantments.SHARPNESS, 5, Enchantments.FIRE_ASPECT, 2,
			Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
		if (knockback) e.add(s, Enchantments.KNOCKBACK, 1);
		return s;
	}

	private static ItemStack smpAxe(E e, boolean netherite) {
		return e.of(netherite ? Items.NETHERITE_AXE : Items.DIAMOND_AXE, Enchantments.SHARPNESS, 5, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	private static ItemStack tipped(Holder<Potion> potion, int count) {
		ItemStack st = PotionContents.createItemStack(Items.TIPPED_ARROW, potion);
		st.setCount(count);
		return st;
	}

	private static ItemStack shield(E e) {
		return e.of(Items.SHIELD, Enchantments.UNBREAKING, 3, Enchantments.MENDING, 1);
	}

	private static final Item[] IRON = {Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS};
	private static final Item[] DIAMOND = {Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS};
	private static final Item[] NETHERITE = {Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS};

	/**
	 * Armor set. type/lvl: the protection on every piece (Protection, or Projectile Protection for bow); ff: Feather
	 * Falling IV boots; blast: Blast Protection IV instead on 1 = leggings, 2 = leggings and boots; mending: Mending
	 * too; utility: SMP extras (Respiration III + Aqua Affinity helmet, Swift Sneak III leggings, Depth Strider III
	 * boots). Unbreaking III on maxed pieces. Only enchantment combinations vanilla allows.
	 */
	private static void armor(Layout l, E e, Item[] set, ResourceKey<Enchantment> type, int lvl, boolean ff, int blast,
							  boolean mending, boolean utility) {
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
			l.armor[i] = st;
		}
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
			return !has.test(Items.ELYTRA) ? "mace" : has.test(Items.FIREWORK_ROCKET) ? "firework_mace" : "elytra_mace";
		}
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
			case "custom" -> s.is(net.minecraft.tags.ItemTags.SWORDS) || s.is(net.minecraft.tags.ItemTags.AXES)
				|| s.has(net.minecraft.core.component.DataComponents.PIERCING_WEAPON);
			// 1.13: the sword is the close-range weapon, the spear one for its reach band (see BotBrain#pickMelee)
			case "spear_mace" -> s.is(Items.NETHERITE_SPEAR) || s.is(net.minecraft.tags.ItemTags.SWORDS);
			case "none" -> false;
			default -> s.is(net.minecraft.tags.ItemTags.SWORDS);
		};
	}

	/** True when the stack carries the given enchantment (any level). */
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
