package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.ServerFiles;
import io.github.hoyeonlyu.pluginsp.ServerOnlyMode;
import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.ui.FlatButton;
import io.github.hoyeonlyu.pluginsp.ui.Ui;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/**
 * "서버만 켜 두기": the game is as good as closed — no world, no panorama, no sound, 2 fps — and only the
 * background server runs. Close the server, open its console, go back to the menu, or quit completely.
 */
public class ServerOnlyScreen extends Screen {
	private final ServerSession session;
	private FlatButton closeServer, console;
	private final List<Component> lines = new ArrayList<>();
	private final List<Integer> colors = new ArrayList<>();
	private int refresh;
	/** the console (hub) opened from here keeps the game resting */
	private boolean openingConsole;
	private int px, py, pw, ph;

	public ServerOnlyScreen(ServerSession session) {
		super(Component.translatable("pluginsp.only.title"));
		this.session = session;
	}

	/** Leave the world (if in it) but keep the server running, then show this screen. */
	public static void open(Minecraft mc, ServerSession session) {
		session.setKeepAlive(true);
		if (mc.level != null || mc.getConnection() != null) {
			mc.disconnectFromWorld(Component.translatable("pluginsp.only.title"));
		}
		mc.gui.setScreen(new ServerOnlyScreen(session));
	}

	@Override
	protected void init() {
		ServerOnlyMode.enter(minecraft);
		pw = Math.min(width - 16, 300);
		ph = 196;
		px = (width - pw) / 2;
		py = Math.max(8, (height - ph) / 2);
		int x = px + 14, w = pw - 28;
		int y = py + 88;
		console = addRenderableWidget(new FlatButton(x, y, w, 20, Component.translatable("pluginsp.console.open"), FlatButton.Style.NORMAL, () -> {
			openingConsole = true;
			ServerHubScreen.openFor(minecraft, this, ServerHubScreen.Tab.CONSOLE);
		}));
		closeServer = addRenderableWidget(new FlatButton(x, y + 24, w, 20, Component.translatable("pluginsp.only.close_server"), FlatButton.Style.DANGER, () -> {
			session.requestStop();
			updateButtons();
		}));
		addRenderableWidget(new FlatButton(x, y + 48, (w - 6) / 2, 20, Component.translatable("pluginsp.only.menu"), FlatButton.Style.NORMAL, () -> {
			minecraft.gui.setScreen(new TitleScreen());
			if (ServerSession.busy() && ServerSession.current() == session && session.state() != ServerSession.State.STOPPING) {
				SystemToast.addOrUpdate(minecraft.gui.toastManager(), new SystemToast.SystemToastId(6000L),
					Component.translatable("pluginsp.only.still_running"), Component.translatable("pluginsp.only.still_running.body"));
			}
		}));
		addRenderableWidget(new FlatButton(x + (w - 6) / 2 + 6, y + 48, w - (w - 6) / 2 - 6, 20, Component.translatable("pluginsp.only.quit"),
			FlatButton.Style.NORMAL, this::quit));
		updateButtons();
		updateLines();
	}

	/** Save and stop the server first, then close the game. */
	private void quit() {
		if (ServerSession.busy() && ServerSession.current() == session) {
			session.requestStop();
			minecraft.gui.setScreen(new PluginServerScreen(session, PluginServerScreen.Mode.STOPPING, minecraft::stop));
		} else {
			minecraft.stop();
		}
	}

	private void updateButtons() {
		if (closeServer == null) return;
		ServerSession.State s = session.state();
		closeServer.active = s == ServerSession.State.RUNNING || s == ServerSession.State.STARTING;
		closeServer.setMessage(Component.translatable(s == ServerSession.State.STOPPING ? "pluginsp.only.closing"
			: s == ServerSession.State.STOPPED || s == ServerSession.State.FAILED ? "pluginsp.only.closed" : "pluginsp.only.close_server"));
		console.active = s != ServerSession.State.STOPPED && s != ServerSession.State.FAILED;
	}

	private void updateLines() {
		lines.clear();
		colors.clear();
		switch (session.state()) {
			case RUNNING -> {
				add(Component.translatable("pluginsp.only.running", session.playersOnline()), Ui.GREEN);
				String addr = session.publicAddress();
				if (addr != null) add(Component.translatable("pluginsp.settings.address", addr), Ui.ACCENT);
				else if (session.lan()) add(Component.translatable("pluginsp.only.lan_hidden"), Ui.ACCENT); // internal IP stays off screen
			}
			case STOPPING -> add(Component.translatable("pluginsp.only.stopping"), Ui.YELLOW);
			case STOPPED, FAILED -> add(Component.translatable("pluginsp.only.stopped"), Ui.MUTED);
			default -> add(Component.literal(session.status()), Ui.MUTED);
		}
	}

	private void add(Component c, int color) {
		lines.add(c);
		colors.add(color);
	}

	@Override
	public void tick() {
		if (++refresh % 10 == 0) { // twice a second is plenty
			updateButtons();
			updateLines();
		}
	}

	@Override
	public void removed() {
		if (!openingConsole) ServerOnlyMode.exit();
		openingConsole = false;
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** Plain dark background: no panorama, no blur. */
	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		g.fill(0, 0, width, height, 0xFF0B0C0F);
		Ui.card(g, px, py, pw, ph, Ui.PANEL, Ui.BORDER);
		int x = px + 14, w = pw - 28;
		Ui.text(g, font, title, x, py + 12, Ui.TEXT);
		Ui.text(g, font, font.plainSubstrByWidth(session.levelName, w), x, py + 26, Ui.MUTED);
		int y = py + 44;
		for (int i = 0; i < lines.size(); i++) {
			Ui.text(g, font, font.plainSubstrByWidth(lines.get(i).getString(), w), x, y, colors.get(i));
			y += 11;
		}
		Ui.wrapped(g, font, Component.translatable("pluginsp.only.resting"), x, py + ph - 24, w, Ui.FAINT);
	}
}
