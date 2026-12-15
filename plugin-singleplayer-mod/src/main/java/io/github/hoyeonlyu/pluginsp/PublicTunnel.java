package io.github.hoyeonlyu.pluginsp;

import java.io.IOException;
import java.util.function.Consumer;

/** A public "host:port" that forwards to a local port. Implemented by the built-in bore client and by Pinggy (ssh). */
public interface PublicTunnel extends AutoCloseable {
	/** current public address (may change after an automatic reconnect) */
	String address();

	/** bore: the public port to ask for again next time; 0 when the provider can't keep ports */
	int reusablePort();

	String provider();

	@Override
	void close();

	/**
	 * Opens a public address for {@code localPort}: bore first (fast, keeps its port), and if bore can't be
	 * reached (relay down, or a network that blocks its port 7835) Pinggy over port 443 using the system's ssh.
	 */
	static PublicTunnel open(WorldServerSettings s, int localPort, int wantedBorePort, Consumer<String> log) throws IOException {
		// your own relay first (e.g. relay.js on Weirdhost): stable address you control
		PluginSpConfig cfg = PluginSpClient.config();
		boolean relayWanted = s.tunnelProvider == WorldServerSettings.TunnelProvider.RELAY
			|| s.tunnelProvider == WorldServerSettings.TunnelProvider.AUTO && cfg != null && cfg.hasRelay();
		if (relayWanted) {
			if (cfg == null || !cfg.hasRelay()) throw new IOException("내 중계 서버 주소가 설정되지 않았어요 (고급 → 공개 주소).");
			try {
				return RelayTunnel.open(cfg.relayAddress, cfg.relayToken, localPort, log);
			} catch (IOException e) {
				if (e.getMessage() != null && e.getMessage().contains("거절")) {
					// the relay answered but refused (old relay.js): going around it won't help either
					if (s.tunnelProvider == WorldServerSettings.TunnelProvider.RELAY) throw e;
					log.accept("[PluginSP] " + e.getMessage() + " → 다른 방식으로 다시 시도해요.");
				} else {
					// usually this network blocks the relay's port: reach it the other way round, over port 443
					log.accept("[PluginSP] 내 중계 서버(" + cfg.relayAddress + ")에 바로 연결되지 않아요 — 이 네트워크가 그 포트를 막는 것 같아요. 443 포트로 돌아서 연결해요.");
					try {
						return RelayBridge.open(cfg.relayAddress, cfg.relayToken, localPort, log);
					} catch (IOException e2) {
						if (s.tunnelProvider == WorldServerSettings.TunnelProvider.RELAY) throw e2;
						log.accept("[PluginSP] 우회 연결도 실패했어요 (" + e2.getMessage() + ") → 다른 방식으로 다시 시도해요.");
					}
				}
			}
		}
		IOException boreError = null;
		if (s.tunnelProvider != WorldServerSettings.TunnelProvider.PINGGY) {
			try {
				return Tunnel.open(s.tunnelHost, localPort, wantedBorePort, log);
			} catch (IOException e) {
				boreError = e;
				log.accept("[PluginSP] " + s.tunnelHost + " 연결 실패 (" + e.getMessage() + ")" + (s.tunnelProvider == WorldServerSettings.TunnelProvider.AUTO ? " → Pinggy(443번 포트)로 다시 시도해요." : ""));
				if (s.tunnelProvider == WorldServerSettings.TunnelProvider.BORE) throw e;
			}
		}
		try {
			return PinggyTunnel.open(localPort, log);
		} catch (IOException e) {
			if (boreError != null) e.addSuppressed(boreError);
			throw e;
		}
	}
}
