package io.github.hoyeonlyu.pluginsp;

import com.mojang.blaze3d.Blaze3D;
import io.github.hoyeonlyu.pluginsp.mixin.MinecraftServerAccessor;
import io.github.hoyeonlyu.pluginsp.mixin.SelectWorldScreenAccessor;
import io.github.hoyeonlyu.pluginsp.screen.PluginServerScreen;
import io.github.hoyeonlyu.pluginsp.screen.ServerOnlyScreen;
import io.github.hoyeonlyu.pluginsp.screen.ServerHubScreen;
import io.github.hoyeonlyu.pluginsp.ui.FlatButton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.resources.Identifier;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;

public final class PluginSpClient implements ClientModInitializer {
	private static PluginSpConfig config;
	/** true from login until the client is disconnected (covers the configuration phase, e.g. resource pack prompts) */
	private static volatile boolean clientOnline;
	private static volatile boolean onOwnServer;
	private static volatile boolean leftOwnServer;
	private static final net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId INFO_TOAST =
		new net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId(6000L);

	public static PluginSpConfig config() {
		return config;
	}

	@Override
	public void onInitializeClient() {
		config = PluginSpConfig.load(PluginSp.configFile());
		ServerFiles.lookupLocalNameAsync();
		try {
			Files.createDirectories(PluginSp.globalPluginsDir());
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not create plugins folder", e);
		}

		// run after other mods have added their buttons, so ours can be placed around them
		Identifier late = Identifier.fromNamespaceAndPath(PluginSp.MOD_ID, "late");
		ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, late);
		ScreenEvents.AFTER_INIT.register(late, (mc, screen, w, h) -> {
			if (screen instanceof SelectWorldScreen select) addWorldScreenButtons(mc, select, w);
			else if (screen instanceof PauseScreen pause) addPauseButtons(mc, pause, w, h);
		});
		ClientLoginConnectionEvents.INIT.register((h, mc) -> clientOnline = true);
		ClientConfigurationConnectionEvents.INIT.register((h, mc) -> clientOnline = true);
		ClientPlayConnectionEvents.JOIN.register((h, sender, mc) -> {
			clientOnline = true;
			onOwnServer = isOwnServer(mc);
			// host is back in the world: leaving it later closes the server again as usual
			ServerSession s = ServerSession.current();
			if (s != null) s.setKeepAlive(false);
		});
		ClientLoginConnectionEvents.DISCONNECT.register((h, mc) -> clientOnline = false);
		ClientConfigurationConnectionEvents.DISCONNECT.register((h, mc) -> clientOnline = false);
		ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> {
			clientOnline = false;
			if (onOwnServer) leftOwnServer = true; // send the host back to the world list, not the server list
			onOwnServer = false;
		});
		ClientTickEvents.END_CLIENT_TICK.register(this::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			ServerSession s = ServerSession.current();
			if (ServerSession.busy() && s != null) {
				PluginSp.LOGGER.info("Game closing: saving and stopping server for '{}'", s.world.levelId());
				s.stopAndWait();
			}
		});
	}

	// ------------------------------------------------------------------ world list

	private static void addWorldScreenButtons(Minecraft mc, SelectWorldScreen screen, int width) {
		WorldSelectionList list = ((SelectWorldScreenAccessor) screen).pluginsp$getList();
		int side = Math.min(120, width / 2 - 108);
		if (side < 60) return; // window too narrow, nothing fits next to the search box

		Button play = Button.builder(Component.translatable("pluginsp.button.open"), b -> {
				if (list == null) return;
				list.getSelectedOpt().ifPresent(e -> tryStart(mc, screen, e.getLevelSummary()));
			})
			.bounds(width / 2 + 104, 22, side, 20)
			.tooltip(Tooltip.create(Component.translatable("pluginsp.button.open.tooltip")))
			.build();
		play.active = false;

		Button folder = Button.builder(Component.translatable("pluginsp.button.folder"), b -> {
				Path dir = PluginSp.globalPluginsDir();
				if (list != null) {
					Optional<WorldSelectionList.WorldListEntry> e = list.getSelectedOpt();
					if (e.isPresent()) {
						WorldRef w = WorldRef.of(e.get().getLevelSummary());
						WorldServerSettings s = w.loadSettings();
						dir = s.serverType == WorldServerSettings.ServerType.FABRIC ? w.modsDir() : w.pluginsDir(s);
					}
				}
				try {
					Files.createDirectories(dir);
				} catch (IOException ignored) {
				}
				Blaze3D.openPath(dir);
			})
			.bounds(width / 2 - 104 - side, 22, side, 20)
			.tooltip(Tooltip.create(Component.translatable("pluginsp.button.folder.tooltip")))
			.build();

		Screens.getWidgets(screen).add(play);
		Screens.getWidgets(screen).add(folder);
		ScreenEvents.afterTick(screen).register(s -> {
			Optional<LevelSummary> sel = list == null ? Optional.empty() : list.getSelectedOpt().map(WorldSelectionList.WorldListEntry::getLevelSummary);
			play.active = sel.isPresent() && !sel.get().isDisabled() && !ServerSession.busy();
		});
	}

	/** Folder icon in the world list. */
	public static void openSettings(Minecraft mc, Screen back, LevelSummary summary) {
		WorldRef world = WorldRef.of(summary);
		Screen[] self = new Screen[1];
		self[0] = new ServerHubScreen(back, world, () -> tryStart(mc, self[0], summary), ServerHubScreen.Tab.OVERVIEW);
		mc.gui.setScreen(self[0]);
	}

	/** True when this world is being hosted (starting, running or stopping) by this mod's server. */
	public static boolean isHosted(LevelSummary summary) {
		ServerSession s = ServerSession.current();
		return s != null && ServerSession.busy() && s.world.levelId().equals(summary.getLevelId());
	}

	/**
	 * "Play Selected World" on a hosted world: join the running server, or if it is shutting down,
	 * wait for it and then open the world in normal singleplayer.
	 * @return false when the world isn't hosted (vanilla handles it)
	 */
	public static boolean joinHostedWorld(LevelSummary summary) {
		if (!isHosted(summary)) return false;
		Minecraft mc = Minecraft.getInstance();
		ServerSession s = ServerSession.current();
		if (s.state() == ServerSession.State.STOPPING) {
			String levelId = summary.getLevelId();
			mc.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STOPPING,
				() -> mc.createWorldOpenFlows().openWorld(levelId, () -> mc.gui.setScreen(new SelectWorldScreen(new TitleScreen())))));
		} else {
			mc.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STARTING));
		}
		return true;
	}

	private static void tryStart(Minecraft mc, Screen back, LevelSummary summary) {
		if (ServerSession.busy()) return;
		if (summary.isLocked()) {
			alert(mc, back, "pluginsp.error.locked");
			return;
		}
		if (summary.requiresManualConversion() || summary.requiresFileFixing() || summary.isDowngrade() || !summary.isCompatible()) {
			alert(mc, back, "pluginsp.error.upgrade");
			return;
		}
		withEula(mc, back, () -> launch(mc, WorldRef.of(summary), false));
	}

	/**
	 * @param join true: connect as soon as the server is up (ESC "서버 열기" from a world you're in);
	 *             false: open it and go back to the world list (click the world to join)
	 */
	private static void launch(Minecraft mc, WorldRef world, boolean join) {
		ServerSession session = ServerSession.start(world, config);
		mc.gui.setScreen(new PluginServerScreen(session, PluginServerScreen.Mode.STARTING, null, join));
	}

	/** Open the world's server again (after changing settings on the failure screen). */
	public static void relaunch(Minecraft mc, WorldRef world, boolean join) {
		if (ServerSession.busy()) return;
		launch(mc, world, join);
	}

	/**
	 * Applies settings that need a restart: saves and stops the server, starts it again with the new settings,
	 * and joins it again if you were in it. Players on it reconnect after a few seconds.
	 */
	public static void restartServer(Minecraft mc, ServerSession s) {
		if (s.state() != ServerSession.State.RUNNING) return;
		boolean wasIn = isOwnServer(mc);
		WorldRef world = s.world;
		s.requestStop();
		if (mc.level != null) mc.disconnectFromWorld(Component.translatable("pluginsp.restart.title"));
		mc.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STOPPING, () -> launch(mc, world, wasIn)));
	}

	/** Players on our server other than this game's own player. */
	public static int othersOnline(Minecraft mc, ServerSession s) {
		return Math.max(0, s.playersOnline() - (isOwnServer(mc) ? 1 : 0));
	}

	/** True while connected to the server this game is hosting (so only its owner gets console buttons). */
	public static boolean isOwnServer(Minecraft mc) {
		ServerSession s = ServerSession.current();
		if (s == null || !ServerSession.busy() || mc.getSingleplayerServer() != null) return false;
		net.minecraft.client.multiplayer.ServerData data = mc.getCurrentServer();
		return data != null && data.ip.equals("127.0.0.1:" + s.port());
	}

	/** Console of this game's own server; does nothing when no server of ours is running. */
	public static void openConsole(Minecraft mc, Screen parent) {
		ServerSession s = ServerSession.current();
		ServerHubScreen.openFor(mc, parent, ServerHubScreen.Tab.CONSOLE);
	}

	public static void toast(Minecraft mc, String titleKey, Component body) {
		net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(mc.gui.toastManager(), INFO_TOAST, Component.translatable(titleKey), body);
	}

	private static void withEula(Minecraft mc, Screen back, Runnable then) {
		Path eula = PluginSp.root().resolve("eula-accepted.txt");
		if (Files.isRegularFile(eula)) {
			then.run();
			return;
		}
		mc.gui.setScreen(new ConfirmScreen(yes -> {
			if (yes) {
				try {
					Files.createDirectories(eula.getParent());
					Files.writeString(eula, "Minecraft EULA (https://aka.ms/MinecraftEULA) accepted in-game.\n", StandardCharsets.UTF_8);
				} catch (IOException e) {
					PluginSp.LOGGER.error("Could not record EULA acceptance", e);
				}
				then.run();
			} else {
				mc.gui.setScreen(back);
			}
		}, Component.translatable("pluginsp.eula.title"), Component.translatable("pluginsp.eula.message")));
	}

	private static void alert(Minecraft mc, Screen back, String key) {
		mc.gui.setScreen(new AlertScreen(() -> mc.gui.setScreen(back), Component.translatable("pluginsp.error.title"), Component.translatable(key)));
	}

	// ------------------------------------------------------------------ pause menu

	private static void addPauseButtons(Minecraft mc, PauseScreen pause, int w, int h) {
		if (!pause.showsPauseMenu()) return; // F3+Esc: no menu shown
		IntegratedServer sp = mc.getSingleplayerServer();

		if (sp != null && !ServerSession.busy()) {
			// singleplayer: [서버 열기] opens it right away, [⚙] opens the server settings
			String levelId = ((MinecraftServerAccessor) sp).pluginsp$getStorageSource().getLevelId();
			WorldRef world = WorldRef.of(levelId, sp.getWorldData());
			FlatButton open = new FlatButton(0, 0, 84, 20, Component.translatable("pluginsp.pause.open"), FlatButton.Style.PRIMARY,
				() -> reopenAsServer(mc, pause, world));
			open.setTooltip(Tooltip.create(Component.translatable("pluginsp.pause.open.tooltip")));
			open.active = !sp.isPublished();
			placeFree(pause, open, w, h);
			FlatButton gear = new FlatButton(0, 0, 20, 20, Component.literal("⚙"), FlatButton.Style.NORMAL,
				() -> mc.gui.setScreen(new ServerHubScreen(pause, world, () -> reopenAsServer(mc, pause, world), ServerHubScreen.Tab.SETTINGS)));
			gear.setTooltip(Tooltip.create(Component.translatable("pluginsp.pause.settings")));
			placeFree(pause, gear, w, h);
		} else if (isOwnServer(mc)) {
			// on the server this computer hosts: one button, everything else is in the hub (owner only)
			FlatButton hub = new FlatButton(0, 0, 84, 20, Component.translatable("pluginsp.pause.server"), FlatButton.Style.PRIMARY,
				() -> ServerHubScreen.openFor(mc, pause, ServerHubScreen.Tab.OVERVIEW));
			hub.setTooltip(Tooltip.create(Component.translatable("pluginsp.pause.server.tooltip")));
			placeFree(pause, hub, w, h);
		}
	}

	/**
	 * Puts a button in the first free spot in the bottom-left corner, going right then up, so it never
	 * covers vanilla buttons or buttons other mods (e.g. a recording mod) put there.
	 */
	private static void placeFree(Screen screen, AbstractWidget button, int w, int h) {
		List<AbstractWidget> widgets = Screens.getWidgets(screen).stream()
			.filter(e -> e instanceof AbstractWidget).map(e -> (AbstractWidget) e).filter(e -> e.visible).toList();
		int maxRight = w / 2 - 106; // keep clear of the centered vanilla menu (204 wide)
		for (int y = h - 24; y >= 4; y -= 24) {
			int x = 4;
			while (x + button.getWidth() <= Math.max(maxRight, button.getWidth() + 4)) {
				AbstractWidget hit = null;
				for (AbstractWidget o : widgets) {
					if (x < o.getX() + o.getWidth() + 2 && x + button.getWidth() + 2 > o.getX()
						&& y < o.getY() + o.getHeight() + 2 && y + button.getHeight() + 2 > o.getY()) {
						hit = o;
						break;
					}
				}
				if (hit == null) {
					button.setPosition(x, y);
					Screens.getWidgets(screen).add(button);
					return;
				}
				x = hit.getX() + hit.getWidth() + 4;
			}
		}
		// no free spot (tiny window): top-left as a last resort
		button.setPosition(4, 4);
		Screens.getWidgets(screen).add(button);
	}

	/** ESC "서버 열기" in singleplayer: save and close the world, open it as a server and join it. No extra questions. */
	private static void reopenAsServer(Minecraft mc, Screen back, WorldRef world) {
		withEula(mc, back, () -> {
			mc.disconnectFromWorld(Component.translatable("pluginsp.pause.reopening"));
			launch(mc, world, true);
		});
	}

	// ------------------------------------------------------------------ lifecycle

	private void tick(Minecraft mc) {
		MemoryMonitor.tick(mc);
		ServerSession s = ServerSession.current();
		Screen screen = mc.gui.screen();
		boolean menu = screen instanceof JoinMultiplayerScreen || screen instanceof TitleScreen;
		if (s == null || !ServerSession.busy()) {
			leftOwnServer = false;
			return;
		}
		// the server stays open until it is closed on purpose (ESC, settings, console, server-only screen, quitting)
		if (s.state() == ServerSession.State.STOPPING && menu) {
			mc.gui.setScreen(new PluginServerScreen(s, PluginServerScreen.Mode.STOPPING));
			leftOwnServer = false;
		} else if (leftOwnServer && menu && mc.level == null) {
			leftOwnServer = false;
			mc.gui.setScreen(new SelectWorldScreen(new TitleScreen()));
			toast(mc, "pluginsp.only.still_running", Component.translatable("pluginsp.only.still_running.body"));
		}
	}
}
