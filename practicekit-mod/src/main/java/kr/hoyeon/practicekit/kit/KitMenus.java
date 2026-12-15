package kr.hoyeon.practicekit.kit;

import it.unimi.dsi.fastutil.objects.ReferenceSortedSets;
import kr.hoyeon.practicekit.bot.Kits;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
//#if MC >= 26.1
import net.minecraft.world.inventory.ContainerInput;
//#else
//$$ import net.minecraft.world.inventory.ClickType;
//#endif
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.TooltipDisplay;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * /kit menus in the style of MCPVP.CLUB (1.15).
 *
 * <p>Select Kit: a 5-row chest - border panes, seven kits in the second row, one in the middle of the third,
 * more in the fourth, and the "Kit Pages" disc in the middle of the bottom row (Main Kits / Subtiers / Other).
 * Left click a kit: Edit Layout. Right click: get the kit. The book (Custom) lists the kits saved with /kit save.
 *
 * <p>Edit Layout: a 6-row chest - top row back, get kit, the armor (fixed), the off hand slot, reset and close;
 * then the inventory rows as they are in the inventory screen (top, middle, bottom), a separator, and the hotbar.
 * Items are moved by clicking (one whole stack at a time); the order is saved per player and kit when the
 * menu closes and is used whenever the kit is given (/kit load default, /kit menu, battlefields).
 */
public final class KitMenus {
	private static final String SRC = "practicekit_kit_slot", PLACEHOLDER = "practicekit_placeholder";
	private static final List<Runnable> LATER = new ArrayList<>();

	/** Pages of the select menu: kits for the second row, the middle, and the fourth row (slot by column 1-7). */
	private record Page(String name, Item border, Item middle, String[] top, String center, String[] bottom) {
	}

	private static final Page[] PAGES = {
		new Page("Main Kits", glass("blue"), glass("light_blue"),
			new String[]{"sword", "axe", "mace", "uhc", "netherite_pot", "diamond_pot", "netherite"}, "crystal",
			new String[]{kr.hoyeon.practicekit.compat.Spears.AVAILABLE ? "spear_mace" : null, null, null, null, null, null, "#custom"}),
		new Page("Subtiers", glass("green"), glass("lime"),
			new String[]{"tnt_cart", "diamond", "creeper", "bow", "elytra", "debuff", "trident"}, "og_vanilla",
			new String[]{null, null, null, null, null, null, null}),
		new Page("Other", glass("orange"), glass("yellow"),
			new String[]{"firework_mace", "onlysword", "shieldless_uhc", "early_game", "late_game", "classic", "iron"}, "none",
			new String[]{null, null, null, null, null, null, null}),
	};

	private static final Map<String, String> NAMES = Map.ofEntries(
		Map.entry("sword", "Sword"), Map.entry("axe", "Axe"), Map.entry("mace", "Mace"), Map.entry("uhc", "UHC"),
		Map.entry("netherite_pot", "Netherite OP"), Map.entry("diamond_pot", "Pot"), Map.entry("netherite", "SMP"),
		Map.entry("crystal", "Vanilla"), Map.entry("spear_mace", "Spear Mace"), Map.entry("tnt_cart", "Cart"),
		Map.entry("diamond", "Diamond SMP"), Map.entry("creeper", "Creeper"), Map.entry("bow", "Bow"), Map.entry("elytra", "Elytra"),
		Map.entry("debuff", "Debuff"), Map.entry("trident", "Trident"), Map.entry("og_vanilla", "OG Vanilla"),
		Map.entry("firework_mace", "Firework Mace"), Map.entry("onlysword", "OnlySword"), Map.entry("shieldless_uhc", "Shieldless UHC"),
		Map.entry("early_game", "Early Game"), Map.entry("late_game", "Late Game"), Map.entry("classic", "Classic"),
		Map.entry("iron", "Iron"), Map.entry("none", "None"));

	private KitMenus() {
	}

	public static void init() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (LATER.isEmpty()) return;
			List<Runnable> run = new ArrayList<>(LATER);
			LATER.clear();
			run.forEach(Runnable::run);
		});
	}

	/** Menus open one tick later: never from inside another menu's click. */
	private static void later(Runnable r) {
		LATER.add(r);
	}

	public static String displayName(String kit) {
		return NAMES.getOrDefault(kit, kit);
	}

	// ------------------------------------------------------------------ opening

	public static void openSelect(ServerPlayer player, int page) {
		int p = Math.floorMod(page, PAGES.length);
		player.openMenu(new SimpleMenuProvider((id, inv, pl) -> new SelectMenu(id, inv, p), title("Select Kit")));
	}

	public static void openCustom(ServerPlayer player) {
		player.openMenu(new SimpleMenuProvider((id, inv, pl) -> new CustomMenu(id, inv, (ServerPlayer) pl), title("Custom Kits")));
	}

	public static void openEditor(ServerPlayer player, String kit, int backPage) {
		openEditor(player, kit, backPage, null);
	}

	/** 2.6: the editor opened from elsewhere (the arena waiting room): "back" runs {@code back} instead. */
	public static void openEditor(ServerPlayer player, String kit, Runnable back) {
		openEditor(player, kit, 0, back);
	}

	private static void openEditor(ServerPlayer player, String kit, int backPage, Runnable back) {
		String k = Kits.canonical(kit);
		player.openMenu(new SimpleMenuProvider((id, inv, pl) -> new EditMenu(id, inv, (ServerPlayer) pl, k, backPage, back),
			title("🛠 Edit Layout (" + displayName(k) + ")")));
	}

	// ------------------------------------------------------------------ items

	public static MutableComponent plain(String text, ChatFormatting... style) {
		return Component.literal(text).withStyle(s -> s.withItalic(false)).withStyle(style);
	}

	/**
	 * A menu window's title (1.18/2.0): white with a dark shadow, so it reads on the plain light gray window as
	 * well as on dark resource packs.
	 */
	public static net.minecraft.network.chat.MutableComponent title(String text) {
		return Component.literal(text).withStyle(st -> st.withColor(net.minecraft.ChatFormatting.WHITE).withShadowColor(0xFF3F3F3F));
	}

	public static ItemStack named(ItemStack st, Component name, List<Component> lore) {
		st.set(DataComponents.CUSTOM_NAME, name);
		if (!lore.isEmpty()) st.set(DataComponents.LORE, new ItemLore(lore));
		TooltipDisplay hide = TooltipDisplay.DEFAULT;
		for (var type : List.of(DataComponents.ENCHANTMENTS, DataComponents.POTION_CONTENTS, DataComponents.JUKEBOX_PLAYABLE,
			DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.UNBREAKABLE)) hide = hide.withHidden(type, true);
		st.set(DataComponents.TOOLTIP_DISPLAY, hide);
		return st;
	}

	/** A stained glass pane by color (looked up by id: the item constants differ between game versions). */
	public static Item glass(String color) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
			net.minecraft.resources.Identifier.withDefaultNamespace(color + "_stained_glass_pane"));
	}

	public static ItemStack pane(Item item) {
		ItemStack st = new ItemStack(item);
		//#if MC >= 26.4
		//$$ st.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(TooltipDisplay.DEFAULT.splitLines(), true, ReferenceSortedSets.emptySet()));
		//#else
		st.set(DataComponents.TOOLTIP_DISPLAY, new TooltipDisplay(true, ReferenceSortedSets.emptySet()));
		//#endif
		return st;
	}

	/** The plain item a kit is shown as. */
	public static ItemStack kitItem(String kit) {
		return switch (kit) {
			case "sword" -> new ItemStack(Items.DIAMOND_SWORD);
			case "axe" -> new ItemStack(Items.DIAMOND_AXE);
			case "mace" -> new ItemStack(Items.MACE);
			case "uhc" -> new ItemStack(Items.GOLDEN_APPLE);
			case "netherite_pot" -> new ItemStack(Items.NETHERITE_HELMET);
			case "diamond_pot" -> PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING);
			case "netherite" -> new ItemStack(Items.NETHERITE_SWORD);
			case "crystal" -> new ItemStack(Items.END_CRYSTAL);
			// before 1.21.11 there is no spear item (a stored "spear_mace" battlefield is shown as the mace kit it plays as)
			case "spear_mace" -> kr.hoyeon.practicekit.compat.Spears.AVAILABLE ? new ItemStack(Items.NETHERITE_SPEAR) : new ItemStack(Items.MACE);
			case "tnt_cart" -> new ItemStack(Items.TNT_MINECART);
			case "diamond" -> new ItemStack(Items.DIAMOND_CHESTPLATE);
			case "creeper" -> new ItemStack(Items.CREEPER_SPAWN_EGG);
			case "bow" -> new ItemStack(Items.BOW);
			case "elytra" -> new ItemStack(Items.ELYTRA);
			case "debuff" -> PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_POISON);
			case "trident" -> new ItemStack(Items.TRIDENT);
			case "og_vanilla" -> new ItemStack(Items.DIAMOND_HELMET);
			case "firework_mace" -> new ItemStack(Items.FIREWORK_ROCKET);
			case "onlysword" -> new ItemStack(Items.IRON_SWORD);
			case "shieldless_uhc" -> new ItemStack(Items.LAVA_BUCKET);
			case "early_game" -> new ItemStack(Items.IRON_PICKAXE);
			case "late_game" -> new ItemStack(Items.DIAMOND_PICKAXE);
			case "classic" -> new ItemStack(Items.FISHING_ROD);
			case "iron" -> new ItemStack(Items.IRON_CHESTPLATE);
			default -> new ItemStack(Items.FEATHER);
		};
	}

	private static ItemStack kitIcon(String kit) {
		ItemStack base = kitItem(kit);
		List<Component> lore = new ArrayList<>();
		for (String line : wrap(Kits.DESCRIPTIONS.getOrDefault(kit, ""), 34)) lore.add(plain(line, ChatFormatting.GRAY));
		lore.add(Component.empty());
		lore.add(plain("ℹ 좌클릭: 배치 편집 (Edit Layout)", ChatFormatting.YELLOW));
		lore.add(plain("ℹ 우클릭: 키트 받기", ChatFormatting.YELLOW));
		return named(base, plain(displayName(kit), ChatFormatting.AQUA, ChatFormatting.BOLD), lore);
	}

	public static List<String> wrap(String text, int width) {
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : text.split(" ")) {
			if (line.length() > 0 && line.length() + 1 + word.length() > width) {
				out.add(line.toString());
				line.setLength(0);
			}
			if (line.length() > 0) line.append(' ');
			line.append(word);
		}
		if (line.length() > 0) out.add(line.toString());
		return out;
	}

	private static ItemStack pagesDisc(int page) {
		List<Component> lore = new ArrayList<>();
		for (int i = 0; i < PAGES.length; i++) {
			lore.add(i == page ? plain("▶ " + PAGES[i].name(), ChatFormatting.GREEN) : plain("  " + PAGES[i].name(), ChatFormatting.GRAY));
		}
		lore.add(Component.empty());
		lore.add(plain("좌클릭: 다음 쪽 · 우클릭: 이전 쪽", ChatFormatting.YELLOW));
		return named(new ItemStack(Items.MUSIC_DISC_CAT), plain("Kit Pages", ChatFormatting.GOLD, ChatFormatting.BOLD), lore);
	}

	private static void click(ServerPlayer player) {
		player.level().playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.4F, 1F);
	}

	// ------------------------------------------------------------------ menus

	/** A chest menu nobody can take items out of: every click is ours to handle. */
	private abstract static class LockedMenu extends ChestMenu implements kr.hoyeon.practicekit.ui.ServerMenu {
		final SimpleContainer box;

		LockedMenu(MenuType<?> type, int id, Inventory inv, int rows) {
			this(type, id, inv, new SimpleContainer(rows * 9), rows);
		}

		private LockedMenu(MenuType<?> type, int id, Inventory inv, SimpleContainer box, int rows) {
			super(type, id, inv, box, rows);
			this.box = box;
		}

		@Override
		public ItemStack quickMoveStack(Player player, int slot) {
			return ItemStack.EMPTY;
		}

		@Override
		public boolean stillValid(Player player) {
			return true;
		}

		@Override
		//#if MC >= 26.1
		public void clicked(int slot, int button, ContainerInput input, Player player) {
		//#else
		//$$ public void clicked(int slot, int button, ClickType input, Player player) {
		//#endif
			if (player instanceof ServerPlayer sp) onClick(sp, slot, button, input);
			// whatever the client guessed is put right by the next sync
		}

		//#if MC >= 26.1
		abstract void onClick(ServerPlayer player, int slot, int button, ContainerInput input);
		//#else
		//$$ abstract void onClick(ServerPlayer player, int slot, int button, ClickType input);
		//#endif
	}

	private static final class SelectMenu extends LockedMenu {
		private final int page;
		private final String[] kitAt = new String[45];

		SelectMenu(int id, Inventory inv, int page) {
			super(MenuType.GENERIC_9x5, id, inv, 5);
			this.page = page;
			Page p = PAGES[page];
			for (int i = 0; i < 45; i++) box.setItem(i, pane(p.border()));
			for (int c = 1; c <= 3; c++) box.setItem(18 + c, pane(p.middle()));
			for (int c = 5; c <= 7; c++) box.setItem(18 + c, pane(p.middle()));
			for (int c = 1; c <= 7; c++) {
				put(9 + c, p.top()[c - 1]);
				put(27 + c, p.bottom()[c - 1]);
			}
			put(22, p.center());
			box.setItem(40, pagesDisc(page));
		}

		private void put(int slot, String kit) {
			if (kit == null) {
				box.setItem(slot, ItemStack.EMPTY);
			} else if (kit.equals("#custom")) {
				box.setItem(slot, named(new ItemStack(Items.BOOK), plain("Custom", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
					List.of(plain("/kit save 로 저장한 키트", ChatFormatting.GRAY), Component.empty(), plain("ℹ 클릭: 열기", ChatFormatting.YELLOW))));
				kitAt[slot] = kit;
			} else {
				box.setItem(slot, kitIcon(kit));
				kitAt[slot] = kit;
			}
		}

		@Override
		//#if MC >= 26.1
		void onClick(ServerPlayer player, int slot, int button, ContainerInput input) {
			if (input != ContainerInput.PICKUP || slot < 0 || slot >= 45) return;
		//#else
		//$$ void onClick(ServerPlayer player, int slot, int button, ClickType input) {
		//$$ 	if (input != ClickType.PICKUP || slot < 0 || slot >= 45) return;
		//#endif
			if (slot == 40) {
				click(player);
				int next = page + (button == 1 ? -1 : 1);
				later(() -> openSelect(player, next));
				return;
			}
			String kit = kitAt[slot];
			if (kit == null) return;
			click(player);
			if (kit.equals("#custom")) {
				later(() -> openCustom(player));
			} else if (button == 1) {
				later(() -> {
					player.closeContainer();
					give(player, kit);
				});
			} else {
				later(() -> openEditor(player, kit, page));
			}
		}
	}

	private static void give(ServerPlayer player, String kit) {
		Kits.giveTo((ServerLevel) player.level(), player, kit);
		player.sendSystemMessage(Component.translatable("command.practicekit.kit.loaded_default", kit));
	}

	/** The kits saved with /kit save, as books. */
	private static final class CustomMenu extends LockedMenu {
		private final String[] nameAt = new String[45];

		CustomMenu(int id, Inventory inv, ServerPlayer player) {
			super(MenuType.GENERIC_9x5, id, inv, 5);
			for (int i = 0; i < 45; i++) box.setItem(i, pane(glass("purple")));
			List<String> names = PlayerKits.list(player.level().getServer());
			int n = 0;
			for (int row = 1; row <= 3; row++) {
				for (int c = 1; c <= 7; c++) {
					int slot = row * 9 + c;
					if (n < names.size()) {
						String name = names.get(n++);
						nameAt[slot] = name;
						box.setItem(slot, named(new ItemStack(Items.WRITABLE_BOOK), plain(name, ChatFormatting.LIGHT_PURPLE),
							List.of(plain("ℹ 클릭: 키트 받기 (/kit load " + name + ")", ChatFormatting.YELLOW))));
					} else {
						box.setItem(slot, ItemStack.EMPTY);
					}
				}
			}
			if (names.isEmpty()) {
				box.setItem(22, named(new ItemStack(Items.PAPER), plain("저장된 키트 없음", ChatFormatting.GRAY),
					List.of(plain("/kit save <이름> 으로 지금 인벤토리를 저장", ChatFormatting.GRAY))));
			}
			box.setItem(40, named(new ItemStack(Items.ARROW), plain("← Select Kit", ChatFormatting.GREEN), List.of()));
		}

		@Override
		//#if MC >= 26.1
		void onClick(ServerPlayer player, int slot, int button, ContainerInput input) {
			if (input != ContainerInput.PICKUP || slot < 0 || slot >= 45) return;
		//#else
		//$$ void onClick(ServerPlayer player, int slot, int button, ClickType input) {
		//$$ 	if (input != ClickType.PICKUP || slot < 0 || slot >= 45) return;
		//#endif
			if (slot == 40) {
				click(player);
				later(() -> openSelect(player, 0));
				return;
			}
			String name = nameAt[slot];
			if (name == null) return;
			click(player);
			later(() -> {
				player.closeContainer();
				try {
					PlayerKits.load(player, name);
					player.sendSystemMessage(Component.translatable("command.practicekit.kit.loaded", name));
				} catch (IOException e) {
					player.sendSystemMessage(Component.literal(e.toString()));
				}
			});
		}
	}

	/** MCPVP "Edit Layout". Container slots: 0-8 top bar, 9-35 inventory rows, 36-44 separator, 45-53 hotbar. */
	private static final class EditMenu extends LockedMenu {
		private static final int BACK = 0, GIVE = 1, OFFHAND = 6, RESET = 7, CLOSE = 8;
		private final ServerPlayer owner;
		private final String kit;
		private final int backPage;
		private final Runnable back;
		private Kits.Layout layout;
		private boolean saved;

		EditMenu(int id, Inventory inv, ServerPlayer owner, String kit, int backPage, Runnable back) {
			super(MenuType.GENERIC_9x6, id, inv, 6);
			this.owner = owner;
			this.kit = kit;
			this.backPage = backPage;
			this.back = back;
			fill(true);
		}

		/** Container slot of a kit position (0-35 inventory, 36 off hand). */
		private static int slotOf(int pos) {
			return pos == KitLayouts.OFFHAND ? OFFHAND : pos < 9 ? 45 + pos : pos;
		}

		private static boolean editable(int slot) {
			return slot == OFFHAND || slot >= 9 && slot <= 35 || slot >= 45 && slot <= 53;
		}

		private void fill(boolean useSaved) {
			ServerLevel level = (ServerLevel) owner.level();
			Kits.Layout base = Kits.layout(level, kit);
			layout = Kits.layout(level, kit);
			int[] perm = useSaved ? KitLayouts.get(owner, kit) : null;
			if (perm == null || !KitLayouts.valid(base, perm)) {
				perm = new int[KitLayouts.SIZE];
				for (int i = 0; i < KitLayouts.SIZE; i++) perm[i] = KitLayouts.at(base, i).isEmpty() ? -1 : i;
			}
			for (int i = 0; i < 54; i++) box.setItem(i, ItemStack.EMPTY);
			box.setItem(BACK, named(new ItemStack(Items.ARROW), plain("← Select Kit", ChatFormatting.GREEN),
				List.of(plain("배치를 저장하고 돌아가기", ChatFormatting.GRAY))));
			box.setItem(GIVE, named(new ItemStack(Items.CHEST), plain("키트 받기", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(plain("이 배치로 저장하고 키트를 받습니다", ChatFormatting.GRAY))));
			for (int a = 0; a < 4; a++) {
				ItemStack armor = base.armor[a].isEmpty() ? pane(glass("gray")) : base.armor[a].copy();
				box.setItem(2 + a, armor);
			}
			box.setItem(RESET, named(new ItemStack(Items.HOPPER), plain("기본 배치로 되돌리기", ChatFormatting.RED),
				List.of(plain("MCPVP 원래 순서로 돌려놓습니다", ChatFormatting.GRAY))));
			box.setItem(CLOSE, named(new ItemStack(Items.BARRIER), plain("닫기", ChatFormatting.RED), List.of(plain("배치는 자동 저장", ChatFormatting.GRAY))));
			for (int i = 36; i <= 44; i++) box.setItem(i, pane(glass("light_blue")));
			for (int pos = 0; pos < KitLayouts.SIZE; pos++) {
				int src = perm[pos];
				if (src < 0) continue;
				ItemStack shown = KitLayouts.at(base, src).copy();
				int s = src;
				CustomData.update(DataComponents.CUSTOM_DATA, shown, tag -> tag.putInt(SRC, s));
				box.setItem(slotOf(pos), shown);
			}
			if (box.getItem(OFFHAND).isEmpty()) box.setItem(OFFHAND, offhandPlaceholder());
		}

		private static ItemStack offhandPlaceholder() {
			ItemStack st = named(new ItemStack(Items.ITEM_FRAME), plain("Offhand", ChatFormatting.AQUA),
				List.of(plain("Items can be moved into this slot", ChatFormatting.GRAY)));
			CustomData.update(DataComponents.CUSTOM_DATA, st, tag -> tag.putBoolean(PLACEHOLDER, true));
			return st;
		}

		private static boolean isPlaceholder(ItemStack st) {
			return st.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getBooleanOr(PLACEHOLDER, false);
		}

		private static int srcOf(ItemStack st) {
			if (st.isEmpty() || isPlaceholder(st)) return -1;
			return st.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getIntOr(SRC, -1);
		}

		@Override
		//#if MC >= 26.1
		void onClick(ServerPlayer player, int slot, int button, ContainerInput input) {
			if (input != ContainerInput.PICKUP || slot < 0 || slot >= 54) return;
		//#else
		//$$ void onClick(ServerPlayer player, int slot, int button, ClickType input) {
		//$$ 	if (input != ClickType.PICKUP || slot < 0 || slot >= 54) return;
		//#endif
			switch (slot) {
				case BACK -> {
					click(player);
					putBackCarried();
					save();
					later(back != null ? back : () -> openSelect(player, backPage));
					return;
				}
				case GIVE -> {
					click(player);
					putBackCarried();
					save();
					later(() -> {
						player.closeContainer();
						give(player, kit);
					});
					return;
				}
				case RESET -> {
					click(player);
					setCarried(ItemStack.EMPTY);
					KitLayouts.set(owner, kit, null);
					fill(false);
					return;
				}
				case CLOSE -> {
					click(player);
					later(player::closeContainer);
					return;
				}
				default -> {
				}
			}
			if (!editable(slot)) return;
			// one whole stack at a time: pick it up, or put the held one down (swapping with what is there)
			ItemStack held = getCarried();
			ItemStack there = box.getItem(slot);
			if (isPlaceholder(there)) there = ItemStack.EMPTY;
			if (held.isEmpty() && there.isEmpty()) return;
			box.setItem(slot, held.isEmpty() ? ItemStack.EMPTY : held);
			setCarried(there);
			if (slot == OFFHAND && box.getItem(OFFHAND).isEmpty()) box.setItem(OFFHAND, offhandPlaceholder());
		}

		/** The stack on the cursor goes into the first free editable slot (there always is one: it came from one). */
		private void putBackCarried() {
			ItemStack held = getCarried();
			if (held.isEmpty()) return;
			setCarried(ItemStack.EMPTY);
			for (int pos = 0; pos < KitLayouts.SIZE; pos++) {
				int slot = slotOf(pos);
				ItemStack there = box.getItem(slot);
				if (there.isEmpty() || isPlaceholder(there)) {
					box.setItem(slot, held);
					return;
				}
			}
		}

		private void save() {
			if (saved) return;
			int[] perm = new int[KitLayouts.SIZE];
			boolean identity = true;
			for (int pos = 0; pos < KitLayouts.SIZE; pos++) {
				perm[pos] = srcOf(box.getItem(slotOf(pos)));
				int own = KitLayouts.at(layout, pos).isEmpty() ? -1 : pos;
				identity &= perm[pos] == own;
			}
			if (!KitLayouts.valid(layout, perm)) return; // something is off: keep what was saved before
			KitLayouts.set(owner, kit, identity ? null : perm);
			saved = true;
		}

		@Override
		public void removed(Player player) {
			// the menu's items are only pictures: nothing on the cursor may reach the player
			putBackCarried();
			if (player instanceof ServerPlayer) save();
			super.removed(player);
		}
	}

}
