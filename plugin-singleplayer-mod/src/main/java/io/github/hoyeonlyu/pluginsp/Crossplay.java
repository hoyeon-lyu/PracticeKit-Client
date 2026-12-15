package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Bedrock (Geyser + Floodgate) and other-version (ViaVersion / ViaBackwards / ViaRewind / ViaFabric) support.
 * Works for both server types: plugin jars for Paper, mod jars for Fabric.
 */
public final class Crossplay {
	public enum Addon {
		GEYSER("geyser"), FLOODGATE("floodgate"), VIAVERSION("viaversion"), VIABACKWARDS("viabackwards"), VIAREWIND("viarewind"), VIAFABRIC("viafabric");

		final String match;

		Addon(String match) {
			this.match = match;
		}
	}

	public enum Status { MISSING, ON, OFF }

	/** What happened when settings were written into the addons' config files. */
	public record ApplyResult(boolean geyserApplied, boolean geyserConfigMissing, boolean viaApplied, boolean viaConfigMissing) {}

	private Crossplay() {}

	public static Path addonDir(WorldRef world, WorldServerSettings s) {
		return s.usesPlugins() ? world.pluginsDir(s) : world.modsDir();
	}

	/** Folders an addon jar may be in: plugins (Paper, hybrid) and/or mods (Fabric, hybrid). */
	private static List<Path> addonDirs(WorldRef world, WorldServerSettings s) {
		List<Path> dirs = new ArrayList<>();
		if (s.usesPlugins()) dirs.add(world.pluginsDir(s));
		if (s.usesMods()) dirs.add(world.modsDir());
		return dirs;
	}

	/** The jar of an addon (enabled or *.jar.disabled), or null when not installed. */
	public static @Nullable Path find(WorldRef world, WorldServerSettings s, Addon addon) {
		for (Path dir : addonDirs(world, s)) {
			Path p = findIn(dir, addon);
			if (p != null) return p;
		}
		return null;
	}

	private static @Nullable Path findIn(Path dir, Addon addon) {
		if (!Files.isDirectory(dir)) return null;
		try (Stream<Path> st = Files.list(dir)) {
			// the jar name must be the addon name followed by a non-letter ("Geyser-Spigot.jar", "ViaFabric-0.4.jar"),
			// so add-ons like "GeyserUtils.jar" or "ViaFabricPlus.jar" never match; an enabled jar wins over a disabled one
			int len = addon.match.length();
			return st.filter(p -> {
					String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
					return (n.endsWith(".jar") || n.endsWith(".jar.disabled")) && n.startsWith(addon.match)
						&& n.length() > len && !Character.isLetter(n.charAt(len));
				})
				.min(java.util.Comparator.comparing((Path p) -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".disabled"))
					.thenComparing(p -> p.getFileName().toString()))
				.orElse(null);
		} catch (IOException e) {
			return null;
		}
	}

	public static Status status(WorldRef world, WorldServerSettings s, Addon addon) {
		Path p = find(world, s, addon);
		if (p == null) return Status.MISSING;
		return p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") ? Status.ON : Status.OFF;
	}

	public static boolean anyInstalled(WorldRef world, WorldServerSettings s) {
		for (Addon a : Addon.values()) if (find(world, s, a) != null) return true;
		return false;
	}

	/** Turns an installed addon on/off by renaming its jar. */
	public static void setEnabled(WorldRef world, WorldServerSettings s, Addon addon, boolean on) throws IOException {
		Path p = find(world, s, addon);
		if (p == null) return;
		String f = p.getFileName().toString();
		boolean isOn = f.toLowerCase(Locale.ROOT).endsWith(".jar");
		if (isOn == on) return;
		String base = isOn ? f.substring(0, f.length() - 4) : f.substring(0, f.length() - 13);
		Path target = p.resolveSibling(base + (on ? ".jar" : ".jar.disabled"));
		if (Files.exists(target)) throw new IOException(target.getFileName() + " already exists");
		Files.move(p, target, StandardCopyOption.ATOMIC_MOVE);
	}

	// ------------------------------------------------------------------ config files

	/** Geyser's config.yml (exists after Geyser has run once). */
	public static @Nullable Path geyserConfig(WorldRef world, WorldServerSettings s, Path serverFiles) {
		List<Path> candidates = new ArrayList<>();
		if (s.usesPlugins()) {
			Path plugins = world.pluginsDir(s);
			candidates.add(plugins.resolve("Geyser-Spigot/config.yml"));
			candidates.add(plugins.resolve("Geyser-Paper/config.yml"));
		}
		if (s.usesMods()) candidates.add(serverFiles.resolve("config/Geyser-Fabric/config.yml"));
		return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
	}

	public static @Nullable Path viaConfig(WorldRef world, WorldServerSettings s, Path serverFiles) {
		List<Path> candidates = new ArrayList<>();
		if (s.usesPlugins()) candidates.add(world.pluginsDir(s).resolve("ViaVersion/config.yml"));
		if (s.usesMods()) {
			candidates.add(serverFiles.resolve("config/viafabric/viaversion.yml"));
			candidates.add(serverFiles.resolve("config/ViaFabric/viaversion.yml"));
		}
		return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(null);
	}

	/**
	 * Writes the crossplay settings into the addons' config files in {@code serverFiles} (the live working
	 * directory at launch, or the world's saved copy). Missing files are reported, never created.
	 */
	public static ApplyResult apply(WorldRef world, WorldServerSettings s, Path serverFiles) {
		boolean gOk = false, gMissing = false, vOk = false, vMissing = false;

		if (find(world, s, Addon.GEYSER) != null) {
			Path cfg = geyserConfig(world, s, serverFiles);
			if (cfg == null) {
				gMissing = true;
			} else {
				gOk = edit(cfg, y -> {
					String out = y;
					out = orKeep(YamlEdit.set(out, "bedrock", "port", String.valueOf(s.bedrockPort)), out);
					// bedrock players are always on another device, but don't open the port to the network unless LAN is on
					out = orKeep(YamlEdit.set(out, "bedrock", "address", YamlEdit.quote(s.allowLan ? "0.0.0.0" : "127.0.0.1")), out);
					out = orKeep(YamlEdit.set(out, "bedrock", "clone-remote-port", "false"), out);
					String auth = geyserAuth(world, s);
					String withJava = YamlEdit.set(out, "java", "auth-type", auth);
					out = withJava != null ? withJava : orKeep(YamlEdit.set(out, "remote", "auth-type", auth), out);
					return out;
				});
			}
		}

		if (find(world, s, Addon.VIAVERSION) != null || find(world, s, Addon.VIAFABRIC) != null) {
			Path cfg = viaConfig(world, s, serverFiles);
			if (cfg == null) {
				vMissing = true;
			} else {
				vOk = edit(cfg, y -> orKeep(YamlEdit.set(y, null, "block-versions", YamlEdit.flowList(s.blockedVersions)), y));
			}
		}
		return new ApplyResult(gOk, gMissing, vOk, vMissing);
	}

	/** floodgate only works when the Floodgate addon is installed and on. */
	public static String geyserAuth(WorldRef world, WorldServerSettings s) {
		boolean floodgate = status(world, s, Addon.FLOODGATE) == Status.ON;
		return switch (s.bedrockAuth) {
			case AUTO -> floodgate ? "floodgate" : s.onlineMode == WorldServerSettings.OnlineMode.OFF ? "offline" : "online";
			case FLOODGATE -> floodgate ? "floodgate" : "online";
			case ONLINE -> "online";
			case OFFLINE -> "offline";
		};
	}

	private static String orKeep(@Nullable String changed, String original) {
		return changed != null ? changed : original;
	}

	private static boolean edit(Path file, java.util.function.UnaryOperator<String> change) {
		try {
			String before = Files.readString(file, StandardCharsets.UTF_8);
			String after = change.apply(before);
			if (!after.equals(before)) {
				Path tmp = file.resolveSibling(file.getFileName() + ".pluginsp-tmp");
				Files.writeString(tmp, after, StandardCharsets.UTF_8);
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			return true;
		} catch (IOException | RuntimeException e) {
			PluginSp.LOGGER.warn("Could not update {}", file, e);
			return false;
		}
	}

	/** "<1.20, 1.20.1" -> ["<1.20", "1.20.1"]; drops anything that isn't a plain version pattern. */
	public static List<String> parseVersions(String text) {
		List<String> out = new ArrayList<>();
		for (String part : text.split("[,\\s]+")) {
			String t = part.trim();
			if (t.matches("[<>]?\\d+(\\.\\d+){0,2}(\\.x)?") && !out.contains(t)) out.add(t);
		}
		return out;
	}
}
