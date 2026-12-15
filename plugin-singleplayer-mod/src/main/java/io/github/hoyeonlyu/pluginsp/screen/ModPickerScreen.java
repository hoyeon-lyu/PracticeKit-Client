package io.github.hoyeonlyu.pluginsp.screen;

import io.github.hoyeonlyu.pluginsp.MemoryMonitor;
import io.github.hoyeonlyu.pluginsp.PluginSp;
import io.github.hoyeonlyu.pluginsp.QuickSetup;
import io.github.hoyeonlyu.pluginsp.WorldRef;
import io.github.hoyeonlyu.pluginsp.WorldServerSettings;
import io.github.hoyeonlyu.pluginsp.ui.FlatButton;
import io.github.hoyeonlyu.pluginsp.ui.Ui;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * "내 모드 가져오기": the mods of this game that can also run on a server, already in a list.
 * Remove the ones you don't want with ✕, then add the rest to the world's server.
 */
public class ModPickerScreen extends Screen {
	private final Screen parent;
	private final WorldRef world;
	private final List<QuickSetup.ModCandidate> list;
	private final int clientOnly;
	private int scroll;
	private int px, py, pw, ph;
	private Component result;

	public ModPickerScreen(Screen parent, WorldRef world) {
		super(Component.translatable("pluginsp.picker.title"));
		this.parent = parent;
		this.world = world;
		int[] skipped = new int[1];
		this.list = new ArrayList<>(QuickSetup.serverCapableMods(world, skipped));
		this.clientOnly = skipped[0];
	}

	@Override
	protected void init() {
		pw = Math.min(width - 16, 420);
		ph = Math.min(height - 16, 320);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		int x = px + 14, w = pw - 28;
		int top = py + 58, bottom = py + ph - 36;
		int visible = Math.max(1, (bottom - top) / 22);
		scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() - visible)));
		for (int i = scroll; i < Math.min(list.size(), scroll + visible); i++) {
			QuickSetup.ModCandidate m = list.get(i);
			int y = top + (i - scroll) * 22;
			addRenderableWidget(new FlatButton(x + w - 20, y + 1, 18, 18, Component.literal("✕"), FlatButton.Style.DANGER, () -> {
				list.remove(m);
				rebuildWidgets();
			}));
		}
		FlatButton add = new FlatButton(px + pw - 14 - 150, py + ph - 28, 150, 20,
			Component.translatable("pluginsp.picker.add", list.size()), FlatButton.Style.PRIMARY, this::apply);
		add.active = !list.isEmpty() && result == null;
		addRenderableWidget(add);
		addRenderableWidget(new FlatButton(px + 14, py + ph - 28, 80, 20, Component.translatable(result == null ? "gui.cancel" : "gui.done"),
			FlatButton.Style.NORMAL, this::onClose));
	}

	private void apply() {
		try {
			int n = QuickSetup.addMods(world, list);
			WorldServerSettings s = world.loadSettings();
			boolean switched = false;
			if (!s.usesMods()) { // Paper can't load mods
				s.serverType = WorldServerSettings.ServerType.FABRIC;
				s.save(world);
				switched = true;
			}
			MemoryMonitor.onSettingsChanged(world);
			result = Component.translatable(switched ? "pluginsp.picker.done_switched" : "pluginsp.picker.done", n);
		} catch (Exception e) {
			PluginSp.LOGGER.error("Could not add mods", e);
			result = Component.translatable("pluginsp.picker.failed", String.valueOf(e.getMessage()));
		}
		rebuildWidgets();
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		int before = scroll;
		scroll = Math.max(0, scroll - (int) Math.signum(scrollY));
		if (scroll != before) rebuildWidgets();
		return true;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//$$ 	float a = g.partialTicks();
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		g.fill(0, 0, width, height, Ui.BACKDROP);
		Ui.card(g, px, py, pw, ph, Ui.PANEL, Ui.BORDER);
		int x = px + 14, w = pw - 28;
		Ui.text(g, font, title, x, py + 12, Ui.TEXT);
		Component sub = result != null ? result
			: list.isEmpty() ? Component.translatable("pluginsp.picker.none", clientOnly)
			: Component.translatable("pluginsp.picker.sub", clientOnly);
		Ui.wrapped(g, font, sub, x, py + 26, w, result != null ? Ui.GREEN : Ui.MUTED);
		int top = py + 58, bottom = py + ph - 36;
		int visible = Math.max(1, (bottom - top) / 22);
		for (int i = scroll; i < Math.min(list.size(), scroll + visible); i++) {
			QuickSetup.ModCandidate m = list.get(i);
			int y = top + (i - scroll) * 22;
			Ui.round(g, x, y, w, 20, Ui.CARD);
			String name = font.plainSubstrByWidth(m.name(), w / 2);
			Ui.text(g, font, name, x + 8, y + 6, Ui.TEXT);
			String ver = font.plainSubstrByWidth(m.version(), w - 40 - font.width(name) - 20);
			Ui.text(g, font, ver, x + 16 + font.width(name), y + 6, Ui.FAINT);
		}
		if (list.size() > visible) {
			Ui.text(g, font, (scroll + 1) + "–" + Math.min(list.size(), scroll + visible) + " / " + list.size(), x + w / 2 - 20, bottom + 2, Ui.FAINT);
		}
	}
}
