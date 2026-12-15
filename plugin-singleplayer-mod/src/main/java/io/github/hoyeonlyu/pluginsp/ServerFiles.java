package io.github.hoyeonlyu.pluginsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.UUIDUtil;

/**
 * The server programs run in a shared working directory per server type (so the big libraries/ download is
 * shared), but each world keeps its own copy of the server's settings. They are copied in before the server
 * starts and copied back after it stops.
 */
public final class ServerFiles {
	/** Files and folders in the working directory that belong to the world, not to the shared install. */
	public static final List<String> PER_WORLD = List.of(
		"server.properties", "bukkit.yml", "spigot.yml", "commands.yml", "permissions.yml", "help.yml",
		"whitelist.json", "ops.json", "banned-players.json", "banned-ips.json", "usercache.json", "config");
	private static final String OWNER_MARKER = ".pluginsp-owner";

	private ServerFiles() {}

	public static Path workDir(WorldServerSettings.ServerType type) {
		return type == WorldServerSettings.ServerType.PAPER ? PluginSp.serverDir() : PluginSp.root().resolve("server-fabric");
	}

	// ------------------------------------------------------------------ sync

	/** Crash recovery: if a previous run never copied its files back, do it now. */
	public static void recoverUnsynced(Path workDir) {
		Path marker = workDir.resolve(OWNER_MARKER);
		if (!Files.isRegularFile(marker)) return;
		try {
			Path owner = Path.of(Files.readString(marker, StandardCharsets.UTF_8).trim());
			if (Files.isDirectory(owner)) {
				PluginSp.LOGGER.warn("Recovering server files of {} from an unclean shutdown", owner);
				copyOut(workDir, owner);
			}
			Files.deleteIfExists(marker);
		} catch (Exception e) {
			PluginSp.LOGGER.warn("Could not recover unsynced server files", e);
		}
	}

	public static void copyIn(WorldRef world, Path workDir) throws IOException {
		Files.createDirectories(workDir);
		unlinkPlugins(workDir); // a hybrid run that never finished
		recoverUnsynced(workDir);
		for (String name : PER_WORLD) deleteRecursively(workDir.resolve(name));
		Path saved = world.serverFilesDir();
		for (String name : PER_WORLD) {
			Path src = saved.resolve(name);
			if (Files.exists(src)) copyRecursively(src, workDir.resolve(name));
		}
		Files.writeString(workDir.resolve(OWNER_MARKER), world.serverFilesDir().toAbsolutePath().toString(), StandardCharsets.UTF_8);
	}

	public static void copyOut(Path workDir, Path savedDir) throws IOException {
		Files.createDirectories(savedDir);
		for (String name : PER_WORLD) {
			Path src = workDir.resolve(name);
			Path dst = savedDir.resolve(name);
			if (Files.exists(src)) {
				deleteRecursively(dst);
				copyRecursively(src, dst);
			}
		}
		Files.deleteIfExists(workDir.resolve(OWNER_MARKER));
	}

	public static boolean hasModStartingWith(Path dir, String prefix) {
		if (!Files.isDirectory(dir)) return false;
		try (Stream<Path> s = Files.list(dir)) {
			return s.anyMatch(p -> {
				String n = p.getFileName().toString().toLowerCase();
				return n.endsWith(".jar") && n.startsWith(prefix);
			});
		} catch (IOException e) {
			return false;
		}
	}

	/**
	 * Hybrid server: the Bukkit layer loads plugins from the working directory's plugins/, so point it at the
	 * world's plugin folder (a link on macOS/Linux; a copy that is synced back on systems without links).
	 */
	public static void linkPlugins(Path workDir, Path pluginsDir) throws IOException {
		Files.createDirectories(pluginsDir);
		Path link = workDir.resolve("plugins");
		deleteRecursively(link);
		try {
			Files.createSymbolicLink(link, pluginsDir.toAbsolutePath());
		} catch (IOException | UnsupportedOperationException e) {
			copyRecursively(pluginsDir, link);
			Files.writeString(workDir.resolve(".pluginsp-plugins-copy"), pluginsDir.toAbsolutePath().toString(), StandardCharsets.UTF_8);
		}
	}

	/** After a hybrid server stops: bring plugin data back if plugins/ was a copy, and remove the link. */
	public static void unlinkPlugins(Path workDir) {
		Path link = workDir.resolve("plugins");
		Path marker = workDir.resolve(".pluginsp-plugins-copy");
		try {
			if (Files.isRegularFile(marker)) {
				Path target = Path.of(Files.readString(marker, StandardCharsets.UTF_8).trim());
				copyRecursively(link, target);
				Files.deleteIfExists(marker);
			}
			deleteRecursively(link);
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not restore plugins folder", e);
		}
	}

	/** Fabric server: the working directory's mods/ is replaced by the world's enabled mods (+ required extras). */
	public static void installMods(WorldRef world, Path workDir, List<Path> extras) throws IOException {
		Path mods = workDir.resolve("mods");
		deleteRecursively(mods);
		Files.createDirectories(mods);
		Files.createDirectories(world.modsDir());
		try (Stream<Path> s = Files.list(world.modsDir())) {
			for (Path p : s.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar")).toList()) {
				Files.copy(p, mods.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
			}
		}
		for (Path extra : extras) Files.copy(extra, mods.resolve(extra.getFileName()), StandardCopyOption.REPLACE_EXISTING);
	}

	// ------------------------------------------------------------------ ops / whitelist

	/** Adds or removes the host as operator, leaving anyone else that was opped in-game alone. */
	public static void updateOps(Path workDir, boolean cheats, UUID id, String name) throws IOException {
		Path file = workDir.resolve("ops.json");
		JsonArray ops = readArray(file);
		JsonArray out = new JsonArray();
		for (JsonElement e : ops) {
			JsonObject o = e.getAsJsonObject();
			if (o.has("uuid") && o.get("uuid").getAsString().equalsIgnoreCase(id.toString())) continue;
			out.add(o);
		}
		if (cheats) {
			JsonObject op = new JsonObject();
			op.addProperty("uuid", id.toString());
			op.addProperty("name", name);
			op.addProperty("level", 4);
			op.addProperty("bypassesPlayerLimit", true);
			out.add(op);
		}
		Files.writeString(file, out.toString(), StandardCharsets.UTF_8);
	}

	/** Writes whitelist.json from the settings (the host is always allowed). */
	public static void writeWhitelist(Path workDir, WorldServerSettings s, boolean online, UUID hostId, String hostName) throws IOException {
		JsonArray arr = new JsonArray();
		List<String> names = new ArrayList<>(s.whitelist);
		if (names.stream().noneMatch(n -> n.equalsIgnoreCase(hostName))) names.add(0, hostName);
		for (String name : names) {
			UUID id = name.equalsIgnoreCase(hostName) ? hostId : online ? lookupUuid(s, name) : UUIDUtil.createOfflinePlayerUUID(name);
			if (id == null) {
				PluginSp.LOGGER.warn("Could not find a Minecraft account named {}, skipping whitelist entry", name);
				continue;
			}
			JsonObject o = new JsonObject();
			o.addProperty("uuid", id.toString());
			o.addProperty("name", name);
			arr.add(o);
		}
		Files.writeString(workDir.resolve("whitelist.json"), arr.toString(), StandardCharsets.UTF_8);
	}

	/** Names currently in a whitelist.json (to keep "/whitelist add" done in-game). */
	public static List<String> readWhitelistNames(Path dir) {
		List<String> names = new ArrayList<>();
		try {
			for (JsonElement e : readArray(dir.resolve("whitelist.json"))) {
				JsonObject o = e.getAsJsonObject();
				if (o.has("name")) names.add(o.get("name").getAsString());
			}
		} catch (Exception ignored) {
		}
		return names;
	}

	private static UUID lookupUuid(WorldServerSettings s, String name) {
		String key = name.toLowerCase();
		String cached = s.uuidCache.get(key);
		if (cached != null) {
			try {
				return UUID.fromString(cached);
			} catch (IllegalArgumentException ignored) {
			}
		}
		try {
			HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
			HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.minecraftservices.com/minecraft/profile/lookup/name/"
					+ URLEncoder.encode(name, StandardCharsets.UTF_8)))
				.timeout(Duration.ofSeconds(10)).header("User-Agent", PluginSp.userAgent()).GET().build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() != 200) return null;
			String raw = JsonParser.parseString(res.body()).getAsJsonObject().get("id").getAsString();
			UUID id = UUID.fromString(raw.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
			s.uuidCache.put(key, id.toString());
			return id;
		} catch (Exception e) {
			PluginSp.LOGGER.warn("UUID lookup for {} failed", name, e);
			return null;
		}
	}

	// ------------------------------------------------------------------ helpers

	private static volatile String localName;

	/**
	 * This computer's network name ("my-macbook.local"), which other devices on the same Wi-Fi can use instead of
	 * the IP. Looked up once in the background because the lookup can take seconds on some networks.
	 */
	public static String localName() {
		return localName;
	}

	public static void lookupLocalNameAsync() {
		Thread t = new Thread(() -> {
			try {
				String n = InetAddress.getLocalHost().getHostName();
				if (n != null && !n.isBlank() && !n.equals("localhost") && !n.matches("[0-9.:]+")) {
					if (!n.contains(".")) n = n + ".local";
					if (n.endsWith(".local")) localName = n;
				}
			} catch (Exception ignored) {
			}
		}, "PluginSP-HostName");
		t.setDaemon(true);
		t.start();
	}

	/** IPv4 addresses other computers on the network can use. */
	public static List<String> lanAddresses() {
		List<String> out = new ArrayList<>();
		try {
			for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
				for (InetAddress a : Collections.list(ni.getInetAddresses())) {
					if (a instanceof Inet4Address && a.isSiteLocalAddress()) out.add(a.getHostAddress());
				}
			}
		} catch (Exception ignored) {
		}
		return out;
	}

	private static JsonArray readArray(Path file) throws IOException {
		if (!Files.isRegularFile(file)) return new JsonArray();
		try {
			JsonElement e = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			return e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
		} catch (RuntimeException e) {
			return new JsonArray();
		}
	}

	public static void copyRecursively(Path src, Path dst) throws IOException {
		if (Files.isDirectory(src)) {
			Files.walkFileTree(src, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
					Files.createDirectories(dst.resolve(src.relativize(dir).toString()));
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
					Files.copy(file, dst.resolve(src.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
					return FileVisitResult.CONTINUE;
				}
			});
		} else {
			Files.createDirectories(dst.getParent());
			Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	public static void deleteRecursively(Path p) throws IOException {
		if (!Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
		if (Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
			try (Stream<Path> s = Files.list(p)) {
				for (Path c : s.toList()) deleteRecursively(c);
			}
		}
		Files.delete(p);
	}
}
