package kr.hoyeon.live2dhud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The pack's hand-drawn desk scene (character-pack/desk/, see tools/live2d/desk/seg.py) for the built-in renderer: a
 * picture of the character seated at the desk, cut into layers, placed on the rig by matching its eyes to the rig's.
 * The rig keeps the body and head; the arms, desk, keyboard, mouse and chair come from the picture. Mirrored when the
 * main hand is the left one (the picture has the mouse on the viewer's left).
 */
final class DeskPicture {
	final CharacterPack.Layer chair, desk, mouse, upR, upL, loR, loL;
	/** Newer packs: the drawn body with both upper arms in one picture (drawn instead of upR / upL), or null. */
	CharacterPack.Layer torso;
	/** One light per game key, placed on the key its finger presses. */
	final Map<Keys.Key, CharacterPack.Layer> glows = new EnumMap<>(Keys.Key.class);
	/** Everything worth showing (canvas units): the rig from the top of its head, down to the desk's front edge. */
	final float[] extent;
	final boolean mouseLeft;
	/** The keyboard hand's lower layer (the one that presses). */
	final CharacterPack.Layer kbArm, mouseArm;

	private DeskPicture(CharacterPack.Layer[] l, float[] extent, boolean mouseLeft) {
		chair = l[0];
		desk = l[1];
		mouse = l[2];
		upR = l[3];
		upL = l[4];
		loR = l[5];
		loL = l[6];
		this.extent = extent;
		this.mouseLeft = mouseLeft;
		kbArm = mouseLeft ? loL : loR;
		mouseArm = mouseLeft ? loR : loL;
	}

	List<CharacterPack.Layer> layers() {
		List<CharacterPack.Layer> out = new ArrayList<>(List.of(chair, desk, mouse, upR, upL, loR, loL));
		if (torso != null) out.add(torso);
		out.addAll(glows.values());
		return out;
	}

	/** Finger and (rows, key widths) from its resting tip, as in the LangCore page. */
	private static final Map<Keys.Key, Object[]> KEY_FINGER = Map.of(
		Keys.Key.FORWARD, new Object[]{"middle", 1F, 0F},
		Keys.Key.LEFT, new Object[]{"ring", 0F, 0F},
		Keys.Key.BACK, new Object[]{"middle", 0F, 0F},
		Keys.Key.RIGHT, new Object[]{"index", 0F, 0F},
		Keys.Key.JUMP, new Object[]{"thumb", 0F, 0F},
		Keys.Key.SNEAK, new Object[]{"pinky", -1F, 0.4F},
		Keys.Key.SPRINT, new Object[]{"pinky", -2F, 0.6F});

	/** The pack's desk picture, or null when it has none. {@code mouseLeft}: the mouse is drawn on the viewer's left. */
	static DeskPicture load(CharacterPack p, boolean mouseLeft) throws IOException {
		Path dir = p.folder.resolve("desk");
		Path metaFile = dir.resolve("meta.json");
		if (!Files.isRegularFile(metaFile)) return null;
		JsonObject meta = JsonParser.parseString(Files.readString(metaFile, StandardCharsets.UTF_8)).getAsJsonObject();
		boolean mirror = !mouseLeft;
		float pw = meta.getAsJsonArray("size").get(0).getAsFloat();
		JsonArray eyes = meta.getAsJsonArray("eyes");
		float gex = (eyes.get(0).getAsJsonArray().get(0).getAsFloat() + eyes.get(1).getAsJsonArray().get(0).getAsFloat()) / 2;
		float gey = (eyes.get(0).getAsJsonArray().get(1).getAsFloat() + eyes.get(1).getAsJsonArray().get(1).getAsFloat()) / 2;
		float gd = (float) Math.hypot(eyes.get(1).getAsJsonArray().get(0).getAsFloat() - eyes.get(0).getAsJsonArray().get(0).getAsFloat(),
			eyes.get(1).getAsJsonArray().get(1).getAsFloat() - eyes.get(0).getAsJsonArray().get(1).getAsFloat());
		float rex = (p.eyeL[0] + p.eyeR[0]) / 2, rey = (p.eyeL[1] + p.eyeR[1]) / 2;
		float s = (float) Math.hypot(p.eyeL[0] - p.eyeR[0], p.eyeL[1] - p.eyeR[1]) / gd;
		float gx = mirror ? pw - gex : gex;
		// picture px -> canvas units
		java.util.function.BiFunction<Float, Float, float[]> map = (x, y) -> new float[]{rex + ((mirror ? pw - x : x) - gx) * s, rey + (y - gey) * s};

		String[] names = {"chair", "desk", "mouse", "arm_R_up", "arm_L_up", "arm_R_lo", "arm_L_lo"};
		CharacterPack.Layer[] out = new CharacterPack.Layer[names.length];
		for (int i = 0; i < names.length; i++) {
			String n = names[i];
			// mirrored, the picture's R arm is drawn on the rig's L side
			String file = n;
			if (mirror && n.startsWith("arm_")) file = n.replace("arm_R", "arm_X").replace("arm_L", "arm_R").replace("arm_X", "arm_L");
			JsonArray bb = meta.getAsJsonObject(file).getAsJsonArray("bbox");
			float[] a = map.apply(bb.get(0).getAsFloat(), bb.get(1).getAsFloat());
			float[] b = map.apply(bb.get(2).getAsFloat(), bb.get(3).getAsFloat());
			float[] box = {Math.min(a[0], b[0]), a[1], Math.abs(b[0] - a[0]), b[1] - a[1]};
			Images.Img im = Images.read(dir.resolve(file + ".png"));
			if (mirror) im = flip(im);
			out[i] = new CharacterPack.Layer("desk_" + n, CharacterPack.Role.DESK, n.contains("_R") ? 'R' : n.contains("_L") ? 'L' : (char) 0,
				0, box, new float[]{box[0] + box[2] / 2, box[1]}, 0, 1, im, null);
		}
		// from the top of the character (parts that cover the whole canvas aside) down to the desk's front edge,
		// as wide as the desk scene
		float top = Float.MAX_VALUE;
		for (CharacterPack.Layer l : p.layers) {
			if (l.role == CharacterPack.Role.HIDDEN || l.box[3] > p.canvasH * 0.9F) continue;
			top = Math.min(top, l.box[1]);
		}
		for (CharacterPack.Layer l : out) if (!l.id.equals("desk_desk")) top = Math.min(top, l.box[1]);
		top -= p.canvasH * 0.01F;
		float bottom = map.apply(0F, meta.get("deskBottom").getAsFloat())[1];
		float x0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE;
		for (CharacterPack.Layer l : out) {
			x0 = Math.min(x0, l.box[0]);
			x1 = Math.max(x1, l.box[0] + l.box[2]);
		}
		DeskPicture d = new DeskPicture(out, new float[]{x0, top, x1 - x0, bottom - top}, mouseLeft);
		if (meta.has("torso") && meta.get("torso").isJsonObject() && Files.isRegularFile(dir.resolve("torso.png"))) {
			JsonArray bb = meta.getAsJsonObject("torso").getAsJsonArray("bbox");
			float[] a = map.apply(bb.get(0).getAsFloat(), bb.get(1).getAsFloat());
			float[] b = map.apply(bb.get(2).getAsFloat(), bb.get(3).getAsFloat());
			float[] box = {Math.min(a[0], b[0]), a[1], Math.abs(b[0] - a[0]), b[1] - a[1]};
			Images.Img im = Images.read(dir.resolve("torso.png"));
			if (mirror) im = flip(im);
			d.torso = new CharacterPack.Layer("desk_torso", CharacterPack.Role.DESK, (char) 0, 0, box,
				new float[]{box[0] + box[2] / 2, box[1]}, 0, 1, im, null);
		}

		// key lights
		JsonObject fingers = meta.getAsJsonObject("fingers").getAsJsonObject("L");
		float rowPitch = meta.get("rowPitch").getAsFloat(), keyW = meta.get("keyW").getAsFloat();
		float r = 15 * s;
		Images.Img glow = glow(Math.round(r * 4));
		for (var e : KEY_FINGER.entrySet()) {
			Object[] kf = e.getValue();
			if (!fingers.has((String) kf[0])) continue;
			JsonArray tip = fingers.getAsJsonArray((String) kf[0]);
			float[] at = map.apply(tip.get(0).getAsFloat() + (Float) kf[2] * keyW, tip.get(1).getAsFloat() + (Float) kf[1] * rowPitch + rowPitch * 0.3F);
			float[] box = {at[0] - 2 * r, at[1] - 2 * r, 4 * r, 4 * r};
			d.glows.put(e.getKey(), new CharacterPack.Layer("desk_key_" + e.getKey().name().toLowerCase(), CharacterPack.Role.KEY, (char) 0, 0, box,
				new float[]{at[0], at[1]}, 0, 0.85F, glow, null));
		}
		return d;
	}

	private static Images.Img flip(Images.Img im) {
		int[] px = new int[im.px().length];
		for (int y = 0; y < im.h(); y++) {
			for (int x = 0; x < im.w(); x++) px[y * im.w() + x] = im.px()[y * im.w() + (im.w() - 1 - x)];
		}
		return new Images.Img(im.w(), im.h(), px);
	}

	private static Images.Img glow(int size) {
		size = Math.max(8, size);
		int[] px = new int[size * size];
		float c = size / 2F;
		for (int y = 0; y < size; y++) {
			for (int x = 0; x < size; x++) {
				float d = (float) Math.hypot(x + 0.5F - c, y + 0.5F - c) / c;
				if (d >= 1) continue;
				float a = d < 0.4F ? 1 - d * 0.9F : (1 - d) / 0.6F * 0.64F;
				int ai = Math.round(Math.max(0, Math.min(1, a)) * 240);
				px[y * size + x] = ai << 24 | 0x5AC8FF;
			}
		}
		return new Images.Img(size, size, px);
	}
}
