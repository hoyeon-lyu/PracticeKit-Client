package kr.hoyeon.live2dhud;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The LangCore Live2D Studio renderer (AGPL-3.0, github.com/Misakago/langcore-live2d-studio): its web build runs in a
 * headless Chrome / Edge that this class starts, and streams the rendered character (RGBA frames) back over a local
 * HTTP server (127.0.0.1, behind a random token). The game only shows the frames and sends the control state (which
 * character, the mouth, the pose with the keys held, the expression, accessories, the webcam switch).
 * <p>
 * The page comes from &lt;game folder&gt;/live2d/studio.zip (put there by the PracticeKit launcher) or an unpacked
 * &lt;game folder&gt;/live2d/studio/. Without a browser or the page the HUD keeps its own (classic) renderer.
 */
final class Studio {
	private Studio() {
	}

	/** One frame, and the part of it with something drawn (u0, v0, u1, v1 as fractions of the frame). */
	record Frame(int w, int h, byte[] rgba, long seq, float[] content) {
	}

	private static final Gson GSON = new Gson();
	private static HttpServer server;
	private static Process browser;
	private static String token;
	private static Path root;
	private static volatile String state = "off";
	private static volatile String control = "{}";
	private static volatile Frame frame;
	private static volatile long frameNanos;
	private static volatile String camStatus = "off";
	/** 0 shown, 1 loading a character, 2 the last load failed (tried again). */
	private static volatile int loadState;
	private static volatile JsonObject info;
	private static long startedNanos;
	private static int restarts;
	private static long restartWindow;
	private static Thread watchdog;
	private static boolean wanted;

	/** off, starting, running, no_browser, no_page, failed: ... */
	static String state() {
		return state;
	}

	static Frame frame() {
		return frame;
	}

	/** Frames are coming in. */
	static boolean live() {
		return frame != null && System.nanoTime() - frameNanos < 3_000_000_000L;
	}

	static String camStatus() {
		return camStatus;
	}

	static int loadState() {
		return loadState;
	}

	/** The rows and columns that have something drawn (alpha), as fractions; the whole frame when empty. */
	static float[] content(byte[] px, int w, int h) {
		int x0 = w, y0 = h, x1 = -1, y1 = -1;
		for (int y = 0; y < h; y += 2) {
			int row = y * w * 4;
			for (int x = 0; x < w; x += 2) {
				if ((px[row + x * 4 + 3] & 0xFF) > 24) {
					if (x < x0) x0 = x;
					if (x > x1) x1 = x;
					if (y < y0) y0 = y;
					y1 = y;
				}
			}
		}
		if (x1 < 0) return new float[]{0, 0, 1, 1};
		return new float[]{Math.max(0, x0 - 2) / (float) w, Math.max(0, y0 - 2) / (float) h, Math.min(w, x1 + 3) / (float) w, Math.min(h, y1 + 3) / (float) h};
	}

	// ---- frame buffers: three reused arrays instead of two new ~5-10 MB arrays per frame (no garbage, no GC hitches).
	// One is the published frame, one may be being copied into the texture (render thread), the third is written.
	private static final Object BUFS = new Object();
	private static final byte[][] pool = new byte[3][];
	private static byte[] copying;
	private static byte[] body = new byte[0];

	/** The render thread copies the frame's pixels between these two calls; the buffer is not reused meanwhile. */
	static Frame beginCopy() {
		synchronized (BUFS) {
			Frame f = frame;
			copying = f == null ? null : f.rgba;
			return f;
		}
	}

	static void endCopy() {
		synchronized (BUFS) {
			copying = null;
		}
	}

	private static byte[] spare(int n) {
		synchronized (BUFS) {
			Frame f = frame;
			for (int i = 0; i < pool.length; i++) {
				byte[] b = pool[i];
				if (b != null && (f != null && b == f.rgba || b == copying)) continue;
				if (b == null || b.length != n) pool[i] = b = new byte[n];
				return b;
			}
			return new byte[n];
		}
	}

	/** Unpremultiplied colour for (alpha, premultiplied colour): UNPREMUL[a << 8 | c]. */
	private static final byte[] UNPREMUL = new byte[256 * 256];

	static {
		for (int a = 1; a < 256; a++)
			for (int c = 0; c < 256; c++) UNPREMUL[a << 8 | c] = (byte) Math.min(255, (c * 255 + (a >> 1)) / a);
	}

	/** A posted frame: read into the reused buffer, straightened into a spare one, published. */
	private static synchronized void takePosted(InputStream in, int w, int h) throws IOException {
		int n = w * h * 4;
		if (body.length != n) body = new byte[n];
		int got = in.readNBytes(body, 0, n);
		if (got != n || in.read() != -1) return;
		byte[] px = spare(n);
		straighten(body, px, w, h);
		Frame old = frame;
		Frame f = new Frame(w, h, px, old == null ? 1 : old.seq + 1, content(px, w, h));
		synchronized (BUFS) {
			frame = f;
		}
		frameNanos = System.nanoTime();
		state = "running";
	}

	static JsonObject info() {
		return info;
	}

	/** The newest control state for the page (JSON). */
	static void control(String json) {
		control = json;
	}

	/** Starts or stops the renderer to match the setting. */
	static synchronized void want(boolean on) {
		wanted = on;
		if (on && server == null) start();
		else if (!on) stop();
	}

	private static Path configDir() {
		return FabricLoader.getInstance().getConfigDir().resolve("live2dhud");
	}

	private static synchronized void start() {
		try {
			root = page();
			if (root == null) {
				state = "no_page";
				return;
			}
			String exe = findBrowser();
			if (exe == null) {
				state = "no_browser";
				return;
			}
			byte[] t = new byte[16];
			new SecureRandom().nextBytes(t);
			token = HexFormat.of().formatHex(t);
			server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16);
			server.setExecutor(Executors.newFixedThreadPool(3, r -> {
				Thread th = new Thread(r, "Live2D HUD studio server");
				th.setDaemon(true);
				return th;
			}));
			server.createContext("/", Studio::handle);
			server.start();
			launch(exe);
			if (watchdog == null) {
				watchdog = new Thread(Studio::watch, "Live2D HUD studio watchdog");
				watchdog.setDaemon(true);
				watchdog.start();
				Runtime.getRuntime().addShutdownHook(new Thread(Studio::killBrowser));
			}
		} catch (Exception e) {
			state = "failed: " + e.getMessage();
			Live2DHud.LOG.warn("Live2D HUD: LangCore renderer did not start: {}", e.toString());
			stop();
		}
	}

	static synchronized void stop() {
		killBrowser();
		if (server != null) {
			server.stop(0);
			server = null;
		}
		frame = null;
		if (!state.startsWith("no_") && !state.startsWith("failed")) state = "off";
	}

	private static void killBrowser() {
		Process p = browser;
		browser = null;
		if (p == null) return;
		p.descendants().forEach(ProcessHandle::destroy);
		p.destroy();
	}

	private static synchronized void launch(String exe) throws IOException {
		killBrowser();
		killLeftovers();
		// a profile of its own per game process: a browser left behind by a crashed game cannot lock it
		long me = ProcessHandle.current().pid();
		Path profiles = configDir().resolve("browser-profiles");
		Path profile = profiles.resolve(String.valueOf(me));
		cleanProfiles(profiles, me);
		Files.createDirectories(profile);
		String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/" + token + "/index.html?mode=mc";
		List<String> cmd = new ArrayList<>(List.of(exe,
			"--headless=new",
			"--user-data-dir=" + profile.toAbsolutePath(),
			"--window-size=1400,1900",
			"--no-first-run",
			"--no-default-browser-check",
			"--disable-extensions",
			"--disable-sync",
			"--disable-background-networking",
			"--disable-background-timer-throttling",
			"--disable-renderer-backgrounding",
			"--disable-backgrounding-occluded-windows",
			"--mute-audio",
			"--hide-scrollbars",
			"--force-device-scale-factor=1",
			"--use-fake-ui-for-media-stream",
			"--enable-unsafe-swiftshader",
			"--ignore-gpu-blocklist"));
		if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux") && "root".equals(System.getProperty("user.name"))) {
			cmd.add("--no-sandbox");
		}
		cmd.add(url);
		boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		if (!windows) {
			// a tiny shell keeps watch: when the game process is gone (even killed), the browser goes too
			List<String> w = new ArrayList<>(List.of("/bin/sh", "-c",
				"g=$1; shift; \"$@\" & c=$!; trap 'kill $c 2>/dev/null; exit 0' TERM INT HUP; "
					+ "while kill -0 \"$g\" 2>/dev/null && kill -0 $c 2>/dev/null; do sleep 1; done; "
					+ "kill $c 2>/dev/null; sleep 3; kill -9 $c 2>/dev/null; exit 0",
				"live2dhud-browser", String.valueOf(me)));
			w.addAll(cmd);
			cmd = w;
		}
		ProcessBuilder pb = new ProcessBuilder(cmd);
		pb.redirectErrorStream(true);
		pb.redirectOutput(ProcessBuilder.Redirect.to(configDir().resolve("browser.log").toFile()));
		browser = pb.start();
		try {
			Files.writeString(configDir().resolve("browser.pid"), String.valueOf(browser.pid()));
		} catch (IOException ignored) {
		}
		startedNanos = System.nanoTime();
		state = "starting";
		Live2DHud.LOG.info("Live2D HUD: LangCore renderer in {}", exe);
	}

	/** A browser this mod started in an earlier game session (it crashed before stopping it). */
	private static void killLeftovers() {
		Path f = configDir().resolve("browser.pid");
		try {
			if (!Files.isRegularFile(f)) return;
			long pid = Long.parseLong(Files.readString(f).trim());
			ProcessHandle.of(pid).ifPresent(h -> {
				String cmd = h.info().commandLine().orElse("");
				if (cmd.contains("live2dhud")) {
					h.descendants().forEach(ProcessHandle::destroy);
					h.destroy();
				}
			});
			// browsers whose profile is under ours, whatever started them
			ProcessHandle.allProcesses().forEach(h -> {
				String cmd = h.info().commandLine().orElse("");
				if (cmd.contains("live2dhud") && cmd.contains("browser-profile") && cmd.contains("--headless")
					&& !cmd.contains("browser-profiles" + java.io.File.separator + ProcessHandle.current().pid())) {
					h.destroy();
				}
			});
		} catch (Exception ignored) {
		}
	}

	/** Profiles of game processes that are gone. */
	private static void cleanProfiles(Path dir, long me) {
		try (Stream<Path> s = Files.isDirectory(dir) ? Files.list(dir) : Stream.empty()) {
			for (Path p : s.toList()) {
				try {
					long pid = Long.parseLong(p.getFileName().toString());
					if (pid != me && ProcessHandle.of(pid).isEmpty()) deleteTree(p);
				} catch (NumberFormatException | IOException ignored) {
				}
			}
		} catch (IOException ignored) {
		}
		try {
			deleteTree(configDir().resolve("browser-profile")); // the shared profile of 1.2.0
		} catch (IOException ignored) {
		}
	}

	/** Restarts the browser when it died or stopped sending frames; gives up after a few tries. */
	private static void watch() {
		while (true) {
			try {
				Thread.sleep(2000);
			} catch (InterruptedException e) {
				return;
			}
			synchronized (Studio.class) {
				if (!wanted || server == null) continue;
				long now = System.nanoTime();
				boolean dead = browser == null || !browser.isAlive();
				boolean stalled = now - Math.max(startedNanos, frameNanos) > 25_000_000_000L;
				if (live()) state = "running";
				if (!dead && !stalled) continue;
				if (now - restartWindow > 300_000_000_000L) {
					restartWindow = now;
					restarts = 0;
				}
				if (++restarts > 3) {
					state = "failed: " + (dead ? "browser exited" : "no frames");
					Live2DHud.LOG.warn("Live2D HUD: LangCore renderer stopped ({}), using the classic one", state);
					stop();
					continue;
				}
				try {
					String exe = findBrowser();
					if (exe != null) launch(exe);
				} catch (IOException e) {
					state = "failed: " + e.getMessage();
				}
			}
		}
	}

	// ------------------------------------------------------------------ files

	/** The unpacked page: live2d/studio/, or live2d/studio.zip unpacked into config/live2dhud/studio/. */
	private static Path page() throws IOException {
		Path dir = Hud.folder().resolve("studio");
		if (Files.isRegularFile(dir.resolve("index.html"))) return dir;
		Path zip = Hud.folder().resolve("studio.zip");
		if (!Files.isRegularFile(zip)) {
			String env = System.getenv("LIVE2D_STUDIO");
			if (env != null && Files.isRegularFile(Path.of(env, "index.html"))) return Path.of(env);
			return null;
		}
		String stamp = Files.size(zip) + "-" + Files.getLastModifiedTime(zip).toMillis();
		Path out = configDir().resolve("studio");
		Path mark = out.resolve(".unpacked");
		if (Files.isRegularFile(mark) && Files.readString(mark).equals(stamp) && Files.isRegularFile(out.resolve("index.html"))) return out;
		state = "unpacking";
		deleteTree(out);
		Files.createDirectories(out);
		try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
			ZipEntry e;
			while ((e = in.getNextEntry()) != null) {
				Path p = out.resolve(e.getName()).normalize();
				if (!p.startsWith(out)) continue; // no ../ entries
				if (e.isDirectory()) {
					Files.createDirectories(p);
				} else {
					Files.createDirectories(p.getParent());
					Files.copy(in, p, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
		Files.writeString(mark, stamp);
		return out;
	}

	private static void deleteTree(Path dir) throws IOException {
		if (!Files.exists(dir)) return;
		try (Stream<Path> s = Files.walk(dir)) {
			for (Path p : s.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) Files.deleteIfExists(p);
		}
	}

	/** Chrome, Edge, Chromium or Brave: the setting first, then the usual places. */
	static String findBrowser() {
		String set = Live2DHud.cfg != null ? Live2DHud.cfg.browser : null;
		if (set != null && !set.isBlank() && Files.isRegularFile(Path.of(set.trim()))) return set.trim();
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String home = System.getProperty("user.home", "");
		List<String> c = new ArrayList<>();
		if (os.contains("mac")) {
			for (String base : new String[]{"/Applications", home + "/Applications"}) {
				c.add(base + "/Google Chrome.app/Contents/MacOS/Google Chrome");
				c.add(base + "/Microsoft Edge.app/Contents/MacOS/Microsoft Edge");
				c.add(base + "/Chromium.app/Contents/MacOS/Chromium");
				c.add(base + "/Brave Browser.app/Contents/MacOS/Brave Browser");
				c.add(base + "/Google Chrome Canary.app/Contents/MacOS/Google Chrome Canary");
			}
		} else if (os.contains("win")) {
			for (String env : new String[]{"ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA"}) {
				String base = System.getenv(env);
				if (base == null) continue;
				c.add(base + "\\Google\\Chrome\\Application\\chrome.exe");
				c.add(base + "\\Microsoft\\Edge\\Application\\msedge.exe");
				c.add(base + "\\BraveSoftware\\Brave-Browser\\Application\\brave.exe");
				c.add(base + "\\Chromium\\Application\\chrome.exe");
			}
		} else {
			String path = System.getenv("PATH");
			if (path != null) {
				for (String d : path.split(":")) {
					for (String n : new String[]{"google-chrome", "google-chrome-stable", "chromium", "chromium-browser", "microsoft-edge", "brave-browser"}) {
						c.add(d + "/" + n);
					}
				}
			}
		}
		for (String p : c) if (Files.isRegularFile(Path.of(p)) && Files.isExecutable(Path.of(p))) return p;
		return null;
	}

	// ------------------------------------------------------------------ HTTP

	private static final Map<String, String> TYPES = Map.ofEntries(
		Map.entry("html", "text/html; charset=utf-8"),
		Map.entry("js", "text/javascript; charset=utf-8"),
		Map.entry("mjs", "text/javascript; charset=utf-8"),
		Map.entry("css", "text/css; charset=utf-8"),
		Map.entry("json", "application/json"),
		Map.entry("wasm", "application/wasm"),
		Map.entry("png", "image/png"),
		Map.entry("webp", "image/webp"),
		Map.entry("jpg", "image/jpeg"),
		Map.entry("svg", "image/svg+xml"),
		Map.entry("task", "application/octet-stream"),
		Map.entry("webmanifest", "application/manifest+json"),
		Map.entry("woff2", "font/woff2"),
		Map.entry("txt", "text/plain; charset=utf-8"),
		Map.entry("zip", "application/zip"));

	private static void handle(HttpExchange x) throws IOException {
		try (x) {
			String path = x.getRequestURI().getRawPath();
			String prefix = "/" + token + "/";
			if (token == null || !path.startsWith(prefix)) {
				send(x, 404, "text/plain", new byte[0]);
				return;
			}
			String rest = URLDecoder.decode(path.substring(prefix.length()), StandardCharsets.UTF_8);
			String method = x.getRequestMethod();
			switch (rest) {
				case "mc/packs" -> {
					send(x, 200, "application/json", packs().getBytes(StandardCharsets.UTF_8));
					return;
				}
				case "mc/control" -> {
					send(x, 200, "application/json", control.getBytes(StandardCharsets.UTF_8));
					return;
				}
				case "mc/frame" -> {
					if (!method.equals("POST")) break;
					Map<String, String> q = query(x.getRequestURI().getRawQuery());
					int w = parse(q.get("w")), h = parse(q.get("h"));
					try (InputStream in = x.getRequestBody()) {
						if (w > 0 && h > 0 && (long) w * h <= 16_000_000L) takePosted(in, w, h);
						else in.readAllBytes();
					}
					String cam = q.get("cam");
					if (cam != null) camStatus = cam;
					loadState = parse(q.get("load"));
					send(x, 200, "application/json", control.getBytes(StandardCharsets.UTF_8));
					return;
				}
				case "mc/info" -> {
					if (!method.equals("POST")) break;
					try (InputStream in = x.getRequestBody()) {
						JsonElement e = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
						if (e.isJsonObject()) info = e.getAsJsonObject();
					} catch (Exception ignored) {
					}
					send(x, 200, "application/json", "{}".getBytes(StandardCharsets.UTF_8));
					return;
				}
				default -> {
				}
			}
			Path file;
			if (rest.startsWith("characters/")) {
				String sub = rest.substring("characters/".length());
				int slash = sub.indexOf('/');
				Path pack = slash > 0 ? packDir(sub.substring(0, slash)) : null;
				file = pack == null ? null : safe(pack, sub.substring(slash + 1));
			} else if (rest.startsWith("acc/")) {
				file = safe(Hud.folder().resolve("accessories"), rest.substring(4));
			} else {
				file = safe(root, rest.isEmpty() ? "index.html" : rest);
			}
			if (file == null || !Files.isRegularFile(file)) {
				send(x, 404, "text/plain", new byte[0]);
				return;
			}
			String name = file.getFileName().toString();
			String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
			x.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
			x.getResponseHeaders().set("Cache-Control", "no-cache");
			x.sendResponseHeaders(200, Files.size(file));
			try (OutputStream out = x.getResponseBody()) {
				Files.copy(file, out);
			}
		} catch (Exception e) {
			Live2DHud.LOG.debug("Live2D HUD: studio request failed: {}", e.toString());
		}
	}

	/**
	 * WebGL's readPixels gives rows bottom-up with colours premultiplied by alpha; the game's textures want rows
	 * top-down and straight alpha (done here, on the server thread, not the render thread).
	 */
	static void straighten(byte[] in, byte[] out, int w, int h) {
		int stride = w * 4;
		byte[] lut = UNPREMUL;
		for (int y = 0; y < h; y++) {
			int src = (h - 1 - y) * stride, dst = y * stride;
			for (int x = 0; x < stride; x += 4) {
				int i = src + x, o = dst + x;
				int a = in[i + 3] & 0xFF;
				if (a == 255) {
					out[o] = in[i];
					out[o + 1] = in[i + 1];
					out[o + 2] = in[i + 2];
				} else if (a == 0) {
					out[o] = 0;
					out[o + 1] = 0;
					out[o + 2] = 0;
				} else {
					int k = a << 8;
					out[o] = lut[k | in[i] & 0xFF];
					out[o + 1] = lut[k | in[i + 1] & 0xFF];
					out[o + 2] = lut[k | in[i + 2] & 0xFF];
				}
				out[o + 3] = (byte) a;
			}
		}
	}

	private static Path safe(Path base, String rel) {
		if (base == null) return null;
		Path p = base.resolve(rel).normalize();
		return p.startsWith(base.normalize()) ? p : null;
	}

	private static void send(HttpExchange x, int code, String type, byte[] body) throws IOException {
		x.getResponseHeaders().set("Content-Type", type);
		x.getResponseHeaders().set("Cache-Control", "no-store");
		x.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
		if (body.length > 0) {
			try (OutputStream out = x.getResponseBody()) {
				out.write(body);
			}
		}
	}

	private static Map<String, String> query(String raw) {
		Map<String, String> m = new java.util.HashMap<>();
		if (raw == null) return m;
		for (String kv : raw.split("&")) {
			int i = kv.indexOf('=');
			if (i > 0) m.put(kv.substring(0, i), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
		}
		return m;
	}

	private static int parse(String s) {
		try {
			return s == null ? 0 : Integer.parseInt(s);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** A character's pack folder (the one with pack.json + rig.json). */
	private static Path packFolder(Path character) {
		Path inner = character.resolve("character-pack");
		return Files.isRegularFile(inner.resolve("pack.json")) ? inner : Files.isRegularFile(character.resolve("pack.json")) ? character : null;
	}

	/** [{folder, pack}] for every character that has a pack.json. */
	private static String packs() {
		JsonArray out = new JsonArray();
		for (Path c : Hud.characters()) {
			Path p = packFolder(c);
			if (p == null) continue;
			try {
				JsonObject o = new JsonObject();
				o.addProperty("folder", c.getFileName().toString());
				o.add("pack", JsonParser.parseString(Files.readString(p.resolve("pack.json"), StandardCharsets.UTF_8)));
				out.add(o);
			} catch (Exception ignored) {
			}
		}
		return GSON.toJson(out);
	}

	/** The pack folder of the character whose pack id (or folder name) is {@code id}. */
	private static Path packDir(String id) {
		for (Path c : Hud.characters()) {
			Path p = packFolder(c);
			if (p == null) continue;
			if (c.getFileName().toString().equals(id)) return p;
			try {
				JsonObject o = JsonParser.parseString(Files.readString(p.resolve("pack.json"), StandardCharsets.UTF_8)).getAsJsonObject();
				if (o.has("id") && id.equals(o.get("id").getAsString())) return p;
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ accessories

	/** One accessory the player can wear: the page's built-in ones and PNGs in live2d/accessories/. */
	record Accessory(String key, String name, String src, String anchor, float x, float y, float size, int w, int h) {
	}

	/** Built-in accessories (from the page's mc/accessories/index.json) and the player's own. */
	static List<Accessory> accessories() {
		List<Accessory> out = new ArrayList<>();
		if (root != null) {
			try {
				JsonArray a = JsonParser.parseString(Files.readString(root.resolve("mc/accessories/index.json"), StandardCharsets.UTF_8)).getAsJsonArray();
				boolean ko = net.minecraft.client.Minecraft.getInstance().options.languageCode.startsWith("ko");
				for (JsonElement e : a) {
					JsonObject o = e.getAsJsonObject();
					JsonObject pl = o.getAsJsonObject("placement");
					String name = ko && o.has("ko") ? o.get("ko").getAsString() : o.get("name").getAsString();
					out.add(new Accessory(o.get("key").getAsString(), name, o.get("src").getAsString(), o.get("anchor").getAsString(),
						pl.get("x").getAsFloat(), pl.get("y").getAsFloat(), pl.get("size").getAsFloat(), o.get("width").getAsInt(), o.get("height").getAsInt()));
				}
			} catch (Exception ignored) {
			}
		}
		Path dir = Hud.folder().resolve("accessories");
		if (Files.isDirectory(dir)) {
			try (Stream<Path> s = Files.list(dir)) {
				for (Path p : s.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")).sorted().toList()) {
					String file = p.getFileName().toString();
					String base = file.substring(0, file.length() - 4);
					// head_hat.png sits on the head, body_badge.png on the chest, float_star.png floats beside the head
					String anchor = base.startsWith("body_") ? "body" : base.startsWith("float_") ? "float" : "head";
					int[] wh = pngSize(p);
					float size = anchor.equals("head") ? 2.2F : anchor.equals("body") ? 0.9F : 1.5F;
					out.add(new Accessory("user:" + file, base, "acc/" + file, anchor, 0, 0, size, wh[0], wh[1]));
				}
			} catch (IOException ignored) {
			}
		}
		return out;
	}

	private static int[] pngSize(Path p) {
		try (InputStream in = Files.newInputStream(p)) {
			byte[] h = in.readNBytes(24);
			if (h.length == 24) {
				int w = ((h[16] & 0xFF) << 24) | ((h[17] & 0xFF) << 16) | ((h[18] & 0xFF) << 8) | (h[19] & 0xFF);
				int hh = ((h[20] & 0xFF) << 24) | ((h[21] & 0xFF) << 16) | ((h[22] & 0xFF) << 8) | (h[23] & 0xFF);
				if (w > 0 && hh > 0) return new int[]{w, hh};
			}
		} catch (IOException ignored) {
		}
		return new int[]{256, 256};
	}

	/** The poses the page offers (fallback list before it said). */
	static List<String> poses() {
		List<String> out = new ArrayList<>();
		JsonObject i = info;
		if (i != null && i.has("poses")) for (JsonElement e : i.getAsJsonArray("poses")) out.add(e.getAsString());
		if (out.isEmpty()) out.addAll(List.of("stand", "desk", "wave", "cheer", "think", "hips"));
		return out;
	}

	/** [id, name] of the loaded character's expressions. */
	static List<String[]> expressions() {
		List<String[]> out = new ArrayList<>();
		JsonObject i = info;
		if (i != null && i.has("expressions")) {
			for (JsonElement e : i.getAsJsonArray("expressions")) {
				JsonObject o = e.getAsJsonObject();
				out.add(new String[]{o.get("id").getAsString(), o.has("name") ? o.get("name").getAsString() : o.get("id").getAsString()});
			}
		}
		if (out.isEmpty()) out.add(new String[]{"default", "default"});
		return out;
	}
}
