package kr.hoyeon.live2dhud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Settings, OBS style: the game stays visible, the character is drawn with a frame around it; drag it to move it, drag
 * a corner to resize it (the opposite corner stays put). The panel on the right has the rest.
 */
final class Live2DScreen extends Screen {
	private static final int HANDLE = 6;
	private final Screen parent;
	private final Config c = Live2DHud.cfg;
	private EditBox sizeBox;
	private boolean syncing;

	private enum Drag {
		NONE, MOVE, RESIZE
	}

	private Drag drag = Drag.NONE;
	/** Picked up by a click (press and release without moving, as tap-to-click trackpads send): follows the mouse until the next click. */
	private boolean carrying;
	private long pressNanos;
	private double startMouseX, startMouseY;
	private float startX, startY;
	private float anchorX, anchorY; // the corner that stays put while resizing (GUI pixels)
	private boolean anchorLeft, anchorBottom;

	Live2DScreen(Screen parent) {
		super(Component.translatable("live2dhud.ui.title"));
		this.parent = parent;
	}

	private static Component t(String key, Object... args) {
		return Component.translatable("live2dhud.ui." + key, args);
	}

	private int panelX, panelW, row, btnH, statusY, panelBottom;

	@Override
	protected void init() {
		panelW = Math.min(230, width / 2);
		panelX = width - panelW - 6;
		// rows shrink on small screens so everything fits
		row = Math.max(14, Math.min(22, (height - 40) / 12));
		btnH = row - 2;
		int pw = panelW, px = panelX, half = (pw - 2) / 2, y = 22;
		// character
		addRenderableWidget(Button.builder(Component.literal("<"), b -> {
			Live2DHud.switchCharacter(-1);
			rebuildWidgets();
		}).bounds(px, y, 20, btnH).build());
		Button name = Button.builder(Component.literal(nameOf()), b -> {
		}).bounds(px + 22, y, pw - 44, btnH).build();
		name.active = false;
		addRenderableWidget(name);
		addRenderableWidget(Button.builder(Component.literal(">"), b -> {
			Live2DHud.switchCharacter(1);
			rebuildWidgets();
		}).bounds(px + pw - 20, y, 20, btnH).build());
		y += row;
		// size: any number of percent; and a reset
		int lw = font.width(t("size").getString()) + 6;
		sizeBox = new EditBox(font, px + lw, y + 1, 52, btnH - 2, t("size"));
		sizeBox.setMaxLength(7);
		sizeBox.setValue(percent());
		sizeBox.setResponder(s -> {
			if (syncing) return;
			try {
				float v = Float.parseFloat(s.trim().replace("%", ""));
				if (v > 0 && Float.isFinite(v)) {
					c.size = v / 100F;
					c.clean();
				}
			} catch (NumberFormatException ignored) {
			}
		});
		addRenderableWidget(sizeBox);
		int rx = px + lw + 52 + 14;
		addRenderableWidget(Button.builder(t("reset"), b -> {
			Config d = new Config();
			c.size = d.size;
			c.x = d.x;
			c.y = d.y;
			syncSize();
			c.save();
		}).bounds(rx, y, px + pw - rx, btnH).tooltip(Tooltip.create(t("reset.tip"))).build());
		y += row;
		addRenderableWidget(toggle("visible", c.visible, v -> c.visible = v, px, y, half));
		addRenderableWidget(toggle("mic", c.mic, v -> {
			c.mic = v;
			Talk.setMic(c.mic, c.micSensitivity);
		}, px + half + 2, y, half));
		y += row;
		addRenderableWidget(slider("mic_sensitivity", (c.micSensitivity - 0.25) / 3.75, v -> {
			c.micSensitivity = (float) (0.25 + v * 3.75);
			Talk.setMic(c.mic, c.micSensitivity);
		}, v -> Component.literal(String.format(Locale.ROOT, "%.2f", 0.25 + v * 3.75)), px, y, pw));
		y += row;
		// pose (the desk = at the keyboard) and expression
		List<String> poses = new java.util.ArrayList<>(Studio.poses());
		if (!poses.contains(c.pose)) poses.add(0, c.pose);
		addRenderableWidget(Cycles.cycle((String v) -> poseName(v), c.pose).withValues(poses)
			.withTooltip(v -> Tooltip.create(t("pose.tip")))
			.create(px, y, half, btnH, t("pose"), (btn, v) -> {
				c.pose = v;
				c.clean().save();
			}));
		List<String[]> exprs = Studio.expressions();
		List<String> ids = new java.util.ArrayList<>();
		java.util.Map<String, String> names = new java.util.HashMap<>();
		for (String[] e : exprs) {
			ids.add(e[0]);
			names.put(e[0], e[1]);
		}
		if (!ids.contains(c.expression)) ids.add(0, c.expression);
		infoSeen = Studio.info();
		CycleButton<String> expr = Cycles.cycle((String v) -> Component.literal(names.getOrDefault(v, v)), c.expression).withValues(ids)
			.create(px + half + 2, y, half, btnH, t("expression"), (btn, v) -> {
				c.expression = v;
				c.save();
			});
		expr.active = c.langcore;
		addRenderableWidget(expr);
		y += row;
		addRenderableWidget(toggle("langcore", c.langcore, v -> {
			c.langcore = v;
			rebuildWidgets();
		}, px, y, half));
		Button acc = Button.builder(t("accessories", c.accessories.size()), b -> Mc.setScreen(new AccessoryScreen(this)))
			.bounds(px + half + 2, y, half, btnH).tooltip(Tooltip.create(t("accessories.tip"))).build();
		acc.active = c.langcore;
		addRenderableWidget(acc);
		y += row;
		addRenderableWidget(toggle("webcam", c.webcam, v -> c.webcam = v, px, y, half));
		CycleButton<Integer> cam = Cycles.cycle((Integer v) -> Component.literal(String.valueOf(v)), c.camera)
			.withValues(List.of(0, 1, 2, 3))
			.create(px + half + 2, y, half, btnH, t("camera"), (btn, v) -> {
				c.camera = v;
				c.save();
			});
		addRenderableWidget(cam);
		y += row;
		addRenderableWidget(toggle("mirror", c.mirror, v -> c.mirror = v, px, y, half));
		addRenderableWidget(Button.builder(t("recenter"), b -> Live2DHud.HUD.recenter()).bounds(px + half + 2, y, half, btnH)
			.tooltip(Tooltip.create(t("recenter.tip"))).build());
		y += row;
		statusY = y + 1;
		y += 22;
		addRenderableWidget(Button.builder(t("folder"), b -> {
			try {
				Files.createDirectories(Hud.folder());
			} catch (Exception ignored) {
			}
			Live2DHud.openFolder(Hud.folder());
		}).bounds(px, y, half, btnH).build());
		addRenderableWidget(Button.builder(t("done"), b -> onClose()).bounds(px + half + 2, y, half, btnH).build());
		panelBottom = y + btnH + 4;
	}

	private com.google.gson.JsonObject infoSeen;

	@Override
	public void tick() {
		super.tick();
		// the character's expressions arrive from the renderer after it loaded the character
		if (drag == Drag.NONE && Studio.info() != infoSeen && !(getFocused() instanceof EditBox)) rebuildWidgets();
	}

	private static Component poseName(String id) {
		String key = "live2dhud.ui.pose." + id;
		return net.minecraft.locale.Language.getInstance().has(key) ? Component.translatable(key) : Component.literal(id);
	}

	private String nameOf() {
		String n = Live2DHud.HUD.nameOf(c.character);
		return n == null ? "-" : n;
	}

	private String percent() {
		float p = c.size * 100;
		return p == Math.round(p) ? String.valueOf(Math.round(p)) : String.format(Locale.ROOT, "%.1f", p);
	}

	private void syncSize() {
		if (sizeBox == null || sizeBox.isFocused()) return;
		syncing = true;
		sizeBox.setValue(percent());
		syncing = false;
	}

	private CycleButton<Boolean> toggle(String key, boolean value, Consumer<Boolean> set, int x, int y, int w) {
		return Cycles.onOff(t("on"), t("off"), value)
			.withTooltip(v -> Tooltip.create(t(key + ".tip")))
			.create(x, y, w, btnH, t(key), (btn, v) -> {
				set.accept(v);
				c.save();
			});
	}

	private AbstractSliderButton slider(String key, double value, Consumer<Double> set, java.util.function.DoubleFunction<Component> label, int x,
		int y, int w) {
		Component name = t(key);
		return new AbstractSliderButton(x, y, w, btnH, Component.empty(), Math.max(0, Math.min(1, value))) {
			{
				updateMessage();
			}

			@Override
			protected void updateMessage() {
				setMessage(Component.empty().append(name).append(": ").append(label.apply(this.value)));
			}

			@Override
			protected void applyValue() {
				set.accept(this.value);
				c.save();
			}
		};
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		c.clean().save();
		Mc.setScreen(parent);
	}

	@Override
	public void removed() {
		c.clean().save();
	}

	// ------------------------------------------------------------------ dragging

	/** 0..3 = corner under the mouse (top-left, top-right, bottom-left, bottom-right), -1 none. */
	private int corner(Hud.Box b, double mx, double my) {
		float[][] cs = {{b.x(), b.y()}, {b.x() + b.w(), b.y()}, {b.x(), b.y() + b.h()}, {b.x() + b.w(), b.y() + b.h()}};
		for (int i = 0; i < 4; i++) {
			if (Math.abs(mx - cs[i][0]) <= HANDLE && Math.abs(my - cs[i][1]) <= HANDLE) return i;
		}
		return -1;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
		if (carrying) {
			// the click that puts it down
			finish();
			return true;
		}
		if (super.mouseClicked(e, doubleClick)) return true;
		Hud.Box b = Live2DHud.HUD.box(c, width, height);
		if (b == null || e.button() != 0) return false;
		double mx = e.x(), my = e.y();
		startMouseX = mx;
		startMouseY = my;
		pressNanos = System.nanoTime();
		int k = corner(b, mx, my);
		if (k >= 0) {
			drag = Drag.RESIZE;
			anchorLeft = k == 1 || k == 3; // the opposite corner stays
			anchorBottom = k == 0 || k == 1;
			anchorX = anchorLeft ? b.x() : b.x() + b.w();
			anchorY = anchorBottom ? b.y() + b.h() : b.y();
			return true;
		}
		// a little slack around the figure: it is easy to miss a thin figure by a pixel
		if (mx >= b.x() - 4 && mx <= b.x() + b.w() + 4 && my >= b.y() - 4 && my <= b.y() + b.h() + 4) {
			drag = Drag.MOVE;
			startX = c.x;
			startY = c.y;
			return true;
		}
		return false;
	}

	/** Moves or resizes for the mouse at (mx, my); from drag events and plain mouse moves alike. */
	private void follow(double mx, double my) {
		if (drag == Drag.MOVE) {
			c.x = startX + (float) ((mx - startMouseX) / width);
			c.y = startY + (float) ((my - startMouseY) / height);
		} else if (drag == Drag.RESIZE) {
			Hud.Box b = Live2DHud.HUD.box(c, width, height);
			if (b == null) return;
			float aspect = b.w() / b.h();
			// keep the shape: the bigger of the two drag distances decides
			float h = (float) Math.max(Math.abs(my - anchorY), Math.abs(mx - anchorX) / aspect);
			h = Math.max(8, h);
			float w = h * aspect;
			float left = anchorLeft ? anchorX : anchorX - w;
			float bottom = anchorBottom ? anchorY : anchorY + h;
			Live2DHud.HUD.place(c, width, height, left, bottom, h);
			syncSize();
		}
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
		if (drag == Drag.NONE) return super.mouseDragged(e, dx, dy);
		follow(e.x(), e.y());
		return true;
	}

	@Override
	public void mouseMoved(double mx, double my) {
		// some systems send no drag events (or a trackpad tap picked the figure up): follow plain moves too
		if (drag != Drag.NONE) follow(mx, my);
		super.mouseMoved(mx, my);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent e) {
		if (drag != Drag.NONE) {
			boolean still = Math.abs(e.x() - startMouseX) < 3 && Math.abs(e.y() - startMouseY) < 3;
			if (!carrying && still && System.nanoTime() - pressNanos < 400_000_000L) {
				// a click, not a drag: pick it up; it follows the mouse until the next click
				carrying = true;
				return true;
			}
			finish();
			return true;
		}
		return super.mouseReleased(e);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
		// arrow keys nudge the figure (shift: further); + / - resize it
		if (!(getFocused() instanceof EditBox)) {
			float step = e.hasShiftDown() ? 0.05F : 0.01F;
			boolean done = true;
			switch (e.key()) {
				case com.mojang.blaze3d.platform.InputConstants.KEY_LEFT -> c.x -= step;
				case com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT -> c.x += step;
				case com.mojang.blaze3d.platform.InputConstants.KEY_UP -> c.y -= step;
				case com.mojang.blaze3d.platform.InputConstants.KEY_DOWN -> c.y += step;
				case com.mojang.blaze3d.platform.InputConstants.KEY_EQUALS -> c.size *= 1 + step * 5;
				case com.mojang.blaze3d.platform.InputConstants.KEY_MINUS -> c.size /= 1 + step * 5;
				default -> done = false;
			}
			if (done) {
				c.clean().save();
				syncSize();
				return true;
			}
		}
		return super.keyPressed(e);
	}

	private void finish() {
		drag = Drag.NONE;
		carrying = false;
		c.clean().save();
		syncSize();
	}

	// ------------------------------------------------------------------ drawing

	@Override
	//#if MC >= 26.4
	//$$ public void extractBackground(GuiGraphicsExtractor g) {
	//#else
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		// in a world the game stays visible (like OBS's canvas); on the title screen a plain dark background
		if (minecraft == null || minecraft.level == null) g.fill(0, 0, width, height, 0xFF202024);
	}

	@Override
	//#if MC >= 26.4
	//$$ public void extractRenderState(GuiGraphicsExtractor g) {
	//#else
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
	//#endif
		Keys.poll();
		Live2DHud.HUD.render(g, c);
		Hud.Box b = Live2DHud.HUD.box(c, width, height);
		if (b != null) {
			int x0 = Math.round(b.x()), y0 = Math.round(b.y()), x1 = Math.round(b.x() + b.w()), y1 = Math.round(b.y() + b.h());
			int col = drag != Drag.NONE ? 0xFFFF9EC4 : 0xFFFFFFFF;
			g.fill(x0, y0, x1, y0 + 1, col);
			g.fill(x0, y1 - 1, x1, y1, col);
			g.fill(x0, y0, x0 + 1, y1, col);
			g.fill(x1 - 1, y0, x1, y1, col);
			for (int[] p : new int[][]{{x0, y0}, {x1, y0}, {x0, y1}, {x1, y1}}) {
				g.fill(p[0] - HANDLE / 2 - 1, p[1] - HANDLE / 2 - 1, p[0] + HANDLE / 2 + 1, p[1] + HANDLE / 2 + 1, 0xFF000000);
				g.fill(p[0] - HANDLE / 2, p[1] - HANDLE / 2, p[0] + HANDLE / 2, p[1] + HANDLE / 2, col);
			}
		}
		g.fill(panelX - 4, 4, width - 2, panelBottom, 0xB0000000);
		//#if MC >= 26.4
		//$$ super.extractRenderState(g);
		//#else
		super.extractRenderState(g, mouseX, mouseY, a);
		//#endif
		g.centeredText(font, title.getString(), panelX + panelW / 2, 10, 0xFFFFFFFF);
		g.text(font, t("size").getString(), panelX, 22 + row + (btnH - 8) / 2, 0xFFFFFFFF, false);
		int lw = font.width(t("size").getString()) + 6;
		g.text(font, "%", panelX + lw + 55, 22 + row + (btnH - 8) / 2, 0xFFA0A0A0, false);
		g.text(font, webcamLine(), panelX, statusY, 0xFFC0C0C0, false);
		g.text(font, studioLine(), panelX, statusY + 11, 0xFFC0C0C0, false);
		int hy = 6;
		for (var line : font.split(t(carrying ? "hint.carry" : "hint"), Math.max(60, panelX - 16))) {
			g.text(font, line, 6, hy, 0xFFFFFFFF, true);
			hy += 10;
		}
	}

	private String studioLine() {
		String text;
		if (!c.langcore) text = t("studio.classic").getString();
		else {
			String s = Studio.state();
			if (s.equals("running") && Studio.loadState() == 1) s = "loading";
			if (s.equals("running") && Studio.loadState() == 2) s = "load_failed";
			text = s.startsWith("failed") ? t("studio.failed", s.substring(Math.min(s.length(), 8))).getString() : t("studio." + s).getString();
		}
		while (text.length() > 2 && font.width(text) > panelW) text = text.substring(0, text.length() - 2) + "…";
		return text;
	}

	private String webcamLine() {
		if (!c.webcam) return t("cam.off").getString();
		if (c.langcore && Studio.live() && "webcam".equals(Studio.camStatus())) return t("cam.langcore").getString();
		if (c.langcore && Studio.live() && Studio.camStatus().startsWith("failed:") && !Live2DHud.HUD.javaCamOn())
			return t("cam.langcore_failed", Studio.camStatus().substring(7)).getString();
		if (c.langcore && Studio.live() && "starting".equals(Studio.camStatus())) return t("cam.langcore_starting").getString();
		String s = Webcam.state();
		String text;
		if (s.equals("downloading")) text = t("cam.downloading", Math.max(0, Webcam.downloadPercent())).getString();
		else if (s.startsWith("error:")) text = t("cam.error", s.substring(6)).getString();
		else if (s.equals("running")) text = t(Webcam.seen > 0.5F ? "cam.face" : "cam.noface").getString();
		else text = t("cam." + s).getString();
		while (text.length() > 2 && font.width(text) > panelW) text = text.substring(0, text.length() - 2) + "…";
		return text;
	}
}
