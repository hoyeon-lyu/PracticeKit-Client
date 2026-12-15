package io.github.hoyeonlyu.pluginsp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Your own relay on a hosting service (e.g. Weirdhost's free Node.js server running relay.js from this mod).
 * One port carries everything: this computer keeps a control line open ("PSPR1 CONTROL token"), and for each
 * player the relay sends "CONN id"; we open "PSPR1 DATA token id" and pipe it to the local server.
 * Players join the relay's own address (e.g. join.wrd.kr:12345).
 */
public final class RelayTunnel implements PublicTunnel {
	private static final int MAX_CONNECTIONS = 64;

	private final String host;
	private final int port;
	private final String token;
	private final int localPort;
	private final Consumer<String> log;
	private final AtomicInteger connections = new AtomicInteger();
	private volatile @Nullable Socket control;
	private volatile boolean closed;

	private RelayTunnel(String host, int port, String token, int localPort, Consumer<String> log) {
		this.host = host;
		this.port = port;
		this.token = token;
		this.localPort = localPort;
		this.log = log;
	}

	/** @param address "join.wrd.kr:12345" */
	public static RelayTunnel open(String address, String token, int localPort, Consumer<String> log) throws IOException {
		int c = address.lastIndexOf(':');
		if (c <= 0) throw new IOException("중계 서버 주소는 '주소:포트' 형식이어야 해요.");
		int port;
		try {
			port = Integer.parseInt(address.substring(c + 1).trim());
		} catch (NumberFormatException e) {
			throw new IOException("중계 서버 포트가 숫자가 아니에요.");
		}
		RelayTunnel t = new RelayTunnel(address.substring(0, c).trim(), port, token, localPort, log);
		t.connect();
		Thread th = new Thread(t::controlLoop, "PluginSP-Relay");
		th.setDaemon(true);
		th.start();
		return t;
	}

	@Override
	public String address() {
		return host + ":" + port;
	}

	@Override
	public int reusablePort() {
		return 0;
	}

	@Override
	public String provider() {
		return "relay";
	}

	private void connect() throws IOException {
		Socket s = new Socket();
		try {
			s.connect(new InetSocketAddress(host, port), 8000);
			s.setSoTimeout(10000);
			s.setKeepAlive(true);
			send(s.getOutputStream(), "PSPR1 CONTROL " + token);
			String reply = readLine(s.getInputStream());
			if (!"OK".equals(reply)) throw new IOException("중계 서버가 연결을 거절했어요 (relay.js의 토큰이 다른 컴퓨터/설정 것일 수 있어요)");
			s.setSoTimeout(60000); // the relay pings every 20 s
			control = s;
		} catch (IOException e) {
			s.close();
			throw e.getMessage() != null && e.getMessage().startsWith("중계") ? e : new IOException("중계 서버(" + address() + ")에 연결할 수 없어요: " + e.getMessage());
		}
	}

	private void controlLoop() {
		int backoff = 2;
		while (!closed) {
			Socket s = control;
			try {
				if (s == null) throw new IOException("not connected");
				InputStream in = s.getInputStream();
				while (!closed) {
					String line = readLine(in);
					if (line.startsWith("CONN ")) {
						String id = line.substring(5).trim();
						if (id.matches("[0-9a-f]{16}")) accept(id);
					}
					backoff = 2;
				}
			} catch (IOException e) {
				if (closed) return;
				log.accept("[PluginSP] 중계 서버 연결이 끊겼어요. " + backoff + "초 뒤 다시 연결해요.");
				try {
					Thread.sleep(backoff * 1000L);
				} catch (InterruptedException ie) {
					return;
				}
				backoff = Math.min(60, backoff * 2);
				try {
					connect();
					log.accept("[PluginSP] 중계 서버에 다시 연결됐어요: " + address());
				} catch (IOException ex) {
					control = null;
				}
			}
		}
	}

	private void accept(String id) {
		if (connections.get() >= MAX_CONNECTIONS) return;
		connections.incrementAndGet();
		Thread t = new Thread(() -> {
			try (Socket remote = new Socket(); Socket local = new Socket()) {
				remote.connect(new InetSocketAddress(host, port), 8000);
				remote.setTcpNoDelay(true);
				send(remote.getOutputStream(), "PSPR1 DATA " + token + " " + id);
				local.connect(new InetSocketAddress("127.0.0.1", localPort), 5000);
				local.setTcpNoDelay(true);
				Thread up = pipe(local.getInputStream(), remote.getOutputStream(), remote);
				pipe(remote.getInputStream(), local.getOutputStream(), local).join();
				up.join(30000);
			} catch (IOException | InterruptedException ignored) {
			} finally {
				connections.decrementAndGet();
			}
		}, "PluginSP-Relay-Conn");
		t.setDaemon(true);
		t.start();
	}

	private static Thread pipe(InputStream from, OutputStream to, Socket toSocket) {
		Thread t = new Thread(() -> {
			byte[] buf = new byte[32 * 1024];
			try {
				int n;
				while ((n = from.read(buf)) > 0) {
					to.write(buf, 0, n);
					to.flush();
				}
			} catch (IOException ignored) {
			} finally {
				try {
					toSocket.shutdownOutput();
				} catch (IOException ignored) {
				}
			}
		}, "PluginSP-Relay-Pipe");
		t.setDaemon(true);
		t.start();
		return t;
	}

	private static void send(OutputStream out, String line) throws IOException {
		out.write((line + "\n").getBytes(StandardCharsets.ISO_8859_1));
		out.flush();
	}

	/** one '\n'-terminated line, read byte by byte so nothing after it is consumed */
	private static String readLine(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		while (true) {
			int c = in.read();
			if (c < 0) throw new IOException("relay closed the connection");
			if (c == '\n') break;
			if (b.size() > 200) throw new IOException("line too long");
			b.write(c);
		}
		return b.toString(StandardCharsets.ISO_8859_1).trim();
	}

	@Override
	public void close() {
		closed = true;
		Socket s = control;
		if (s != null) {
			try {
				s.close();
			} catch (IOException ignored) {
			}
		}
	}

	// ------------------------------------------------------------------ relay.js

	/** A new random secret for this computer's relay. */
	public static String newToken() {
		byte[] b = new byte[18];
		new SecureRandom().nextBytes(b);
		return HexFormat.of().formatHex(b);
	}

	/** Writes relay.js (with the secret filled in) to {@code dir} and returns its path. */
	public static Path writeRelayScript(Path dir, String token) throws IOException {
		if (!token.matches("[0-9a-f]{16,64}")) throw new IOException("bad token");
		String template;
		try (InputStream in = RelayTunnel.class.getResourceAsStream("/pluginsp/relay.js")) {
			if (in == null) throw new IOException("relay.js template missing");
			template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		Files.createDirectories(dir);
		Path out = dir.resolve("relay.js");
		Files.writeString(out, template.replace("__TOKEN__", token), StandardCharsets.UTF_8);
		// some hosts (Weirdhost) start every file with ts-node, which breaks on TypeScript 7: pin TypeScript 5
		try (InputStream in = RelayTunnel.class.getResourceAsStream("/pluginsp/relay-package.json")) {
			if (in == null) throw new IOException("relay-package.json template missing");
			Files.write(dir.resolve("package.json"), in.readAllBytes());
		}
		return out;
	}
}
