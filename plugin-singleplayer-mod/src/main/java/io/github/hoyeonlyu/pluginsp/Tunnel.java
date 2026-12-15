package io.github.hoyeonlyu.pluginsp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * A built-in client for bore (https://github.com/ekzhang/bore), so a local TCP port can be reached at
 * "&lt;host&gt;:&lt;port&gt;" from anywhere without installing anything. Protocol: null-delimited JSON on port 7835.
 * Client sends {"Hello":port}, server answers {"Hello":publicPort}; for each visitor the server sends
 * {"Connection":"uuid"} and the client opens a new connection, sends {"Accept":"uuid"} and pipes it to the local port.
 * Reconnects automatically (asking for the same public port) if the control connection drops.
 */
public final class Tunnel implements PublicTunnel {
	private static final int DEFAULT_CONTROL_PORT = 7835;
	private static final int MAX_FRAME = 256;
	private static final int MAX_CONNECTIONS = 64;
	private static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F-]{36}");

	private final String host;
	private final int controlPort;
	private final int localPort;
	private final Consumer<String> log;
	private final AtomicInteger connections = new AtomicInteger();
	private volatile boolean closed;
	private volatile @Nullable Socket control;
	private volatile int publicPort;

	/** @param host "bore.pub" or "my.server:7835" */
	private Tunnel(String host, int localPort, Consumer<String> log) {
		int c = host.lastIndexOf(':');
		int cp = DEFAULT_CONTROL_PORT;
		if (c > 0) {
			try {
				cp = Integer.parseInt(host.substring(c + 1));
				host = host.substring(0, c);
			} catch (NumberFormatException ignored) {
			}
		}
		this.host = host;
		this.controlPort = cp;
		this.localPort = localPort;
		this.log = log;
	}

	/**
	 * Opens the tunnel and blocks until the public port is known.
	 * @param wantedPort the public port to ask for (0 = any); falls back to any port if it's taken
	 */
	public static Tunnel open(String host, int localPort, int wantedPort, Consumer<String> log) throws IOException {
		Tunnel t = new Tunnel(host, localPort, log);
		t.connect(wantedPort);
		Thread th = new Thread(t::controlLoop, "PluginSP-Tunnel-" + localPort);
		th.setDaemon(true);
		th.start();
		return t;
	}

	public String host() {
		return host;
	}

	public int publicPort() {
		return publicPort;
	}

	@Override
	public String address() {
		return host + ":" + publicPort;
	}

	@Override
	public int reusablePort() {
		return publicPort;
	}

	@Override
	public String provider() {
		return "bore";
	}

	private void connect(int wanted) throws IOException {
		IOException last = null;
		for (int attempt = 0; attempt < 2; attempt++) {
			int ask = attempt == 0 ? wanted : 0;
			if (attempt == 1 && wanted == 0) break;
			Socket s = new Socket();
			try {
				s.connect(new InetSocketAddress(host, controlPort), 5000);
				s.setSoTimeout(5000);
				send(s.getOutputStream(), "{\"Hello\":" + ask + "}");
				JsonElement reply = JsonParser.parseString(read(s.getInputStream()));
				if (reply.isJsonObject() && reply.getAsJsonObject().has("Hello")) {
					publicPort = reply.getAsJsonObject().get("Hello").getAsInt();
					s.setSoTimeout(0);
					s.setKeepAlive(true);
					control = s;
					return;
				}
				String err = reply.isJsonObject() && reply.getAsJsonObject().has("Error") ? reply.getAsJsonObject().get("Error").getAsString()
					: reply.isJsonObject() && reply.getAsJsonObject().has("Challenge") ? "this tunnel server needs a password" : reply.toString();
				last = new IOException(err);
				s.close();
			} catch (IOException | RuntimeException e) {
				try {
					s.close();
				} catch (IOException ignored) {
				}
				last = e instanceof IOException io ? io : new IOException(e.getMessage(), e);
			}
		}
		throw last != null ? last : new IOException("tunnel failed");
	}

	private void controlLoop() {
		int backoff = 2;
		while (!closed) {
			Socket s = control;
			try {
				if (s == null) throw new IOException("not connected");
				InputStream in = s.getInputStream();
				while (!closed) {
					String frame = read(in);
					JsonElement msg = JsonParser.parseString(frame);
					if (msg.isJsonObject()) {
						JsonObject o = msg.getAsJsonObject();
						if (o.has("Connection")) {
							String id = o.get("Connection").getAsString();
							if (UUID_RE.matcher(id).matches()) accept(id);
						} else if (o.has("Error")) {
							log.accept("[터널] 서버 오류: " + o.get("Error").getAsString());
						}
					} // "Heartbeat" and anything else: nothing to do
					backoff = 2;
				}
			} catch (IOException | RuntimeException e) {
				if (closed) return;
				log.accept("[터널] 연결이 끊겼어요. " + backoff + "초 뒤 다시 연결해요.");
				try {
					Thread.sleep(backoff * 1000L);
				} catch (InterruptedException ie) {
					return;
				}
				backoff = Math.min(60, backoff * 2);
				try {
					int before = publicPort;
					connect(before);
					if (publicPort != before) log.accept("[터널] 다시 연결됨 — 주소가 바뀌었어요: " + address());
					else log.accept("[터널] 다시 연결됨: " + address());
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
				remote.connect(new InetSocketAddress(host, controlPort), 5000);
				remote.setTcpNoDelay(true);
				send(remote.getOutputStream(), "{\"Accept\":\"" + id + "\"}");
				local.connect(new InetSocketAddress("127.0.0.1", localPort), 5000);
				local.setTcpNoDelay(true);
				Thread up = pipe(local.getInputStream(), remote.getOutputStream(), remote);
				pipe(remote.getInputStream(), local.getOutputStream(), local).join();
				up.join(5000);
			} catch (IOException | InterruptedException ignored) {
			} finally {
				connections.decrementAndGet();
			}
		}, "PluginSP-Tunnel-Conn");
		t.setDaemon(true);
		t.start();
	}

	/** Copies until EOF, then half-closes the other side so the peer sees the end too. */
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
		}, "PluginSP-Tunnel-Pipe");
		t.setDaemon(true);
		t.start();
		return t;
	}

	private static void send(OutputStream out, String json) throws IOException {
		out.write(json.getBytes(StandardCharsets.UTF_8));
		out.write(0);
		out.flush();
	}

	/** Reads one null-terminated frame (byte by byte so nothing after the delimiter is consumed). */
	private static String read(InputStream in) throws IOException {
		ByteArrayOutputStream buf = new ByteArrayOutputStream();
		while (true) {
			int b = in.read();
			if (b < 0) throw new IOException("tunnel server closed the connection");
			if (b == 0) break;
			if (buf.size() >= MAX_FRAME) throw new IOException("frame too long");
			buf.write(b);
		}
		return buf.toString(StandardCharsets.UTF_8);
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
}
