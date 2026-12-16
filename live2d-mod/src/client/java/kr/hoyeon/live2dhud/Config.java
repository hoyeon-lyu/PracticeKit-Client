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
	/** Height of the character as a share of the screen height. */
	float size = 0.42F;
	/** Open the mouth with the microphone. */
	boolean mic = true;
	/** 0.5 (needs a loud voice) .. 2 (reacts to whispers). */
	float micSensitivity = 1F;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("live2dhud.json");
	}

	static Config load() {
		try {
			if (Files.isRegularFile(file())) {
				Config c = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), Config.class);
				if (c != null) return c.clean();
			}
		} catch (Exception e) {
			Live2DHud.LOG.warn("Live2D HUD: could not read {}: {}", file(), e.toString());
		}
		return new Config();
	}

	private Config clean() {
		if (character == null) character = "";
		size = Math.max(0.1F, Math.min(1F, size));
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
