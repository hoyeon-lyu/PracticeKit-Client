package io.github.hoyeonlyu.pluginsp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModOrigin;

/**
 * One-click setup: downloads Bedrock (Geyser + Floodgate) or other-version (ViaVersion family) support in the
 * right form for the world's server type, and finds which of the game's own mods can also run on the server.
 * Every download is checked (SHA-512 from Modrinth, SHA-256 from GeyserMC) before it goes into a folder.
 */
public final class QuickSetup {
	public enum Pack { BEDROCK, VERSIONS }

	/** A mod of this game that can go on the server. */
	public record ModCandidate(String id, String name, String version, Path jar) {}

	private static volatile String status = "";
	private static volatile boolean busy;

	private QuickSetup() {}

	public static boolean busy() { return busy; }
	public static String status() { return status; }

	/** Starts installing in the background; poll {@link #busy()} / {@link #status()}. */
	public static void installAsync(WorldRef world, Pack pack) {
		if (busy) return;
		busy = true;
		status = "준비 중…";
		Thread t = new Thread(() -> {
			try {
				List<String> added = install(world, pack);
				status = added.isEmpty() ? "이미 설치돼 있어요" : "설치 완료: " + String.join(", ", added);
				MemoryMonitor.onSettingsChanged(world);
			} catch (ModrinthDownloader.NotAvailable e) {
				status = "아직 이 버전용이 없어요: " + e.getMessage();
			} catch (Exception e) {
				PluginSp.LOGGER.error("Quick setup {} failed", pack, e);
				status = "실패: " + (e.getMessage() == null ? e.toString() : e.getMessage());
			} finally {
				busy = false;
			}
		}, "PluginSP-QuickSetup");
		t.setDaemon(true);
		t.start();
	}

	private static List<String> install(WorldRef world, Pack pack) throws IOException, InterruptedException {
		WorldServerSettings s = world.loadSettings();
		boolean plugins = s.usesPlugins();
		Path target = plugins ? world.pluginsDir(s) : world.modsDir();
		Files.createDirectories(target);
		String mc = PluginSp.minecraftVersion();
		Path cache = PluginSp.root().resolve("cache");
		String loader = plugins ? "paper" : "fabric";
		List<String> added = new ArrayList<>();

		record Item(Crossplay.Addon addon, String project) {}
		List<Item> items = new ArrayList<>();
		if (pack == Pack.BEDROCK) {
			items.add(new Item(Crossplay.Addon.GEYSER, "geyser"));
			items.add(new Item(Crossplay.Addon.FLOODGATE, "floodgate"));
		} else {
			if (plugins) items.add(new Item(Crossplay.Addon.VIAVERSION, "viaversion"));
			else items.add(new Item(Crossplay.Addon.VIAFABRIC, "viafabric")); // ViaFabric carries ViaVersion inside
			items.add(new Item(Crossplay.Addon.VIABACKWARDS, "viabackwards"));
			items.add(new Item(Crossplay.Addon.VIAREWIND, "viarewind"));
		}

		for (Item it : items) {
			Path existing = Crossplay.find(world, s, it.addon());
			if (existing != null) {
				if (existing.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".disabled")) {
					Crossplay.setEnabled(world, s, it.addon(), true);
					added.add(it.project() + " (다시 켬)");
				}
				continue;
			}
			status = it.project() + " 받는 중…";
			Path jar = plugins && it.project().equals("floodgate")
				? floodgateSpigot(cache) // not on Modrinth for Paper: GeyserMC's own download server
				: ModrinthDownloader.ensure(it.project(), mc, loader, cache);
			Files.copy(jar, target.resolve(jar.getFileName()), StandardCopyOption.REPLACE_EXISTING);
			added.add(it.project());
		}
		return added;
	}

	/** Floodgate for Spigot/Paper from download.geysermc.org (SHA-256 checked). */
	private static Path floodgateSpigot(Path cache) throws IOException, InterruptedException {
		Path dir = cache.resolve("floodgate-spigot");
		Files.createDirectories(dir);
		Path target = dir.resolve("floodgate-spigot.jar");
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		String base = "https://download.geysermc.org/v2/projects/floodgate/versions/latest/builds/latest";
		String sha;
		try {
			HttpResponse<String> info = http.send(HttpRequest.newBuilder(URI.create(base)).header("User-Agent", PluginSp.userAgent())
				.timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
			if (info.statusCode() != 200) throw new IOException("GeyserMC 응답 오류: HTTP " + info.statusCode());
			JsonObject spigot = JsonParser.parseString(info.body()).getAsJsonObject().getAsJsonObject("downloads").getAsJsonObject("spigot");
			sha = spigot.get("sha256").getAsString();
		} catch (IOException | RuntimeException e) {
			if (Files.isRegularFile(target)) return target;
			throw e instanceof IOException io ? io : new IOException(e.getMessage(), e);
		}
		if (Files.isRegularFile(target) && sha.equalsIgnoreCase(hash(target, "SHA-256"))) return target;
		Path tmp = dir.resolve("floodgate-spigot.jar.part");
		HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(base + "/downloads/spigot"))
			.header("User-Agent", PluginSp.userAgent()).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
		if (res.statusCode() != 200) throw new IOException("Floodgate 다운로드 실패: HTTP " + res.statusCode());
		try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(tmp)) {
			in.transferTo(out);
		}
		if (!sha.equalsIgnoreCase(hash(tmp, "SHA-256"))) {
			Files.deleteIfExists(tmp);
			throw new IOException("Floodgate 파일이 손상됐어요 (체크섬 불일치).");
		}
		Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return target;
	}

	private static String hash(Path p, String algo) throws IOException {
		try {
			MessageDigest md = MessageDigest.getInstance(algo);
			try (InputStream in = Files.newInputStream(p)) {
				byte[] buf = new byte[1 << 16];
				int n;
				while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
			}
			return HexFormat.of().formatHex(md.digest());
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	// ------------------------------------------------------------------ the game's own mods

	/** Loader internals and this mod never go on the server. */
	private static final List<String> SKIP_IDS = List.of("minecraft", "java", "fabricloader", "mixinextras", PluginSp.MOD_ID);

	/**
	 * Mods installed in this game that declare they run on servers too ("environment": "*" or "server"),
	 * loaded from their own jar (not bundled inside another mod), and not already in the world's mods folder.
	 * @param clientOnly receives how many mods were skipped because they only run on the client
	 */
	public static List<ModCandidate> serverCapableMods(WorldRef world, int[] clientOnly) {
		List<ModCandidate> out = new ArrayList<>();
		List<String> already = new ArrayList<>();
		try (var st = Files.isDirectory(world.modsDir()) ? Files.list(world.modsDir()) : java.util.stream.Stream.<Path>empty()) {
			st.forEach(p -> already.add(p.getFileName().toString().replace(".disabled", "")));
		} catch (IOException ignored) {
		}
		int skipped = 0;
		for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
			var meta = mod.getMetadata();
			if (SKIP_IDS.contains(meta.getId()) || "builtin".equals(meta.getType())) continue;
			ModOrigin origin;
			try {
				origin = mod.getOrigin();
			} catch (RuntimeException e) {
				continue;
			}
			if (origin.getKind() != ModOrigin.Kind.PATH) continue; // bundled inside another mod: comes with its parent
			Path jar = origin.getPaths().stream().filter(p -> p.getFileName().toString().endsWith(".jar") && Files.isRegularFile(p)).findFirst().orElse(null);
			if (jar == null) continue;
			if (meta.getEnvironment() == ModEnvironment.CLIENT) {
				skipped++;
				continue;
			}
			if (already.contains(jar.getFileName().toString())) continue;
			out.add(new ModCandidate(meta.getId(), meta.getName(), meta.getVersion().getFriendlyString(), jar));
		}
		out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
		if (clientOnly != null && clientOnly.length > 0) clientOnly[0] = skipped;
		return out;
	}

	/** Copies the chosen mods into the world's server mods folder. @return how many were copied */
	public static int addMods(WorldRef world, List<ModCandidate> mods) throws IOException {
		Path dir = world.modsDir();
		Files.createDirectories(dir);
		int n = 0;
		for (ModCandidate m : mods) {
			Path target = dir.resolve(m.jar().getFileName());
			if (Files.exists(target)) continue;
			Files.copy(m.jar(), target, StandardCopyOption.COPY_ATTRIBUTES);
			n++;
		}
		return n;
	}
}
