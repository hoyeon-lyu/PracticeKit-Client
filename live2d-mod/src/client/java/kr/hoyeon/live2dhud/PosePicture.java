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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A drawn pose (wave, cheer, think, hands on hips...) from the pack's poses/&lt;id&gt;/ - the same pictures the LangCore
 * page uses: the upper body with both arms drawn in that pose, placed on the rig by matching the eyes. The rig keeps
 * its head, hair and legs; its own arms (and the parts listed in hideRig, such as the hoodie cords) are left out.
 * Pieces marked {@code body} are drawn right after the rig's body and move with it; {@code front} pieces go on top.
 */
final class PosePicture {
	final String id;
	final List<CharacterPack.Layer> body = new ArrayList<>(), front = new ArrayList<>();
	final Set<String> hideRig = new HashSet<>();
	final Set<Character> keepArms = new HashSet<>();

	private PosePicture(String id) {
		this.id = id;
	}

	List<CharacterPack.Layer> layers() {
		List<CharacterPack.Layer> out = new ArrayList<>(body);
		out.addAll(front);
		return out;
	}

	/** Shows this rig layer with the pose? */
	boolean keeps(CharacterPack.Layer l) {
		if (l.role == CharacterPack.Role.ARM) return keepArms.contains(l.side);
		return !hideRig.contains(l.id);
	}

	/** The pack's drawing of the pose, or null when it has none. */
	static PosePicture load(CharacterPack p, String pose) throws IOException {
		if (pose == null || !pose.matches("[a-z0-9_-]+")) return null;
		Path dir = p.folder.resolve("poses").resolve(pose);
		Path metaFile = dir.resolve("meta.json");
		if (!Files.isRegularFile(metaFile)) return null;
		JsonObject meta = JsonParser.parseString(Files.readString(metaFile, StandardCharsets.UTF_8)).getAsJsonObject();
		JsonArray eyes = meta.getAsJsonArray("eyes");
		float ax = eyes.get(0).getAsJsonArray().get(0).getAsFloat(), ay = eyes.get(0).getAsJsonArray().get(1).getAsFloat();
		float bx = eyes.get(1).getAsJsonArray().get(0).getAsFloat(), by = eyes.get(1).getAsJsonArray().get(1).getAsFloat();
		float gex = (ax + bx) / 2, gey = (ay + by) / 2, gd = (float) Math.hypot(bx - ax, by - ay);
		float rex = (p.eyeL[0] + p.eyeR[0]) / 2, rey = (p.eyeL[1] + p.eyeR[1]) / 2;
		float s = (float) Math.hypot(p.eyeL[0] - p.eyeR[0], p.eyeL[1] - p.eyeR[1]) / gd;
		PosePicture out = new PosePicture(pose);
		if (meta.has("hideRig")) for (JsonElement e : meta.getAsJsonArray("hideRig")) out.hideRig.add(e.getAsString());
		if (meta.has("keepRigArms")) for (JsonElement e : meta.getAsJsonArray("keepRigArms")) out.keepArms.add(e.getAsString().charAt(0));
		for (JsonElement e : meta.getAsJsonArray("pieces")) {
			JsonObject pc = e.getAsJsonObject();
			String name = pc.get("name").getAsString();
			if (!name.matches("[A-Za-z0-9_-]+")) continue;
			Path png = dir.resolve(name + ".png");
			if (!Files.isRegularFile(png)) continue;
			JsonArray bb = pc.getAsJsonArray("bbox");
			float x0 = rex + (bb.get(0).getAsFloat() - gex) * s, y0 = rey + (bb.get(1).getAsFloat() - gey) * s;
			float x1 = rex + (bb.get(2).getAsFloat() - gex) * s, y1 = rey + (bb.get(3).getAsFloat() - gey) * s;
			float[] box = {x0, y0, x1 - x0, y1 - y0};
			String z = pc.has("z") ? pc.get("z").getAsString() : "front";
			String side = pc.has("side") ? pc.get("side").getAsString() : "";
			// drawn as body layers: they breathe and lean with the rig's body
			CharacterPack.Layer l = new CharacterPack.Layer("pose_" + pose + "_" + name, CharacterPack.Role.BODY,
				side.isEmpty() ? (char) 0 : side.charAt(0), 0, box, new float[]{box[0] + box[2] / 2, box[1]}, 0, 1, Images.read(png), null);
			(z.equals("front") ? out.front : out.body).add(l);
		}
		return out.body.isEmpty() && out.front.isEmpty() ? null : out;
	}
}
