package kr.hoyeon.live2dhud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * The character on the HUD: picks the pack, makes its textures for the current size (from the AI-upscaled parts when
 * drawn larger than the normal ones allow), draws it where the player put it, moved by the idle motion, the voice, the
 * webcam, and with a keyboard and mouse in front that show what the player presses.
 */
final class Hud {
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Live2D HUD loader");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	private record Tex(Identifier id, int w, int h, int pad) {
	}

	private CharacterPack pack;
	private CompletableFuture<CharacterPack> loading;
	private String loadingName;
	private final Map<CharacterPack.Layer, Tex> textures = new HashMap<>();
	private float texScale; // texture pixels per canvas unit of the textures in use
	private CompletableFuture<Map<CharacterPack.Layer, Images.Img>> making;
	private float makingScale;
	private int generation;
	private final Motion motion = new Motion();
	private final Map<CharacterPack.Layer, Integer> springOf = new HashMap<>();
	private float[] swing = new float[0];
	private long lastNanos;
	private float pendingWant;
	private long pendingSince;
	String lastError;

	/** Where the figure is on screen (GUI pixels) and GUI pixels per canvas unit. */
	record Box(float x, float y, float w, float h, float s) {
	}

	/** The figure's place for these settings on a sw x sh GUI screen, or null while no character is loaded. */
	Box box(Config cfg, float sw, float sh) {
		if (pack == null) return null;
		float[] ext = extent(cfg);
		float h = cfg.size * sh, s = h / ext[3], w = ext[2] * s;
		return new Box(cfg.x * sw, cfg.y * sh - h, w, h, s);
	}

	/** The figure's extent, with the desk when it is shown. */
	private float[] extent(Config cfg) {
		return cfg.keyboard && pack.desk != null ? pack.desk.extent() : pack.extent;
	}

	boolean loaded() {
		return pack != null;
	}

	static Path folder() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("live2d");
	}

	/** Character folders, sorted by name. */
	static List<Path> characters() {
		Path dir = folder();
		if (!Files.isDirectory(dir)) return List.of();
		try (Stream<Path> s = Files.list(dir)) {
			return s.filter(p -> Files.isRegularFile(p.resolve("rig.json")) || Files.isRegularFile(p.resolve("character-pack/rig.json")))
				.sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
		} catch (IOException e) {
			return List.of();
		}
	}

	String currentName() {
		return pack != null ? pack.name : loadingName;
	}

	/** Loads the character in the given folder (in the background); the old one stays until the new one is ready. */
	void select(Path dir) {
		if (dir == null) return;
		loadingName = dir.getFileName().toString();
		loading = CompletableFuture.supplyAsync(() -> {
			try {
				CharacterPack p = CharacterPack.load(dir);
				try {
					p.desk = Desk.build(p, mouseLeft());
				} catch (Throwable t) { // no desk (e.g. no AWT): the character still works
					Live2DHud.LOG.warn("Live2D HUD: no desk: {}", t.toString());
				}
				return p;
			} catch (IOException e) {
				throw new RuntimeException(e.getMessage(), e);
			}
		}, WORKER);
	}

	void close() {
		releaseTextures();
		pack = null;
	}

	private void freeRetired() {
		for (Identifier id : retired) LinearTexture.release(id);
		retired.clear();
	}

	/** Old textures are freed one frame later: draws already queued this frame may still use them. */
	private final List<Identifier> retired = new ArrayList<>();

	private void releaseTextures() {
		for (Tex t : textures.values()) retired.add(t.id);
		textures.clear();
		texScale = 0;
	}

	private void takeLoaded() {
		if (loading == null || !loading.isDone()) return;
		try {
			CharacterPack p = loading.join();
			releaseTextures();
			making = null;
			pack = p;
			springOf.clear();
			List<Float> amps = new ArrayList<>();
			for (CharacterPack.Layer l : p.layers) {
				if (l.role == CharacterPack.Role.HAIR) {
					springOf.put(l, amps.size());
					amps.add(0.8F + 8F * l.physics);
				} else if (l.role == CharacterPack.Role.CORD) {
					springOf.put(l, amps.size());
					amps.add(3F);
				}
			}
			swing = new float[amps.size()];
			for (int i = 0; i < swing.length; i++) swing[i] = amps.get(i);
			motion.reset(swing.length);
			lastError = null;
		} catch (Exception e) {
			lastError = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
			Live2DHud.LOG.warn("Live2D HUD: could not load {}: {}", loadingName, lastError);
		}
		loading = null;
	}

	// texture limits that keep any size safe: no layer bigger than this on a side, and all layers together at most
	// this many pixels (256 MB); past them the GPU stretches the textures (softer, never blocky)
	private static final int MAX_SIDE = 8192;
	private static final double MAX_PIXELS = 64e6;

	/** Makes textures for the wanted scale when it changed noticeably and has settled; uploads finished ones. */
	private void prepareTextures(float wantScale) {
		if (making != null && making.isDone()) {
			try {
				Map<CharacterPack.Layer, Images.Img> made = making.join();
				releaseTextures();
				generation++;
				for (var e : made.entrySet()) {
					Identifier id = Identifier.fromNamespaceAndPath("live2dhud", "g" + generation + "/" + e.getKey().id.toLowerCase().replaceAll("[^a-z0-9_]", "_"));
					LinearTexture.register(id, e.getValue());
					textures.put(e.getKey(), new Tex(id, e.getValue().w(), e.getValue().h(), PAD));
				}
				texScale = makingScale;
			} catch (Exception e) {
				lastError = e.getMessage();
			}
			making = null;
		}
		if (making != null || pack == null || !(wantScale > 0)) return;
		double area = 0;
		float maxSide = 1;
		for (CharacterPack.Layer l : all(pack)) {
			if (l.role == CharacterPack.Role.HIDDEN) continue;
			area += (double) l.box[2] * l.box[3];
			maxSide = Math.max(maxSide, Math.max(l.box[2], l.box[3]));
		}
		wantScale = (float) Math.min(wantScale, Math.min(Math.sqrt(MAX_PIXELS / Math.max(1, area)), (MAX_SIDE - 2 * PAD) / maxSide));
		if (texScale > 0 && Math.abs(wantScale / texScale - 1) < 0.04F) return;
		// wait until the size stops changing (dragging a corner) before making new textures
		long now = System.nanoTime();
		if (pendingWant <= 0 || Math.abs(wantScale / pendingWant - 1) > 0.02F) {
			pendingWant = wantScale;
			pendingSince = now;
			if (texScale > 0) return;
		}
		if (texScale > 0 && now - pendingSince < 250_000_000L) return;
		float scale = wantScale;
		CharacterPack p = pack;
		makingScale = scale;
		making = CompletableFuture.supplyAsync(() -> {
			Map<CharacterPack.Layer, Images.Img> out = new HashMap<>();
			boolean hd = p.hasHd();
			for (CharacterPack.Layer l : all(p)) {
				if (l.role == CharacterPack.Role.HIDDEN) continue;
				Images.Img src = l.image;
				// drawn bigger than the pack's own pixels: use the AI-upscaled part instead of stretching
				if (hd && scale > l.srcScale * 1.05F) {
					Images.Img big = p.hd(l);
					if (big != null) src = big;
				}
				int w = Math.max(1, Math.round(l.box[2] * scale)), h = Math.max(1, Math.round(l.box[3] * scale));
				out.put(l, Images.resize(src, w, h, PAD));
			}
			return out;
		}, WORKER);
	}

	private static final int PAD = 2;

	/** A right-handed player (Minecraft's main hand option) gets the mouse under the character's right hand. */
	static boolean mouseLeft() {
		var o = Minecraft.getInstance().options;
		return o == null || o.mainHand().get() == net.minecraft.world.entity.HumanoidArm.RIGHT;
	}

	private CompletableFuture<Desk.Built> rebuildingDesk;

	/** Makes the desk again when the main hand option changed (textures are made again too). */
	private void checkDesk() {
		if (rebuildingDesk != null) {
			if (!rebuildingDesk.isDone()) return;
			try {
				pack.desk = rebuildingDesk.join();
				releaseTextures();
				making = null;
			} catch (Exception ignored) {
			}
			rebuildingDesk = null;
			return;
		}
		boolean want = mouseLeft();
		if (pack.desk != null && pack.desk.mouseLeft() != want && making == null) {
			CharacterPack p = pack;
			rebuildingDesk = CompletableFuture.supplyAsync(() -> Desk.build(p, want), WORKER);
		}
	}

	/** The character's layers and the desk's. */
	private static List<CharacterPack.Layer> all(CharacterPack p) {
		if (p.desk == null) return p.layers;
		List<CharacterPack.Layer> out = new ArrayList<>(p.layers);
		out.addAll(p.desk.layers());
		return out;
	}

	void render(GuiGraphicsExtractor g, Config cfg) {
		freeRetired();
		takeLoaded();
		long now = System.nanoTime();
		double dt = lastNanos == 0 ? 0 : (now - lastNanos) / 1e9;
		lastNanos = now;
		if (pack == null || !cfg.visible) return;
		if (cfg.keyboard) checkDesk();
		boolean cam = cfg.webcam;
		if (cam) Webcam.update(cfg.mirror);
		float seen = cam ? Webcam.seen : 0;
		float camRoll = seen * clamp(Webcam.roll * 1.3F, -22, 22);
		float camYaw = seen * clamp(Webcam.yaw, -0.6F, 0.6F), camPitch = seen * clamp(Webcam.pitch, -0.3F, 0.3F);
		float camX = seen * clamp(Webcam.x, -1, 1), camY = seen * clamp(Webcam.y, -1, 1);
		motion.step(dt, Talk.level(), swing, camRoll, 1 - 0.7F * seen);

		Minecraft mc = Minecraft.getInstance();
		float guiScale = (float) mc.getWindow().getGuiScale();
		Box b = box(cfg, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
		float s = b.s();
		prepareTextures(s * guiScale);
		if (textures.isEmpty()) return;
		float[] ext = extent(cfg);

		Matrix3x2fStack pose = g.pose();
		pose.pushMatrix();
		float ox = b.x() - ext[0] * s, oy = b.y() - ext[1] * s;
		pose.translate(ox, oy);
		pose.scale(s, s);
		// the webcam moves the figure a little with the face, leaning from the feet (the desk stays)
		camShift = camX * 18;
		camLean = camX * 1.5F;

		boolean typing = cfg.keyboard && pack.desk != null;
		int armsAfter = -1; // with the keyboard the arms come forward: drawn right after the last body layer
		if (typing) {
			for (int i = 0; i < pack.layers.size(); i++) {
				CharacterPack.Role r = pack.layers.get(i).role;
				if (r == CharacterPack.Role.BODY || r == CharacterPack.Role.CORD || r == CharacterPack.Role.ARM) armsAfter = i;
			}
		}
		float faceX = camYaw * 32, faceY = camPitch * 60;
		List<CharacterPack.Layer> layers = pack.layers;
		for (int i = 0; i < layers.size(); i++) {
			CharacterPack.Layer l = layers.get(i);
			if (!(typing && l.role == CharacterPack.Role.ARM)) drawLayer(g, pose, l, faceX, faceY, false);
			if (i == armsAfter) {
				if (pack.desk != null) for (CharacterPack.Layer d : pack.desk.layers()) drawLayer(g, pose, d, faceX, faceY, true);
				for (CharacterPack.Layer a : layers) if (a.role == CharacterPack.Role.ARM) drawLayer(g, pose, a, faceX, faceY, true);
			}
		}
		pose.popMatrix();
	}

	private float camShift, camLean;

	private void drawLayer(GuiGraphicsExtractor g, Matrix3x2fStack pose, CharacterPack.Layer l, float faceX, float faceY, boolean typing) {
		Tex t = textures.get(l);
		if (t == null) return;
		float alpha = l.opacity;
		pose.pushMatrix();
		if (l.role != CharacterPack.Role.DESK && l.role != CharacterPack.Role.KEY && (camShift != 0 || camLean != 0)) {
			pose.translate(camShift, 0);
			rotate(pose, new float[]{pack.extent[0] + pack.extent[2] / 2, pack.extent[1] + pack.extent[3]}, camLean);
		}
		switch (l.role) {
			case DESK -> {
				if (pack.desk.onMouse().contains(l)) pose.translate(Keys.mouseX, Keys.mouseY);
			}
			case KEY -> {
				Keys.Key k = pack.desk.keys().get(l);
				if (k == null || !Keys.down(k)) alpha = 0;
				if (pack.desk.onMouse().contains(l)) pose.translate(Keys.mouseX, Keys.mouseY);
			}
			case BODY -> breathe(pose);
			case ARM -> {
				breathe(pose);
				if (typing) {
					// the fingertips reach their target (a key, the mouse): turn the arm and stretch it just enough
					reach(pose, l, target(l));
				} else {
					rotate(pose, l.pivot, (l.side == 'L' ? -0.9F : 0.9F) * motion.breath);
				}
			}
			case CORD -> {
				breathe(pose);
				rotate(pose, l.pivot, motion.spring(springOf.getOrDefault(l, 0)) + motion.headAngle * 0.5F);
			}
			default -> {
				head(pose);
				// turning and nodding (webcam): the face moves over the head, front hair a little, back hair the other way
				String id = l.id;
				switch (l.role) {
					case EYE_OPEN, EYE_CLOSED, BROW, MOUTH_OPEN, MOUTH_CLOSED -> pose.translate(faceX, faceY);
					case HAIR -> {
						if (id.contains("back")) pose.translate(-faceX * 0.3F, -faceY * 0.2F);
						else if (id.contains("bang") || id.contains("front")) pose.translate(faceX * 0.55F, faceY * 0.45F);
						else pose.translate(faceX * 0.2F, faceY * 0.15F);
					}
					default -> {
						if (id.contains("nose")) pose.translate(faceX * 1.1F, faceY * 1.1F);
						else if (id.startsWith("face")) pose.translate(faceX * 0.12F, faceY * 0.1F);
					}
				}
				switch (l.role) {
					case HAIR -> rotate(pose, l.pivot, motion.spring(springOf.getOrDefault(l, 0)));
					case EYE_OPEN -> {
						if (motion.blink >= 0.55F) alpha = 0;
						else scaleY(pose, l.side == 'L' ? pack.eyeL : pack.eyeR, Math.max(0.15F, 1 - motion.blink * 1.5F));
					}
					case EYE_CLOSED -> {
						if (motion.blink < 0.55F) alpha = 0;
					}
					case BROW -> pose.translate(0, motion.blink * 1.5F);
					case MOUTH_OPEN -> {
						float o = motion.mouthOpen;
						alpha *= Math.min(1, o * 4);
						scaleY(pose, pack.mouth, 0.35F + 0.65F * o);
					}
					case MOUTH_CLOSED -> alpha *= 1 - Math.min(1, motion.mouthOpen * 4);
					default -> {
					}
				}
			}
		}
		if (alpha > 0.01F) {
			// one texture pixel per canvas unit / texScale; the box is the layer's place on the canvas
			float px = l.box[2] / (t.w - 2 * t.pad), py = l.box[3] / (t.h - 2 * t.pad);
			pose.translate(l.box[0] - t.pad * px, l.box[1] - t.pad * py);
			pose.scale(px, py);
			int a = Math.max(0, Math.min(255, Math.round(alpha * 255)));
			g.blit(RenderPipelines.GUI_TEXTURED, t.id, 0, 0, 0F, 0F, t.w, t.h, t.w, t.h, t.w, t.h, a << 24 | 0xFFFFFF);
		}
		pose.popMatrix();
	}

	private final float[] kbTip = new float[2], mouseTip = new float[2];
	private boolean tipsSet;
	private long tipNanos;

	/** True for the arm whose hand holds the mouse. */
	private boolean mouseHand(CharacterPack.Layer l) {
		return (l.side == 'L') != pack.desk.mouseLeft();
	}

	/**
	 * Where the fingertips of this arm go now (canvas units): the mouse hand holds the mouse (fingertips on the buttons,
	 * pressing down on a click); the keyboard hand rests on WASD and moves to the keys being held.
	 */
	private float[] target(CharacterPack.Layer l) {
		Desk.Built d = pack.desk;
		long now = System.nanoTime();
		float dt = tipNanos == 0 ? 0 : Math.min(0.1F, (now - tipNanos) / 1e9F);
		if (now != tipNanos && dt > 0.0005F || !tipsSet) {
			tipNanos = now;
			// keyboard hand: the middle of the held keys (W, A, S, D, space, shift, ctrl), else WASD's middle
			float x = 0, y = 0;
			int n = 0;
			for (Keys.Key k : Keys.Key.values()) {
				if (k == Keys.Key.ATTACK || k == Keys.Key.USE || !Keys.down(k)) continue;
				float[] q = d.at(k);
				if (q == null) continue;
				x += q[0];
				y += q[1];
				n++;
			}
			float[] want = n > 0 ? new float[]{x / n, y / n} : d.rest();
			float press = (float) Math.exp(-Keys.keyboardTap / 0.08) * 4; // a short push down on every press
			float mpress = (Keys.down(Keys.Key.ATTACK) || Keys.down(Keys.Key.USE) ? 2.5F : 0) + (float) Math.exp(-Keys.mouseTap / 0.06) * 2;
			if (!tipsSet) {
				kbTip[0] = want[0];
				kbTip[1] = want[1];
				tipsSet = true;
			}
			float k = 1 - (float) Math.exp(-dt * 28); // about 35 ms to get there
			kbTip[0] += (want[0] - kbTip[0]) * k;
			kbTip[1] += (want[1] + press - kbTip[1]) * k;
			mouseTip[0] = d.grip()[0] + Keys.mouseX;
			mouseTip[1] = d.grip()[1] + Keys.mouseY + mpress;
		}
		return mouseHand(l) ? mouseTip : kbTip;
	}

	/** Turns the arm about the shoulder and stretches it along its length so the fingertips land on t. */
	private static void reach(Matrix3x2fStack pose, CharacterPack.Layer l, float[] t) {
		float[] f = Desk.tip(l);
		float tx = t[0] - l.pivot[0], ty = t[1] - l.pivot[1];
		float len = (float) Math.hypot(tx, ty);
		// stretch along the arm (its y), within what still looks like an arm
		float k = (float) Math.sqrt(Math.max(1, len * len - f[0] * f[0])) / Math.max(1, f[1]);
		k = clamp(k, 0.55F, 1.12F);
		float fx = f[0], fy = f[1] * k;
		float angle = (float) (Math.atan2(ty, tx) - Math.atan2(fy, fx));
		pose.translate(l.pivot[0], l.pivot[1]);
		pose.rotate(angle);
		pose.scale(1, k);
		pose.translate(-l.pivot[0], -l.pivot[1]);
	}

	private static float clamp(float v, float lo, float hi) {
		return v < lo ? lo : Math.min(hi, v);
	}

	/** Chest rises with the breath: the body grows a little upward from the feet. */
	private void breathe(Matrix3x2fStack pose) {
		float bottom = pack.extent[1] + pack.extent[3];
		float k = 1 + 0.0035F * motion.breath;
		pose.translate(0, bottom);
		pose.scale(1, k);
		pose.translate(0, -bottom);
	}

	/** The head follows the shoulders up and down and sways around the neck. */
	private void head(Matrix3x2fStack pose) {
		pose.translate(0, motion.bodyLift);
		rotate(pose, pack.neckPivot, motion.headAngle);
	}

	private static void rotate(Matrix3x2fStack pose, float[] pivot, float degrees) {
		if (degrees == 0) return;
		pose.translate(pivot[0], pivot[1]);
		pose.rotate((float) Math.toRadians(degrees));
		pose.translate(-pivot[0], -pivot[1]);
	}

	private static void scaleY(Matrix3x2fStack pose, float[] centre, float k) {
		pose.translate(0, centre[1]);
		pose.scale(1, k);
		pose.translate(0, -centre[1]);
	}
}
