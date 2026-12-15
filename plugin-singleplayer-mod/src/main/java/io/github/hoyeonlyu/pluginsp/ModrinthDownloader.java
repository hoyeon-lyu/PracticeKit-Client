package io.github.hoyeonlyu.pluginsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** Downloads the newest build of a Modrinth project for this Minecraft version and loader (checked with SHA-512). */
public final class ModrinthDownloader {
	/** Thrown when the project has no build for this Minecraft version yet. */
	public static final class NotAvailable extends IOException {
		public NotAvailable(String msg) {
			super(msg);
		}
	}

	private ModrinthDownloader() {}

	/** @return the cached or freshly downloaded jar; falls back to a cached one if Modrinth can't be reached */
	public static Path ensure(String project, String mcVersion, Path cacheDir) throws IOException, InterruptedException {
		return ensure(project, mcVersion, "fabric", cacheDir);
	}

	/** @param loader Modrinth loader tag: "fabric" for mods, "paper" for Paper plugins */
	public static Path ensure(String project, String mcVersion, String loader, Path cacheDir) throws IOException, InterruptedException {
		Path dir = cacheDir.resolve(project).resolve(mcVersion + "-" + loader);
		Files.createDirectories(dir);
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		JsonObject file;
		try {
			String q = "?game_versions=" + URLEncoder.encode("[\"" + mcVersion + "\"]", StandardCharsets.UTF_8)
				+ "&loaders=" + URLEncoder.encode("[\"" + loader + "\"]", StandardCharsets.UTF_8);
			HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create("https://api.modrinth.com/v2/project/" + project + "/version" + q))
				.header("User-Agent", PluginSp.userAgent()).timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
			if (res.statusCode() != 200) throw new IOException("Modrinth 응답 오류: HTTP " + res.statusCode());
			JsonArray versions = JsonParser.parseString(res.body()).getAsJsonArray();
			if (versions.isEmpty()) throw new NotAvailable(project + "에 아직 Minecraft " + mcVersion + "용 버전이 없어요.");
			file = primaryFile(versions.get(0).getAsJsonObject());
		} catch (NotAvailable e) {
			throw e;
		} catch (IOException | RuntimeException e) {
			Path cached = newest(dir);
			if (cached != null) return cached;
			throw e instanceof IOException io ? io : new IOException(e.getMessage(), e);
		}

		String name = file.get("filename").getAsString();
		if (!name.matches("[A-Za-z0-9._+-]+\\.jar")) throw new IOException("Unexpected file name " + name);
		String sha512 = file.getAsJsonObject("hashes").get("sha512").getAsString();
		Path target = dir.resolve(name);
		if (Files.isRegularFile(target) && sha512.equalsIgnoreCase(hash(target))) return target;

		Path tmp = dir.resolve(name + ".part");
		HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(file.get("url").getAsString()))
			.header("User-Agent", PluginSp.userAgent()).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
		if (res.statusCode() != 200) throw new IOException(project + " 다운로드 실패: HTTP " + res.statusCode());
		MessageDigest md = sha512();
		try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(tmp)) {
			byte[] buf = new byte[1 << 16];
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
				md.update(buf, 0, n);
			}
		}
		if (!HexFormat.of().formatHex(md.digest()).equalsIgnoreCase(sha512)) {
			Files.deleteIfExists(tmp);
			throw new IOException(project + " 파일이 손상됐어요 (체크섬 불일치).");
		}
		Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		try (Stream<Path> s = Files.list(dir)) {
			for (Path p : s.filter(p -> !p.equals(target)).toList()) Files.deleteIfExists(p);
		}
		return target;
	}

	private static JsonObject primaryFile(JsonObject version) {
		JsonArray files = version.getAsJsonArray("files");
		for (JsonElement f : files) {
			if (f.getAsJsonObject().has("primary") && f.getAsJsonObject().get("primary").getAsBoolean()) return f.getAsJsonObject();
		}
		return files.get(0).getAsJsonObject();
	}

	private static @Nullable Path newest(Path dir) throws IOException {
		try (Stream<Path> s = Files.list(dir)) {
			return s.filter(p -> p.toString().endsWith(".jar")).findFirst().orElse(null);
		}
	}

	private static MessageDigest sha512() {
		try {
			return MessageDigest.getInstance("SHA-512");
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static String hash(Path p) throws IOException {
		MessageDigest md = sha512();
		try (InputStream in = Files.newInputStream(p)) {
			byte[] buf = new byte[1 << 16];
			int n;
			while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
		}
		return HexFormat.of().formatHex(md.digest());
	}
}
