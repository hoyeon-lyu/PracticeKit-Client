package io.github.hoyeonlyu.pluginsp;

import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.storage.LevelSummary;
import net.minecraft.world.level.storage.WorldData;

/** The bits of a singleplayer world the server needs, from either the world list or a running integrated server. */
public record WorldRef(String levelId, String levelName, boolean hardcore, boolean cheats, String difficulty, String gameMode) {
	public static WorldRef of(LevelSummary s) {
		return new WorldRef(s.getLevelId(), s.getLevelName(), s.isHardcore(), s.hasCommands(),
			s.getSettings().difficultySettings().difficulty().getSerializedName(), s.getSettings().gameType().getName());
	}

	public static WorldRef of(String levelId, WorldData d) {
		return new WorldRef(levelId, d.getLevelName(), d.isHardcore(), d.isAllowCommands(), d.getDifficulty().getSerializedName(), d.getGameType().getName());
	}

	public Path dir() {
		return Minecraft.getInstance().getLevelSource().getLevelPath(levelId);
	}

	/** &lt;world&gt;/pluginsp — everything this mod stores for the world. */
	public Path dataDir() {
		return dir().resolve("pluginsp");
	}

	public Path settingsFile() {
		return dataDir().resolve("settings.json");
	}

	/** Saved copy of this world's server files (server.properties, *.yml, config/, whitelist.json …). */
	public Path serverFilesDir() {
		return dataDir().resolve("server");
	}

	public Path worldPluginsDir() {
		return dataDir().resolve("plugins");
	}

	public Path modsDir() {
		return dataDir().resolve("mods");
	}

	public Path datapacksDir() {
		return dir().resolve("datapacks");
	}

	/** zip files or unzipped pack folders the server can hand out as its resource pack */
	public Path resourcePacksDir() {
		return dataDir().resolve("resourcepacks");
	}

	public Path disabledDatapacksDir() {
		return dataDir().resolve("datapacks-disabled");
	}

	public Path pluginsDir(WorldServerSettings s) {
		return s.pluginSource == WorldServerSettings.PluginSource.WORLD ? worldPluginsDir() : PluginSp.globalPluginsDir();
	}

	public WorldServerSettings loadSettings() {
		return WorldServerSettings.load(this);
	}

	/** True when this world is currently hosted by a running server of this mod. */
	public boolean isRunning() {
		ServerSession s = ServerSession.current();
		return s != null && ServerSession.busy() && s.world.levelId().equals(levelId);
	}

	/**
	 * Where server files should be read/edited right now: the live working directory while the server runs
	 * (they are copied back when it stops), otherwise the world's saved copy.
	 */
	public Path editableServerFilesDir() {
		if (isRunning()) return ServerSession.current().workDir();
		return serverFilesDir();
	}
}
