package io.github.hoyeonlyu.pluginsp;

import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Shared paths and constants. */
public final class PluginSp {
	public static final String MOD_ID = "pluginsp";
	public static final Logger LOGGER = LoggerFactory.getLogger("PluginSP");

	private PluginSp() {}

	/** .minecraft/pluginsp */
	public static Path root() {
		return FabricLoader.getInstance().getGameDir().resolve("pluginsp");
	}

	/** Shared Paper working directory: server.properties, bukkit.yml, config/, libraries/, logs/ ... */
	public static Path serverDir() {
		return root().resolve("server");
	}

	/** Default plugin folder used by every world that has no plugins/ folder of its own. */
	public static Path globalPluginsDir() {
		return root().resolve("plugins");
	}

	public static Path configFile() {
		return FabricLoader.getInstance().getConfigDir().resolve("pluginsp.json");
	}

	/** Minecraft version string, e.g. "26.3". */
	public static String minecraftVersion() {
		return FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString();
	}

	public static String userAgent() {
		String v = FabricLoader.getInstance().getModContainer(MOD_ID).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
		return "PluginSP/" + v + " (https://github.com/hoyeon-lyu)";
	}
}
