package io.github.hoyeonlyu.pluginsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;

/** Gets the official Fabric server launcher (same loader version as the game) from meta.fabricmc.net. */
public final class FabricServerDownloader {
	private FabricServerDownloader() {}

	public static Path ensureServer(Path dir, String mcVersion, Consumer<String> status) throws IOException, InterruptedException {
		Files.createDirectories(dir);
		String loader = FabricLoader.getInstance().getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().getFriendlyString();
		String prefix = "fabric-server-mc." + mcVersion + "-loader." + loader + "-launcher.";
		try (Stream<Path> s = Files.list(dir)) {
			Path cached = s.filter(p -> p.getFileName().toString().startsWith(prefix) && p.getFileName().toString().endsWith(".jar")).findFirst().orElse(null);
			if (cached != null) return cached;
		}

		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
		status.accept("Fabric 서버 확인 중…");
		HttpResponse<String> inst = http.send(HttpRequest.newBuilder(URI.create("https://meta.fabricmc.net/v2/versions/installer"))
			.header("User-Agent", PluginSp.userAgent()).timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
		if (inst.statusCode() != 200) throw new IOException("Fabric meta 응답 오류: HTTP " + inst.statusCode());
		String installer = null;
		JsonArray arr = JsonParser.parseString(inst.body()).getAsJsonArray();
		for (JsonElement e : arr) {
			if (e.getAsJsonObject().get("stable").getAsBoolean()) {
				installer = e.getAsJsonObject().get("version").getAsString();
				break;
			}
		}
		if (installer == null) installer = arr.get(0).getAsJsonObject().get("version").getAsString();

		status.accept("Fabric 서버 다운로드 중…");
		String url = "https://meta.fabricmc.net/v2/versions/loader/" + mcVersion + "/" + loader + "/" + installer + "/server/jar";
		Path target = dir.resolve(prefix + installer + ".jar");
		Path tmp = dir.resolve(target.getFileName() + ".part");
		HttpResponse<Path> res = http.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", PluginSp.userAgent()).GET().build(),
			HttpResponse.BodyHandlers.ofFile(tmp));
		if (res.statusCode() != 200) {
			Files.deleteIfExists(tmp);
			throw new IOException("Fabric 서버 다운로드 실패 (HTTP " + res.statusCode() + "). Minecraft " + mcVersion + " / Loader " + loader + " 조합을 아직 지원하지 않을 수 있어요.");
		}
		Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return target;
	}
}
