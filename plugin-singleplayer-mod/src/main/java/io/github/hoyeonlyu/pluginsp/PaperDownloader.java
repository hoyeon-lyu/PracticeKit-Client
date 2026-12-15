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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Downloads (and caches) the official Paper server jar for the running Minecraft version from PaperMC's Fill API. */
public final class PaperDownloader {
	private static final String API = "https://fill.papermc.io/v3/projects/paper/versions/%s/builds/latest";

	private PaperDownloader() {}

	/**
	 * @param status receives short progress messages
	 * @return path of a usable Paper jar
	 */
	public static Path ensurePaper(Path dir, String mcVersion, boolean checkForUpdate, Consumer<String> status) throws IOException, InterruptedException {
		Files.createDirectories(dir);
		Path cached = findCached(dir, mcVersion);
		if (cached != null && !checkForUpdate) return cached;

		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		JsonObject build;
		try {
			status.accept("PaperMC에서 " + mcVersion + " 최신 빌드 확인 중…");
			HttpRequest req = HttpRequest.newBuilder(URI.create(API.formatted(mcVersion)))
				.timeout(Duration.ofSeconds(15)).header("User-Agent", PluginSp.userAgent()).GET().build();
			HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (res.statusCode() == 404) {
				throw new IOException("PaperMC에 아직 Minecraft " + mcVersion + "용 Paper 빌드가 없습니다.");
			}
			if (res.statusCode() != 200) throw new IOException("PaperMC API 응답 오류: HTTP " + res.statusCode());
			build = JsonParser.parseString(res.body()).getAsJsonObject();
		} catch (IOException e) {
			if (cached != null) {
				PluginSp.LOGGER.warn("Paper update check failed, using cached {}", cached.getFileName(), e);
				return cached;
			}
			throw e;
		}

		JsonObject dl = build.getAsJsonObject("downloads").getAsJsonObject("server:default");
		String name = dl.get("name").getAsString();
		String url = dl.get("url").getAsString();
		String sha256 = dl.getAsJsonObject("checksums").get("sha256").getAsString();
		long size = dl.has("size") ? dl.get("size").getAsLong() : -1;
		if (!name.matches("[A-Za-z0-9._+-]+\\.jar")) throw new IOException("Unexpected Paper file name: " + name);

		Path target = dir.resolve(name);
		if (Files.isRegularFile(target) && sha256.equalsIgnoreCase(sha256(target))) {
			deleteOthers(dir, target);
			return target;
		}

		Path tmp = dir.resolve(name + ".part");
		HttpRequest req = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", PluginSp.userAgent()).GET().build();
		HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
		if (res.statusCode() != 200) throw new IOException("Paper 다운로드 실패: HTTP " + res.statusCode());
		MessageDigest md = sha();
		try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(tmp)) {
			byte[] buf = new byte[1 << 16];
			long done = 0;
			int lastPct = -1;
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
				md.update(buf, 0, n);
				done += n;
				int pct = size > 0 ? (int) (done * 100 / size) : -1;
				if (pct != lastPct) {
					lastPct = pct;
					status.accept("Paper 다운로드 중… " + (pct >= 0 ? pct + "%" : (done >> 20) + " MB"));
				}
			}
		}
		String got = HexFormat.of().formatHex(md.digest());
		if (!got.equalsIgnoreCase(sha256)) {
			Files.deleteIfExists(tmp);
			throw new IOException("Paper jar 체크섬이 맞지 않습니다 (손상된 다운로드).");
		}
		Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		deleteOthers(dir, target);
		return target;
	}

	private static Path findCached(Path dir, String mcVersion) throws IOException {
		try (Stream<Path> s = Files.list(dir)) {
			return s.filter(p -> {
					String f = p.getFileName().toString();
					return f.startsWith("paper-" + mcVersion + "-") && f.endsWith(".jar");
				})
				.max((a, b) -> Long.compare(buildNumber(a), buildNumber(b)))
				.orElse(null);
		}
	}

	private static long buildNumber(Path p) {
		String f = p.getFileName().toString();
		try {
			return Long.parseLong(f.substring(f.lastIndexOf('-') + 1, f.length() - 4));
		} catch (RuntimeException e) {
			return -1;
		}
	}

	private static void deleteOthers(Path dir, Path keep) {
		try (Stream<Path> s = Files.list(dir)) {
			s.filter(p -> !p.equals(keep))
				.filter(p -> p.getFileName().toString().matches("paper-.*\\.jar(\\.part)?"))
				.forEach(p -> {
					try {
						Files.deleteIfExists(p);
					} catch (IOException ignored) {
					}
				});
		} catch (IOException ignored) {
		}
	}

	private static MessageDigest sha() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static String sha256(Path file) throws IOException {
		MessageDigest md = sha();
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buf = new byte[1 << 16];
			int n;
			while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
		}
		return HexFormat.of().formatHex(md.digest());
	}
}
