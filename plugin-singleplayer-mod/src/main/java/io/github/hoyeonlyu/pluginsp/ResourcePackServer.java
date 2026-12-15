package io.github.hoyeonlyu.pluginsp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Hands one resource pack zip to players over plain HTTP. Only GET/HEAD of exactly "/&lt;sha1&gt;.zip" is answered;
 * everything else gets 404. A pack folder is zipped first (sorted entries, fixed timestamps, so the same
 * content always gives the same SHA-1 and players only re-download after a real change).
 */
public final class ResourcePackServer implements AutoCloseable {
	private static final int MAX_CLIENTS = 16;

	private final Path zip;
	private final String sha1;
	private final ServerSocket socket;
	private final ExecutorService pool;
	private final AtomicInteger active = new AtomicInteger();
	private volatile boolean closed;

	private ResourcePackServer(Path zip, String sha1, boolean lan) throws IOException {
		this.zip = zip;
		this.sha1 = sha1;
		this.socket = new ServerSocket();
		this.socket.setReuseAddress(true);
		this.socket.bind(lan ? new InetSocketAddress(0) : new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 16);
		this.pool = Executors.newFixedThreadPool(4, r -> {
			Thread t = new Thread(r, "PluginSP-PackHttp");
			t.setDaemon(true);
			return t;
		});
		Thread accept = new Thread(this::acceptLoop, "PluginSP-PackHttp-Accept");
		accept.setDaemon(true);
		accept.start();
	}

	/**
	 * @param source a .zip file or a folder with pack.mcmeta in it
	 * @param buildDir where the zipped copy of a folder is kept
	 */
	public static ResourcePackServer start(Path source, Path buildDir, boolean lan) throws IOException {
		Path zip = Files.isDirectory(source) ? zipFolder(source, buildDir) : source;
		if (!Files.isRegularFile(zip)) throw new IOException("리소스팩 파일이 없어요: " + source.getFileName());
		return new ResourcePackServer(zip, sha1(zip), lan);
	}

	public int port() {
		return socket.getLocalPort();
	}

	public String sha1() {
		return sha1;
	}

	public String path() {
		return "/" + sha1 + ".zip";
	}

	private void acceptLoop() {
		while (!closed) {
			try {
				Socket s = socket.accept();
				if (active.get() >= MAX_CLIENTS) {
					s.close();
					continue;
				}
				active.incrementAndGet();
				pool.execute(() -> {
					try (s) {
						handle(s);
					} catch (IOException ignored) {
					} finally {
						active.decrementAndGet();
					}
				});
			} catch (IOException e) {
				if (!closed) PluginSp.LOGGER.warn("Resource pack server accept failed", e);
			}
		}
	}

	private void handle(Socket s) throws IOException {
		s.setSoTimeout(15000);
		BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
		String request = in.readLine();
		if (request == null) return;
		// skip headers (bounded)
		for (int i = 0; i < 100; i++) {
			String h = in.readLine();
			if (h == null || h.isEmpty()) break;
		}
		String[] parts = request.split(" ");
		OutputStream out = s.getOutputStream();
		boolean head = parts.length >= 2 && parts[0].equals("HEAD");
		boolean get = parts.length >= 2 && parts[0].equals("GET");
		String target = parts.length >= 2 ? parts[1] : "";
		int q = target.indexOf('?');
		if (q >= 0) target = target.substring(0, q);
		if (!(get || head) || !target.equals(path())) {
			out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
			out.flush();
			return;
		}
		long size = Files.size(zip);
		out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: " + size + "\r\nConnection: close\r\n\r\n")
			.getBytes(StandardCharsets.ISO_8859_1));
		if (get) {
			s.setSoTimeout(0);
			try (InputStream f = Files.newInputStream(zip)) {
				f.transferTo(out);
			}
		}
		out.flush();
	}

	@Override
	public void close() {
		closed = true;
		try {
			socket.close();
		} catch (IOException ignored) {
		}
		pool.shutdownNow();
	}

	// ------------------------------------------------------------------ zip / hash

	static Path zipFolder(Path folder, Path buildDir) throws IOException {
		if (!Files.isRegularFile(folder.resolve("pack.mcmeta"))) throw new IOException(folder.getFileName() + " 폴더에 pack.mcmeta가 없어요.");
		Files.createDirectories(buildDir);
		Path out = buildDir.resolve(folder.getFileName() + ".zip");
		Path tmp = buildDir.resolve(folder.getFileName() + ".zip.tmp");
		List<Path> files = new ArrayList<>();
		try (Stream<Path> st = Files.walk(folder)) {
			st.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().equals(".DS_Store")).forEach(files::add);
		}
		files.sort((a, b) -> folder.relativize(a).toString().replace('\\', '/').compareTo(folder.relativize(b).toString().replace('\\', '/')));
		try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(tmp))) {
			for (Path f : files) {
				ZipEntry e = new ZipEntry(folder.relativize(f).toString().replace('\\', '/'));
				e.setTime(315532800000L); // 1980-01-01, constant so the SHA-1 only depends on content
				z.putNextEntry(e);
				Files.copy(f, z);
				z.closeEntry();
			}
		}
		Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return out;
	}

	public static String sha1(Path file) throws IOException {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-1");
			try (InputStream in = Files.newInputStream(file)) {
				byte[] buf = new byte[1 << 16];
				int n;
				while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
			}
			return HexFormat.of().formatHex(md.digest());
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	/** Zips and folders with pack.mcmeta in the world's resource pack folder. */
	public static List<String> candidates(Path dir) {
		List<String> out = new ArrayList<>();
		if (!Files.isDirectory(dir)) return out;
		try (Stream<Path> st = Files.list(dir)) {
			st.filter(p -> {
				String n = p.getFileName().toString();
				return !n.startsWith(".") && (n.toLowerCase().endsWith(".zip") && Files.isRegularFile(p) || Files.isRegularFile(p.resolve("pack.mcmeta")));
			}).map(p -> p.getFileName().toString()).sorted(String.CASE_INSENSITIVE_ORDER).forEach(out::add);
		} catch (IOException ignored) {
		}
		return out;
	}
}
