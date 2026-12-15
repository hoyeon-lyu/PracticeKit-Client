package io.github.hoyeonlyu.pluginsp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** &lt;world&gt;/pluginsp/settings.json */
public final class WorldServerSettings {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public enum ServerType { PAPER, FABRIC, HYBRID }
	public enum PluginSource { SHARED, WORLD }
	public enum OnlineMode { AUTO, ON, OFF }
	public enum BedrockAuth { AUTO, ONLINE, FLOODGATE, OFFLINE }
	public enum PackMode { NONE, URL, FILE }
	/** AUTO: bore first, Pinggy (port 443) if bore can't be reached */
	public enum TunnelProvider { AUTO, RELAY, BORE, PINGGY }

	/** PAPER runs plugins, FABRIC runs server mods. A server can only be one of them. */
	public ServerType serverType = ServerType.PAPER;
	public static final int MIN_MEMORY_MB = 512;

	/** false until the world's server has been opened once; the first open uses the lightest settings. null = file from before 1.5 */
	public Boolean opened = null;

	/** "메모리 자동 부여": size the heap from plugins/mods, players and chunk loading. null only in files from before 1.3. */
	public Boolean autoMemory = null;
	/** The user's own value, used when autoMemory is off (kept while auto is on so it comes back when switched off). */
	public int memoryMb = 0;
	public int maxPlayers = 8;
	/** 0 = pick a free port (only you can join anyway); used as-is when LAN is on */
	public int port = 0;
	/** Let other computers on the same network join. */
	public boolean allowLan = false;
	public OnlineMode onlineMode = OnlineMode.AUTO;
	public String motd = "";
	public PluginSource pluginSource = PluginSource.SHARED;
	public boolean whitelistEnabled = false;
	public List<String> whitelist = new ArrayList<>();
	/** Performance preset; very light by default. */
	public PerfPreset perfPreset = PerfPreset.VERY_LOW;
	/** unused since 1.6 (kept so older settings files still load); the world's own difficulty is used */
	public String difficulty = null;

	/** Public address through a bore tunnel (e.g. bore.pub:41234), off by default. */
	public boolean publicAddress = false;
	public String tunnelHost = "bore.pub";
	public TunnelProvider tunnelProvider = TunnelProvider.AUTO;
	/** Minekube Connect (Paper): endpoint name, and whether this mod installed the plugin (then it may switch it off) */
	public String connectEndpoint = null;
	public boolean connectInstalledByMod = false;
	/** asked for again next time so the address stays the same when possible */
	public int lastPublicPort = 0;
	public int lastPackPublicPort = 0;

	/** Server resource pack */
	public PackMode packMode = PackMode.NONE;
	public String packUrl = "";
	public String packSha1 = "";
	/** file or folder name inside &lt;world&gt;/pluginsp/resourcepacks */
	public String packFile = "";
	public boolean packRequired = false;
	public String packPrompt = "";

	/** Geyser: UDP port Bedrock players connect to */
	public int bedrockPort = 19132;
	public BedrockAuth bedrockAuth = BedrockAuth.AUTO;
	/** ViaVersion "block-versions", e.g. ["<1.20", "1.20.1"] */
	public List<String> blockedVersions = new ArrayList<>();
	/** name (lower case) -> online UUID, so names only have to be looked up once */
	public Map<String, String> uuidCache = new LinkedHashMap<>();

	public static WorldServerSettings load(WorldRef world) {
		Path file = world.settingsFile();
		WorldServerSettings s = null;
		if (Files.isRegularFile(file)) {
			try {
				s = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), WorldServerSettings.class);
			} catch (Exception e) {
				PluginSp.LOGGER.warn("Could not read {}", file, e);
			}
		}
		boolean fresh = s == null;
		if (s == null) {
			s = new WorldServerSettings();
			// worlds that already had their own plugins folder (v1.0) keep using it
			Path legacy = world.dir().resolve("plugins");
			if (Files.isDirectory(legacy) && !Files.exists(world.worldPluginsDir())) {
				try {
					Files.createDirectories(world.dataDir());
					Files.move(legacy, world.worldPluginsDir());
					s.pluginSource = PluginSource.WORLD;
				} catch (IOException e) {
					PluginSp.LOGGER.warn("Could not move legacy plugins folder", e);
				}
			}
		}
		if (fresh) {
			// a world's first server: lightest everything; the user raises it in the server settings afterwards
			s.opened = false;
			s.perfPreset = PerfPreset.VERY_LOW;
			s.autoMemory = false;
			s.memoryMb = 0; // filled in with the minimum on first launch (see ServerSession)
		}
		if (s.opened == null) s.opened = true; // settings from older versions: already used
		if (s.autoMemory == null) s.autoMemory = s.memoryMb <= 0; // older files: a typed value meant manual
		if (s.memoryMb < 0) s.memoryMb = 0;
		if (s.serverType == null) s.serverType = ServerType.PAPER;
		if (s.pluginSource == null) s.pluginSource = PluginSource.SHARED;
		if (s.onlineMode == null) s.onlineMode = OnlineMode.AUTO;
		if (s.whitelist == null) s.whitelist = new ArrayList<>();
		if (s.uuidCache == null) s.uuidCache = new LinkedHashMap<>();
		if (s.motd == null) s.motd = "";
		if (s.perfPreset == null) s.perfPreset = PerfPreset.VERY_LOW;
		s.difficulty = null; // no longer used: the server keeps the world's own difficulty
		if (s.tunnelHost == null || s.tunnelHost.isBlank()) s.tunnelHost = "bore.pub";
		if (s.tunnelProvider == null) s.tunnelProvider = TunnelProvider.AUTO;
		if (s.packMode == null) s.packMode = PackMode.NONE;
		if (s.packUrl == null) s.packUrl = "";
		if (s.packSha1 == null) s.packSha1 = "";
		if (s.packFile == null) s.packFile = "";
		if (s.packPrompt == null) s.packPrompt = "";
		if (s.bedrockAuth == null) s.bedrockAuth = BedrockAuth.AUTO;
		if (s.blockedVersions == null) s.blockedVersions = new ArrayList<>();
		if (s.bedrockPort < 1 || s.bedrockPort > 65535) s.bedrockPort = 19132;
		s.maxPlayers = Math.max(1, Math.min(1000, s.maxPlayers));
		s.port = Math.max(0, Math.min(65535, s.port));
		return s;
	}

	public void save(WorldRef world) {
		try {
			Files.createDirectories(world.dataDir());
			Files.writeString(world.settingsFile(), GSON.toJson(this), StandardCharsets.UTF_8);
		} catch (IOException e) {
			PluginSp.LOGGER.error("Could not save {}", world.settingsFile(), e);
		}
	}

	public boolean isAutoMemory() {
		return autoMemory == null || autoMemory || (memoryMb <= 0 && !Boolean.FALSE.equals(opened));
	}

	/** Plugins load on PAPER and HYBRID, server mods on FABRIC and HYBRID. */
	/** Paper + public address + no own relay / bore / Pinggy chosen → Minekube Connect plugin */
	public boolean usesConnect(@org.jspecify.annotations.Nullable PluginSpConfig cfg) {
		if (serverType != ServerType.PAPER || !publicAddress) return false;
		return tunnelProvider == TunnelProvider.AUTO && (cfg == null || !cfg.hasRelay());
	}

	public boolean usesPlugins() {
		return serverType != ServerType.FABRIC;
	}

	public boolean usesMods() {
		return serverType != ServerType.PAPER;
	}

	/** Heap size (MB) the server gets: the estimate when auto, otherwise exactly what the user typed (at least 512). */
	public int effectiveMemory(WorldRef world) {
		if (isAutoMemory()) return MemoryEstimator.estimate(world, this).mb();
		if (memoryMb <= 0) return MemoryEstimator.minimum(world, this); // first open: the least that runs
		return Math.max(MIN_MEMORY_MB, memoryMb);
	}

	public boolean containsWhitelisted(String name) {
		return whitelist.stream().anyMatch(n -> n.equalsIgnoreCase(name));
	}
}
