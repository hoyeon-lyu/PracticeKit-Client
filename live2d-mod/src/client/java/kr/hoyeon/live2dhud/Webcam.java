package kr.hoyeon.live2dhud;

import net.fabricmc.loader.api.FabricLoader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Webcam face tracking. OpenCV (about 110 MB, every platform's native library in one jar) is downloaded from Maven
 * Central the first time the webcam is switched on and kept in config/live2dhud/. The tracker class is loaded by its
 * own class loader with that jar; it reports the head's tilt, turn and nod, which are smoothed here and measured
 * against the pose the player had when tracking started (or when "recenter" was pressed).
 */
final class Webcam {
	private static final String OPENCV = "4.9.0-0";
	private static final String OPENCV_URL = "https://repo1.maven.org/maven2/org/openpnp/opencv/" + OPENCV + "/opencv-" + OPENCV + ".jar";

	private static final float[] raw = new float[6];
	private static final AtomicBoolean running = new AtomicBoolean();
	private static volatile String state = "off";
	private static volatile int downloadPercent = -1;
	private static Thread thread;
	private static ClassLoader loader;
	private static boolean nativeLoaded;

	// smoothed, relative to the neutral pose
	static float roll, yaw, pitch, x, y, seen;
	private static float baseRoll, baseYaw, basePitch = 0.55F, baseX, baseY;
	private static int calibrating;
	private static long lastNanos;

	private Webcam() {
	}

	/** "off", "downloading", "loading", "opening", "running", "no_camera", "no_frames" or "error:...". */
	static String state() {
		return state;
	}

	static int downloadPercent() {
		return downloadPercent;
	}

	static boolean active() {
		return running.get() && "running".equals(state);
	}

	static synchronized void set(boolean on, int camera) {
		if (!on) {
			running.set(false);
			if (thread != null) thread.interrupt();
			thread = null;
			state = "off";
			return;
		}
		if (thread != null && thread.isAlive()) return;
		running.set(true);
		Consumer<String> status = s -> state = s;
		thread = new Thread(() -> start(camera, status), "Live2D HUD webcam");
		thread.setDaemon(true);
		thread.start();
	}

	/** Restarts with another camera. */
	static synchronized void restart(int camera) {
		set(false, camera);
		set(true, camera);
	}

	static void recenter() {
		calibrating = 20;
	}

	private static void start(int camera, Consumer<String> status) {
		try {
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("live2dhud");
			Files.createDirectories(dir);
			Path jar = dir.resolve("opencv-" + OPENCV + ".jar");
			if (!Files.isRegularFile(jar)) download(jar, status);
			if (!running.get()) return;
			Path model = dir.resolve("face_detection_yunet_2023mar.onnx");
			if (!Files.isRegularFile(model)) {
				try (InputStream in = Webcam.class.getResourceAsStream("/assets/live2dhud/cam/face_detection_yunet_2023mar.onnx")) {
					if (in == null) throw new IOException("the face model is missing from the mod");
					Files.copy(in, model, StandardCopyOption.REPLACE_EXISTING);
				}
			}
			status.accept("loading");
			Class<?> tracker;
			synchronized (Webcam.class) {
				if (loader == null) loader = new TrackerLoader(jar, Webcam.class.getClassLoader());
				tracker = loader.loadClass("kr.hoyeon.live2dhud.cam.FaceTracker");
				if (!nativeLoaded) {
					tracker.getMethod("loadNative").invoke(null);
					nativeLoaded = true;
				}
			}
			calibrating = 20;
			Runnable r = (Runnable) tracker.getConstructor(int.class, String.class, float[].class, AtomicBoolean.class, Consumer.class)
				.newInstance(camera, model.toAbsolutePath().toString(), raw, running, status);
			r.run();
			if ("running".equals(state)) status.accept("off");
		} catch (Throwable t) {
			Throwable c = t.getCause() != null ? t.getCause() : t;
			Live2DHud.LOG.warn("Live2D HUD webcam: {}", c.toString());
			status.accept("error:" + (c.getMessage() != null ? c.getMessage() : c.getClass().getSimpleName()));
			running.set(false);
		}
	}

	private static void download(Path jar, Consumer<String> status) throws Exception {
		status.accept("downloading");
		downloadPercent = 0;
		HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
		String sha1 = http.send(HttpRequest.newBuilder(URI.create(OPENCV_URL + ".sha1")).build(), HttpResponse.BodyHandlers.ofString())
			.body().trim().split("\\s+")[0];
		HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(URI.create(OPENCV_URL)).build(), HttpResponse.BodyHandlers.ofInputStream());
		if (res.statusCode() != 200) throw new IOException("OpenCV download: HTTP " + res.statusCode());
		long total = res.headers().firstValueAsLong("Content-Length").orElse(110_000_000L);
		Path part = jar.resolveSibling(jar.getFileName() + ".part");
		MessageDigest md = MessageDigest.getInstance("SHA-1");
		try (InputStream in = res.body(); var outFile = Files.newOutputStream(part)) {
			byte[] buf = new byte[1 << 16];
			long done = 0;
			int n;
			while ((n = in.read(buf)) > 0) {
				if (!running.get()) throw new IOException("cancelled");
				outFile.write(buf, 0, n);
				md.update(buf, 0, n);
				done += n;
				downloadPercent = (int) Math.min(99, done * 100 / Math.max(1, total));
			}
		}
		String got = HexFormat.of().formatHex(md.digest());
		if (!got.equalsIgnoreCase(sha1)) {
			Files.deleteIfExists(part);
			throw new IOException("OpenCV download is damaged (checksum)");
		}
		Files.move(part, jar, StandardCopyOption.REPLACE_EXISTING);
		downloadPercent = 100;
	}

	/** Every frame: smooths the tracker's numbers into the values the HUD uses. */
	static void update(boolean mirror) {
		long now = System.nanoTime();
		float dt = lastNanos == 0 ? 0 : Math.min(0.1F, (now - lastNanos) / 1e9F);
		lastNanos = now;
		float r, yw, p, fx, fy, s;
		synchronized (raw) {
			r = raw[0];
			yw = raw[1];
			p = raw[2];
			fx = raw[3];
			fy = raw[4];
			s = raw[5];
		}
		boolean ok = active() && s > 0;
		if (ok && calibrating > 0) {
			// the neutral pose: the first frames after starting or recentering
			float k = calibrating == 20 ? 1 : 0.25F;
			baseRoll += (r - baseRoll) * k;
			baseYaw += (yw - baseYaw) * k;
			basePitch += (p - basePitch) * k;
			baseX += (fx - baseX) * k;
			baseY += (fy - baseY) * k;
			calibrating--;
		}
		float m = mirror ? -1 : 1;
		float tRoll = ok ? m * (r - baseRoll) : 0, tYaw = ok ? m * (yw - baseYaw) : 0, tPitch = ok ? (p - basePitch) : 0;
		float tx = ok ? m * (fx - baseX) : 0, ty = ok ? fy - baseY : 0;
		float a = 1 - (float) Math.exp(-dt * 14); // about 70 ms to follow
		roll += (tRoll - roll) * a;
		yaw += (tYaw - yaw) * a;
		pitch += (tPitch - pitch) * a;
		x += (tx - x) * a;
		y += (ty - y) * a;
		seen += ((ok ? 1 : 0) - seen) * a;
	}

	/**
	 * Loads the tracker (kr.hoyeon.live2dhud.cam.*, read from the mod's own jar) and OpenCV (org.opencv.*, nu.pattern.*
	 * from the downloaded jar) itself; everything else comes from the game.
	 */
	private static final class TrackerLoader extends URLClassLoader {
		private final ClassLoader mod;

		TrackerLoader(Path opencv, ClassLoader mod) throws IOException {
			super(new URL[]{opencv.toUri().toURL()}, mod);
			this.mod = mod;
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			synchronized (getClassLoadingLock(name)) {
				Class<?> c = findLoadedClass(name);
				if (c == null) {
					if (name.startsWith("kr.hoyeon.live2dhud.cam.")) {
						try (InputStream in = mod.getResourceAsStream(name.replace('.', '/') + ".class")) {
							if (in == null) throw new ClassNotFoundException(name);
							ByteArrayOutputStream bytes = new ByteArrayOutputStream();
							in.transferTo(bytes);
							byte[] b = bytes.toByteArray();
							c = defineClass(name, b, 0, b.length);
						} catch (IOException e) {
							throw new ClassNotFoundException(name, e);
						}
					} else if (name.startsWith("org.opencv.") || name.startsWith("nu.pattern.")) {
						c = findClass(name);
					} else {
						return super.loadClass(name, resolve);
					}
				}
				if (resolve) resolveClass(c);
				return c;
			}
		}
	}

	static String describe() {
		String s = state;
		if (s.equals("downloading")) return "downloading " + Math.max(0, downloadPercent) + "%";
		return s.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
	}

	@SuppressWarnings("unused")
	private static String utf8(byte[] b) {
		return new String(b, StandardCharsets.UTF_8);
	}
}
