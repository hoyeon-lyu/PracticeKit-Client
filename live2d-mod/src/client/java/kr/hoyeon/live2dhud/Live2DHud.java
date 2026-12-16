package kr.hoyeon.live2dhud;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Live2D HUD: a character from &lt;game folder&gt;/live2d/ stands in the bottom-left corner, breathes, blinks, sways and
 * moves its mouth while the player talks into the microphone or types in chat. F6 shows/hides it, F8 switches to the
 * next character, /live2d changes the settings (config/live2dhud.json).
 */
public final class Live2DHud implements ClientModInitializer {
	static final Logger LOG = LoggerFactory.getLogger("live2dhud");
	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("live2dhud", "main"));
	private static KeyMapping toggle, next, menu;
	private static boolean openMenu;
	static Config cfg;
	static final Hud HUD = new Hud();

	@Override
	public void onInitializeClient() {
		cfg = Config.load();
		toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.live2dhud.toggle", InputConstants.KEY_F6, CATEGORY));
		next = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.live2dhud.next", InputConstants.KEY_F8, CATEGORY));
		menu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.live2dhud.menu", InputConstants.UNKNOWN.getValue(), CATEGORY));

		// behind the chat, so chat lines stay readable over the character
		//#if MC >= 26.4
		//$$ HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Identifier.fromNamespaceAndPath("live2dhud", "character"), g -> drawHud(g));
		//#else
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Identifier.fromNamespaceAndPath("live2dhud", "character"), (g, delta) -> drawHud(g));
		//#endif

		HUD.select(pick(cfg.character));
		Talk.setMic(cfg.mic, cfg.micSensitivity);
		if (cfg.webcam) Webcam.set(true, cfg.camera);

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (toggle.consumeClick()) {
				cfg.visible = !cfg.visible;
				cfg.save();
				Mc.actionBar(Component.translatable(cfg.visible ? "live2dhud.shown" : "live2dhud.hidden"));
			}
			while (next.consumeClick()) switchCharacter(1);
			while (menu.consumeClick()) openMenu = true;
			if (openMenu) {
				openMenu = false;
				Mc.setScreen(new Live2DScreen(Mc.screen()));
			}
			Talk.chatTick(chatLength(Mc.screen()));
			if (HUD.lastError != null) {
				Mc.chat(Component.translatable("live2dhud.load_failed", HUD.lastError).withStyle(ChatFormatting.RED));
				HUD.lastError = null;
			}
		});

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> dispatcher.register(ClientCommands.literal("live2d")
			.executes(c -> {
				openMenu = true; // after the chat screen has closed
				return 1;
			})
			.then(ClientCommands.literal("status").executes(Live2DHud::status))
			.then(ClientCommands.literal("next").executes(c -> {
				switchCharacter(1);
				return 1;
			}))
			.then(ClientCommands.literal("list").executes(Live2DHud::list))
			.then(ClientCommands.literal("show").then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes(c -> {
				String want = StringArgumentType.getString(c, "name");
				for (Path p : Hud.characters()) {
					if (p.getFileName().toString().equalsIgnoreCase(want)) {
						use(p);
						return 1;
					}
				}
				say(c, Component.translatable("live2dhud.no_such", want).withStyle(ChatFormatting.RED));
				return 0;
			})))
			.then(ClientCommands.literal("toggle").executes(c -> {
				cfg.visible = !cfg.visible;
				cfg.save();
				say(c, Component.translatable(cfg.visible ? "live2dhud.shown" : "live2dhud.hidden"));
				return 1;
			}))
			.then(ClientCommands.literal("size").then(ClientCommands.argument("percent", FloatArgumentType.floatArg(2, 5000)).executes(c -> {
				cfg.size = FloatArgumentType.getFloat(c, "percent") / 100F;
				cfg.save();
				say(c, Component.translatable("live2dhud.size", Math.round(cfg.size * 100)));
				return 1;
			})))
			.then(ClientCommands.literal("mic")
				.then(ClientCommands.literal("on").executes(c -> mic(c, true)))
				.then(ClientCommands.literal("off").executes(c -> mic(c, false)))
				.then(ClientCommands.literal("sensitivity").then(ClientCommands.argument("value", FloatArgumentType.floatArg(0.25F, 4F)).executes(c -> {
					cfg.micSensitivity = FloatArgumentType.getFloat(c, "value");
					cfg.save();
					Talk.setMic(cfg.mic, cfg.micSensitivity);
					say(c, Component.translatable("live2dhud.mic_sensitivity", cfg.micSensitivity));
					return 1;
				}))))
			.then(ClientCommands.literal("reload").executes(c -> {
				HUD.select(pick(cfg.character));
				say(c, Component.translatable("live2dhud.reloading"));
				return 1;
			}))
			.then(ClientCommands.literal("folder").executes(c -> {
				try {
					Files.createDirectories(Hud.folder());
				} catch (Exception ignored) {
				}
				openFolder(Hud.folder());
				return 1;
			}))));
	}

	/** The saved character, or the first one when it is gone. */
	private static Path pick(String name) {
		List<Path> all = Hud.characters();
		for (Path p : all) if (p.getFileName().toString().equals(name)) return p;
		return all.isEmpty() ? null : all.get(0);
	}

	/** The HUD element (not while the settings screen draws the character itself). */
	private static void drawHud(net.minecraft.client.gui.GuiGraphicsExtractor g) {
		if (Mc.screen() instanceof Live2DScreen) return;
		Keys.poll();
		HUD.render(g, cfg);
	}

	static void switchCharacter(int step) {
		List<Path> all = Hud.characters();
		if (all.isEmpty()) {
			Mc.actionBar(Component.translatable("live2dhud.none", Hud.folder().toString()));
			return;
		}
		int at = 0;
		for (int i = 0; i < all.size(); i++) if (all.get(i).getFileName().toString().equals(cfg.character)) at = i;
		use(all.get(Math.floorMod(at + step, all.size())));
	}

	private static void use(Path p) {
		cfg.character = p.getFileName().toString();
		cfg.visible = true;
		cfg.save();
		HUD.select(p);
		Mc.actionBar(Component.translatable("live2dhud.switched", cfg.character));
	}

	private static int mic(CommandContext<FabricClientCommandSource> c, boolean on) {
		cfg.mic = on;
		cfg.save();
		Talk.setMic(on, cfg.micSensitivity);
		say(c, Component.translatable(on ? "live2dhud.mic_on" : "live2dhud.mic_off"));
		return 1;
	}

	private static int status(CommandContext<FabricClientCommandSource> c) {
		String name = HUD.currentName();
		say(c, Component.translatable("live2dhud.status", name == null ? "-" : name, Math.round(cfg.size * 100),
			Component.translatable(cfg.mic ? "live2dhud.on" : "live2dhud.off")));
		if (Talk.micProblem() != null) say(c, Component.translatable("live2dhud.mic_problem", Talk.micProblem()).withStyle(ChatFormatting.RED));
		say(c, Component.translatable("live2dhud.help").withStyle(ChatFormatting.GRAY));
		return 1;
	}

	private static int list(CommandContext<FabricClientCommandSource> c) {
		List<Path> all = Hud.characters();
		if (all.isEmpty()) say(c, Component.translatable("live2dhud.none", Hud.folder().toString()));
		for (Path p : all) {
			String n = p.getFileName().toString();
			say(c, Component.literal((n.equals(cfg.character) ? "▶ " : "  ") + n));
		}
		return 1;
	}

	private static void say(CommandContext<FabricClientCommandSource> c, Component msg) {
		c.getSource().sendFeedback(msg);
	}

	static void openFolder(Path dir) {
		String p = dir.toAbsolutePath().toString();
		String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
		String[] cmd = os.contains("mac") ? new String[]{"open", p} : os.contains("win") ? new String[]{"explorer", p} : new String[]{"xdg-open", p};
		try {
			new ProcessBuilder(cmd).start();
		} catch (Exception e) {
			Mc.chat(Component.literal(p));
		}
	}

	/** Length of the text in the chat box, or -1 when chat is not open. */
	private static int chatLength(Screen s) {
		if (!(s instanceof ChatScreen)) return -1;
		for (GuiEventListener l : s.children()) if (l instanceof EditBox e) return e.getValue().length();
		return -1;
	}
}
