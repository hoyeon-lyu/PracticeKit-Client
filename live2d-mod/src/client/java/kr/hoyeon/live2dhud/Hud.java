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

/** The character in the bottom-left corner: picks the pack, makes its textures for the current size, draws it. */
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
	String lastError;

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
				return CharacterPack.load(dir);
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

	/** Makes textures for the wanted scale when it changed noticeably; uploads finished ones. */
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
		if (making != null || pack == null) return;
		if (texScale > 0 && Math.abs(wantScale / texScale - 1) < 0.04F) return;
		CharacterPack p = pack;
		makingScale = wantScale;
		making = CompletableFuture.supplyAsync(() -> {
			Map<CharacterPack.Layer, Images.Img> out = new HashMap<>();
			for (CharacterPack.Layer l : p.layers) {
				if (l.role == CharacterPack.Role.HIDDEN) continue;
				int w = Math.max(1, Math.round(l.box[2] * wantScale)), h = Math.max(1, Math.round(l.box[3] * wantScale));
				out.put(l, Images.resize(l.image, w, h, PAD));
			}
			return out;
		}, WORKER);
	}

	private static final int PAD = 2;

	void render(GuiGraphicsExtractor g, Config cfg) {
		freeRetired();
		takeLoaded();
		long now = System.nanoTime();
		double dt = lastNanos == 0 ? 0 : (now - lastNanos) / 1e9;
		lastNanos = now;
		if (pack == null || !cfg.visible) return;
		motion.step(dt, Talk.level(), swing);

		Minecraft mc = Minecraft.getInstance();
		float guiScale = (float) mc.getWindow().getGuiScale();
		float screenH = mc.getWindow().getGuiScaledHeight();
		float[] ext = pack.extent;
		float heightGui = cfg.size * screenH;
		float s = heightGui / ext[3]; // GUI pixels per canvas unit
		prepareTextures(s * guiScale);
		if (textures.isEmpty()) return;

		Matrix3x2fStack pose = g.pose();
		pose.pushMatrix();
		pose.translate(2 - ext[0] * s, screenH - heightGui - ext[1] * s);
		pose.scale(s, s);
		List<CharacterPack.Layer> layers = pack.layers;
		for (CharacterPack.Layer l : layers) {
			Tex t = textures.get(l);
			if (t == null) continue;
			float alpha = l.opacity;
			pose.pushMatrix();
			switch (l.role) {
				case BODY -> breathe(pose);
				case ARM -> {
					breathe(pose);
					rotate(pose, l.pivot, (l.side == 'L' ? -0.9F : 0.9F) * motion.breath);
				}
				case CORD -> {
					breathe(pose);
					rotate(pose, l.pivot, motion.spring(springOf.getOrDefault(l, 0)) + motion.headAngle * 0.5F);
				}
				default -> {
					head(pose);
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
		pose.popMatrix();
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
