package kr.hoyeon.live2dhud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Settings, kept in config/live2dhud.json. */
final class Config {
	boolean visible = true;
	/** Folder name of the character shown. */
	String character = "";
	/** Height of the character as a share of the screen height (no upper limit; 1 = as tall as the screen). */
	float size = 0.42F;
	/** Left edge of the character as a share of the screen width (may be off screen). */
	float x = 0.005F;
	/** Bottom edge (the feet) as a share of the screen height; 1 = the bottom of the screen. */
	float y = 1F;
	/** Open the mouth with the microphone. */
	boolean mic = true;
	/** 0.5 (needs a loud voice) .. 2 (reacts to whispers). */
	float micSensitivity = 1F;
	/** A keyboard and mouse in front of the character: the hands press what the player presses. */
	boolean keyboard = true;
	/** Head follows the player's face in the webcam. */
	boolean webcam = false;
	int camera = 0;
	/** Webcam like a mirror (tilt right -> the character tilts to the screen's right). */
	boolean mirror = true;
	/** Draw with the LangCore Live2D Studio engine (in a headless Chrome / Edge); off = the built-in renderer. */
	boolean langcore = true;
	/** stand, desk (at the keyboard), wave, cheer, think, hips (LangCore). */
	String pose = "desk";
	/** The character's expression (LangCore; ids come from the character). */
	String expression = "default";
	/** Worn accessories (keys: built-in names, or "user:file.png" from live2d/accessories/). */
	java.util.List<String> accessories = new java.util.ArrayList<>();
	/** Path to chrome / msedge when it is not in the usual place. */
	String browser = "";
	/** Frames per second from the LangCore renderer. */
	int fps = 24;
	/** Widest frame from the LangCore renderer (pixels): sharper when bigger, slower too. */
	int maxWidth = 900;
	/** Settings format; older files get the lighter renderer defaults once (fps 30 -> 24, maxWidth 1100 -> 900). */
	int version = 2;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("live2dhud.json");
	}

	static Config load() {
		try {
			if (Files.isRegularFile(file())) {
				String text = Files.readString(file(), StandardCharsets.UTF_8);
				Config c = GSON.fromJson(text, Config.class);
				if (c != null) {
					if (!text.contains("\"version\"")) {
						if (c.fps == 30) c.fps = 24;
						if (c.maxWidth == 1100) c.maxWidth = 900;
						c.version = 2;
					}
					return c.clean();
				}
			}
		} catch (Exception e) {
			Live2DHud.LOG.warn("Live2D HUD: could not read {}: {}", file(), e.toString());
		}
		return new Config();
	}

	Config clean() {
		if (character == null) character = "";
		if (!Float.isFinite(size)) size = 0.42F;
		size = Math.max(0.02F, Math.min(50F, size)); // 50 screens tall is "no limit" in practice and keeps the maths sane
		if (!Float.isFinite(x)) x = 0.005F;
		if (!Float.isFinite(y)) y = 1F;
		x = Math.max(-50F, Math.min(50F, x));
		y = Math.max(-50F, Math.min(50F, y));
		camera = Math.max(0, Math.min(9, camera));
		if (pose == null || pose.isBlank()) pose = keyboard ? "desk" : "stand";
		if (expression == null || expression.isBlank()) expression = "default";
		if (accessories == null) accessories = new java.util.ArrayList<>();
		accessories.removeIf(java.util.Objects::isNull);
		while (accessories.size() > 6) accessories.remove(accessories.size() - 1);
		if (browser == null) browser = "";
		fps = Math.max(5, Math.min(60, fps));
		maxWidth = Math.max(200, Math.min(2048, maxWidth));
		keyboard = pose.equals("desk");
		micSensitivity = Math.max(0.25F, Math.min(4F, micSensitivity));
		return this;
	}

	void save() {
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (Exception e) {
			Live2DHud.LOG.warn("Live2D HUD: could not save {}: {}", file(), e.toString());
		}
	}
}
