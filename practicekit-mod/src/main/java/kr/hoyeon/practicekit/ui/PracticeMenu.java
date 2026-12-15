package kr.hoyeon.practicekit.ui;

import kr.hoyeon.practicekit.Perms;

import com.mojang.brigadier.CommandDispatcher;
import kr.hoyeon.practicekit.PracticeKit;
import kr.hoyeon.practicekit.battlefield.Battlefields;
import kr.hoyeon.practicekit.bot.BotSettings;
import kr.hoyeon.practicekit.bot.BotTargets;
import kr.hoyeon.practicekit.bot.Kits;
import kr.hoyeon.practicekit.bot.Persona;
import kr.hoyeon.practicekit.bot.PracticeBotHolder;
import kr.hoyeon.practicekit.bot.SkinLibrary;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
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
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import static kr.hoyeon.practicekit.kit.KitMenus.named;
import static kr.hoyeon.practicekit.kit.KitMenus.pane;
import static kr.hoyeon.practicekit.kit.KitMenus.plain;

/**
 * One menu for every PracticeKit command (1.17): /pk (or the client key, Right Shift) opens it. Every button runs
 * the same command a player would type (so the messages, checks and rules are the commands' own). Values that need
 * typing (a name, a number, a seed) are typed into an anvil.
 * <p>
 * 1.18 (the "pk Menu UI" spec): white titles; heads that show the real skins; a skin list with sorting, search and
 * skins added from Mojang; bot names, targets and an inventory bot list; the new-arena wizard (one choice a page)
 * with several bots, their own settings, a target and a countdown.
 */
public final class PracticeMenu {
	private static final List<Runnable> LATER = new ArrayList<>();
	private static final Map<UUID, State> STATES = new HashMap<>();
	/** Spaced grid inside the border: 4 a row, 4 rows (not packed, 1.18). */
	private static final int[] GRID = {10, 12, 14, 16, 19, 21, 23, 25, 28, 30, 32, 34, 37, 39, 41, 43};

	private PracticeMenu() {
	}

	/** One bot of an arena being made or changed. */
	private static final class BotDraft {
		int level;
		String persona; // null: none
		String target = "this";
		String skin; // null: random (2.5)

		BotDraft(int level, String persona, String target) {
			this.level = level;
			this.persona = persona;
			this.target = target;
		}

		BotDraft copy() {
			BotDraft c = new BotDraft(level, persona, target);
			c.skin = skin;
			return c;
		}
	}

	/** An arena being made (the wizard) or changed. */
	private static final class Draft {
		Battlefields.View edit; // null: a new arena
		String type = "sword", opponent = "bot", name, seed, map; // map null: the kit's default
		int rounds = 1, wins = 1, countdown = 5, step;
		boolean custom = true, forceLevel;
		final List<BotDraft> bots = new ArrayList<>(List.of(new BotDraft(500, null, "this")));
		String pendingDelete;
		/** 2.6: who may join: "all", "allow" (only the list) or "deny" (all but the list); uuid -> name. */
		String access = "all";
		final java.util.LinkedHashMap<String, String> accessList = new java.util.LinkedHashMap<>();

		/** Bots in the arena (opponent "none": the players fight each other). */
		boolean bot() {
			return !opponent.equals("none");
		}
	}

	/** What the player has picked so far in the menus (kept while the game runs). */
	private static final class State {
		int count = 1, level = 500;
		String kit = "sword";
		String skin; // null: random
		String persona; // null: an ordinary bot
		String botName; // null: automatic
		String target = BotTargets.DEFAULT;
		boolean forceLevel;
		int ping, jitter;
		SkinLibrary.Sort skinSort = SkinLibrary.Sort.ADDED, botSort = SkinLibrary.Sort.ADDED;
		String skinSearch, botSearch;
		String skinMark; // the skin shown as chosen in the skin list
		Draft draft;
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

	private static MinecraftServer server(ServerPlayer p) {
		return p.level().getServer();
	}

	/** Runs a command exactly as if the player had typed it. */
	private static void run(ServerPlayer p, String command) {
		server(p).getCommands().performPrefixedCommand(p.createCommandSourceStack(), command);
	}

	/** The same, without the command's own chat messages (a batch of settings the menu sums up itself). */
	private static void runQuiet(ServerPlayer p, String command) {
		server(p).getCommands().performPrefixedCommand(p.createCommandSourceStack().withSuppressedOutput(), command);
	}

	private static void click(ServerPlayer p) {
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.4F, 1F);
	}

	/** Something went wrong: the menu closes (with a note in chat). */
	private static void failed(ServerPlayer p, Throwable t) {
		PracticeKit.LOGGER.warn("PracticeKit menu error", t);
		later(() -> {
			p.closeContainer();
			p.sendSystemMessage(Component.literal("[PracticeKit] 메뉴 오류로 메뉴를 닫았습니다: " + t.getClass().getSimpleName())
				.withStyle(ChatFormatting.RED));
		});
	}

	/** Something went badly wrong: save what can be saved, then leave the game. */
	private static void fatal(ServerPlayer p, Throwable t) {
		PracticeKit.LOGGER.error("PracticeKit: serious error, saving and leaving", t);
		MinecraftServer s = server(p);
		later(() -> {
			try {
				SkinLibrary.save(s);
				s.saveEverything(true, true, true);
			} catch (Throwable ignored) {
				// leaving anyway
			}
			p.connection.disconnect(Component.literal("PracticeKit 오류로 저장 후 게임을 나갔습니다: " + t));
		});
	}

	// ------------------------------------------------------------------ building blocks

	private interface Action {
		/** button: 0 left, 1 right; shift: shift-click */
		void click(ServerPlayer p, int button, boolean shift);
	}

	private static final Action NONE = (p, b, s) -> {
	};

	private record Button(ItemStack icon, Action action) {
	}

	/** An item by id (the colored ones are not plain Items constants in this game version). */
	private static Item item(String id) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.withDefaultNamespace(id));
	}

	private static ItemStack icon(Item item, String name, ChatFormatting color, String... lore) {
		return icon(new ItemStack(item), name, color, List.of(lore));
	}

	private static ItemStack icon(ItemStack base, String name, ChatFormatting color, String... lore) {
		return icon(base, name, color, List.of(lore));
	}

	private static ItemStack icon(ItemStack base, String name, ChatFormatting color, List<String> lore) {
		List<Component> l = new ArrayList<>();
		for (String line : lore) l.add(line.isEmpty() ? Component.empty() : plain(line, line.startsWith("ℹ") ? ChatFormatting.YELLOW : ChatFormatting.GRAY));
		return named(base, plain(name, color, ChatFormatting.BOLD), l);
	}

	private static ItemStack glow(ItemStack s, boolean on) {
		if (on) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
		return s;
	}

	/** A player head wearing this skin. */
	private static ItemStack head(ResolvableProfile profile) {
		ItemStack h = new ItemStack(Items.PLAYER_HEAD);
		try {
			h.set(DataComponents.PROFILE, profile != null ? profile : SkinLibrary.steve());
		} catch (RuntimeException e) {
			h.set(DataComponents.PROFILE, SkinLibrary.steve());
		}
		return h;
	}

	private static ItemStack skinHead(ServerPlayer p, String name) {
		return head(SkinLibrary.profile(server(p), name));
	}

	private static ItemStack personaHead(String persona) {
		Persona.P pp = Persona.find(persona);
		return head(pp == null ? SkinLibrary.steve() : Skins.bundled(pp.name()));
	}

	/** A chest menu that is all buttons: nothing can be taken out, every click goes to the button under it. */
	private abstract static class Page extends ChestMenu implements ServerMenu {
		final SimpleContainer box;
		final ServerPlayer owner;
		final Map<Integer, Button> buttons = new HashMap<>();
		final int rows;
		/** Set by a button that ran a one-shot command (spawn, create, join...): later clicks on this page do nothing. */
		boolean locked;
		/** 2.6.2: an arena waiting room, rebuilt when somebody joins, leaves or gets ready. */
		boolean lobby;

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
		//#if MC >= 26.1
		public void clicked(int slot, int button, ContainerInput input, Player player) {
		//#else
		//$$ public void clicked(int slot, int button, ClickType input, Player player) {
		//#endif
			if (!(player instanceof ServerPlayer sp) || locked) return;
			//#if MC >= 26.1
			if (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE) return;
			//#else
			//$$ if (input != ClickType.PICKUP && input != ClickType.QUICK_MOVE) return;
			//#endif
			Button b = buttons.get(slot);
			if (b == null) return;
			click(sp);
			try {
				//#if MC >= 26.1
				b.action().click(sp, button, input == ContainerInput.QUICK_MOVE);
				//#else
				//$$ b.action().click(sp, button, input == ClickType.QUICK_MOVE);
				//#endif
				if (sp.containerMenu == this) refresh();
			} catch (RuntimeException e) {
				locked = true;
				failed(sp, e);
			} catch (Error e) {
				locked = true;
				fatal(sp, e);
			}
		}
	}

	private static void open(ServerPlayer p, String title, int rows, Consumer<Page> builder) {
		p.openMenu(new SimpleMenuProvider((id, inv, pl) -> {
			Page page = new Page(id, inv, (ServerPlayer) pl, rows) {
				@Override
				void build() {
					builder.accept(this);
				}
			};
			page.refresh();
			return page;
		}, KitMenus.title(title))); // 1.18: titles always white
	}

	/** One entry of a spaced, paged list. */
	private record Entry(ItemStack icon, Action action) {
	}

	/** Puts entries on the spaced grid; previous/next arrows when they don't fit on one page. */
	private static void grid(Page page, List<Entry> entries, int pageNo, java.util.function.IntConsumer turn) {
		int per = GRID.length, pages = Math.max(1, (entries.size() + per - 1) / per);
		int pg = Math.floorMod(pageNo, pages);
		for (int i = 0; i < per && pg * per + i < entries.size(); i++) {
			Entry e = entries.get(pg * per + i);
			page.put(GRID[i], e.icon(), e.action());
		}
		if (pages > 1) {
			page.put(48, icon(Items.SPECTRAL_ARROW, "← 이전 쪽 (" + (pg + 1) + "/" + pages + ")", ChatFormatting.YELLOW), (pl, b, s) -> turn.accept(pg - 1));
			page.put(50, icon(Items.SPECTRAL_ARROW, "다음 쪽 → (" + (pg + 1) + "/" + pages + ")", ChatFormatting.YELLOW), (pl, b, s) -> turn.accept(pg + 1));
		}
	}

	/** The sort button (hopper): its name is the order in use; the tooltip lists all three, the one in use yellow. */
	private static ItemStack sortIcon(SkinLibrary.Sort sort) {
		String[] names = {"A-Z 순", "추가된 순", "Z-A 순"};
		List<Component> lines = new ArrayList<>();
		for (SkinLibrary.Sort s : SkinLibrary.Sort.values()) {
			lines.add(s == sort ? plain(names[s.ordinal()], ChatFormatting.YELLOW, ChatFormatting.BOLD) : plain(names[s.ordinal()], ChatFormatting.GRAY));
		}
		// no "hopper" title: the first option is the tooltip's top line, the others follow
		List<Component> lore = new ArrayList<>(lines.subList(1, lines.size()));
		lore.add(Component.empty());
		lore.add(plain("ℹ 클릭: 다음 정렬 · 우클릭: 이전 정렬", ChatFormatting.YELLOW));
		return named(new ItemStack(Items.HOPPER), lines.get(0), lore);
	}

	private static SkinLibrary.Sort nextSort(SkinLibrary.Sort s, int button) {
		SkinLibrary.Sort[] v = SkinLibrary.Sort.values();
		return v[Math.floorMod(s.ordinal() + (button == 1 ? -1 : 1), v.length)];
	}

	private static ItemStack searchIcon(String search) {
		return icon(Items.OAK_SIGN, "검색: " + (search == null ? "없음" : search), ChatFormatting.WHITE, "이름 일부로 찾기 (정렬은 그대로)", "",
			"ℹ 클릭: 검색어 입력", "ℹ 우클릭: 검색 지우기");
	}

	// ------------------------------------------------------------------ main

	public static void openMain(ServerPlayer p) {
		open(p, "PracticeKit", 5, page -> {
			// 2.6.2: each by its own permission (ops and the singleplayer host always; others when given it)
			if (Perms.allowed(p, Perms.Feature.BOT)) {
				page.put(11, icon(Items.ARMOR_STAND, "연습 봇", ChatFormatting.AQUA, "/practicebot", "봇 소환 (개수·레벨·키트·스킨·캐릭터·이름·타겟)",
					"목록, 제거", "", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openBots(pl)));
			} else page.put(11, noPerm("연습 봇"), NONE);
			if (Perms.allowed(p, Perms.Feature.KIT)) {
				page.put(13, icon(Items.DIAMOND_SWORD, "키트", ChatFormatting.AQUA, "/kit", "MCPVP 키트 메뉴·배치 편집",
					"인벤토리 저장, 저장한 키트 받기·삭제", "", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openKits(pl)));
			} else page.put(13, noPerm("키트"), NONE);
			if (Perms.allowed(p, Perms.Feature.PING)) {
				int[] lag = FakeLag.get(p.getUUID());
				page.put(29, icon(Items.CLOCK, "핑 흉내", ChatFormatting.AQUA, "/ping", "지금: " + lag[0] + "ms ± " + lag[1] + "ms",
					"", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openPing(pl)));
			} else page.put(29, noPerm("핑 흉내"), NONE);
			if (Perms.isManager(p)) {
				page.put(22, icon(Items.NAME_TAG, "권한", ChatFormatting.GOLD, "/pkperm", "연습 봇·키트·핑 흉내를 누가 쓸지",
					"(OP와 싱글플레이 주인은 항상 사용 가능)", "", "ℹ 클릭: 열기"), (pl, b, s) -> later(() -> openPerms(pl, Perms.Feature.BOT)));
			}
			String joined = Battlefields.joinedName(p.getUUID());
			page.put(15, icon(Items.LODESTONE, "대결장", ChatFormatting.AQUA, "/battlefield", "대결장 만들기·참가·나가기·설정·삭제",
				"대결장 " + Battlefields.views().size() + "개" + (joined != null ? " (참가 중: " + joined + ")" : ""), "", "ℹ 클릭: 열기"),
				(pl, b, s) -> later(() -> openArenas(pl)));
			page.put(31, icon(Items.SPYGLASS, "조준선", ChatFormatting.AQUA, "F7: 조준선 켜기/끄기 (설정 > 조작에서 바꿀 수 있음)"), NONE);
			page.put(33, icon(Items.BOOK, "모든 명령어", ChatFormatting.AQUA,
				"/pk - 이 메뉴 (오른쪽 Shift)", "/practicebot spawn|list|target|remove|clear|stats|learning", "/kit, /kit edit|save|load|delete|list",
				"/ping set|off|get", "/battlefield new|join|leave|modify|del|list", "", "ℹ 클릭: 채팅에 사용법"),
				(pl, b, s) -> help(pl));
			page.close();
		});
	}

	private static ItemStack noPerm(String what) {
		return icon(Items.BARRIER, what, ChatFormatting.DARK_GRAY, "권한이 없습니다", "OP에게 받을 수 있습니다 (/pkperm)");
	}

	// ------------------------------------------------------------------ permissions (2.6.2)

	/**
	 * Who may use the bots, the kits and the ping: the three features on top (the chosen one glows), who may by
	 * default (only ops, or everybody), and the players: click a head to give or take the feature.
	 */
	static void openPerms(ServerPlayer p, Perms.Feature chosen) {
		if (!Perms.isManager(p)) return;
		open(p, "권한: " + chosen.label, 6, page -> {
			Perms.Feature[] fs = Perms.Feature.values();
			net.minecraft.world.item.Item[] icons = {Items.ARMOR_STAND, Items.DIAMOND_SWORD, Items.CLOCK};
			for (int i = 0; i < fs.length; i++) {
				Perms.Feature f = fs[i];
				boolean on = f == chosen;
				page.put(11 + i * 2, glow(icon(icons[i], f.label, on ? ChatFormatting.GREEN : ChatFormatting.AQUA,
					"/" + (f == Perms.Feature.BOT ? "practicebot" : f.id), Perms.everyone(f) ? "모두 사용 가능" : "OP + 허용한 " + Perms.grantedList(f).size() + "명",
					"", on ? "▶ 지금 보는 중" : "ℹ 클릭: 이 기능 보기"), on), (pl, b, s) -> {
					if (!on) later(() -> openPerms(pl, f));
				});
			}
			boolean all = Perms.everyone(chosen);
			page.put(22, icon(new ItemStack(item(all ? "lime_wool" : "orange_wool")), all ? "기본: 모두 사용 가능" : "기본: OP와 허용한 사람만",
				all ? ChatFormatting.GREEN : ChatFormatting.GOLD, "/pkperm " + chosen.id + (all ? " everyone" : " ops"), "",
				"ℹ 클릭: " + (all ? "OP와 허용한 사람만으로" : "모두 사용 가능으로")), (pl, b, s) -> {
				Perms.setEveryone(server(pl), chosen, !Perms.everyone(chosen));
				later(() -> openPerms(pl, chosen));
			});
			int[] slots = {28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
			MinecraftServer server = server(p);
			Map<UUID, String> granted = Perms.grantedList(chosen);
			List<UUID> ids = Perms.menuPlayers(server, chosen);
			int n = 0;
			for (UUID id : ids) {
				if (n >= slots.length) break;
				ServerPlayer o = server.getPlayerList().getPlayer(id);
				String name = o != null ? o.getName().getString() : granted.getOrDefault(id, "?");
				ItemStack h = head(o != null ? ResolvableProfile.createResolved(o.getGameProfile()) : ResolvableProfile.createUnresolved(name));
				if (o != null && Perms.isManager(o)) {
					page.put(slots[n++], icon(h, name, ChatFormatting.GOLD, "OP / 주인: 항상 사용 가능"), NONE);
					continue;
				}
				boolean has = granted.containsKey(id);
				String state = has ? "✔ 허용됨" : all ? "모두 사용 가능 (따로 허용 안 함)" : "✖ 허용 안 됨";
				page.put(slots[n++], glow(icon(h, name, has ? ChatFormatting.GREEN : ChatFormatting.WHITE, state, o == null ? "(접속 안 함)" : "",
					"", "ℹ 클릭: " + (has ? "허용 취소" : "허용")), has), (pl, b, s) -> {
					Perms.setGranted(server(pl), chosen, id, name, !has);
					ServerPlayer t = server(pl).getPlayerList().getPlayer(id);
					if (t != null) t.sendSystemMessage(Component.translatable(has ? "perm.practicekit.lost" : "perm.practicekit.got",
						Component.translatable("perm.practicekit.feature." + chosen.id)));
					later(() -> openPerms(pl, chosen));
				});
			}
			if (ids.size() > slots.length) page.put(44, icon(Items.PAPER, "+" + (ids.size() - slots.length) + "명 더", ChatFormatting.GRAY,
				"/pkperm " + chosen.id + " grant|revoke <이름>"), NONE);
			page.put(4, icon(Items.BOOK, "명령어", ChatFormatting.AQUA, "/pkperm (지금 설정 보기)", "/pkperm <bot|kit|ping> everyone|ops",
				"/pkperm <bot|kit|ping> grant|revoke <이름>", "LuckPerms: practicekit.bot / .kit / .ping"), NONE);
			page.back(() -> openMain(p));
			page.close();
		});
	}

	private static void help(ServerPlayer p) {
		String[] lines = {
			"§b/pk§7 - 이 메뉴 (오른쪽 Shift)",
			"§b/practicebot spawn [개수] [레벨|티어] [키트] [스킨 | as 캐릭터] [target <타겟>] [name <이름>]§7 (/bot 도 같음)",
			"§b/practicebot list | target <이름|all> <타겟> | remove <이름> | clear [all] | kits | skins",
			"§b/practicebot stats [reset] | learning stats|reset [키트]§7 (행동 통계·학습은 명령어로만)",
			"§7타겟: " + String.join(", ", BotTargets.MODES) + ", <플레이어>, <봇 이름>",
			"§b/kit§7 키트 메뉴 · §b/kit edit <키트>§7 배치 편집 · §b/kit save|load|delete <이름>§7 · §b/kit load default <키트>",
			"§b/ping set <ms> [흔들림] | off | get",
			"§b/battlefield new <키트> <bot [as 캐릭터]|플레이어> <이름> [판수 승수 [커스텀키트 [봇레벨|- [시드 [카운트다운 [맵]]]]]]",
			"§b/battlefield modify <이름> <판수> <승수> | customkit | level | map | seed | countdown <초> | bots <수> | kit | target <타겟>",
			"§b/battlefield modify <이름> bot <번호> kit|level|persona|target <값>",
			"§b/battlefield join <이름> [키트] | leave | del <이름> | list",
			"§b/pkperm [bot|kit|ping] [everyone | ops | grant <이름> | revoke <이름>]§7 (OP: 누가 쓸지)",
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

	/** The level the bots get: the character's own level when that is forced. */
	private static int spawnLevel(State st) {
		Persona.P pp = st.persona == null ? null : Persona.find(st.persona);
		return pp != null && st.forceLevel ? pp.level() : st.level;
	}

	static void openBots(ServerPlayer p) {
		State st = state(p);
		open(p, "연습 봇 (/practicebot)", 6, page -> {
			// 1.18: the name tag top left: the bot's name (unique, used by commands, shown above it)
			page.put(0, icon(Items.NAME_TAG, "봇 이름: " + (st.botName == null ? "자동" : st.botName), ChatFormatting.AQUA,
				"영문·숫자·_ 16자까지, 겹치지 않는 이름", "명령어(타겟·제거)에 쓰이고 봇 머리 위에 표시", "여러 마리면 이름2, 이름3...", "",
				"ℹ 좌클릭: 이름 바꾸기", "ℹ 우클릭: 자동"), (pl, b, s) -> {
				if (b == 1) st.botName = null;
				else later(() -> ask(pl, "봇 이름", st.botName == null ? "Bot" : st.botName, n -> {
					if (n.matches("[A-Za-z0-9_]{1,16}") && !BotTargets.isMode(n.toLowerCase(Locale.ROOT))) {
						if (BotTargets.botByName(server(pl), n) != null) {
							pl.sendSystemMessage(Component.translatable("command.practicekit.botname.taken", n));
						} else {
							st.botName = n;
						}
					} else {
						pl.sendSystemMessage(Component.translatable("command.practicekit.botname.invalid", n));
					}
					openBots(pl);
				}, () -> openBots(pl)));
			});
			// count
			page.put(10, icon(item("red_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.count = clamp(st.count - 10, 1, 100));
			page.put(11, icon(item("pink_stained_glass_pane"), "-1", ChatFormatting.RED), (pl, b, s) -> st.count = clamp(st.count - 1, 1, 100));
			ItemStack c = icon(Items.ARMOR_STAND, "개수: " + st.count, ChatFormatting.WHITE, "1~100");
			c.setCount(clamp(st.count, 1, 64));
			page.put(13, c, NONE);
			page.put(15, icon(item("lime_stained_glass_pane"), "+1", ChatFormatting.GREEN), (pl, b, s) -> st.count = clamp(st.count + 1, 1, 100));
			page.put(16, icon(item("green_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.count = clamp(st.count + 10, 1, 100));
			// level
			boolean forced = st.persona != null && st.forceLevel;
			page.put(19, icon(item("red_stained_glass_pane"), "-100", ChatFormatting.RED), (pl, b, s) -> st.level = clamp(st.level - 100, 0, 1000));
			page.put(20, icon(item("pink_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> st.level = clamp(st.level - 10, 0, 1000));
			page.put(22, icon(Items.EXPERIENCE_BOTTLE, "레벨: " + spawnLevel(st) + " (" + tierOf(spawnLevel(st)) + ")", ChatFormatting.WHITE,
				forced ? "캐릭터 고유 레벨 강제 적용 중" : "0~1000", "", "ℹ 좌클릭: 다음 티어 · 우클릭: 이전 티어"),
				(pl, b, s) -> st.level = nextPreset(st.level, b == 1 ? -1 : 1));
			page.put(24, icon(item("lime_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> st.level = clamp(st.level + 10, 0, 1000));
			page.put(25, icon(item("green_stained_glass_pane"), "+100", ChatFormatting.GREEN), (pl, b, s) -> st.level = clamp(st.level + 100, 0, 1000));
			// kit (built-in only, 1.18), skin, persona
			List<String> kitLore = new ArrayList<>(KitMenus.wrap(Kits.DESCRIPTIONS.getOrDefault(st.kit, ""), 34));
			kitLore.add("");
			kitLore.add("ℹ 클릭: 키트 고르기");
			page.put(29, icon(KitMenus.kitItem(st.kit), "키트: " + KitMenus.displayName(st.kit), ChatFormatting.AQUA, kitLore),
				(pl, b, s) -> later(() -> pickKit(pl, k -> {
					st.kit = k;
					openBots(pl);
				}, () -> openBots(pl))));
			ItemStack skinIcon = st.persona != null ? personaHead(st.persona) : st.skin == null ? new ItemStack(Items.PLAYER_HEAD) : skinHead(p, st.skin);
			page.put(31, icon(skinIcon, "스킨: " + (st.skin == null ? "무작위" : st.skin), ChatFormatting.AQUA,
				st.persona != null ? "캐릭터를 고르면 그 캐릭터의 스킨" : "", "ℹ 클릭: 스킨 고르기 · 우클릭: 무작위"), (pl, b, s) -> {
				if (b == 1) st.skin = null;
				else {
					st.skinMark = st.skin;
					later(() -> pickSkin(pl, 0, n -> {
						st.skin = n;
						openBots(pl);
					}, () -> openBots(pl)));
				}
			});
			ItemStack personaIcon = st.persona == null ? new ItemStack(Items.WITHER_SKELETON_SKULL) : personaHead(st.persona);
			page.put(33, icon(personaIcon, "캐릭터: " + (st.persona == null ? "없음 (일반 봇)" : st.persona), ChatFormatting.AQUA,
				"Unstable SMP 캐릭터 (as <이름>)", "캐릭터 고유 레벨: " + (st.forceLevel ? "강제 적용" : "적용 안 함 (위 레벨 사용)"), "",
				"ℹ 클릭: 고르기 · 우클릭: 없음"), (pl, b, s) -> {
				if (b == 1) st.persona = null;
				else later(() -> pickPersona(pl, () -> st.forceLevel, v -> st.forceLevel = v, n -> {
					st.persona = n;
					openBots(pl);
				}, () -> openBots(pl)));
			});
			// 1.18 actions: spawn, list, target, remove (a gap between each)
			String cmd = spawnCommand(st);
			page.put(37, icon(Items.EMERALD_BLOCK, "소환", ChatFormatting.GREEN, "/" + cmd, "", "ℹ 클릭: 소환 (메뉴 닫힘)"), (pl, b, s) -> {
				page.locked = true;
				later(() -> {
					pl.closeContainer();
					run(pl, cmd);
				});
			});
			long mine = BotTargets.allBots(server(p)).stream().filter(m -> BotTargets.ownedBy(m, p.getUUID())).count();
			page.put(39, icon(Items.PAPER, "내 봇 목록", ChatFormatting.WHITE, "/practicebot list", "지금 " + mine + "마리", "", "ℹ 클릭: 열기"),
				(pl, b, s) -> later(() -> openBotList(pl, 0)));
			page.put(41, icon(Items.TARGET, "타겟: " + targetLabel(st.target), ChatFormatting.AQUA, "새로 소환하는 봇이 노릴 상대", "", "ℹ 클릭: 고르기"),
				(pl, b, s) -> later(() -> pickTarget(pl, "소환할 봇의 타겟", st.target, t -> {
					st.target = t;
					openBots(pl);
				}, () -> openBots(pl), 0)));
			page.put(43, icon(Items.TNT, "내 봇 모두 제거", ChatFormatting.RED, "/practicebot clear", "내가 소환한 봇만 없앱니다 (" + mine + "마리)"),
				(pl, b, s) -> run(pl, "practicebot clear"));
			page.put(49, icon(Items.BOOK, "키트 설명", ChatFormatting.WHITE, "/practicebot kits", "ℹ 클릭: 채팅에 표시"),
				(pl, b, s) -> run(pl, "practicebot kits"));
			page.back(() -> openMain(p));
			page.close();
		});
	}

	private static String spawnCommand(State st) {
		StringBuilder c = new StringBuilder("practicebot spawn " + st.count + " " + spawnLevel(st) + " " + st.kit);
		if (st.persona != null) c.append(" as ").append(st.persona);
		else if (st.skin != null) c.append(' ').append(st.skin);
		if (!BotTargets.DEFAULT.equals(st.target)) c.append(" target ").append(st.target);
		if (st.botName != null) c.append(" name ").append(st.botName);
		return c.toString();
	}

	private static String targetLabel(String t) {
		return switch (t) {
			case "this" -> "나 (이 플레이어)";
			case "nearest_player" -> "가장 가까운 플레이어";
			case "random_player" -> "무작위 플레이어";
			case "most_damaged_player" -> "가장 많이 다친 플레이어";
			case "most_dangerous_player" -> "가장 위험한 플레이어";
			case "least_dangerous_player" -> "가장 덜 위험한 플레이어";
			case "nearest_bot" -> "가장 가까운 봇";
			case "random_bot" -> "무작위 봇";
			case "random" -> "무작위 (플레이어·봇)";
			case "nearest" -> "가장 가까운 (플레이어·봇)";
			case "most_damaged" -> "가장 많이 다친 (플레이어·봇)";
			case "most_dangerous" -> "가장 위험한 (플레이어·봇)";
			case "least_dangerous" -> "가장 덜 위험한 (플레이어·봇)";
			default -> t;
		};
	}

	private static Item targetItem(String t) {
		return switch (t) {
			case "this" -> Items.PLAYER_HEAD;
			case "nearest_player", "nearest_bot", "nearest" -> Items.COMPASS;
			case "random_player", "random_bot", "random" -> Items.ENDER_EYE;
			case "most_damaged_player", "most_damaged" -> Items.REDSTONE;
			case "most_dangerous_player", "most_dangerous" -> Items.NETHERITE_SWORD;
			case "least_dangerous_player", "least_dangerous" -> Items.WOODEN_SWORD;
			default -> Items.ARMOR_STAND;
		};
	}

	/** Target picker (1.18): the modes, then every player online and every living bot by name. */
	private static void pickTarget(ServerPlayer p, String title, String current, Consumer<String> done, Runnable back, int pageNo) {
		List<Entry> entries = new ArrayList<>();
		for (String m : BotTargets.MODES) {
			ItemStack base = m.equals("this") ? head(ResolvableProfile.createResolved(p.getGameProfile())) : new ItemStack(targetItem(m));
			if (m.endsWith("_bot")) base = new ItemStack(Items.ARMOR_STAND);
			entries.add(new Entry(glow(icon(base, targetLabel(m), m.equals(current) ? ChatFormatting.YELLOW : ChatFormatting.AQUA, m,
				m.equals(current) ? "✔ 지금 선택됨" : "", "ℹ 클릭: 고르기"), m.equals(current)), (pl, b, s) -> later(() -> done.accept(m))));
		}
		for (ServerPlayer o : server(p).getPlayerList().getPlayers()) {
			String n = o.getName().getString();
			entries.add(new Entry(glow(icon(head(ResolvableProfile.createResolved(o.getGameProfile())), n, n.equals(current) ? ChatFormatting.YELLOW
				: ChatFormatting.LIGHT_PURPLE, "플레이어", "ℹ 클릭: 이 플레이어만 노림"), n.equals(current)), (pl, b, s) -> later(() -> done.accept(n))));
		}
		for (Mannequin m : BotTargets.allBots(server(p))) {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			if (n == null) continue;
			entries.add(new Entry(glow(icon(head(m.get(DataComponents.PROFILE)), n, n.equals(current) ? ChatFormatting.YELLOW : ChatFormatting.GREEN,
				"봇", "ℹ 클릭: 이 봇만 노림"), n.equals(current)), (pl, b, s) -> later(() -> done.accept(n))));
		}
		open(p, title, 6, page -> {
			grid(page, entries, pageNo, pg -> later(() -> pickTarget(p, title, current, done, back, pg)));
			page.back(back);
			page.close();
		});
	}

	private static List<Entry> botEntries(ServerPlayer p, int pageNo) {
		State st = state(p);
		List<Mannequin> bots = new ArrayList<>(BotTargets.allBots(server(p)));
		bots.removeIf(m -> !BotTargets.ownedBy(m, p.getUUID()));
		Function<Mannequin, String> nameOf = m -> {
			String n = ((PracticeBotHolder) m).practicekit$getSettings().name;
			return n == null ? m.getName().getString() : n;
		};
		if (st.botSearch != null) bots.removeIf(m -> !nameOf.apply(m).toLowerCase(Locale.ROOT).contains(st.botSearch.toLowerCase(Locale.ROOT)));
		Comparator<Mannequin> byName = Comparator.comparing(m -> nameOf.apply(m).toLowerCase(Locale.ROOT));
		switch (st.botSort) {
			case AZ -> bots.sort(byName);
			case ZA -> bots.sort(byName.reversed());
			case ADDED -> bots.sort(Comparator.comparingInt(Mannequin::getId));
		}
		List<Entry> entries = new ArrayList<>();
		for (Mannequin m : bots) {
			BotSettings s = ((PracticeBotHolder) m).practicekit$getSettings();
			String n = nameOf.apply(m);
			boolean confirm = ("bot:" + n).equals(st.pendingDelete);
			entries.add(new Entry(icon(head(m.get(DataComponents.PROFILE)), n, confirm ? ChatFormatting.RED : ChatFormatting.AQUA,
				"레벨 " + s.level + " · 키트 " + KitMenus.displayName(s.kit),
				"체력 " + Math.round(m.getHealth()) + "/" + Math.round(m.getMaxHealth()),
				"타겟: " + targetLabel(s.targetMode),
				"위치: " + m.blockPosition().toShortString(), "",
				"ℹ 좌클릭: 타겟 바꾸기", confirm ? "ℹ 한 번 더 우클릭하면 제거됩니다" : "ℹ 우클릭: 제거"), (pl, b, sh) -> {
				if (b == 1) {
					if (confirm) {
						st.pendingDelete = null;
						run(pl, "practicebot remove " + n);
						later(() -> openBotList(pl, pageNo));
					} else {
						st.pendingDelete = "bot:" + n;
					}
				} else {
					st.pendingDelete = null;
					later(() -> pickTarget(pl, n + "의 타겟", s.targetMode, t -> {
						run(pl, "practicebot target " + n + " " + t);
						openBotList(pl, pageNo);
					}, () -> openBotList(pl, pageNo), 0));
				}
			}));
		}
		return entries;
	}

	/** The player's own bots, laid out like the skin list (1.18). */
	static void openBotList(ServerPlayer p, int pageNo) {
		State st = state(p);
		int count = (int) BotTargets.allBots(server(p)).stream().filter(m -> BotTargets.ownedBy(m, p.getUUID())).count();
		open(p, "내 봇 목록 (" + count + ")", 6, page -> {
			List<Entry> entries = botEntries(p, pageNo);
			page.put(0, sortIcon(st.botSort), (pl, b, s) -> {
				st.botSort = nextSort(st.botSort, b);
				later(() -> openBotList(pl, 0));
			});
			page.put(1, searchIcon(st.botSearch), (pl, b, s) -> {
				if (b == 1) {
					st.botSearch = null;
					later(() -> openBotList(pl, 0));
				} else {
					later(() -> ask(pl, "봇 이름 검색", st.botSearch == null ? "" : st.botSearch, q -> {
						st.botSearch = q.isBlank() ? null : q;
						openBotList(pl, 0);
					}, () -> openBotList(pl, 0)));
				}
			});
			if (entries.isEmpty()) page.put(22, icon(Items.PAPER, "봇 없음", ChatFormatting.GRAY, "내가 소환한 봇이 여기 보입니다"), NONE);
			grid(page, entries, pageNo, pg -> later(() -> openBotList(p, pg)));
			page.back(() -> openBots(p));
			page.close();
		});
	}

	// ------------------------------------------------------------------ pickers

	/** Built-in kits only (1.18: a bot or an arena never takes a saved kit from here). */
	private static void pickKit(ServerPlayer p, Consumer<String> done, Runnable back) {
		pickKitPage(p, done, back, 0);
	}

	private static void pickKitPage(ServerPlayer p, Consumer<String> done, Runnable back, int pageNo) {
		List<String> all = new ArrayList<>(Kits.DESCRIPTIONS.keySet());
		pickPage(p, "키트", all, KitMenus::kitItem, done, back, pageNo);
	}

	private static void pick(ServerPlayer p, String what, List<String> options, Function<String, ItemStack> iconOf, Consumer<String> done, Runnable back) {
		pickPage(p, what, options, iconOf, done, back, 0);
	}

	private static void pickPage(ServerPlayer p, String what, List<String> options, Function<String, ItemStack> iconOf,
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

	/**
	 * Skins (1.18): heads wearing the real skins, spaced out. Top left: sort (hopper), add a player's skin from
	 * Mojang (nether star), search (sign). A saved skin can be deleted with a right-click (twice).
	 */
	private static void pickSkin(ServerPlayer p, int pageNo, Consumer<String> done, Runnable back) {
		State st = state(p);
		MinecraftServer server = server(p);
		open(p, "스킨 고르기", 6, page -> {
			List<Entry> entries = skinEntries(p, pageNo, done, back);
			page.put(0, sortIcon(st.skinSort), (pl, b, s) -> {
				st.skinSort = nextSort(st.skinSort, b);
				later(() -> pickSkin(pl, 0, done, back));
			});
			page.put(1, icon(Items.NETHER_STAR, "스킨 추가", ChatFormatting.LIGHT_PURPLE, "플레이어 닉네임으로 Mojang에서 스킨을 받아 저장",
				"인터넷 연결이 필요합니다", "", "ℹ 클릭: 닉네임 입력"), (pl, b, s) -> {
				page.locked = true;
				addSkin(pl, () -> pickSkin(pl, 0, done, back));
			});
			page.put(2, searchIcon(st.skinSearch), (pl, b, s) -> {
				if (b == 1) {
					st.skinSearch = null;
					later(() -> pickSkin(pl, 0, done, back));
				} else {
					later(() -> ask(pl, "스킨 검색", st.skinSearch == null ? "" : st.skinSearch, q -> {
						st.skinSearch = q.isBlank() ? null : q;
						pickSkin(pl, 0, done, back);
					}, () -> pickSkin(pl, 0, done, back)));
				}
			});
			page.put(8, icon(Items.ENDER_EYE, "무작위", ChatFormatting.WHITE, "봇마다 들어 있는 스킨 중 하나", "", "ℹ 클릭: 고르기"),
				(pl, b, s) -> later(() -> done.accept(null)));
			if (entries.isEmpty()) page.put(22, icon(Items.PAPER, "찾는 스킨 없음", ChatFormatting.GRAY, "검색어: " + st.skinSearch), NONE);
			grid(page, entries, pageNo, pg -> later(() -> pickSkin(p, pg, done, back)));
			page.back(back);
			page.close();
		});
	}

	private static List<Entry> skinEntries(ServerPlayer p, int pageNo, Consumer<String> done, Runnable back) {
		State st = state(p);
		MinecraftServer server = server(p);
		List<Entry> entries = new ArrayList<>();
		for (SkinLibrary.Entry e : SkinLibrary.list(server, st.skinSort, st.skinSearch)) {
			boolean confirm = ("skin:" + e.name()).equals(st.pendingDelete);
			boolean chosen = e.name().equalsIgnoreCase(st.skinMark);
			List<String> lore = new ArrayList<>();
			lore.add(e.bundled() ? "모드에 들어 있는 스킨" : "추가한 스킨");
			if (chosen) lore.add("✔ 지금 선택됨");
			lore.add("");
			lore.add("ℹ 클릭: 고르기");
			if (!e.bundled()) lore.add(confirm ? "ℹ 한 번 더 우클릭하면 삭제됩니다" : "ℹ 우클릭: 목록에서 삭제");
			entries.add(new Entry(glow(icon(head(e.profile()), e.name(), confirm ? ChatFormatting.RED : chosen ? ChatFormatting.YELLOW : ChatFormatting.AQUA, lore),
				chosen), (pl, b, s) -> {
				if (b == 1 && !e.bundled()) {
					if (confirm) {
						st.pendingDelete = null;
						SkinLibrary.remove(server, e.name());
						later(() -> pickSkin(pl, pageNo, done, back));
					} else {
						st.pendingDelete = "skin:" + e.name();
					}
				} else if (b != 1) {
					st.pendingDelete = null;
					later(() -> done.accept(e.name()));
				}
			}));
		}
		return entries;
	}

	/** The pearl-teleport sound, lower: "not now". */
	private static void denied(ServerPlayer p) {
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.PLAYER_TELEPORT, SoundSource.PLAYERS, 1F, 0.5F);
	}

	/**
	 * Adding a skin: whether Mojang can be reached is checked the moment the star is clicked. Offline: the menu
	 * closes with a low pearl sound. Online: type a nickname; that player's skin is fetched and saved (a player that
	 * doesn't exist is saved as Steve). A failed lookup closes the menu; anything worse saves and leaves the game.
	 */
	private static void addSkin(ServerPlayer p, Runnable reopen) {
		MinecraftServer server = server(p);
		p.sendSystemMessage(Component.literal("[PracticeKit] 인터넷 연결 확인 중...").withStyle(ChatFormatting.GRAY));
		SkinLibrary.online(server).whenCompleteAsync((ok, err) -> {
			try {
				if (err != null || ok == null || !ok) {
					p.closeContainer();
					denied(p);
					p.sendSystemMessage(Component.literal("[PracticeKit] 오프라인이라 스킨을 추가할 수 없습니다.").withStyle(ChatFormatting.RED));
					return;
				}
				ask(p, "추가할 플레이어 닉네임", "", name -> {
					p.closeContainer();
					p.sendSystemMessage(Component.literal("[PracticeKit] " + name + " 스킨 받는 중...").withStyle(ChatFormatting.GRAY));
					SkinLibrary.fetch(server, name).whenCompleteAsync((res, err2) -> {
						try {
							if (err2 != null) {
								fatal(p, err2);
								return;
							}
							switch (res) {
								case FOUND -> {
									p.sendSystemMessage(Component.literal("[PracticeKit] " + name + " 스킨을 저장했습니다.").withStyle(ChatFormatting.GREEN));
									reopen.run();
								}
								case NO_PLAYER -> {
									p.sendSystemMessage(Component.literal("[PracticeKit] " + name + " 플레이어가 없어 스티브로 저장했습니다.").withStyle(ChatFormatting.YELLOW));
									reopen.run();
								}
								case FAILED -> {
									p.closeContainer();
									denied(p);
									p.sendSystemMessage(Component.literal("[PracticeKit] 스킨을 받지 못했습니다 (연결 오류).").withStyle(ChatFormatting.RED));
								}
							}
						} catch (RuntimeException e) {
							failed(p, e);
						} catch (Throwable t) {
							fatal(p, t);
						}
					}, server);
				}, reopen);
			} catch (RuntimeException e) {
				failed(p, e);
			} catch (Throwable t) {
				fatal(p, t);
			}
		}, server);
	}

	/**
	 * Characters (1.18): heads wearing each character's skin; bottom right, whether the character's own level is
	 * forced (lime pane on, red pane off).
	 */
	private static void pickPersona(ServerPlayer p, java.util.function.BooleanSupplier force, Consumer<Boolean> setForce,
									Consumer<String> done, Runnable back) {
		List<Entry> entries = new ArrayList<>();
		for (String n : Persona.names()) {
			Persona.P pp = Persona.find(n);
			List<String> lore = new ArrayList<>();
			if (pp != null) {
				lore.add("고유 레벨 " + pp.level() + " (" + tierOf(pp.level()) + ") · 키트 " + KitMenus.displayName(pp.kit()));
				lore.addAll(KitMenus.wrap(pp.note(), 34));
			}
			lore.add("");
			lore.add("ℹ 클릭: 고르기");
			entries.add(new Entry(icon(personaHead(n), n, ChatFormatting.AQUA, lore), (pl, b, s) -> later(() -> done.accept(n))));
		}
		open(p, "캐릭터 고르기", 6, page -> {
			grid(page, entries, 0, pg -> {
			});
			boolean on = force.getAsBoolean();
			page.put(53, icon(item(on ? "lime_stained_glass_pane" : "red_stained_glass_pane"), "캐릭터 고유 레벨 강제 적용: " + (on ? "켜짐" : "꺼짐"),
				on ? ChatFormatting.GREEN : ChatFormatting.RED, "켜면 고른 레벨 대신 캐릭터 자신의 레벨", "", "ℹ 클릭: 바꾸기"),
				(pl, b, s) -> setForce.accept(!force.getAsBoolean()));
			page.back(back);
		});
	}

	// ------------------------------------------------------------------ text input (anvil)

	/** Asks for a word in an anvil: the name field starts with {@code start}; taking the result item confirms. */
	static void ask(ServerPlayer p, String title, String start, Consumer<String> done, Runnable cancel) {
		p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Prompt(id, inv, start, done, cancel),
			KitMenus.title(title)));
	}

	/** Asks for a whole number; anything else is refused with a message and asks again. */
	static void askNumber(ServerPlayer p, String title, int start, int lo, int hi, java.util.function.IntConsumer done, Runnable cancel) {
		ask(p, title + " (" + lo + "~" + hi + ")", Integer.toString(start), t -> {
			try {
				done.accept(clamp(Integer.parseInt(t.trim()), lo, hi));
			} catch (NumberFormatException e) {
				p.sendSystemMessage(Component.literal("[PracticeKit] 숫자가 아닙니다: " + t).withStyle(ChatFormatting.RED));
				askNumber(p, title, start, lo, hi, done, cancel);
			}
		}, cancel);
	}

	private static final class Prompt extends AnvilMenu implements ServerMenu {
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
			paper.set(DataComponents.CUSTOM_NAME, Component.literal(start.isEmpty() ? " " : start));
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
		//#if MC >= 26.1
		public void clicked(int slot, int button, ContainerInput input, Player player) {
		//#else
		//$$ public void clicked(int slot, int button, ClickType input, Player player) {
		//#endif
			// only the result slot does anything: it confirms the text
			if (slot == 2 && player instanceof ServerPlayer sp && !finished && text != null && !text.isEmpty()) {
				finished = true;
				click(sp);
				String t = text;
				later(() -> {
					try {
						done.accept(t);
					} catch (RuntimeException e) {
						failed(sp, e);
					}
				});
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
			int have = PlayerKits.countOwnedBy(server(p), p.getUUID().toString());
			page.put(12, icon(Items.CHEST, "지금 인벤토리 저장", ChatFormatting.AQUA, "/kit save <이름>", "이름: 영문 소문자·숫자·_·- (모루에 입력)",
				"한 사람당 " + PlayerKits.MAX_PER_PLAYER + "개까지 (지금 " + have + "개)", "", "ℹ 클릭: 이름 입력"),
				(pl, b, s) -> later(() -> ask(pl, "저장할 키트 이름", "mykit", name -> {
					run(pl, "kit save " + name);
					openKits(pl);
				}, () -> openKits(pl))));
			page.put(14, icon(Items.PAPER, "저장한 키트 목록", ChatFormatting.WHITE, "/kit list", "ℹ 클릭: 채팅에 표시"), (pl, b, s) -> run(pl, "kit list"));
			page.put(16, icon(Items.ANVIL, "배치 편집", ChatFormatting.AQUA, "/kit edit <키트>", "", "ℹ 클릭: 키트 고르기"),
				(pl, b, s) -> later(() -> pickKit(pl, k -> KitMenus.openEditor(pl, k, 0), () -> openKits(pl))));
			List<String> saved = PlayerKits.list(server(p));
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
				page.put(31, icon(Items.PAPER, "저장한 키트 없음", ChatFormatting.GRAY, "위의 상자로 지금 인벤토리를 저장"), NONE);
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
			// 1.18: left-click the clock to type the number
			page.put(13, icon(Items.CLOCK, "핑: " + st.ping + "ms", ChatFormatting.WHITE, "0~2000ms", "지금 적용된 값: " + FakeLag.get(p.getUUID())[0] + "ms", "",
				"ℹ 좌클릭: 숫자 입력"), (pl, b, s) -> {
				if (b == 0) later(() -> askNumber(pl, "핑 (ms)", st.ping, 0, 2000, v -> {
					st.ping = v;
					openPing(pl);
				}, () -> openPing(pl)));
			});
			page.put(15, icon(item("lime_stained_glass_pane"), "+10ms", ChatFormatting.GREEN), (pl, b, s) -> st.ping = clamp(st.ping + 10, 0, 2000));
			page.put(16, icon(item("green_stained_glass_pane"), "+50ms", ChatFormatting.GREEN), (pl, b, s) -> st.ping = clamp(st.ping + 50, 0, 2000));
			page.put(19, icon(item("red_stained_glass_pane"), "-20ms", ChatFormatting.RED), (pl, b, s) -> st.jitter = clamp(st.jitter - 20, 0, 500));
			page.put(20, icon(item("pink_stained_glass_pane"), "-5ms", ChatFormatting.RED), (pl, b, s) -> st.jitter = clamp(st.jitter - 5, 0, 500));
			page.put(22, icon(Items.REPEATER, "흔들림: ±" + st.jitter + "ms", ChatFormatting.WHITE, "0~500ms", "지금 적용된 값: ±" + FakeLag.get(p.getUUID())[1] + "ms", "",
				"ℹ 좌클릭: 숫자 입력"), (pl, b, s) -> {
				if (b == 0) later(() -> askNumber(pl, "흔들림 (ms)", st.jitter, 0, 500, v -> {
					st.jitter = v;
					openPing(pl);
				}, () -> openPing(pl)));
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
				boolean may = v.canJoin(me);
				boolean here = v.name().equals(joined);
				boolean waiting = v.phase().equals("WAITING");
				List<String> lore = new ArrayList<>();
				lore.add("키트: " + KitMenus.displayName(v.type()) + " (" + v.type() + ")");
				lore.add("주인장: " + v.ownerName());
				lore.add("상대: " + (v.withBots() ? v.opponentLabel() : "봇 없음 (들어온 플레이어끼리)"));
				lore.add("참가: " + accessLabel(v.access(), v.accessEntries()));
				lore.add(v.rounds() + "판 " + v.wins() + "선승 · 맵: " + v.map() + " · 카운트다운 " + v.countdown() + "초");
				if (!v.record().isEmpty()) lore.add("전적: " + v.record());
				lore.add("상태: " + phase(v.phase()) + (v.joined() > 0 ? " · 대기 " + v.joined() + "명: " + String.join(", ", v.joinedNames()) : ""));
				lore.add("");
				if (here) {
					lore.add("✔ 여기서 기다리는 중");
					lore.add("ℹ 좌클릭: 대기실 (즉시 플레이·나가기)");
				} else if (!may) {
					lore.add("✖ 참가할 수 없음 (주인장이 제한함)");
				} else if (!waiting) {
					lore.add("지금 대결 중");
				} else if (joined != null) {
					lore.add("다른 대결장에서 기다리는 중 (" + joined + ")");
				} else {
					lore.add("ℹ 좌클릭: 참가 (대기실로)");
					if (v.customKits()) lore.add("ℹ 우클릭: 저장한 키트로 참가");
				}
				if (mine) lore.add("ℹ Shift+클릭: 설정·삭제");
				ItemStack it = glow(icon(KitMenus.kitItem(v.type()), v.name(), here ? ChatFormatting.GREEN : may ? ChatFormatting.AQUA : ChatFormatting.GRAY, lore), here);
				page.put(9 + i++, it, (pl, b, s) -> {
					if (s && mine) {
						later(() -> {
							state(pl).draft = draftOf(v);
							wizard(pl);
						});
					} else if (here) {
						later(() -> openLobby(pl));
					} else if (may && waiting && joined == null) {
						if (b == 1 && v.customKits()) {
							later(() -> pick(pl, "참가할 키트", PlayerKits.list(server(pl)), n -> new ItemStack(Items.WRITABLE_BOOK), k -> {
								run(pl, "battlefield join " + v.name() + " " + k);
								later(() -> openLobby(pl));
							}, () -> openArenas(pl)));
						} else {
							page.locked = true;
							run(pl, "battlefield join " + v.name());
							later(() -> openLobby(pl));
						}
					}
				});
			}
			if (views.isEmpty()) {
				page.put(22, icon(Items.PAPER, "대결장 없음", ChatFormatting.GRAY, "아래 '새 대결장'으로 만들기"), NONE);
			}
			page.put(47, icon(Items.EMERALD, "새 대결장", ChatFormatting.GREEN, "/battlefield new ...", "한 사람당 " + Battlefields.MAX_PER_OWNER + "개까지",
				"", "ℹ 클릭: 만들기"), (pl, b, s) -> later(() -> {
				Draft d = new Draft();
				d.name = nextArenaName();
				state(pl).draft = d;
				wizard(pl);
			}));
			page.put(49, icon(Items.OAK_DOOR, "나가기", joined != null ? ChatFormatting.RED : ChatFormatting.DARK_GRAY, "/battlefield leave",
				joined != null ? "참가 중: " + joined + " (진행 중이면 기권)" : "참가한 대결장 없음"), (pl, b, s) -> {
				if (joined != null) run(pl, "battlefield leave");
			});
			page.put(51, icon(Items.PAPER, "목록", ChatFormatting.WHITE, "/battlefield list", "ℹ 클릭: 채팅에 표시"), (pl, b, s) -> run(pl, "battlefield list"));
			page.back(() -> openMain(p));
			page.close();
		});
	}

	/** "모두", "허용한 플레이어만: A, B", "모두 (A, B 제외)". */
	private static String accessLabel(String access, List<String> entries) {
		List<String> names = new ArrayList<>();
		for (String e : entries) names.add(e.substring(e.indexOf('|') + 1));
		String list = names.isEmpty() ? "없음" : String.join(", ", names);
		return switch (access) {
			case "allow" -> "허용한 플레이어만 (" + list + ")";
			case "deny" -> "모두 (" + list + " 제외)";
			default -> "모두";
		};
	}

	/** 2.6.2: the arena this player waits in, as the menus see it (null: not in one). */
	private static Battlefields.@org.jspecify.annotations.Nullable View lobbyView(ServerPlayer p) {
		String name = Battlefields.joinedName(p.getUUID());
		return name == null ? null : Battlefields.views().stream().filter(x -> x.name().equals(name)).findFirst().orElse(null);
	}

	/** 2.6.2: rebuilds the waiting room this player has open, if any (somebody joined, left or got ready). */
	public static void refreshLobby(ServerPlayer p) {
		if (p.containerMenu instanceof Page page && page.lobby && !page.locked) page.refresh();
	}

	/**
	 * 2.6: the waiting room of the arena the player joined: who is waiting, "play now" (everybody waiting and the
	 * bots start at once) and leaving. Until someone presses play, other players can still join.
	 */
	static void openLobby(ServerPlayer p) {
		Battlefields.View v0 = lobbyView(p);
		if (v0 == null) {
			openArenas(p);
			return;
		}
		if (!v0.phase().equals("WAITING")) {
			p.closeContainer();
			return;
		}
		open(p, "대기실: " + v0.name(), 6, page -> {
			page.lobby = true;
			// 2.6.2: read again on every refresh (others join, leave and get ready while this is open)
			Battlefields.View v = lobbyView(p);
			if (v == null || !v.phase().equals("WAITING")) {
				page.locked = true;
				return;
			}
			page.put(4, icon(KitMenus.kitItem(v.type()), v.name(), ChatFormatting.AQUA,
				"키트: " + KitMenus.displayName(v.type()),
				"상대: " + (v.withBots() ? v.opponentLabel() : "봇 없음 (플레이어끼리)"),
				v.rounds() + "판 " + v.wins() + "선승 · 맵: " + v.map(),
				"참가: " + accessLabel(v.access(), v.accessEntries())), NONE);
			int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
			MinecraftServer server = server(p);
			for (int i = 0; i < v.joinedIds().size() && i < slots.length; i++) {
				UUID id = v.joinedIds().get(i);
				ServerPlayer o = server.getPlayerList().getPlayer(id);
				String n = v.joinedNames().get(i);
				ItemStack h = head(o != null ? ResolvableProfile.createResolved(o.getGameProfile()) : ResolvableProfile.createUnresolved(n));
				String state = !v.needsReady() ? "대기 중" : v.isReady(id) ? "✔ 준비 완료" : "준비 안 함";
				page.put(slots[i], icon(h, n, id.equals(p.getUUID()) ? ChatFormatting.GREEN : ChatFormatting.WHITE,
					id.equals(v.owner()) ? "주인장" : "참가자", state), NONE);
			}
			if (v.needsReady()) {
				// 2.6.2: others are waiting: everybody presses ready; the match starts when all are
				boolean mine = v.isReady(p.getUUID());
				List<String> rl = new ArrayList<>();
				rl.add("준비 " + v.readyIds().size() + "/" + v.joined() + "명");
				rl.add("모두 준비하면 " + (v.withBots() ? v.opponentLabel() + "과 함께 " : "") + "바로 시작합니다");
				rl.add("");
				rl.add(mine ? "ℹ 클릭: 준비 취소" : "ℹ 클릭: 준비");
				page.put(40, glow(icon(new ItemStack(item(mine ? "green_concrete" : "lime_concrete")), mine ? "준비 완료 ✔" : "준비 (Ready)",
					ChatFormatting.GREEN, rl), mine), (pl, b, s) -> run(pl, "battlefield ready"));
			} else {
				boolean ready = v.withBots() || v.joined() >= 2;
				List<String> lore = new ArrayList<>();
				lore.add("기다리는 " + v.joined() + "명" + (v.withBots() ? "과 " + v.opponentLabel() : "") + "이(가) 바로 시작합니다");
				lore.add("플레이어끼리도 싸우고, 마지막까지 남은 쪽이 라운드 승리");
				if (!ready) lore.add("✖ 봇이 없는 대결장은 2명 이상 필요");
				lore.add("");
				lore.add("ℹ 클릭: 시작");
				page.put(40, glow(icon(new ItemStack(item(ready ? "lime_concrete" : "gray_concrete")), "즉시 플레이", ready ? ChatFormatting.GREEN : ChatFormatting.GRAY, lore), ready),
					(pl, b, s) -> {
						if (!ready) return;
						page.locked = true;
						pl.closeContainer();
						run(pl, "battlefield play");
					});
			}
			page.put(38, icon(Items.CLOCK, "새로고침", ChatFormatting.WHITE, "들어온 사람 다시 보기"), (pl, b, s) -> later(() -> openLobby(pl)));
			// 2.6: the kit can still be changed while waiting
			int me = v.joinedIds().indexOf(p.getUUID());
			String myKit = me >= 0 ? v.joinedKits().get(me) : "";
			page.put(30, icon(Items.ANVIL, "키트 배치 편집", ChatFormatting.AQUA, KitMenus.displayName(v.type()) + " 키트의 아이템 자리를 옮김",
				"(Edit Layout: 핫바·인벤토리 배치, 경기마다 그대로 적용)", myKit.isEmpty() ? "" : "지금은 저장한 키트 '" + myKit + "'를 가져가는 중",
				"", "ℹ 클릭: 편집 ('뒤로'를 누르면 대기실로)"), (pl, b, s) ->
				later(() -> KitMenus.openEditor(pl, v.type(), () -> openLobby(pl))));
			if (v.customKits()) {
				page.put(32, icon(Items.WRITABLE_BOOK, "가져갈 키트", ChatFormatting.AQUA,
					"지금: " + (myKit.isEmpty() ? "기본 키트 (" + KitMenus.displayName(v.type()) + ")" : "저장한 키트 '" + myKit + "'"),
					"/kit save로 저장한 키트를 고르거나 기본 키트로", "", "ℹ 클릭: 고르기"), (pl, b, s) -> later(() -> {
					List<String> choices = new ArrayList<>();
					choices.add("default");
					choices.addAll(PlayerKits.list(server(pl)));
					pick(pl, "가져갈 키트", choices, n -> n.equals("default") ? KitMenus.kitItem(v.type()) : new ItemStack(Items.WRITABLE_BOOK), k -> {
						run(pl, "battlefield kit " + k);
						later(() -> openLobby(pl));
					}, () -> openLobby(pl));
				}));
			}
			page.put(42, icon(Items.OAK_DOOR, "나가기", ChatFormatting.RED, "/battlefield leave", "대기를 그만둠"), (pl, b, s) -> {
				page.locked = true;
				run(pl, "battlefield leave");
				later(() -> openArenas(pl));
			});
			page.back(() -> openArenas(p));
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

	private static String nextArenaName() {
		java.util.Set<String> used = new java.util.HashSet<>();
		for (Battlefields.View v : Battlefields.views()) used.add(v.name());
		for (int i = 1; ; i++) if (!used.contains("arena" + i)) return "arena" + i;
	}

	/** An arena's settings as a draft to change. */
	private static Draft draftOf(Battlefields.View v) {
		Draft d = new Draft();
		d.edit = v;
		d.type = v.type();
		d.opponent = v.withBots() ? "bot" : "none";
		d.access = v.access();
		for (String e : v.accessEntries()) {
			int bar = e.indexOf('|');
			d.accessList.put(e.substring(0, bar), e.substring(bar + 1));
		}
		d.name = v.name();
		d.map = v.map();
		d.rounds = v.rounds();
		d.wins = v.wins();
		d.custom = v.customKits();
		d.countdown = v.countdown();
		d.bots.clear();
		for (String line : v.botLines()) {
			String[] f = line.split("\\|", -1);
			int lv;
			try {
				lv = Integer.parseInt(f[1]);
			} catch (RuntimeException e) {
				lv = v.botLevel();
			}
			BotDraft bd = new BotDraft(lv, f.length > 2 && !f[2].isEmpty() ? f[2] : null, f.length > 3 && !f[3].isEmpty() ? f[3] : "this");
			bd.skin = f.length > 4 && !f[4].isEmpty() ? f[4] : null;
			d.bots.add(bd);
		}
		if (d.bots.isEmpty()) d.bots.add(new BotDraft(v.botLevel(), v.persona(), "this"));
		return d;
	}

	// ---- the wizard: one choice a page, previous/next arrows (1.18)

	private enum Step { KIT, BOT_COUNT, BOTS, TARGET, ACCESS, MAP, NAME, SEED, RULES, CUSTOM, COUNTDOWN, DONE }

	private static List<Step> steps(Draft d) {
		List<Step> s = new ArrayList<>();
		if (d.edit == null) s.add(Step.KIT);
		s.add(Step.BOT_COUNT);
		if (d.bot()) {
			s.add(Step.BOTS);
			s.add(Step.TARGET);
		}
		s.add(Step.ACCESS);
		s.add(Step.MAP);
		if (d.edit == null) s.add(Step.NAME);
		s.add(Step.SEED);
		s.add(Step.RULES);
		s.add(Step.CUSTOM);
		s.add(Step.COUNTDOWN);
		s.add(Step.DONE);
		return s;
	}

	private static String stepTitle(Step s) {
		return switch (s) {
			case KIT -> "키트";
			case BOT_COUNT -> "봇 수";
			case ACCESS -> "참가 허용";
			case BOTS -> "봇별 설정";
			case TARGET -> "봇의 타겟";
			case MAP -> "맵";
			case NAME -> "이름";
			case SEED -> "시드";
			case RULES -> "판 수";
			case CUSTOM -> "커스텀 키트";
			case COUNTDOWN -> "카운트다운";
			case DONE -> "확인";
		};
	}

	private static void wizard(ServerPlayer p) {
		wizard(p, 0);
	}

	private static void wizard(ServerPlayer p, int pageNo) {
		State st = state(p);
		Draft d = st.draft;
		if (d == null) {
			openArenas(p);
			return;
		}
		List<Step> steps = steps(d);
		d.step = clamp(d.step, 0, steps.size() - 1);
		Step step = steps.get(d.step);
		String head = d.edit == null ? "새 대결장" : "대결장 설정: " + d.name;
		open(p, head + " (" + (d.step + 1) + "/" + steps.size() + ") " + stepTitle(step), 6, page -> {
			switch (step) {
				case KIT -> stepKit(page, d, pageNo);
				case BOT_COUNT -> stepBotCount(page, d);
				case ACCESS -> stepAccess(page, d);
				case BOTS -> stepBots(page, d);
				case TARGET -> stepTarget(page, d, pageNo);
				case MAP -> stepMap(page, d, pageNo);
				case NAME -> stepName(page, d);
				case SEED -> stepSeed(page, d);
				case RULES -> stepRules(page, d);
				case CUSTOM -> stepCustom(page, d);
				case COUNTDOWN -> stepCountdown(page, d);
				case DONE -> stepDone(page, d);
			}
			// previous / next arrows, and leaving the wizard
			if (d.step > 0) {
				page.put(45, icon(Items.ARROW, "← 이전: " + stepTitle(steps.get(d.step - 1)), ChatFormatting.GREEN), (pl, b, s) -> {
					d.step--;
					later(() -> wizard(pl));
				});
			}
			if (d.step < steps.size() - 1) {
				page.put(53, icon(Items.ARROW, "다음: " + stepTitle(steps.get(d.step + 1)) + " →", ChatFormatting.GREEN), (pl, b, s) -> {
					d.step++;
					later(() -> wizard(pl));
				});
			}
			page.put(49, icon(Items.BARRIER, "그만두기", ChatFormatting.RED, "대결장 목록으로 (바꾼 것은 적용되지 않음)"), (pl, b, s) -> {
				st.draft = null;
				later(() -> openArenas(pl));
			});
		});
	}

	/** Moves the wizard on after a pick that settles the page's choice. */
	private static void next(ServerPlayer p, Draft d) {
		d.step++;
		later(() -> wizard(p));
	}

	private static void stepKit(Page page, Draft d, int pageNo) {
		List<Entry> entries = new ArrayList<>();
		for (String k : Kits.DESCRIPTIONS.keySet()) {
			boolean on = k.equals(d.type);
			List<String> lore = new ArrayList<>(KitMenus.wrap(Kits.DESCRIPTIONS.get(k), 34));
			lore.add("경기장 크기와 모두가 받는 키트 (봇 모두 같은 키트)");
			if (on) lore.add("✔ 선택됨");
			lore.add("ℹ 클릭: 고르기");
			entries.add(new Entry(glow(icon(KitMenus.kitItem(k), KitMenus.displayName(k) + " (" + k + ")", on ? ChatFormatting.YELLOW : ChatFormatting.AQUA, lore), on),
				(pl, b, s) -> {
					d.type = k;
					next(pl, d);
				}));
		}
		grid(page, entries, pageNo, pg -> later(() -> wizard(page.owner, pg)));
	}

	private static void stepBotCount(Page page, Draft d) {
		// 2.6: no bots - the players who join fight each other
		boolean none = !d.bot();
		page.put(22, glow(icon(Items.IRON_SWORD, "봇 없음 (PvP)", none ? ChatFormatting.YELLOW : ChatFormatting.AQUA, "들어온 플레이어끼리 싸움 (2명 이상)",
			none ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), none), (pl, b, sh) -> {
			d.opponent = "none";
			next(pl, d);
		});
		int[] slots = {11, 12, 13, 14, 15, 29, 30, 31, 32, 33};
		for (int i = 0; i < 10; i++) {
			int n = i + 1;
			boolean on = d.bot() && d.bots.size() == n;
			ItemStack s = glow(icon(Items.ARMOR_STAND, "봇 " + n + "마리", on ? ChatFormatting.YELLOW : ChatFormatting.AQUA, on ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), on);
			s.setCount(n);
			page.put(slots[i], s, (pl, b, sh) -> {
				d.opponent = "bot";
				while (d.bots.size() < n) d.bots.add(d.bots.get(d.bots.size() - 1).copy());
				while (d.bots.size() > n) d.bots.remove(d.bots.size() - 1);
				next(pl, d);
			});
		}
	}

	private static void stepBots(Page page, Draft d) {
		for (int i = 0; i < d.bots.size() && i < GRID.length; i++) {
			BotDraft bd = d.bots.get(i);
			int idx = i;
			ItemStack h = draftHead(page.owner, bd);
			h.setCount(i + 1);
			page.put(GRID[i], icon(h, (i + 1) + "번 봇", ChatFormatting.AQUA,
				"레벨 " + bd.level + " (" + tierOf(bd.level) + ")",
				"캐릭터: " + (bd.persona == null ? "없음" : bd.persona),
				"스킨: " + skinLabel(bd),
				"타겟: " + (bd.target.equals("this") ? "대결장 주인" : targetLabel(bd.target)), "키트: " + KitMenus.displayName(d.type) + " (모든 봇 같음)", "",
				"ℹ 클릭: 이 봇 설정"), (pl, b, s) -> later(() -> openBotDraft(pl, d, idx)));
		}
		page.put(4, icon(Items.BOOK, "봇마다 레벨·캐릭터·스킨·타겟을 따로", ChatFormatting.WHITE, "머리를 눌러 설정 · 다 되면 '다음'"), NONE);
	}

	/** The head an arena bot will wear: its character's, its chosen skin, or a plain head (random). */
	private static ItemStack draftHead(ServerPlayer p, BotDraft bd) {
		if (bd.persona != null) return personaHead(bd.persona);
		return bd.skin == null ? new ItemStack(Items.PLAYER_HEAD) : skinHead(p, bd.skin);
	}

	private static String skinLabel(BotDraft bd) {
		return bd.persona != null ? bd.persona + " (캐릭터 스킨)" : bd.skin == null ? "무작위" : bd.skin;
	}

	/** One bot of the arena: level, character (with the forced-level switch), skin (2.5) and target. */
	private static void openBotDraft(ServerPlayer p, Draft d, int i) {
		BotDraft bd = d.bots.get(i);
		open(p, (i + 1) + "번 봇 설정", 5, page -> {
			page.put(10, icon(item("red_stained_glass_pane"), "-100", ChatFormatting.RED), (pl, b, s) -> bd.level = clamp(bd.level - 100, 0, 1000));
			page.put(11, icon(item("pink_stained_glass_pane"), "-10", ChatFormatting.RED), (pl, b, s) -> bd.level = clamp(bd.level - 10, 0, 1000));
			page.put(13, icon(Items.EXPERIENCE_BOTTLE, "레벨: " + bd.level + " (" + tierOf(bd.level) + ")", ChatFormatting.WHITE, "0~1000", "",
				"ℹ 좌클릭: 다음 티어 · 우클릭: 이전 티어", "ℹ Shift+클릭: 숫자 입력"), (pl, b, s) -> {
				if (s) later(() -> askNumber(pl, "레벨", bd.level, 0, 1000, v -> {
					bd.level = v;
					openBotDraft(pl, d, i);
				}, () -> openBotDraft(pl, d, i)));
				else bd.level = nextPreset(bd.level, b == 1 ? -1 : 1);
			});
			page.put(15, icon(item("lime_stained_glass_pane"), "+10", ChatFormatting.GREEN), (pl, b, s) -> bd.level = clamp(bd.level + 10, 0, 1000));
			page.put(16, icon(item("green_stained_glass_pane"), "+100", ChatFormatting.GREEN), (pl, b, s) -> bd.level = clamp(bd.level + 100, 0, 1000));
			ItemStack ph = bd.persona == null ? new ItemStack(Items.WITHER_SKELETON_SKULL) : personaHead(bd.persona);
			page.put(29, icon(ph, "캐릭터: " + (bd.persona == null ? "없음" : bd.persona), ChatFormatting.AQUA, "ℹ 클릭: 고르기 · 우클릭: 없음"), (pl, b, s) -> {
				if (b == 1) bd.persona = null;
				else later(() -> pickPersona(pl, () -> d.forceLevel, v -> d.forceLevel = v, n -> {
					bd.persona = n;
					Persona.P pp = Persona.find(n);
					if (pp != null && d.forceLevel) bd.level = pp.level();
					openBotDraft(pl, d, i);
				}, () -> openBotDraft(pl, d, i)));
			});
			page.put(31, icon(draftHead(p, bd), "스킨: " + skinLabel(bd), ChatFormatting.AQUA,
				bd.persona != null ? "캐릭터를 고르면 그 캐릭터의 스킨" : "", "ℹ 클릭: 스킨 고르기 · 우클릭: 무작위"), (pl, b, s) -> {
				if (b == 1) bd.skin = null;
				else {
					state(pl).skinMark = bd.skin;
					later(() -> pickSkin(pl, 0, n -> {
						bd.skin = n;
						openBotDraft(pl, d, i);
					}, () -> openBotDraft(pl, d, i)));
				}
			});
			page.put(33, icon(Items.TARGET, "타겟: " + targetLabel(bd.target), ChatFormatting.AQUA, "ℹ 클릭: 고르기"),
				(pl, b, s) -> later(() -> pickTarget(pl, (i + 1) + "번 봇의 타겟", bd.target, t -> {
					bd.target = t;
					openBotDraft(pl, d, i);
				}, () -> openBotDraft(pl, d, i), 0)));
			page.back(() -> wizard(p));
		});
	}

	private static void stepTarget(Page page, Draft d, int pageNo) {
		ServerPlayer p = page.owner;
		String cur = d.bots.stream().map(b -> b.target).distinct().count() == 1 ? d.bots.get(0).target : null;
		List<Entry> entries = new ArrayList<>();
		for (String m : BotTargets.MODES) {
			boolean on = m.equals(cur);
			String label = m.equals("this") ? "대결장 주인" : targetLabel(m);
			entries.add(new Entry(glow(icon(new ItemStack(targetItem(m)), label, on ? ChatFormatting.YELLOW : ChatFormatting.AQUA, m, "모든 봇에 적용",
				on ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), on), (pl, b, s) -> {
				for (BotDraft bd : d.bots) bd.target = m;
				next(pl, d);
			}));
		}
		for (ServerPlayer o : server(p).getPlayerList().getPlayers()) {
			String n = o.getName().getString();
			boolean on = n.equals(cur);
			entries.add(new Entry(glow(icon(head(ResolvableProfile.createResolved(o.getGameProfile())), n, on ? ChatFormatting.YELLOW : ChatFormatting.LIGHT_PURPLE,
				"이 플레이어만 노림 (모든 봇)", "ℹ 클릭: 고르기"), on), (pl, b, s) -> {
				for (BotDraft bd : d.bots) bd.target = n;
				next(pl, d);
			}));
		}
		if (cur == null) page.put(4, icon(Items.BOOK, "봇마다 타겟이 다릅니다", ChatFormatting.WHITE, "여기서 고르면 모든 봇이 같은 타겟", "그대로 두려면 '다음'"), NONE);
		grid(page, entries, pageNo, pg -> later(() -> wizard(p, pg)));
	}

	private static ItemStack mapIcon(String m) {
		Item it = switch (m) {
			case "ring_plain" -> Items.GRASS_BLOCK;
			case "ring_desert" -> Items.SAND;
			case "ring_stone" -> Items.STONE;
			case "colosseum" -> Items.CHISELED_SANDSTONE;
			case "castle" -> Items.STONE_BRICKS;
			case "tiles" -> Items.QUARTZ_BLOCK;
			case "desert", "badlands" -> Items.DEAD_BUSH;
			case "nether", "crimson", "warped", "soul_valley", "basalt" -> Items.NETHERRACK;
			case "end" -> Items.END_STONE;
			case "snowy", "snowy_taiga", "peaks" -> Items.SNOW_BLOCK;
			case "mountains", "windswept" -> Items.COBBLESTONE;
			default -> Items.OAK_SAPLING;
		};
		return new ItemStack(it);
	}

	private static String mapNote(String m) {
		if (m.startsWith("ring_")) return "PvP 서버식 원형 대결장 (매우 넓음, 지붕 없음)";
		if (m.equals("colosseum") || m.equals("castle") || m.equals("tiles")) return "만든 경기장";
		return "자연 지형";
	}

	/**
	 * 2.6: who may join the arena. Everybody sees every arena; here the owner picks: everybody, only the players
	 * on the list, or everybody but them - and clicks players (online now, or already on the list) in or out.
	 */
	private static void stepAccess(Page page, Draft d) {
		ServerPlayer p = page.owner;
		String[][] modes = {{"all", "모두 허용", "누구나 참가할 수 있음"}, {"allow", "허용한 플레이어만", "아래에서 고른 플레이어만 참가"},
			{"deny", "거절할 플레이어 지정", "아래에서 고른 플레이어는 참가 못 함"}};
		int[] at = {11, 13, 15};
		String[] items = {"lime_wool", "white_wool", "red_wool"};
		for (int i = 0; i < 3; i++) {
			String m = modes[i][0];
			boolean on = d.access.equals(m);
			page.put(at[i], glow(icon(item(items[i]), modes[i][1], on ? ChatFormatting.YELLOW : ChatFormatting.AQUA, modes[i][2], on ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), on),
				(pl, b, s) -> {
					d.access = m;
					later(() -> wizard(pl));
				});
		}
		// players to pick: everybody online but the owner, and whoever is on the list already
		java.util.LinkedHashMap<String, String> cand = new java.util.LinkedHashMap<>();
		for (ServerPlayer o : server(p).getPlayerList().getPlayers()) {
			if (o != p) cand.put(o.getUUID().toString(), o.getName().getString());
		}
		cand.putAll(d.accessList);
		boolean listUsed = !d.access.equals("all");
		int[] slots = {28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
		int k = 0;
		for (java.util.Map.Entry<String, String> e : cand.entrySet()) {
			if (k >= slots.length) break;
			String id = e.getKey(), n = e.getValue();
			boolean listed = d.accessList.containsKey(id);
			ServerPlayer o;
			try {
				o = server(p).getPlayerList().getPlayer(UUID.fromString(id));
			} catch (IllegalArgumentException ex) {
				o = null;
			}
			ItemStack h = head(o != null ? ResolvableProfile.createResolved(o.getGameProfile()) : ResolvableProfile.createUnresolved(n));
			String mark = !listed ? "목록에 없음" : d.access.equals("deny") ? "✖ 거절" : "✔ 허용";
			page.put(slots[k++], glow(icon(h, n, listed ? (d.access.equals("deny") ? ChatFormatting.RED : ChatFormatting.GREEN) : ChatFormatting.WHITE,
				mark + (o == null ? " · 접속 안 함" : ""), listUsed ? "" : "(지금은 '모두 허용'이라 목록을 쓰지 않음)", "ℹ 클릭: 목록에 넣기/빼기"), listed && listUsed),
				(pl, b, s) -> {
					if (d.accessList.remove(id) == null) d.accessList.put(id, n);
					later(() -> wizard(pl));
				});
		}
		if (cand.isEmpty()) page.put(31, icon(Items.PAPER, "고를 플레이어 없음", ChatFormatting.GRAY, "접속 중인 다른 플레이어가 여기 나옵니다",
			"(/battlefield modify <이름> access add <플레이어>로 접속 안 한 사람도 추가)"), NONE);
		page.put(4, icon(Items.BOOK, "누가 참가할 수 있나", ChatFormatting.WHITE, "모든 플레이어에게 대결장이 보입니다",
			"주인장은 항상 참가할 수 있음"), NONE);
	}

	private static void stepMap(Page page, Draft d, int pageNo) {
		List<String> maps = new ArrayList<>(Battlefields.mapNames());
		// the round PvP-server maps first
		maps.sort(Comparator.comparingInt(m -> m.startsWith("ring_") ? 0 : 1));
		List<Entry> entries = new ArrayList<>();
		boolean defaultOn = d.map == null;
		entries.add(new Entry(glow(icon(Items.MAP, "키트 기본 맵", defaultOn ? ChatFormatting.YELLOW : ChatFormatting.AQUA, "키트에 맞는 맵을 알아서",
			defaultOn ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), defaultOn), (pl, b, s) -> {
			d.map = d.edit != null ? d.edit.map() : null;
			next(pl, d);
		}));
		for (String m : maps) {
			boolean on = m.equals(d.map);
			entries.add(new Entry(glow(icon(mapIcon(m), m, on ? ChatFormatting.YELLOW : ChatFormatting.AQUA, mapNote(m), on ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), on),
				(pl, b, s) -> {
					d.map = m;
					next(pl, d);
				}));
		}
		if (d.edit != null) entries.remove(0); // changing an arena: it already has a map
		grid(page, entries, pageNo, pg -> later(() -> wizard(page.owner, pg)));
	}

	private static void stepName(Page page, Draft d) {
		page.put(22, icon(Items.NAME_TAG, "이름: " + d.name, ChatFormatting.AQUA, "영문 소문자·숫자·_·- 24자까지", "", "ℹ 클릭: 입력"),
			(pl, b, s) -> later(() -> ask(pl, "대결장 이름", d.name, n -> {
				d.name = n.toLowerCase(Locale.ROOT);
				wizard(pl);
			}, () -> wizard(pl))));
	}

	private static void stepSeed(Page page, Draft d) {
		String cur = d.seed == null ? (d.edit != null ? "그대로" : "무작위") : d.seed;
		page.put(22, icon(Items.WHEAT_SEEDS, "시드: " + cur, ChatFormatting.AQUA, "지형을 만드는 시드 (숫자나 단어)", d.edit != null ? "바꾸면 지형을 새로 만듭니다" : "",
			"", "ℹ 클릭: 입력", "ℹ 우클릭: " + (d.edit != null ? "그대로" : "무작위")), (pl, b, s) -> {
			if (b == 1) d.seed = null;
			else later(() -> ask(pl, "시드 (숫자나 단어)", d.seed == null ? "random" : d.seed, n -> {
				d.seed = n;
				wizard(pl);
			}, () -> wizard(pl)));
		});
		if (d.edit != null) {
			page.put(24, icon(Items.ENDER_EYE, "무작위 새 지형", ChatFormatting.AQUA, "ℹ 클릭: 고르기"), (pl, b, s) -> {
				d.seed = "random";
				next(pl, d);
			});
		}
	}

	private static void stepRules(Page page, Draft d) {
		page.put(19, icon(item("pink_stained_glass_pane"), "판 수 -1", ChatFormatting.RED), (pl, b, s) -> {
			d.rounds = clamp(d.rounds - 1, 1, 99);
			if (d.wins > d.rounds) d.wins = d.rounds;
		});
		page.put(20, icon(item("lime_stained_glass_pane"), "판 수 +1", ChatFormatting.GREEN), (pl, b, s) -> d.rounds = clamp(d.rounds + 1, 1, 99));
		page.put(22, icon(Items.TARGET, d.rounds + "판 중 " + d.wins + "선승", ChatFormatting.WHITE, "판 수(1~99)와 이겨야 할 판 수"), NONE);
		page.put(24, icon(item("pink_stained_glass_pane"), "선승 -1", ChatFormatting.RED), (pl, b, s) -> d.wins = clamp(d.wins - 1, 1, d.rounds));
		page.put(25, icon(item("lime_stained_glass_pane"), "선승 +1", ChatFormatting.GREEN), (pl, b, s) -> d.wins = clamp(d.wins + 1, 1, d.rounds));
	}

	private static void stepCustom(Page page, Draft d) {
		page.put(20, glow(icon(item("lime_dye"), "커스텀 키트 허용", d.custom ? ChatFormatting.YELLOW : ChatFormatting.GREEN, "/kit save 로 저장한 키트를 들고 참가",
			d.custom ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), d.custom), (pl, b, s) -> {
			d.custom = true;
			next(pl, d);
		});
		page.put(24, glow(icon(item("gray_dye"), "커스텀 키트 금지", !d.custom ? ChatFormatting.YELLOW : ChatFormatting.RED, "모두 키트 기본 구성으로",
			!d.custom ? "✔ 선택됨" : "", "ℹ 클릭: 고르기"), !d.custom), (pl, b, s) -> {
			d.custom = false;
			next(pl, d);
		});
	}

	private static void stepCountdown(Page page, Draft d) {
		page.put(19, icon(item("red_stained_glass_pane"), "-5초", ChatFormatting.RED), (pl, b, s) -> d.countdown = clamp(d.countdown - 5, 0, 60));
		page.put(20, icon(item("pink_stained_glass_pane"), "-1초", ChatFormatting.RED), (pl, b, s) -> d.countdown = clamp(d.countdown - 1, 0, 60));
		ItemStack c = icon(Items.CLOCK, "카운트다운: " + d.countdown + "초", ChatFormatting.WHITE, "판이 시작하기 전 (0~60초, 기본 5초)", "", "ℹ 좌클릭: 숫자 입력");
		c.setCount(clamp(d.countdown, 1, 64));
		page.put(22, c, (pl, b, s) -> {
			if (b == 0) later(() -> askNumber(pl, "카운트다운 (초)", d.countdown, 0, 60, v -> {
				d.countdown = v;
				wizard(pl);
			}, () -> wizard(pl)));
		});
		page.put(24, icon(item("lime_stained_glass_pane"), "+1초", ChatFormatting.GREEN), (pl, b, s) -> d.countdown = clamp(d.countdown + 1, 0, 60));
		page.put(25, icon(item("green_stained_glass_pane"), "+5초", ChatFormatting.GREEN), (pl, b, s) -> d.countdown = clamp(d.countdown + 5, 0, 60));
	}

	private static List<String> summary(Draft d) {
		List<String> l = new ArrayList<>();
		l.add("키트: " + KitMenus.displayName(d.type) + " (" + d.type + ")");
		l.add("상대: " + (d.bot() ? "봇 " + d.bots.size() + "마리" : "봇 없음 (들어온 플레이어끼리)"));
		List<String> acc = new ArrayList<>();
		for (java.util.Map.Entry<String, String> e : d.accessList.entrySet()) acc.add(e.getKey() + "|" + e.getValue());
		l.add("참가: " + accessLabel(d.access, acc));
		if (d.bot()) {
			for (int i = 0; i < d.bots.size(); i++) {
				BotDraft b = d.bots.get(i);
				l.add("  " + (i + 1) + ". Lv" + b.level + (b.persona != null ? " " + b.persona : b.skin != null ? " [" + b.skin + "]" : "") + " → "
					+ (b.target.equals("this") ? "대결장 주인" : targetLabel(b.target)));
			}
		}
		l.add("맵: " + (d.map == null ? "키트 기본" : d.map) + " · 시드: " + (d.seed == null ? (d.edit != null ? "그대로" : "무작위") : d.seed));
		l.add(d.rounds + "판 " + d.wins + "선승 · 커스텀 키트 " + (d.custom ? "허용" : "금지") + " · 카운트다운 " + d.countdown + "초");
		return l;
	}

	private static void stepDone(Page page, Draft d) {
		ServerPlayer p = page.owner;
		State st = state(p);
		List<String> lore = summary(d);
		lore.add("");
		if (d.edit == null) {
			lore.add("ℹ 클릭: 만들기");
			page.put(22, icon(new ItemStack(Items.EMERALD_BLOCK), "만들기: " + d.name, ChatFormatting.GREEN, lore), (pl, b, s) -> {
				page.locked = true;
				create(pl, d);
				st.draft = null;
				later(() -> openArenas(pl));
			});
		} else {
			lore.add("ℹ 클릭: 바뀐 것만 적용");
			page.put(20, icon(new ItemStack(Items.EMERALD_BLOCK), "적용", ChatFormatting.GREEN, lore), (pl, b, s) -> {
				page.locked = true;
				apply(pl, d);
				st.draft = null;
				later(() -> openArenas(pl));
			});
			boolean confirm = ("del:" + d.name).equals(d.pendingDelete);
			page.put(24, icon(Items.LAVA_BUCKET, confirm ? "정말 삭제? (한 번 더 클릭)" : "대결장 삭제", ChatFormatting.RED, "/battlefield del " + d.name,
				"차원(지형)도 함께 지워집니다"), (pl, b, s) -> {
				if (confirm) {
					page.locked = true;
					run(pl, "battlefield del " + d.name);
					st.draft = null;
					later(() -> openArenas(pl));
				} else {
					d.pendingDelete = "del:" + d.name;
				}
			});
		}
	}

	/** /battlefield new for the draft, then (quietly) the bots' own settings. */
	private static void create(ServerPlayer p, Draft d) {
		BotDraft first = d.bots.get(0);
		StringBuilder c = new StringBuilder("battlefield new " + d.type + " " + (d.bot() ? "bot" : "none"));
		if (d.bot() && first.persona != null) c.append(" as ").append(first.persona);
		c.append(' ').append(d.name).append(' ').append(d.rounds).append(' ').append(Math.min(d.wins, d.rounds))
			.append(' ').append(d.custom).append(' ').append(d.bot() ? Integer.toString(first.level) : "-")
			.append(' ').append(d.seed == null ? "random" : d.seed).append(' ').append(d.countdown);
		if (d.map != null) c.append(' ').append(d.map);
		run(p, c.toString());
		if (Battlefields.views().stream().noneMatch(v -> v.name().equals(d.name))) return;
		if (d.bot()) botCommands(p, d, null);
		accessCommands(p, d, null);
	}

	/** 2.6: the access settings as modify commands (only what differs from {@code was}, or everything). */
	private static void accessCommands(ServerPlayer p, Draft d, Draft was) {
		String base = "battlefield modify " + d.name + " access ";
		if (was == null ? !d.access.equals("all") : !was.access.equals(d.access)) runQuiet(p, base + d.access);
		if (was != null) {
			for (java.util.Map.Entry<String, String> e : was.accessList.entrySet()) {
				if (!d.accessList.containsKey(e.getKey())) runQuiet(p, base + "remove " + e.getValue());
			}
		}
		for (java.util.Map.Entry<String, String> e : d.accessList.entrySet()) {
			if (was == null || !was.accessList.containsKey(e.getKey())) runQuiet(p, base + "add " + e.getValue());
		}
	}

	/** The bots' settings as modify commands (only what differs from {@code was}, or everything). */
	private static void botCommands(ServerPlayer p, Draft d, Draft was) {
		String base = "battlefield modify " + d.name + " ";
		if (was == null || was.bots.size() != d.bots.size()) runQuiet(p, base + "bots " + d.bots.size());
		for (int i = 0; i < d.bots.size(); i++) {
			BotDraft b = d.bots.get(i), o = was != null && i < was.bots.size() ? was.bots.get(i) : null;
			if (o == null || o.level != b.level) runQuiet(p, base + "bot " + (i + 1) + " level " + b.level);
			if (o == null || !java.util.Objects.equals(o.persona, b.persona)) runQuiet(p, base + "bot " + (i + 1) + " persona " + (b.persona == null ? "none" : b.persona));
			if (o == null || !o.target.equals(b.target)) runQuiet(p, base + "bot " + (i + 1) + " target " + b.target);
			if (o == null ? b.skin != null : !java.util.Objects.equals(o.skin, b.skin))
				runQuiet(p, base + "bot " + (i + 1) + " skin " + (b.skin == null ? "random" : b.skin));
		}
	}

	/** Changing an arena: only what changed, as /battlefield modify commands; one message at the end. */
	private static void apply(ServerPlayer p, Draft d) {
		Battlefields.View v = d.edit;
		if (!v.phase().equals("WAITING")) {
			p.sendSystemMessage(Component.translatable("battlefield.practicekit.busy"));
			return;
		}
		Draft was = draftOf(v);
		String base = "battlefield modify " + d.name + " ";
		if (d.rounds != was.rounds || d.wins != was.wins) runQuiet(p, base + d.rounds + " " + Math.min(d.wins, d.rounds));
		if (d.custom != was.custom) runQuiet(p, base + "customkit " + d.custom);
		if (d.countdown != was.countdown) runQuiet(p, base + "countdown " + d.countdown);
		if (d.bot()) botCommands(p, d, was.bot() ? was : null);
		else if (was.bot()) runQuiet(p, base + "bots 0");
		accessCommands(p, d, was);
		if (d.map != null && !d.map.equals(was.map)) runQuiet(p, base + "map " + d.map);
		if (d.seed != null) runQuiet(p, base + "seed " + d.seed);
		p.sendSystemMessage(Component.literal("[PracticeKit] 대결장 '" + d.name + "' 설정을 적용했습니다.").withStyle(ChatFormatting.GREEN));
		for (String line : summary(d)) p.sendSystemMessage(Component.literal("  " + line).withStyle(ChatFormatting.GRAY));
	}
}
