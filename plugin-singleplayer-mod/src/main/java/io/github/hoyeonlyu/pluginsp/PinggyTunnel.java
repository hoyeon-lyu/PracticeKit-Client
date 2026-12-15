package io.github.hoyeonlyu.pluginsp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Public address through Pinggy (https://pinggy.io) using the ssh client that comes with macOS / Windows 10+:
 * {@code ssh -p 443 -R0:127.0.0.1:PORT tcp@free.pinggy.io}. Port 443 gets through networks that block other
 * ports. Free tunnels end after 60 minutes; this reconnects by itself and reports the new address.
 */
public final class PinggyTunnel implements PublicTunnel {
	private static final Pattern URL = Pattern.compile("tcp://([A-Za-z0-9.-]+):(\\d{1,5})");
	private static final String HOST = "free.pinggy.io";

	private final int localPort;
	private final Consumer<String> log;
	private volatile @Nullable Process process;
	private volatile String address = "";
	private volatile boolean closed;
	private volatile @Nullable Consumer<String> onAddress;

	private PinggyTunnel(int localPort, Consumer<String> log) {
		this.localPort = localPort;
		this.log = log;
	}

	public static PinggyTunnel open(int localPort, Consumer<String> log) throws IOException {
		return open(localPort, log, null);
	}

	/** @param onAddress told every new address (also the first), e.g. to pass it on to your own relay */
	public static PinggyTunnel open(int localPort, Consumer<String> log, @Nullable Consumer<String> onAddress) throws IOException {
		PinggyTunnel t = new PinggyTunnel(localPort, log);
		t.onAddress = onAddress;
		t.start(true);
		return t;
	}

	@Override
	public String address() {
		return address;
	}

	@Override
	public int reusablePort() {
		return 0;
	}

	@Override
	public String provider() {
		return "pinggy";
	}

	static String sshExecutable() throws IOException {
		List<String> candidates = new ArrayList<>(List.of("/usr/bin/ssh", "/usr/local/bin/ssh", "/opt/homebrew/bin/ssh",
			"C:\\Windows\\System32\\OpenSSH\\ssh.exe"));
		String path = System.getenv("PATH");
		if (path != null) {
			for (String dir : path.split(java.io.File.pathSeparator)) {
				candidates.add(Path.of(dir, "ssh").toString());
				candidates.add(Path.of(dir, "ssh.exe").toString());
			}
		}
		for (String c : candidates) {
			try {
				if (Files.isExecutable(Path.of(c))) return c;
			} catch (RuntimeException ignored) {
			}
		}
		throw new IOException("ssh를 찾을 수 없어요 (macOS·Windows 10 이상에는 기본으로 있어요).");
	}

	/** @param first true: wait for the address and throw on failure; false: background reconnect */
	private void start(boolean first) throws IOException {
		Path knownHosts = PluginSp.root().resolve("ssh_known_hosts");
		Files.createDirectories(knownHosts.getParent());
		List<String> cmd = List.of(sshExecutable(), "-p", "443", "-T",
			"-o", "StrictHostKeyChecking=accept-new",
			"-o", "UserKnownHostsFile=" + knownHosts.toAbsolutePath(),
			"-o", "ServerAliveInterval=30", "-o", "ServerAliveCountMax=3",
			"-o", "ExitOnForwardFailure=yes", "-o", "ConnectTimeout=15",
			"-R0:127.0.0.1:" + localPort, "tcp@" + HOST);
		Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
		process = p;
		CountDownLatch ready = new CountDownLatch(1);
		StringBuilder output = new StringBuilder();
		Thread reader = new Thread(() -> {
			try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = in.readLine()) != null) {
					if (output.length() < 2000) output.append(line).append('\n');
					Matcher m = URL.matcher(line);
					if (m.find()) {
						String a = m.group(1) + ":" + m.group(2);
						if (!a.equals(address)) {
							address = a;
							Consumer<String> cb = onAddress;
							if (cb != null) {
								try {
									cb.accept(a);
								} catch (RuntimeException e) {
									PluginSp.LOGGER.warn("address listener failed", e);
								}
							} else if (!first || ready.getCount() == 0) {
								log.accept("[PluginSP] 공개 주소가 바뀌었어요: " + a);
							}
						}
						ready.countDown();
					}
				}
			} catch (IOException ignored) {
			}
			ready.countDown();
			if (!closed) reconnectLater();
		}, "PluginSP-Pinggy");
		reader.setDaemon(true);
		reader.start();
		try {
			if (!ready.await(25, TimeUnit.SECONDS) || address.isEmpty()) {
				if (first) {
					closed = true;
					p.destroyForcibly();
					String out = output.toString().strip();
					throw new IOException("Pinggy 연결 실패" + (out.isEmpty() ? " (응답 없음)" : ": " + out.lines().reduce((a, b) -> b).orElse("")));
				}
			}
		} catch (InterruptedException e) {
			p.destroyForcibly();
			throw new IOException("interrupted", e);
		}
	}

	/** free tunnels stop after 60 minutes (or the network blips): open a new one */
	private void reconnectLater() {
		Thread t = new Thread(() -> {
			int wait = 3;
			while (!closed) {
				try {
					Thread.sleep(wait * 1000L);
					if (closed) return;
					log.accept("[PluginSP] 공개 주소 다시 연결 중 (Pinggy)…");
					start(false);
					return;
				} catch (Exception e) {
					wait = Math.min(60, wait * 2);
				}
			}
		}, "PluginSP-Pinggy-Reconnect");
		t.setDaemon(true);
		t.start();
	}

	@Override
	public void close() {
		closed = true;
		Process p = process;
		if (p != null) p.destroy();
	}
}
