package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * Everything that only takes effect when the server starts, as one string. If it differs from the one taken
 * at launch, a restart is needed. Left out on purpose because they apply live: whitelist, public address,
 * datapacks (reloaded right away).
 */
public final class RestartKey {
	private RestartKey() {}

	public static String of(WorldRef world, WorldServerSettings s) {
		StringBuilder b = new StringBuilder();
		b.append(s.serverType).append('|')
			.append(s.isAutoMemory() ? "auto" : String.valueOf(s.memoryMb)).append('|')
			.append(s.perfPreset).append('|')
			.append(s.allowLan).append('|').append(s.port).append('|').append(s.maxPlayers).append('|')
			.append(s.onlineMode).append('|').append(s.motd).append('|')
			.append(s.packMode).append(s.packUrl).append(s.packSha1).append(s.packFile).append(s.packRequired).append(s.packPrompt).append('|')
			.append(s.bedrockPort).append(s.bedrockAuth).append(s.blockedVersions).append('|')
			.append(s.pluginSource).append('|')
			// Paper's public address is a plugin (Minekube Connect): switching it needs a restart
			.append(s.usesConnect(PluginSpClient.config())).append('|');
		if (s.usesPlugins()) b.append(jars(world.pluginsDir(s)));
		b.append('|');
		if (s.usesMods()) b.append(jars(world.modsDir()));
		return b.toString();
	}

	/** enabled jar names, sorted */
	private static List<String> jars(Path dir) {
		if (!Files.isDirectory(dir)) return List.of();
		try (Stream<Path> st = Files.list(dir)) {
			return st.map(p -> p.getFileName().toString()).filter(n -> n.toLowerCase().endsWith(".jar")).sorted().toList();
		} catch (IOException e) {
			return List.of();
		}
	}
}
