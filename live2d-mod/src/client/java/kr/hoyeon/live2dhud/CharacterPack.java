package kr.hoyeon.live2dhud;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A character exported by the Live2D studio (a folder with pack.json, rig.json and parts/*.png), read into layers for
 * the HUD. Parts the studio clips to another part (iris to sclera, tongue and teeth to the mouth, neck shadow to the
 * body) are baked into that part here, so the HUD only draws plain quads.
 */
final class CharacterPack {
	/** What a layer does in the animation. */
	enum Role {
		BODY, ARM, CORD, HEAD, HAIR,
		EYE_OPEN, EYE_CLOSED, BROW,
		MOUTH_OPEN, MOUTH_CLOSED, HIDDEN,
		DESK, KEY // the desk with keyboard and mouse, and its lit keys (made by Desk, not in the pack)
	}

	static final class Layer {
		final String id;
		final Role role;
		final char side; // 'L', 'R' or 0
		final int z;
		final float[] box; // canvas x, y, w, h
		final float[] pivot;
		final float physics;
		final float opacity;
		Images.Img image; // the part at the pack's own resolution (clipped parts baked in)
		final String file; // parts/<name>.png
		final List<Clip> clips = new ArrayList<>(); // parts baked into this one, in drawing order
		/** Image pixels per canvas unit. */
		final float srcScale;

		Layer(String id, Role role, char side, int z, float[] box, float[] pivot, float physics, float opacity, Images.Img image, String file) {
			this.id = id;
			this.role = role;
			this.side = side;
			this.z = z;
			this.box = box;
			this.pivot = pivot;
			this.physics = physics;
			this.opacity = opacity;
			this.image = image;
			this.file = file;
			this.srcScale = image.w() / Math.max(1F, box[2]);
		}
	}

	record Clip(String file, float[] box) {
	}

	/**
	 * The part from the AI-upscaled set (parts@2x/, made with Real-ESRGAN animevideov3 at twice the pack's resolution),
	 * with its clipped parts baked in the same way; null when the pack has no such set. Used when the character is
	 * drawn larger than the normal images allow.
	 */
	Images.Img hd(Layer l) {
		if (l.file == null) return null;
		Path f = folder.resolve(l.file.replace("parts/", "parts@2x/"));
		if (!Files.isRegularFile(f)) return null;
		try {
			Images.Img base = Images.read(f);
			for (Clip c : l.clips) {
				Path hc = folder.resolve(c.file.replace("parts/", "parts@2x/"));
				Path pc = Files.isRegularFile(hc) ? hc : folder.resolve(c.file);
				if (Files.isRegularFile(pc)) Images.drawClipped(base, l.box, Images.read(pc), c.box);
			}
			return base;
		} catch (IOException e) {
			return null;
		}
	}

	/** True when the pack has the AI-upscaled set. */
	boolean hasHd() {
		return Files.isDirectory(folder.resolve("parts@2x"));
	}

	final Path folder;
	final String name;
	final float canvasW, canvasH;
	final float[] headPivot, neckPivot, eyeL, eyeR, mouth;
	final List<Layer> layers = new ArrayList<>();
	/** The desk, keyboard and mouse for this character (made right after loading). */
	Desk.Built desk;
	/** The pack's own drawn desk scene (desk/), used instead of the made one when there. */
	DeskPicture picture;
	/** The drawn pose (poses/<id>/) shown now, or null (stand, desk, or the pack has none for the pose). */
	PosePicture posePicture;
	/** The part of the canvas the character covers (x, y, w, h). */
	final float[] extent;

	private CharacterPack(Path folder, String name, JsonObject rig) {
		this.folder = folder;
		this.name = name;
		canvasW = rig.get("canvasWidth").getAsFloat();
		canvasH = rig.get("canvasHeight").getAsFloat();
		headPivot = vec(rig, "headPivot", canvasW / 2, canvasH / 3);
		neckPivot = vec(rig, "neckPivot", headPivot[0], headPivot[1]);
		eyeL = vec(rig, "eyeLCenter", headPivot[0] + 30, headPivot[1] - 60);
		eyeR = vec(rig, "eyeRCenter", headPivot[0] - 30, headPivot[1] - 60);
		mouth = vec(rig, "mouthCenter", headPivot[0], headPivot[1] - 20);
		extent = new float[4];
	}

	private static float[] vec(JsonObject o, String key, float dx, float dy) {
		JsonElement e = o.get(key);
		if (e == null || !e.isJsonArray()) return new float[]{dx, dy};
		JsonArray a = e.getAsJsonArray();
		return new float[]{a.get(0).getAsFloat(), a.get(1).getAsFloat()};
	}

	/** Reads a character folder (the one that holds rig.json, or a folder with a character-pack folder inside). */
	static CharacterPack load(Path dir) throws IOException {
		if (!Files.isRegularFile(dir.resolve("rig.json")) && Files.isRegularFile(dir.resolve("character-pack/rig.json")))
			dir = dir.resolve("character-pack");
		JsonObject rig = JsonParser.parseString(Files.readString(dir.resolve("rig.json"), StandardCharsets.UTF_8)).getAsJsonObject();
		String name = dir.getFileName().toString().equals("character-pack") ? dir.getParent().getFileName().toString() : dir.getFileName().toString();
		Path packFile = dir.resolve("pack.json");
		if (Files.isRegularFile(packFile)) {
			JsonObject pack = JsonParser.parseString(Files.readString(packFile, StandardCharsets.UTF_8)).getAsJsonObject();
			name = displayName(pack, name);
		} else if (rig.has("modelName")) {
			name = rig.get("modelName").getAsString();
		}
		CharacterPack c = new CharacterPack(dir, name, rig);
		c.readParts(rig.getAsJsonArray("parts"));
		return c;
	}

	private static String displayName(JsonObject pack, String fallback) {
		JsonObject i18n = pack.has("i18n") ? pack.getAsJsonObject("i18n") : null;
		if (i18n != null) {
			String lang = Locale.getDefault().getLanguage();
			for (String k : new String[]{lang, "ko", "en"}) {
				if (i18n.has(k) && i18n.getAsJsonObject(k).has("name")) return i18n.getAsJsonObject(k).get("name").getAsString();
			}
		}
		return pack.has("name") ? pack.get("name").getAsString() : fallback;
	}

	private record Part(String id, String group, int z, float[] box, float[] pivot, String clipBy, float physics, float opacity,
		boolean visible, String file) {
	}

	private void readParts(JsonArray arr) throws IOException {
		List<Part> parts = new ArrayList<>();
		for (JsonElement e : arr) {
			JsonObject p = e.getAsJsonObject();
			String id = p.get("id").getAsString();
			JsonObject b = p.getAsJsonObject("bounds");
			float[] box = {b.get("x").getAsFloat(), b.get("y").getAsFloat(), b.get("w").getAsFloat(), b.get("h").getAsFloat()};
			float[] pivot = p.has("pivot") ? vec(p, "pivot", 0, 0) : new float[]{box[0] + box[2] / 2, box[1] + box[3] / 2};
			String src = p.has("src") ? p.get("src").getAsString() : "parts/" + id + ".png";
			String file = "parts/" + src.substring(src.lastIndexOf('/') + 1);
			parts.add(new Part(id, p.has("group") ? p.get("group").getAsString() : "", p.has("zIndex") ? p.get("zIndex").getAsInt() : parts.size(),
				box, pivot, p.has("clipBy") ? p.get("clipBy").getAsString() : null, p.has("physicsScale") ? p.get("physicsScale").getAsFloat() : 0F,
				p.has("opacity") ? p.get("opacity").getAsFloat() : 1F, !p.has("visible") || p.get("visible").getAsBoolean(), file));
		}
		parts.sort(Comparator.comparingInt(Part::z));
		Map<String, Images.Img> images = new HashMap<>();
		Map<String, Part> byId = new HashMap<>();
		for (Part p : parts) {
			byId.put(p.id, p);
			Path f = folder.resolve(p.file);
			if (Files.isRegularFile(f)) images.put(p.id, Images.read(f));
		}
		// bake the clipped parts into what they are clipped by, in drawing order
		for (Part p : parts) {
			if (p.clipBy == null || !images.containsKey(p.id) || !images.containsKey(p.clipBy) || !byId.containsKey(p.clipBy)) continue;
			Images.drawClipped(images.get(p.clipBy), byId.get(p.clipBy).box, images.get(p.id), p.box);
		}
		float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
		for (Part p : parts) {
			if (p.clipBy != null && byId.containsKey(p.clipBy) && images.containsKey(p.clipBy)) continue; // baked
			Images.Img im = images.get(p.id);
			if (im == null) continue;
			Role role = roleOf(p.id, p.group, p.visible);
			char side = p.id.contains("_L") || p.id.endsWith("L") ? 'L' : p.id.contains("_R") || p.id.endsWith("R") ? 'R' : 0;
			Layer layer = new Layer(p.id, role, side, p.z, p.box, p.pivot, p.physics, p.opacity, im, p.file);
			for (Part q : parts) {
				if (p.id.equals(q.clipBy) && images.containsKey(q.id)) layer.clips.add(new Clip(q.file, q.box));
			}
			layers.add(layer);
			if (role == Role.HIDDEN) continue;
			x0 = Math.min(x0, p.box[0]);
			y0 = Math.min(y0, p.box[1]);
			x1 = Math.max(x1, p.box[0] + p.box[2]);
			y1 = Math.max(y1, p.box[1] + p.box[3]);
		}
		if (layers.isEmpty()) throw new IOException("no part images in " + folder);
		extent[0] = x0;
		extent[1] = y0;
		extent[2] = x1 - x0;
		extent[3] = y1 - y0;
	}

	private static Role roleOf(String id, String group, boolean visible) {
		if (!visible || id.startsWith("mouth_pout")) return Role.HIDDEN;
		if (id.startsWith("eye_")) {
			if (id.contains("closed")) return Role.EYE_CLOSED;
			return Role.EYE_OPEN; // sclera (with the iris baked in), lashes, crease
		}
		if (id.startsWith("brow")) return Role.BROW;
		if (id.startsWith("mouth_")) {
			if (id.contains("closed")) return Role.MOUTH_CLOSED;
			return Role.MOUTH_OPEN; // cavity (tongue and teeth baked in), open lips
		}
		if (id.startsWith("arm")) return Role.ARM;
		if (id.startsWith("cord")) return Role.CORD;
		return switch (group) {
			case "hair" -> Role.HAIR;
			case "body" -> Role.BODY;
			default -> Role.HEAD; // head, face and anything unknown move with the head
		};
	}
}
