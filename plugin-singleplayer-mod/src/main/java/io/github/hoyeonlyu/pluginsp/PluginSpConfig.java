package io.github.hoyeonlyu.pluginsp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** config/pluginsp.json */
public final class PluginSpConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** "auto" = online when logged in with a real account, "true" or "false" to force. */
	public String onlineMode = "auto";
	/** Check PaperMC for a newer build on every launch (falls back to the cached jar if offline). */
	public boolean autoUpdatePaper = true;
	/** Seconds to wait for the server to save and stop before it is killed. */
	public int stopTimeoutSeconds = 60;
	/** Your own relay (relay.js on e.g. Weirdhost): "host:port", empty = not set up */
	public String relayAddress = "";
	/** secret shared with relay.js (generated once) */
	public String relayToken = "";

	/** Extra JVM arguments for the server process. */
	public List<String> extraJvmArgs = new ArrayList<>();

	public void save() {
		try {
			Files.createDirectories(PluginSp.configFile().getParent());
			Files.writeString(PluginSp.configFile(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not write config", e);
		}
	}

	/** true when the user has set up their own relay */
	public boolean hasRelay() {
		return relayAddress != null && relayAddress.matches("[A-Za-z0-9.-]+:\\d{1,5}");
	}

	public static PluginSpConfig load(Path file) {
		PluginSpConfig cfg = null;
		if (Files.isRegularFile(file)) {
			try {
				cfg = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), PluginSpConfig.class);
			} catch (Exception e) {
				PluginSp.LOGGER.warn("Could not read {}, using defaults", file, e);
			}
		}
		if (cfg == null) cfg = new PluginSpConfig();
		if (cfg.extraJvmArgs == null) cfg.extraJvmArgs = new ArrayList<>();
		if (cfg.onlineMode == null) cfg.onlineMode = "auto";
		if (cfg.relayAddress == null) cfg.relayAddress = "";
		if (cfg.relayToken == null || !cfg.relayToken.matches("[0-9a-f]{16,64}")) cfg.relayToken = RelayTunnel.newToken();
		cfg.stopTimeoutSeconds = Math.max(10, cfg.stopTimeoutSeconds);
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(cfg), StandardCharsets.UTF_8);
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not write {}", file, e);
		}
		return cfg;
	}
}
