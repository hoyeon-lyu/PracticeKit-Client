package kr.hoyeon.practicekit.ui;

import com.mojang.brigadier.CommandDispatcher;
import kr.hoyeon.practicekit.battlefield.Battlefields;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.bot.Persona;
import kr.hoyeon.practicekit.bot.Skins;
import kr.hoyeon.practicekit.kit.KitMenus;
import kr.hoyeon.practicekit.kit.PlayerKits;
import kr.hoyeon.practicekit.net.FakeLag;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;

import static kr.hoyeon.practicekit.kit.KitMenus.named;
import static kr.hoyeon.practicekit.kit.KitMenus.pane;
import static kr.hoyeon.practicekit.kit.KitMenus.plain;

/**
 * One menu for every PracticeKit command (1.17): /pk (or the client key, Right Shift) opens it. Every button runs
 * the same command a player would type (so the messages, checks and rules are the commands' own):
 * /practicebot spawn|list|stats|clear|learning, /kit (menu, save, load, delete), /ping, /battlefield new|join|leave|
 * modify|del|list. Values that need typing (a kit or arena name, a seed) are typed into an anvil.
 */
public final class PracticeMenu {
	private static final List<Runnable> LATER = new ArrayList<>();
	private static final Map<UUID, State> STATES = new HashMap<>();

	private PracticeMenu() {
	}

	/** What the player has picked so far in the menus (kept while the game runs). */
	private static final class State {
		int count = 1, level = 500;
		String kit = "sword";
		String skin; // null: random
		String persona; // null: an ordinary bot
		int ping = FakeLag.pingMs, jitter = FakeLag.jitterMs;
		// a new arena
		String bfType = "sword", bfOpponent = "bot", bfPersona, bfName, bfSeed;
		int bfRounds = 1, bfWins = 1, bfLevel = 500;
		boolean bfCustom = true;
		// an arena being changed
		String editName, editMap, editSeed;
		int editRounds, editWins, editLevel;
		boolean editCustom;
		String pendingDelete;
	}

	private static State state(ServerPlayer p) {
		return STATES.computeIfAbsent(p.getUUID(), id -> new State());
	}

	public static void init() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (LATER.isEmpty()) return;
			List<Runnable> run = new ArrayList<>(LATER);
			LATER.clear();
			run.forEach(Runnable::run);
		});
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		for (String name : new String[]{"pk", "practicekit"}) {
			dispatcher.register(Commands.literal(name).executes(ctx -> {
				openMain(ctx.getSource().getPlayerOrException());
				return 1;
			}));
		}
	}

	private static void later(Runnable r) {
		LATER.add(r);
	}

	private static boolean singleplayer(ServerPlayer p) {
		return p.level().getServer().isSingleplayer();
	}

	/** Runs a command exactly as if the player had typed it. */
	private static void run(ServerPlayer p, String command) {
		p.level().getServer().getCommands().performPrefixedCommand(p.createCommandSourceStack(), command);
	}

	private static void click(ServerPlayer p) {
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.4F, 1F);
	}

	// ------------------------------------------------------------------ building blocks

	private interface Action {
		/** button: 0 left, 1 right; shift: shift-click */
		void click(ServerPlayer p, int button, boolean shift);
	}

	private record Button(ItemStack icon, Action action) {
	}

	/** An item by id (the colored ones are not plain Items constants in this game version). */
	private static Item item(String id) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(id));
	}

	private static ItemStack icon(Item item, String name, ChatFormatting color, String... lore) {
		List<Component> l = new ArrayList<>();
		for (String line : lore) l.add(line.isEmpty() ? Component.empty() : plain(line, line.startsWith("ℹ") ? ChatFormatting.YELLOW : ChatFormatting.GRAY));
		return named(new ItemStack(item), plain(name, color, ChatFormatting.BOLD), l);
	}

	private static ItemStack icon(ItemStack base, String name, ChatFormatting color, String... lore) {
		return icon(base, name, color, List.of(lore));
	}

	private static ItemStack icon(ItemStack base, String name, ChatFormatting color, List<String> lore) {
		List<Component> l = new ArrayList<>();
		for (String line : lore) l.add(line.isEmpty() ? Component.empty() : plain(line, line.startsWith("ℹ") ? ChatFormatting.YELLOW : ChatFormatting.GRAY));
		return named(base, plain(name, color, ChatFormatting.BOLD), l);
	}

	/** A chest menu that is all buttons: nothing can be taken out, every click goes to the button under it. */
	private abstract static class Page extends ChestMenu {
		final SimpleContainer box;
		final ServerPlayer owner;
		final Map<Integer, Button> buttons = new HashMap<>();
		final int rows;
		/** Set by a button that ran a one-shot command (spawn, create, join...): later clicks on this page do nothing. */
		boolean locked;

		Page(int id, Inventory inv, ServerPlayer owner, int rows) {
			this(id, inv, owner, rows, new SimpleContainer(rows * 9));
		}

		private Page(int id, Inventory inv, ServerPlayer owner, int rows, SimpleContainer box) {
			super(rows == 6 ? MenuType.GENERIC_9x6 : MenuType.GENERIC_9x5, id, inv, box, rows);
			this.box = box;
			this.owner = owner;
			this.rows = rows;
		}

		final void refresh() {
			buttons.clear();
			for (int i = 0; i < rows * 9; i++) box.setItem(i, ItemStack.EMPTY);
			ItemStack border = pane(item("gray_stained_glass_pane"));
			for (int i = 0; i < 9; i++) {
				box.setItem(i, border.copy());
				box.setItem((rows - 1) * 9 + i, border.copy());
			}
			build();
			for (var e : buttons.entrySet()) box.setItem(e.getKey(), e.getValue().icon());
			broadcastChanges();
		}

		abstract void build();

		void put(int slot, ItemStack icon, Action action) {
			buttons.put(slot, new Button(icon, action));
		}

		void back(Runnable open) {
			put((rows - 1) * 9, icon(Items.ARROW, "← 뒤로", ChatFormatting.GREEN), (p, b, s) -> later(open));
		}

		void close() {
			put(rows * 9 - 1, icon(Items.BARRIER, "닫기", ChatFormatting.RED), (p, b, s) -> later(p::closeContainer));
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
		public void clicked(int slot, int button, ContainerInput input, Player player) {
			if (!(player instanceof ServerPlayer sp) || locked) return;
			if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return;
			Button b = buttons.get(slot);
			if (b == null) return;
			click(sp);
			b.action().click(sp, button, input == ContainerInput.QUICK_MOVE);
			if (sp.containerMenu == this) refresh();
		}
	}

	private static void open(ServerPlayer p, String title, int rows, java.util.function.Consumer<Page> builder) {
		p.openMenu(new SimpleMenuProvider((id, inv, pl) -> {
			Page page = new Page(id, inv, (ServerPlayer) pl, rows) {
				@Override
				void build() {
					builder.accept(this);
				}
			};
			page.refresh();
			return page;
		}, Component.literal(title)));
	}

	// ------------------------------------------------------------------ main

	public static void openMain(ServerPlayer p) {
		boolean sp = singleplayer(p);
		open(p, "PracticeKit", 5, page -> {
			if (sp) {
				page.put(11, icon(Items.ARMOR_STAND, "연습 봇", ChatFormatting.AQUA, "/practicebot", "봇 소환 (개수·레벨·키트·스킨·캐릭터)",
					"목록, 통계, 학습 기록, 모두 제거", "", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openBots(pl)));
				page.put(13, icon(Items.DIAMOND_SWORD, "키트", ChatFormatting.AQUA, "/kit", "MCPVP 키트 메뉴·배치 편집",
					"인벤토리 저장, 저장한 키트 받기·삭제", "", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openKits(pl)));
				page.put(29, icon(Items.CLOCK, "핑 흉내", ChatFormatting.AQUA, "/ping", "지금: " + FakeLag.pingMs + "ms ± " + FakeLag.jitterMs + "ms",
					"", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openPing(pl)));
			} else {
				page.put(11, icon(Items.BARRIER, "연습 봇", ChatFormatting.DARK_GRAY, "싱글플레이 월드에서만 됩니다"), (pl, b, s) -> {
				});
				page.put(13, icon(Items.BARRIER, "키트", ChatFormatting.DARK_GRAY, "싱글플레이 월드에서만 됩니다"), (pl, b, s) -> {
				});
				page.put(29, icon(Items.BARRIER, "핑 흉내", ChatFormatting.DARK_GRAY, "싱글플레이 월드에서만 됩니다"), (pl, b, s) -> {
				});
			}
			String joined = Battlefields.joinedName(p.getUUID());
			page.put(15, icon(Items.LODESTONE, "대결장", ChatFormatting.AQUA, "/battlefield", "대결장 만들기·참가·나가기·설정·삭제",
				"대결장 " + Battlefields.views().size() + "개" + (joined != null ? " (참가 중: " + joined + ")" : ""), "", "ℹ 클릭: 열기"),
				(pl, b, s) -> later(() -> openArenas(pl)));
			page.put(31, icon(Items.SPYGLASS, "조준선", ChatFormatting.AQUA, "F7: 조준선 켜기/끄기 (설정 > 조작에서 바꿀 수 있음)"), (pl, b, s) -> {
			});
			page.put(33, icon(Items.BOOK, "모든 명령어", ChatFormatting.AQUA,
				"/pk - 이 메뉴 (오른쪽 Shift)", "/practicebot spawn|list|stats|clear|learning", "/kit, /kit edit|save|load|delete|list",
				"/ping set|off|get", "/battlefield new|join|leave|modify|del|list", "", "ℹ 클릭: 채팅에 사용법"),
				(pl, b, s) -> help(pl));
			page.close();
		});
	}

	private static void help(ServerPlayer p) {
		String[] lines = {
			"§b/pk§7 - 이 메뉴 (오른쪽 Shift)",
			"§b/practicebot spawn [개수] [레벨|티어] [키트] [스킨 | as 캐릭터]§7 (/bot 도 같음)",
			"§b/practicebot list | stats [reset] | clear | kits | skins | learning stats|reset [키트]",
			"§b/kit§7 키트 메뉴 · §b/kit edit <키트>§7 배치 편집 · §b/kit save|load|delete <이름>§7 · §b/kit load default <키트>",
			"§b/ping set <ms> [흔들림] | off | get",
			"§b/battlefield new <키트> <bot [as 캐릭터]|플레이어> <이름> [판수 승수 [커스텀키트 [봇레벨|- [시드]]]]",
			"§b/battlefield join <이름> [키트] | leave | modify <이름> ... | del <이름> | list",
		};
		for (String l : lines) p.sendSystemMessage(Component.literal(l));
	}

	// ------------------------------------------------------------------ bots

	private static String tierOf(int level) {
		String best = null;
		int bestLv = -1;
		for (var e : BotSettings.LEVEL_NAMES.entrySet()) {
			if (!e.getKey().matches("[lh]t[1-5]")) continue;
			if (e.getValue() <= level && e.getValue() > bestLv) {
				bestLv = e.getValue();
				best = e.getKey().toUpperCase();
			}
		}
		return best == null ? "티어 밖" : best;
	}

	/** The tier presets in level order (LT5 100 ... HT1 860, plus 0 and 1000). */
	private static List<Integer> presets() {
		TreeSet<Integer> set = new TreeSet<>();
		set.add(0);
		set.add(1000);
		for (var e : BotSettings.LEVEL_NAMES.entrySet()) if (e.getKey().matches("[lh]t[1-5]")) set.add(e.getValue());
		return new ArrayList<>(set);
	}

	private static int nextPreset(int level, int dir) {
		List<Integer> list = presets();
		if (dir > 0) {
			for (int v : list) if (v > level) return v;
			return list.get(0);
		}
		for (int i = list.size() - 1; i >= 0; i--) if (list.get(i) < level) return list.get(i);
		return list.get(list.size() - 1);
	}

	private static int clamp(int v, int lo, int hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	static void openBots(ServerPlayer p) {
		State st = state(p);
		open(p, "연습 봇 (/practicebot)", 6, page -> {
			// count
			page.put(10, icon(item("red_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.count = clamp(st.count - 10, 1, 100));
			page.put(11, icon(item("pink_stained_glass_pane"), "-1", ChatFormatting.RED), (pl, b, s) -> st.count = clamp(st.count - 1, 1, 100));
			ItemStack c = icon(Items.ARMOR_STAND, "개수: " + st.count, ChatFormatting.WHITE, "1~100");
			c.setCount(clamp(st.count, 1, 64));
			page.put(13, c, (pl, b, s) -> {
			});
			page.put(15, icon(item("lime_stained_glass_pane"), "+1", ChatFormatting.GREEN), (pl, b, s) -> st.count = clamp(st.count + 1, 1, 100));
			page.put(16, icon(item("green_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.count = clamp(st.count + 10, 1, 100));
			// level
			page.put(19, icon(item("red_stained_glass_pane"), "-100", ChatFormatting.RED), (pl, b, s) -> st.level = clamp(st.level - 100, 0, 1000));
			page.put(20, icon(item("pink_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.level = clamp(st.level - 10, 0, 1000));
			page.put(22, icon(Items.EXPERIENCE_BOTTLE, "레벨: " + st.level + " (" + tierOf(st.level) + ")", ChatFormatting.WHITE,
				"0~1000", "", "ℹ 좌클릭: 다음 티어 · 우클릭: 이전 티어"), (pl, b, s) -> st.level = nextPreset(st.level, b == 1 ? -1 : 1));
			page.put(24, icon(item("lime_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.level = clamp(st.level + 10, 0, 1000));
			page.put(25, icon(item("green_stained_glass_pane"), "+100", ChatFormatting.GREEN), (pl, b, s) -> st.level = clamp(st.level + 100, 0, 1000));
			// kit, skin, persona
			List<String> kitLore = new ArrayList<>(KitMenus.wrap(Kits.DESCRIPTIONS.getOrDefault(st.kit, "저장한 키트"), 34));
			kitLore.add("");
			kitLore.add("ℹ 클릭: 키트 고르기");
			page.put(29, icon(KitMenus.kitItem(st.kit), "키트: " + KitMenus.displayName(st.kit), ChatFormatting.AQUA, kitLore),
				(pl, b, s) -> later(() -> pickKit(pl, true, k -> {
					st.kit = k;
					openBots(pl);
				}, () -> openBots(pl))));
			page.put(31, icon(Items.PLAYER_HEAD, "스킨: " + (st.skin == null ? "무작위" : st.skin), ChatFormatting.AQUA,
				st.persona != null ? "캐릭터를 고르면 그 캐릭터의 스킨" : "", "ℹ 클릭: 스킨 고르기 · 우클릭: 무작위"), (pl, b, s) -> {
				if (b == 1) st.skin = null;
				else later(() -> pick(pl, "스킨", Skins.names(), n -> new ItemStack(Items.PLAYER_HEAD), n -> {
					st.skin = n;
					openBots(pl);
				}, () -> openBots(pl)));
			});
			page.put(33, icon(Items.WITHER_SKELETON_SKULL, "캐릭터: " + (st.persona == null ? "없음 (일반 봇)" : st.persona), ChatFormatting.AQUA,
				"Unstable SMP 캐릭터 (as <이름>)", "캐릭터는 자기 레벨·스킨이 있음 (레벨은 위 값 사용)", "", "ℹ 클릭: 고르기 · 우클릭: 없음"), (pl, b, s) -> {
				if (b == 1) st.persona = null;
				else later(() -> pick(pl, "캐릭터", Persona.names(), n -> new ItemStack(Items.PLAYER_HEAD), n -> {
					st.persona = n;
					openBots(pl);
				}, () -> openBots(pl)));
			});
			// actions
			String cmd = spawnCommand(st);
			page.put(37, icon(Items.EMERALD_BLOCK, "소환", ChatFormatting.GREEN, "/" + cmd, "", "ℹ 클릭: 소환 (메뉴 닫힘)"), (pl, b, s) -> {
				page.locked = true;
				later(() -> {
					pl.closeContainer();
					run(pl, cmd);
				});
			});
			page.put(38, icon(Items.PAPER, "봇 목록", ChatFormatting.WHITE, "/practicebot list", "ℹ 클릭: 채팅에 표시"),
				(pl, b, s) -> run(pl, "practicebot list"));
			page.put(39, icon(Items.WRITABLE_BOOK, "행동 통계", ChatFormatting.WHITE, "/practicebot stats", "ℹ 좌클릭: 채팅에 표시 · 우클릭: 초기화"),
				(pl, b, s) -> run(pl, b == 1 ? "practicebot stats reset" : "practicebot stats"));
			page.put(41, icon(Items.KNOWLEDGE_BOOK, "학습 기록", ChatFormatting.WHITE, "/practicebot learning",
				"ℹ 좌클릭: 기록 보기", "ℹ 우클릭: 지금 키트(" + st.kit + ") 기록 지우기", "ℹ Shift+클릭: 전부 지우기"), (pl, b, s) -> {
				if (s) run(pl, "practicebot learning reset");
				else if (b == 1) run(pl, "practicebot learning reset " + Kits.styleOf(st.kit));
				else run(pl, "practicebot learning stats");
			});
			page.put(43, icon(Items.TNT, "봇 모두 제거", ChatFormatting.RED, "/practicebot clear", "ℹ 클릭: 이 월드의 봇을 모두 없앱니다"),
				(pl, b, s) -> run(pl, "practicebot clear"));
			page.put(49, icon(Items.BOOK, "키트 설명", ChatFormatting.WHITE, "/practicebot kits", "ℹ 클릭: 채팅에 표시"),
				(pl, b, s) -> run(pl, "practicebot kits"));
			page.back(() -> openMain(p));
			page.close();
		});
	}

	private static String spawnCommand(State st) {
		String base = "practicebot spawn " + st.count + " " + st.level + " " + st.kit;
		if (st.persona != null) return base + " as " + st.persona;
		return st.skin != null ? base + " " + st.skin : base;
	}

	// ------------------------------------------------------------------ pickers

	/** Built-in kits (and the saved ones when asked) as a picker. */
	private static void pickKit(ServerPlayer p, boolean withSaved, Consumer<String> done, Runnable back) {
		List<String> all = new ArrayList<>(Kits.DESCRIPTIONS.keySet());
		if (withSaved) all.addAll(PlayerKits.list(p.level().getServer()));
		pick(p, "키트", all, k -> Kits.exists(k) ? KitMenus.kitItem(k) : new ItemStack(Items.WRITABLE_BOOK), done, back);
	}

	private static void pick(ServerPlayer p, String what, List<String> options, java.util.function.Function<String, ItemStack> iconOf,
		Consumer<String> done, Runnable back) {
		pickPage(p, what, options, iconOf, done, back, 0);
	}

	private static void pickPage(ServerPlayer p, String what, List<String> options, java.util.function.Function<String, ItemStack> iconOf,
		Consumer<String> done, Runnable back, int pageNo) {
		int per = 36, pages = Math.max(1, (options.size() + per - 1) / per);
		int pg = Math.floorMod(pageNo, pages);
		open(p, what + " 고르기" + (pages > 1 ? " (" + (pg + 1) + "/" + pages + ")" : ""), 6, page -> {
			for (int i = 0; i < per && pg * per + i < options.size(); i++) {
				String o = options.get(pg * per + i);
				List<String> lore = new ArrayList<>();
				if (Kits.DESCRIPTIONS.containsKey(o) && what.equals("키트")) lore.addAll(KitMenus.wrap(Kits.DESCRIPTIONS.get(o), 34));
				lore.add("ℹ 클릭: 고르기");
				String label = what.equals("키트") && Kits.exists(o) ? KitMenus.displayName(o) + " (" + o + ")" : o;
				page.put(9 + i, icon(iconOf.apply(o), label, ChatFormatting.AQUA, lore), (pl, b, s) -> later(() -> done.accept(o)));
			}
			if (pages > 1) {
				page.put(48, icon(Items.SPECTRAL_ARROW, "이전 쪽", ChatFormatting.YELLOW), (pl, b, s) -> later(() -> pickPage(pl, what, options, iconOf, done, back, pg - 1)));
				page.put(50, icon(Items.SPECTRAL_ARROW, "다음 쪽", ChatFormatting.YELLOW), (pl, b, s) -> later(() -> pickPage(pl, what, options, iconOf, done, back, pg + 1)));
			}
			page.back(back);
			page.close();
		});
	}

	// ------------------------------------------------------------------ text input (anvil)

	/** Asks for a word in an anvil: the name field starts with {@code start}; taking the result item confirms. */
	static void ask(ServerPlayer p, String title, String start, Consumer<String> done, Runnable cancel) {
		p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Prompt(id, inv, start, done, cancel), Component.literal(title)));
	}

	private static final class Prompt extends AnvilMenu {
		private final Consumer<String> done;
		private final Runnable cancel;
		private String text;
		private boolean finished;

		Prompt(int id, Inventory inv, String start, Consumer<String> done, Runnable cancel) {
			super(id, inv);
			this.done = done;
			this.cancel = cancel;
			this.text = start;
			ItemStack paper = new ItemStack(Items.PAPER);
			paper.set(DataComponents.CUSTOM_NAME, Component.literal(start));
			inputSlots.setItem(0, paper);
			createResult();
		}

		@Override
		public boolean setItemName(String name) {
			text = name == null ? "" : name.trim();
			return super.setItemName(name);
		}

		@Override
		public void createResult() {
			ItemStack out = new ItemStack(Items.NAME_TAG);
			out.set(DataComponents.CUSTOM_NAME, Component.literal(text == null || text.isEmpty() ? " " : text));
			resultSlots.setItem(0, out);
			broadcastChanges();
		}

		@Override
		public void clicked(int slot, int button, ContainerInput input, Player player) {
			// only the result slot does anything: it confirms the text
			if (slot == 2 && player instanceof ServerPlayer sp && !finished && text != null && !text.isEmpty()) {
				finished = true;
				click(sp);
				String t = text;
				later(() -> done.accept(t));
			}
		}

		@Override
		public ItemStack quickMoveStack(Player player, int slot) {
			return ItemStack.EMPTY;
		}

		@Override
		public void removed(Player player) {
			inputSlots.setItem(0, ItemStack.EMPTY);
			resultSlots.setItem(0, ItemStack.EMPTY);
			setCarried(ItemStack.EMPTY);
			super.removed(player);
			if (!finished && player instanceof ServerPlayer && cancel != null) {
				finished = true;
				later(cancel);
			}
		}
	}

	// ------------------------------------------------------------------ kits

	static void openKits(ServerPlayer p) {
		State st = state(p);
		open(p, "키트 (/kit)", 6, page -> {
			page.put(10, icon(Items.DIAMOND_SWORD, "키트 메뉴", ChatFormatting.AQUA, "/kit", "MCPVP처럼: 좌클릭 배치 편집, 우클릭 받기", "", "ℹ 클릭: 열기"),
				(pl, b, s) -> later(() -> KitMenus.openSelect(pl, 0)));
			page.put(12, icon(Items.CHEST, "지금 인벤토리 저장", ChatFormatting.AQUA, "/kit save <이름>", "이름: 영문 소문자·숫자·_·- (모루에 입력)",
				"", "ℹ 클릭: 이름 입력"), (pl, b, s) -> later(() -> ask(pl, "저장할 키트 이름", "mykit", name -> {
				run(pl, "kit save " + name);
				openKits(pl);
			}, () -> openKits(pl))));
			page.put(14, icon(Items.PAPER, "저장한 키트 목록", ChatFormatting.WHITE, "/kit list", "ℹ 클릭: 채팅에 표시"), (pl, b, s) -> run(pl, "kit list"));
			page.put(16, icon(Items.ANVIL, "배치 편집", ChatFormatting.AQUA, "/kit edit <키트>", "", "ℹ 클릭: 키트 고르기"),
				(pl, b, s) -> later(() -> pickKit(pl, false, k -> KitMenus.openEditor(pl, k, 0), () -> openKits(pl))));
			List<String> saved = PlayerKits.list(p.level().getServer());
			for (int i = 0; i < Math.min(18, saved.size()); i++) {
				String n = saved.get(i);
				boolean confirm = n.equals(st.pendingDelete);
				page.put(27 + i, icon(Items.WRITABLE_BOOK, n, confirm ? ChatFormatting.RED : ChatFormatting.LIGHT_PURPLE,
					"/kit load " + n, "", "ℹ 좌클릭: 받기", confirm ? "ℹ 한 번 더 우클릭하면 삭제됩니다" : "ℹ 우클릭: 삭제"), (pl, b, s) -> {
					if (b == 1) {
						if (n.equals(st.pendingDelete)) {
							st.pendingDelete = null;
							run(pl, "kit delete " + n);
						} else {
							st.pendingDelete = n;
						}
					} else {
						st.pendingDelete = null;
						page.locked = true;
						later(() -> {
							pl.closeContainer();
							run(pl, "kit load " + n);
						});
					}
				});
			}
			if (saved.isEmpty()) {
				page.put(31, icon(Items.PAPER, "저장한 키트 없음", ChatFormatting.GRAY, "위의 상자로 지금 인벤토리를 저장"), (pl, b, s) -> {
				});
			}
			page.back(() -> openMain(p));
			page.close();
		});
	}

	// ------------------------------------------------------------------ ping

	static void openPing(ServerPlayer p) {
		State st = state(p);
		open(p, "핑 흉내 (/ping)", 5, page -> {
			page.put(10, icon(item("red_stained_glass_pane"), "-50ms", ChatFormatting.RED), (pl, b, s) -> st.ping = clamp(st.ping - 50, 0, 2000));
			page.put(11, icon(item("pink_stained_glass_pane"), "-10ms", ChatFormatting.RED), (pl, b, s) -> st.ping = clamp(st.ping - 10, 0, 2000));
			page.put(13, icon(Items.CLOCK, "핑: " + st.ping + "ms", ChatFormatting.WHITE, "0~2000ms", "지금 적용된 값: " + FakeLag.pingMs + "ms"), (pl, b, s) -> {
			});
			page.put(15, icon(item("lime_stained_glass_pane"), "+10ms", ChatFormatting.GREEN), (pl, b, s) -> st.ping = clamp(st.ping + 10, 0, 2000));
			page.put(16, icon(item("green_stained_glass_pane"), "+50ms", ChatFormatting.GREEN), (pl, b, s) -> st.ping = clamp(st.ping + 50, 0, 2000));
			page.put(19, icon(item("red_stained_glass_pane"), "-20ms", ChatFormatting.RED), (pl, b, s) -> st.jitter = clamp(st.jitter - 20, 0, 500));
			page.put(20, icon(item("pink_stained_glass_pane"), "-5ms", ChatFormatting.RED), (pl, b, s) -> st.jitter = clamp(st.jitter - 5, 0, 500));
			page.put(22, icon(Items.REPEATER, "흔들림: ±" + st.jitter + "ms", ChatFormatting.WHITE, "0~500ms", "지금 적용된 값: ±" + FakeLag.jitterMs + "ms"),
				(pl, b, s) -> {
				});
			page.put(24, icon(item("lime_stained_glass_pane"), "+5ms", ChatFormatting.GREEN), (pl, b, s) -> st.jitter = clamp(st.jitter + 5, 0, 500));
			page.put(25, icon(item("green_stained_glass_pane"), "+20ms", ChatFormatting.GREEN), (pl, b, s) -> st.jitter = clamp(st.jitter + 20, 0, 500));
			page.put(30, icon(Items.EMERALD_BLOCK, "적용", ChatFormatting.GREEN, "/ping set " + st.ping + " " + st.jitter),
				(pl, b, s) -> run(pl, "ping set " + st.ping + " " + st.jitter));
			page.put(32, icon(Items.REDSTONE_BLOCK, "끄기", ChatFormatting.RED, "/ping off"), (pl, b, s) -> {
				st.ping = 0;
				st.jitter = 0;
				run(pl, "ping off");
			});
			page.back(() -> openMain(p));
			page.close();
		});
	}

	// ------------------------------------------------------------------ battlefields

	static void openArenas(ServerPlayer p) {
		open(p, "대결장 (/battlefield)", 6, page -> {
			List<Battlefields.View> views = Battlefields.views();
			UUID me = p.getUUID();
			String joined = Battlefields.joinedName(me);
			int i = 0;
			for (Battlefields.View v : views) {
				if (i >= 36) break;
				boolean mine = v.owner().equals(me);
				boolean part = v.isParticipant(me);
				List<String> lore = new ArrayList<>();
				lore.add("키트: " + KitMenus.displayName(v.type()) + " (" + v.type() + ")");
				lore.add(v.ownerName() + " vs " + v.opponentLabel());
				lore.add("전적 " + v.ownerWins() + " : " + v.opponentWins() + " · " + v.rounds() + "판 " + v.wins() + "선승");
				lore.add("맵: " + v.map() + " · 커스텀 키트 " + (v.customKits() ? "허용" : "금지"));
				lore.add("상태: " + phase(v.phase()) + " · 참가 " + v.joined() + "명");
				lore.add("");
				if (part && joined == null) {
					lore.add("ℹ 좌클릭: 참가");
					if (v.customKits()) lore.add("ℹ 우클릭: 저장한 키트로 참가");
				} else if (v.name().equals(joined)) {
					lore.add("참가 중 (아래 '나가기')");
				} else if (!part) {
					lore.add("참가자가 아님");
				}
				if (mine) lore.add("ℹ Shift+클릭: 설정·삭제");
				page.put(9 + i++, icon(KitMenus.kitItem(v.type()), v.name(), part ? ChatFormatting.AQUA : ChatFormatting.GRAY, lore), (pl, b, s) -> {
					if (s && mine) {
						later(() -> openArenaEdit(pl, v));
					} else if (part && joined == null) {
						if (b == 1 && v.customKits()) {
							later(() -> pick(pl, "참가할 키트", PlayerKits.list(pl.level().getServer()), n -> new ItemStack(Items.WRITABLE_BOOK), k -> {
								pl.closeContainer();
								run(pl, "battlefield join " + v.name() + " " + k);
							}, () -> openArenas(pl)));
						} else {
							page.locked = true;
							later(() -> {
								pl.closeContainer();
								run(pl, "battlefield join " + v.name());
							});
						}
					}
				});
			}
			if (views.isEmpty()) {
				page.put(22, icon(Items.PAPER, "대결장 없음", ChatFormatting.GRAY, "아래 '새 대결장'으로 만들기"), (pl, b, s) -> {
				});
			}
			page.put(47, icon(Items.EMERALD, "새 대결장", ChatFormatting.GREEN, "/battlefield new ...", "", "ℹ 클릭: 만들기"),
				(pl, b, s) -> later(() -> openArenaNew(pl)));
			page.put(49, icon(Items.OAK_DOOR, "나가기", joined != null ? ChatFormatting.RED : ChatFormatting.DARK_GRAY, "/battlefield leave",
				joined != null ? "참가 중: " + joined + " (진행 중이면 기권)" : "참가한 대결장 없음"), (pl, b, s) -> {
				if (joined != null) run(pl, "battlefield leave");
			});
			page.put(51, icon(Items.PAPER, "목록", ChatFormatting.WHITE, "/battlefield list", "ℹ 클릭: 채팅에 표시"), (pl, b, s) -> run(pl, "battlefield list"));
			page.back(() -> openMain(p));
			page.close();
		});
	}

	private static String phase(String phase) {
		return switch (phase) {
			case "WAITING" -> "대기";
			case "COUNTDOWN" -> "시작 직전";
			case "FIGHT" -> "싸우는 중";
			default -> "끝남";
		};
	}

	private static String nextArenaName(ServerPlayer p) {
		java.util.Set<String> used = new java.util.HashSet<>();
		for (Battlefields.View v : Battlefields.views()) used.add(v.name());
		for (int i = 1; ; i++) if (!used.contains("arena" + i)) return "arena" + i;
	}

	static void openArenaNew(ServerPlayer p) {
		State st = state(p);
		if (st.bfName == null) st.bfName = nextArenaName(p);
		boolean bot = st.bfOpponent.equals("bot");
		open(p, "새 대결장 (/battlefield new)", 6, page -> {
			page.put(10, icon(KitMenus.kitItem(st.bfType), "키트: " + KitMenus.displayName(st.bfType), ChatFormatting.AQUA, "경기장 크기와 모두가 받는 키트",
				"", "ℹ 클릭: 고르기"), (pl, b, s) -> later(() -> pickKit(pl, false, k -> {
				st.bfType = k;
				openArenaNew(pl);
			}, () -> openArenaNew(pl))));
			List<String> opponents = new ArrayList<>(List.of("bot"));
			for (ServerPlayer o : p.level().getServer().getPlayerList().getPlayers()) if (o != p) opponents.add(o.getName().getString());
			if (!opponents.contains(st.bfOpponent)) st.bfOpponent = "bot";
			page.put(12, icon(bot ? Items.ARMOR_STAND : Items.PLAYER_HEAD, "상대: " + (bot ? "봇" : st.bfOpponent), ChatFormatting.AQUA,
				"접속한 플레이어 " + (opponents.size() - 1) + "명", "", "ℹ 클릭: 고르기"), (pl, b, s) -> later(() -> pick(pl, "상대", opponents,
				n -> new ItemStack(n.equals("bot") ? Items.ARMOR_STAND : Items.PLAYER_HEAD), n -> {
					st.bfOpponent = n;
					openArenaNew(pl);
				}, () -> openArenaNew(pl))));
			page.put(14, icon(Items.NAME_TAG, "이름: " + st.bfName, ChatFormatting.AQUA, "영문 소문자·숫자·_·- 24자까지", "", "ℹ 클릭: 입력"),
				(pl, b, s) -> later(() -> ask(pl, "대결장 이름", st.bfName, n -> {
					st.bfName = n.toLowerCase(java.util.Locale.ROOT);
					openArenaNew(pl);
				}, () -> openArenaNew(pl))));
			page.put(16, icon(Items.WHEAT_SEEDS, "시드: " + (st.bfSeed == null ? "무작위" : st.bfSeed), ChatFormatting.AQUA, "자연 맵의 지형",
				"", "ℹ 클릭: 입력 · 우클릭: 무작위"), (pl, b, s) -> {
				if (b == 1) st.bfSeed = null;
				else later(() -> ask(pl, "시드 (숫자나 단어)", st.bfSeed == null ? "random" : st.bfSeed, n -> {
					st.bfSeed = n.equalsIgnoreCase("random") ? null : n;
					openArenaNew(pl);
				}, () -> openArenaNew(pl)));
			});
			seriesButtons(page, 19, () -> st.bfRounds, v -> st.bfRounds = v, () -> st.bfWins, v -> st.bfWins = v);
			page.put(25, icon(st.bfCustom ? item("lime_dye") : item("gray_dye"), "커스텀 키트: " + (st.bfCustom ? "허용" : "금지"), ChatFormatting.AQUA,
				"/kit save 로 저장한 키트를 들고 참가", "", "ℹ 클릭: 바꾸기"), (pl, b, s) -> st.bfCustom = !st.bfCustom);
			if (bot) {
				page.put(28, icon(item("pink_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.bfLevel = clamp(st.bfLevel - 10, 0, 1000));
				page.put(29, icon(Items.EXPERIENCE_BOTTLE, "봇 레벨: " + st.bfLevel + " (" + tierOf(st.bfLevel) + ")", ChatFormatting.WHITE,
					"ℹ 좌클릭: 다음 티어 · 우클릭: 이전 티어"), (pl, b, s) -> st.bfLevel = nextPreset(st.bfLevel, b == 1 ? -1 : 1));
				page.put(30, icon(item("lime_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.bfLevel = clamp(st.bfLevel + 10, 0, 1000));
				page.put(32, icon(Items.WITHER_SKELETON_SKULL, "캐릭터: " + (st.bfPersona == null ? "없음" : st.bfPersona), ChatFormatting.AQUA,
					"봇이 Unstable SMP 캐릭터로 (as <이름>)", "", "ℹ 클릭: 고르기 · 우클릭: 없음"), (pl, b, s) -> {
					if (b == 1) st.bfPersona = null;
					else later(() -> pick(pl, "캐릭터", Persona.names(), n -> new ItemStack(Items.PLAYER_HEAD), n -> {
						st.bfPersona = n;
						openArenaNew(pl);
					}, () -> openArenaNew(pl)));
				});
			}
			String cmd = newArenaCommand(st);
			page.put(40, icon(Items.EMERALD_BLOCK, "만들기", ChatFormatting.GREEN, "/" + cmd), (pl, b, s) -> {
				page.locked = true;
				run(pl, cmd);
				st.bfName = null;
				later(() -> openArenas(pl));
			});
			page.back(() -> openArenas(p));
			page.close();
		});
	}

	private static String newArenaCommand(State st) {
		boolean bot = st.bfOpponent.equals("bot");
		StringBuilder c = new StringBuilder("battlefield new " + st.bfType + " " + st.bfOpponent);
		if (bot && st.bfPersona != null) c.append(" as ").append(st.bfPersona);
		c.append(' ').append(st.bfName).append(' ').append(st.bfRounds).append(' ').append(Math.min(st.bfWins, st.bfRounds))
			.append(' ').append(st.bfCustom).append(' ').append(bot ? Integer.toString(st.bfLevel) : "-")
			.append(' ').append(st.bfSeed == null ? "random" : st.bfSeed);
		return c.toString();
	}

	/** rounds -/+ at slot, slot+1, the display at slot+2, wins -/+ after it. */
	private static void seriesButtons(Page page, int slot, java.util.function.IntSupplier rounds, java.util.function.IntConsumer setRounds,
		java.util.function.IntSupplier wins, java.util.function.IntConsumer setWins) {
		page.put(slot, icon(item("pink_stained_glass_pane"), "판 수 -1", ChatFormatting.RED), (pl, b, s) -> {
			setRounds.accept(clamp(rounds.getAsInt() - 1, 1, 99));
			if (wins.getAsInt() > rounds.getAsInt()) setWins.accept(rounds.getAsInt());
		});
		page.put(slot + 1, icon(item("lime_stained_glass_pane"), "판 수 +1", ChatFormatting.GREEN), (pl, b, s) -> setRounds.accept(clamp(rounds.getAsInt() + 1, 1, 99)));
		ItemStack disp = icon(Items.TARGET, rounds.getAsInt() + "판 중 " + wins.getAsInt() + "선승", ChatFormatting.WHITE, "판 수(1~99)와 이겨야 할 판 수");
		page.put(slot + 2, disp, (pl, b, s) -> {
		});
		page.put(slot + 3, icon(item("pink_stained_glass_pane"), "선승 -1", ChatFormatting.RED), (pl, b, s) -> setWins.accept(clamp(wins.getAsInt() - 1, 1, rounds.getAsInt())));
		page.put(slot + 4, icon(item("lime_stained_glass_pane"), "선승 +1", ChatFormatting.GREEN), (pl, b, s) -> setWins.accept(clamp(wins.getAsInt() + 1, 1, rounds.getAsInt())));
	}

	static void openArenaEdit(ServerPlayer p, Battlefields.View v) {
		State st = state(p);
		if (!v.name().equals(st.editName)) {
			st.editName = v.name();
			st.editRounds = v.rounds();
			st.editWins = v.wins();
			st.editCustom = v.customKits();
			st.editLevel = v.botLevel();
			st.editMap = v.map();
			st.editSeed = null;
		}
		String name = v.name();
		open(p, "대결장 설정: " + name, 6, page -> {
			page.put(4, icon(KitMenus.kitItem(v.type()), name, ChatFormatting.AQUA, v.ownerName() + " vs " + v.opponentLabel()), (pl, b, s) -> {
			});
			seriesButtons(page, 10, () -> st.editRounds, x -> st.editRounds = x, () -> st.editWins, x -> st.editWins = x);
			page.put(16, icon(st.editCustom ? item("lime_dye") : item("gray_dye"), "커스텀 키트: " + (st.editCustom ? "허용" : "금지"), ChatFormatting.AQUA,
				"ℹ 클릭: 바꾸기"), (pl, b, s) -> st.editCustom = !st.editCustom);
			if (v.botBattle()) {
				page.put(19, icon(item("pink_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.editLevel = clamp(st.editLevel - 10, 0, 1000));
				page.put(20, icon(Items.EXPERIENCE_BOTTLE, "봇 레벨: " + st.editLevel + " (" + tierOf(st.editLevel) + ")", ChatFormatting.WHITE,
					"ℹ 좌클릭: 다음 티어 · 우클릭: 이전 티어"), (pl, b, s) -> st.editLevel = nextPreset(st.editLevel, b == 1 ? -1 : 1));
				page.put(21, icon(item("lime_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.editLevel = clamp(st.editLevel + 10, 0, 1000));
			}
			page.put(23, icon(Items.FILLED_MAP, "맵: " + st.editMap, ChatFormatting.AQUA, "ℹ 클릭: 고르기"), (pl, b, s) -> later(() -> pick(pl, "맵",
				Battlefields.mapNames(), n -> new ItemStack(Items.MAP), n -> {
					st.editMap = n;
					openArenaEdit(pl, v);
				}, () -> openArenaEdit(pl, v))));
			page.put(25, icon(Items.WHEAT_SEEDS, "시드: " + (st.editSeed == null ? "그대로" : st.editSeed), ChatFormatting.AQUA,
				"바꾸면 지형을 새로 만듭니다", "ℹ 클릭: 입력 · 우클릭: 무작위 새 지형"), (pl, b, s) -> {
				if (b == 1) st.editSeed = "random";
				else later(() -> ask(pl, "시드 (숫자나 단어)", st.editSeed == null ? "random" : st.editSeed, n -> {
					st.editSeed = n;
					openArenaEdit(pl, v);
				}, () -> openArenaEdit(pl, v)));
			});
			page.put(40, icon(Items.EMERALD_BLOCK, "적용", ChatFormatting.GREEN, "바뀐 것만 /battlefield modify 로 적용"), (pl, b, s) -> {
				page.locked = true;
				if (st.editRounds != v.rounds() || st.editWins != v.wins()) run(pl, "battlefield modify " + name + " " + st.editRounds + " " + st.editWins);
				if (st.editCustom != v.customKits()) run(pl, "battlefield modify " + name + " customkit " + st.editCustom);
				if (v.botBattle() && st.editLevel != v.botLevel()) run(pl, "battlefield modify " + name + " level " + st.editLevel);
				if (!st.editMap.equals(v.map())) run(pl, "battlefield modify " + name + " map " + st.editMap);
				if (st.editSeed != null) run(pl, "battlefield modify " + name + " seed " + st.editSeed);
				st.editName = null;
				later(() -> openArenas(pl));
			});
			boolean confirm = ("del:" + name).equals(st.pendingDelete);
			page.put(44, icon(Items.LAVA_BUCKET, confirm ? "정말 삭제? (한 번 더 클릭)" : "삭제", ChatFormatting.RED, "/battlefield del " + name,
				"차원(지형)도 함께 지워집니다"), (pl, b, s) -> {
				if (confirm) {
					page.locked = true;
					st.pendingDelete = null;
					run(pl, "battlefield del " + name);
					st.editName = null;
					later(() -> openArenas(pl));
				} else {
					st.pendingDelete = "del:" + name;
				}
			});
			page.back(() -> openArenas(p));
			page.close();
		});
	}
}
