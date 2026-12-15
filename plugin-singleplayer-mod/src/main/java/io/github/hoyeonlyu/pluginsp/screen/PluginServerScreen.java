package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import io.github.hoyeonlyu.pluginsp.ServerSession;
import io.github.hoyeonlyu.pluginsp.ui.FlatButton;
import io.github.hoyeonlyu.pluginsp.ui.Ui;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Shows the server while it starts (then joins it or returns to the world list) or while it saves and stops.
 * When starting fails, the reason is shown with "서버 설정" (fix the setting right here) and "다시 열기".
 */
public class PluginServerScreen extends Screen {
	public enum Mode { STARTING, STOPPING }

	private final ServerSession session;
	private final Mode mode;
	private final boolean join;
	/** STOPPING mode: what to do once the server is gone (e.g. open the world in singleplayer); null = world list */
	private final @Nullable Runnable afterStop;
	private boolean connected;
	private ServerSession.@Nullable State shownState;
	private int px, py, pw, ph;

	public PluginServerScreen(ServerSession session, Mode mode) {
		this(session, mode, null);
	}

	public PluginServerScreen(ServerSession session, Mode mode, @Nullable Runnable afterStop) {
		this(session, mode, afterStop, true);
	}

	/** @param join STARTING mode: connect when the server is up (true) or go back to the world list (false) */
	public PluginServerScreen(ServerSession session, Mode mode, @Nullable Runnable afterStop, boolean join) {
		super(Component.translatable(mode == Mode.STARTING ? "pluginsp.screen.starting" : "pluginsp.screen.stopping", session.levelName));
		this.session = session;
		this.mode = mode;
		this.afterStop = afterStop;
		this.join = join;
	}

	private static Screen worldList() {
		return new SelectWorldScreen(new TitleScreen());
	}

	@Override
	protected void init() {
		pw = Math.min(width - 16, 520);
		ph = Math.min(height - 16, 300);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		ServerSession.State s = session.state();
		shownState = s;
		int by = py + ph - 30;
		if (s == ServerSession.State.FAILED) {
			// fix it right here: settings (with "다시 열기" on the overview) or simply try again
			addRenderableWidget(new FlatButton(px + pw - 14 - 120, by, 120, 20, Component.translatable("pluginsp.screen.settings"), FlatButton.Style.PRIMARY,
				() -> minecraft.gui.setScreen(new ServerHubScreen(worldList(), session.world,
					() -> PluginSpClient.relaunch(minecraft, session.world, join), ServerHubScreen.Tab.SETTINGS))));
			addRenderableWidget(new FlatButton(px + pw - 14 - 120 - 6 - 90, by, 90, 20, Component.translatable("pluginsp.screen.retry"), FlatButton.Style.NORMAL,
				() -> PluginSpClient.relaunch(minecraft, session.world, join)));
			addRenderableWidget(new FlatButton(px + 14, by, 80, 20, Component.translatable("gui.back"), FlatButton.Style.NORMAL,
				() -> minecraft.gui.setScreen(worldList())));
		} else if (s == ServerSession.State.STOPPED) {
			addRenderableWidget(new FlatButton(px + 14, by, 80, 20, Component.translatable("gui.back"), FlatButton.Style.NORMAL,
				() -> minecraft.gui.setScreen(worldList())));
		} else if (mode == Mode.STARTING) {
			addRenderableWidget(new FlatButton(px + 14, by, 80, 20, Component.translatable("gui.cancel"), FlatButton.Style.NORMAL, () -> {
				session.requestStop();
				minecraft.gui.setScreen(new PluginServerScreen(session, Mode.STOPPING)); // until the process is gone
			}));
		}
	}

	@Override
	public void tick() {
		ServerSession.State s = session.state();
		if (mode == Mode.STARTING && s == ServerSession.State.RUNNING && !connected) {
			connected = true;
			if (session.firstOpen()) {
				PluginSpClient.toast(minecraft, "pluginsp.first.title", Component.translatable("pluginsp.first.body"));
			}
			if (!join) {
				// opened from the world list: stay in the menu; clicking the world joins the server
				minecraft.gui.setScreen(worldList());
				if (!session.firstOpen()) PluginSpClient.toast(minecraft, "pluginsp.opened.title", Component.translatable("pluginsp.opened.body", session.levelName));
				return;
			}
			ServerData data = new ServerData(Component.translatable("pluginsp.server_name", session.levelName).getString(),
				"127.0.0.1:" + session.port(), ServerData.Type.OTHER);
			ConnectScreen.startConnecting(worldList(), minecraft, ServerAddress.parseString("127.0.0.1:" + session.port()), data, false, null);
			return;
		}
		if (mode == Mode.STOPPING && (s == ServerSession.State.STOPPED || s == ServerSession.State.FAILED && afterStop != null)) {
			if (afterStop != null) afterStop.run();
			else minecraft.gui.setScreen(worldList());
			return;
		}
		if (s != shownState) rebuildWidgets(); // e.g. failed: show the fix-it buttons
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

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
		int y = py + 12;
		ServerSession.State s = session.state();
		boolean failed = s == ServerSession.State.FAILED;
		Ui.dot(g, x, y + 1, failed ? Ui.RED : s == ServerSession.State.RUNNING ? Ui.GREEN : Ui.YELLOW);
		Ui.text(g, font, title, x + 10, y, Ui.TEXT);
		y += 16;
		if (failed) {
			Ui.text(g, font, Component.translatable("pluginsp.screen.failed"), x, y, Ui.RED);
			y += 12;
			y = Ui.wrapped(g, font, Component.literal(session.error() == null ? "" : session.error()), x, y, w, 0xFFFFB4B4);
			y += 2;
		} else {
			Ui.text(g, font, font.plainSubstrByWidth(session.status(), w), x, y, Ui.MUTED);
			y += 12;
		}

		// last lines of the server log
		int top = y + 6, bottom = py + ph - 38;
		if (bottom - top > 20) {
			Ui.card(g, x, top, w, bottom - top, Ui.FIELD, Ui.BORDER);
			List<String> lines = session.logTail();
			int maxLines = (bottom - top - 6) / 10;
			int start = Math.max(0, lines.size() - maxLines);
			int ly = top + 4;
			for (int i = start; i < lines.size(); i++) {
				String line = lines.get(i);
				int color = line.contains("ERROR") ? Ui.RED : line.contains("WARN") ? Ui.YELLOW : line.startsWith("[PluginSP]") ? Ui.GREEN : 0xFFB9BEC5;
				Ui.text(g, font, font.plainSubstrByWidth(line, w - 10), x + 5, ly, color);
				ly += 10;
			}
		}
	}
}
