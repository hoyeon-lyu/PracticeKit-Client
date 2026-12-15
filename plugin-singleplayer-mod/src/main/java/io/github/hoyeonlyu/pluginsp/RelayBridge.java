package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * Your own relay when this network blocks the relay's port (dorm / school networks often only let 80/443 out).
 * Direction is turned around: this computer opens a Pinggy tunnel over port 443, and the tunnel's (changing) address
 * is handed to relay.js through ntfy.sh, encrypted with the relay's secret. relay.js then forwards each player to it.
 * Players keep using the relay's fixed address.
 */
public final class RelayBridge implements PublicTunnel {
	/** opens the tunnel that relay.js connects to, telling every (new) address to the callback */
	public interface Inner {
		PublicTunnel open(int localPort, Consumer<String> log, Consumer<String> onAddress) throws IOException;
	}

	static final String DEFAULT_NTFY = "https://ntfy.sh";

	private final String relayAddress;
	private final String token;
	private final String ntfy;
	private final Consumer<String> log;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private volatile @Nullable PublicTunnel inner;
	private volatile boolean closed;

	private RelayBridge(String relayAddress, String token, String ntfy, Consumer<String> log) {
		this.relayAddress = relayAddress;
		this.token = token;
		this.ntfy = ntfy;
		this.log = log;
	}

	public static RelayBridge open(String relayAddress, String token, int localPort, Consumer<String> log) throws IOException {
		return open(relayAddress, token, localPort, log, PinggyTunnel::open, DEFAULT_NTFY);
	}

	static RelayBridge open(String relayAddress, String token, int localPort, Consumer<String> log, Inner factory, String ntfy) throws IOException {
		RelayBridge b = new RelayBridge(relayAddress, token, ntfy, log);
		b.inner = factory.open(localPort, log, b::announce);
		return b;
	}

	/** sends the tunnel address to relay.js (in the background, retried) */
	private void announce(String address) {
		Thread t = new Thread(() -> {
			int wait = 2;
			for (int attempt = 0; attempt < 6 && !closed; attempt++) {
				try {
					publish(address);
					log.accept("[PluginSP] 내 중계 서버로 우회 연결 경로를 보냈어요 (443 포트 경유).");
					return;
				} catch (IOException | GeneralSecurityException e) {
					if (attempt == 5) log.accept("[PluginSP] 내 중계 서버에 연결 경로를 보내지 못했어요: " + e.getMessage());
				} catch (InterruptedException e) {
					return;
				}
				try {
					Thread.sleep(wait * 1000L);
				} catch (InterruptedException e) {
					return;
				}
				wait = Math.min(30, wait * 2);
			}
		}, "PluginSP-RelayBridge");
		t.setDaemon(true);
		t.start();
	}

	private void publish(String address) throws IOException, InterruptedException, GeneralSecurityException {
		String body = seal(token, "v1|" + System.currentTimeMillis() + "|" + address);
		HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(ntfy + "/" + topic(token)))
				.header("User-Agent", "PluginSP-relay").header("Content-Type", "text/plain")
				.timeout(Duration.ofSeconds(15)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
			HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() / 100 != 2) throw new IOException("ntfy " + res.statusCode());
	}

	// ------------------------------------------------------------------ shared with relay.js

	static String topic(String token) {
		return "pluginsp-" + sha256Hex("pluginsp-relay-topic|" + token).substring(0, 32);
	}

	/** AES-256-GCM, key = SHA-256("pluginsp-relay-key|" + token); base64(iv | ciphertext | tag) */
	static String seal(String token, String plain) throws GeneralSecurityException {
		byte[] iv = new byte[12];
		new SecureRandom().nextBytes(iv);
		Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
		c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(sha256("pluginsp-relay-key|" + token), "AES"), new GCMParameterSpec(128, iv));
		byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
		byte[] out = new byte[iv.length + ct.length];
		System.arraycopy(iv, 0, out, 0, iv.length);
		System.arraycopy(ct, 0, out, iv.length, ct.length);
		return Base64.getEncoder().encodeToString(out);
	}

	private static byte[] sha256(String s) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String sha256Hex(String s) {
		return HexFormat.of().formatHex(sha256(s));
	}

	@Override
	public String address() {
		return relayAddress;
	}

	@Override
	public int reusablePort() {
		return 0;
	}

	@Override
	public String provider() {
		return "relay-443";
	}

	@Override
	public void close() {
		closed = true;
		PublicTunnel t = inner;
		if (t != null) t.close();
	}
}
