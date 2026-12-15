package io.github.hoyeonlyu.pluginsp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

/**
 * One singleplayer world hosted on a background Paper (plugins) or Fabric (mods) server.
 * Only one session can exist at a time.
 */
public final class ServerSession {
	public enum State { PREPARING, STARTING, RUNNING, STOPPING, STOPPED, FAILED }

	private static final Pattern DONE = Pattern.compile("Done \\(\\d+[.,]\\d+s\\)!");
	private static final Pattern JOINED = Pattern.compile("INFO\\]: \\S+ joined the game");
	private static final Pattern LEFT = Pattern.compile("INFO\\]: \\S+ left the game");
	private static final Pattern CONNECT_ADDR = Pattern.compile("([A-Za-z0-9-]+\\.play\\.minekube\\.(?:net|com))");
	private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d]*m");
	private static final int LOG_LINES = 14;
	private static final int CONSOLE_LINES = 2000;

	private static volatile ServerSession current;

	public final WorldRef world;
	public final String levelName;
	private final WorldServerSettings settings;
	private final PluginSpConfig config;
	private final Path workDir;

	private volatile State state = State.PREPARING;
	private volatile String status = "준비 중…";
	private volatile String error;
	private volatile int port;
	private volatile boolean lan;
	private volatile Process process;
	private volatile boolean cancelled;
	private volatile int playersOnline;
	private volatile int memoryMb;
	/** true while the host chose to keep the server running without being in it ("서버만 켜 두기") */
	private volatile boolean keepAlive;
	/** this launch was the world's first: it ran on minimum settings */
	private volatile boolean firstOpen;
	/** full console for the console screen (bounded) */
	private final Deque<String> console = new ArrayDeque<>();
	private volatile long consoleVersion;
	private volatile @org.jspecify.annotations.Nullable PublicTunnel tunnel;
	private volatile @org.jspecify.annotations.Nullable PublicTunnel packTunnel;
	private volatile @org.jspecify.annotations.Nullable ResourcePackServer packServer;
	private volatile String publicAddress;
	private volatile String publicError;
	private volatile boolean publicBusy;
	/** Minekube Connect: "name.play.minekube.net" once the plugin printed it */
	private volatile String connectAddress;
	private volatile boolean useConnect;
	/** restart-relevant settings at launch, to tell which later changes still need a restart */
	private String launchKey = "";
	/** singleplayer UUID and the UUID the server sees, when they differ (copied back after the server stops) */
	private UUID spUuid, serverUuid;
	private String hostName;
	private final Deque<String> log = new ArrayDeque<>();

	private ServerSession(WorldRef world, PluginSpConfig config) {
		this.world = world;
		this.levelName = world.levelName();
		this.settings = world.loadSettings();
		this.config = config;
		this.workDir = ServerFiles.workDir(settings.serverType);
	}

	public static ServerSession current() {
		return current;
	}

	/** True while a server process for some world may still be alive. */
	public static boolean busy() {
		ServerSession s = current;
		return s != null && s.state != State.STOPPED && s.state != State.FAILED;
	}

	public static synchronized ServerSession start(WorldRef world, PluginSpConfig config) {
		if (busy()) throw new IllegalStateException("A server is already running");
		ServerSession s = new ServerSession(world, config);
		current = s;
		Thread t = new Thread(s::run, "PluginSP-Launcher");
		t.setDaemon(true);
		t.start();
		return s;
	}

	// ---------------------------------------------------------------- state for screens

	public State state() { return state; }
	public String status() { return status; }
	public String error() { return error; }
	public int port() { return port; }
	public boolean lan() { return lan; }
	public Path workDir() { return workDir; }
	/** "bore.pub:41234" while the public address is up, else null */
	public String publicAddress() {
		String c = connectAddress;
		if (c != null) return c;
		PublicTunnel t = tunnel;
		return t != null && !t.address().isEmpty() ? t.address() : null;
	}
	/** true while a public address is being opened or closed in the background */
	public boolean publicBusy() { return publicBusy; }
	public String publicError() { return publicError; }
	public boolean firstOpen() { return firstOpen; }

	/** Settings changed since launch that only take effect after a restart. */
	public boolean needsRestart() {
		return state == State.RUNNING && !launchKey.isEmpty() && !launchKey.equals(RestartKey.of(world, world.loadSettings()));
	}
	/** changes whenever a console line is added, so screens know when to redraw */
	public long consoleVersion() { return consoleVersion; }

	public List<String> consoleLines() {
		synchronized (console) {
			return new ArrayList<>(console);
		}
	}

	public boolean keepAlive() { return keepAlive; }
	public void setKeepAlive(boolean v) { keepAlive = v; }
	/** Max heap (MB) the running server was started with; 0 before launch. */
	public int memoryMb() { return memoryMb; }
	public WorldServerSettings.ServerType type() { return settings.serverType; }
	/** Players currently in the world, according to the server console. */
	public int playersOnline() { return playersOnline; }

	public List<String> logTail() {
		synchronized (log) {
			return new ArrayList<>(log);
		}
	}

	/** Runs a console command on the live server (e.g. "whitelist add Steve"). Only this computer's owner can call it. */
	public boolean runFromConsole(String command) {
		boolean ok = sendCommand(command);
		if (ok) addLog("> " + command.strip());
		return ok;
	}

	/** Runs a console command on the live server (e.g. "whitelist add Steve"). */
	public boolean sendCommand(String command) {
		Process p = process;
		if (p == null || state != State.RUNNING) return false;
		command = command.replace('\n', ' ').replace('\r', ' ').strip();
		if (command.startsWith("/")) command = command.substring(1);
		if (command.isEmpty()) return false;
		try {
			OutputStream os = p.getOutputStream();
			os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
			os.flush();
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	// ---------------------------------------------------------------- launch

	private void run() {
		boolean copiedIn = false;
		try {
			Minecraft mc = Minecraft.getInstance();
			Path savesDir = mc.getLevelSource().getBaseDir();
			Path worldDir = world.dir();
			boolean paper = settings.serverType == WorldServerSettings.ServerType.PAPER;
			Files.createDirectories(workDir);

			Path serverJar = paper
				? PaperDownloader.ensurePaper(workDir, PluginSp.minecraftVersion(), config.autoUpdatePaper, this::setStatus)
				: FabricServerDownloader.ensureServer(workDir, PluginSp.minecraftVersion(), this::setStatus);
			// Fabric / hybrid: Fabric API (most mods need it) and, for hybrid, Cardboard (the Bukkit plugin layer)
			List<Path> extraMods = new ArrayList<>();
			if (!paper) {
				Path cache = PluginSp.root().resolve("cache");
				if (!ServerFiles.hasModStartingWith(world.modsDir(), "fabric-api")) {
					setStatus("Fabric API 받는 중…");
					extraMods.add(ModrinthDownloader.ensure("fabric-api", PluginSp.minecraftVersion(), cache));
				}
				if (settings.serverType == WorldServerSettings.ServerType.HYBRID) {
					setStatus("하이브리드(Cardboard) 받는 중…");
					try {
						extraMods.add(ModrinthDownloader.ensure("cardboard", PluginSp.minecraftVersion(), cache));
					} catch (ModrinthDownloader.NotAvailable e) {
						throw new IOException("플러그인과 모드를 함께 돌리는 Cardboard가 아직 Minecraft " + PluginSp.minecraftVersion()
							+ "을(를) 지원하지 않아요. 지원 버전이 나오면 자동으로 받아요. 그전까지는 일반 설정에서 서버 종류를 Paper나 Fabric으로 골라 주세요.");
					}
				}
			}
			if (cancelled) { finish(State.STOPPED); return; }

			User user = mc.getUser();
			hostName = user.getName();
			boolean online = resolveOnlineMode(user);
			UUID playerId = online ? user.getProfileId() : UUIDUtil.createOfflinePlayerUUID(user.getName());

			setStatus("월드 준비 중…");
			ServerFiles.copyIn(world, workDir);
			copiedIn = true;
			Files.writeString(workDir.resolve("eula.txt"), "# Accepted in-game via Plugin Singleplayer (https://aka.ms/MinecraftEULA)\neula=true\n", StandardCharsets.UTF_8);
			if (!paper) ServerFiles.installMods(world, workDir, extraMods);
			if (settings.serverType == WorldServerSettings.ServerType.HYBRID) ServerFiles.linkPlugins(workDir, world.pluginsDir(settings));
			migratePlayerData(worldDir, playerId);
			if (paper) PaperLayout.toPaper(worldDir); // game rules / weather changed in singleplayer since last time
			ServerFiles.updateOps(workDir, world.cheats(), playerId, user.getName());
			if (settings.whitelistEnabled) setStatus("화이트리스트 준비 중…");
			ServerFiles.writeWhitelist(workDir, settings, online, playerId, user.getName());
			settings.save(world); // keeps looked-up UUIDs
			lan = settings.allowLan;
			port = settings.port > 0 ? settings.port : lan ? 25565 : freePort();
			String[] pack = preparePack();
			useConnect = prepareConnect();
			if (!useConnect) openPublicAddress();
			writeServerProperties(online, mc, pack[0], pack[1]);
			applyPerformance();
			Crossplay.ApplyResult cross = Crossplay.apply(world, settings, workDir);
			if (cross.geyserApplied()) addLog("[PluginSP] Geyser: 베드락 포트 " + settings.bedrockPort + (lan ? " (LAN 허용)" : " (이 컴퓨터만)") + ", 인증 " + Crossplay.geyserAuth(world, settings));
			if (cross.geyserConfigMissing()) addLog("[PluginSP] Geyser 설정 파일이 아직 없어요. 이번 실행에서 만들어지고, 다음 실행부터 크로스플레이 설정이 적용돼요.");
			if (cross.viaApplied() && !settings.blockedVersions.isEmpty()) addLog("[PluginSP] ViaVersion: 막은 버전 " + settings.blockedVersions);
			if (cross.viaConfigMissing()) addLog("[PluginSP] ViaVersion 설정 파일이 아직 없어요. 다음 실행부터 막을 버전이 적용돼요.");

			Path pluginsDir = world.pluginsDir(settings);
			Files.createDirectories(pluginsDir);
			int memory = settings.effectiveMemory(world);
			memoryMb = memory;
			if (settings.isAutoMemory()) {
				MemoryEstimator.Estimate est = MemoryEstimator.estimate(world, settings);
				memory = est.mb();
				memoryMb = memory;
				addLog("[PluginSP] 메모리 자동 부여: " + est.mb() + "MB (서버 " + est.base() + " + " + (paper ? "플러그인 " : settings.serverType == WorldServerSettings.ServerType.HYBRID ? "플러그인·모드 " : "모드 ") + est.pluginCount()
					+ "개 " + est.plugins() + " + 청크·플레이어(" + est.players() + "명) " + est.chunks() + ", 여유분 포함" + (est.capped() ? ", 이 컴퓨터 한도 " + est.capMb() + "MB로 제한" : "") + ")");
			} else if (Boolean.FALSE.equals(settings.opened)) {
				firstOpen = true;
				addLog("[PluginSP] 처음 여는 서버라 최소 사양으로 열어요: 메모리 " + memory + "MB, 성능 '" + settings.perfPreset.resolve().name().toLowerCase().replace('_', ' ')
					+ "'. 서버 설정에서 올릴 수 있어요.");
			} else {
				addLog("[PluginSP] 메모리 직접 설정: " + memory + "MB");
			}
			if (Boolean.FALSE.equals(settings.opened)) {
				// remember the minimum it started with; it stays until the user picks something else
				WorldServerSettings fresh = world.loadSettings();
				fresh.opened = true;
				fresh.autoMemory = false;
				fresh.memoryMb = memory;
				fresh.save(world);
			}

			List<String> cmd = new ArrayList<>();
			cmd.add(javaExecutable());
			cmd.add("-Xms256M");
			cmd.add("-Xmx" + memory + "M");
			cmd.add("-XX:+UseG1GC");
			cmd.add("-XX:G1PeriodicGCInterval=15000"); // hand unused memory back to the OS while idle
			cmd.add("-Dfile.encoding=UTF-8");
			cmd.add("-Dstdout.encoding=UTF-8");
			cmd.addAll(config.extraJvmArgs);
			cmd.add("-jar");
			cmd.add(serverJar.toAbsolutePath().toString());
			if (paper) {
				cmd.add("--nogui");
				cmd.add("--nojline");
				cmd.add("--plugins=" + pluginsDir.toAbsolutePath());
				cmd.add("--world-dir=" + savesDir.toAbsolutePath());
				cmd.add("--level-name=" + world.levelId());
			} else {
				cmd.add("--nogui");
				cmd.add("--universe");
				cmd.add(savesDir.toAbsolutePath().toString());
				cmd.add("--world");
				cmd.add(world.levelId());
			}

			launchKey = RestartKey.of(world, settings);
			setStatus((paper ? "Paper" : settings.serverType == WorldServerSettings.ServerType.HYBRID ? "하이브리드" : "Fabric") + " 서버 시작 중… (처음에는 서버 파일을 받느라 오래 걸려요)");
			state = State.STARTING;
			PluginSp.LOGGER.info("Starting {} server for world '{}' on port {} (lan={}, online-mode={})", settings.serverType, world.levelId(), port, lan, online);
			ProcessBuilder pb = new ProcessBuilder(cmd).directory(workDir.toFile()).redirectErrorStream(true);
			if (useConnect) pb.environment().put("CONNECT_ENDPOINT", connectEndpoint()); // documented override of the plugin's endpoint name
			process = pb.start();
			if (cancelled) requestStop();

			try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while ((line = in.readLine()) != null) {
					line = ANSI.matcher(line).replaceAll("");
					addLog(line);
					if (useConnect && connectAddress == null) {
						java.util.regex.Matcher cm = CONNECT_ADDR.matcher(line);
						if (cm.find()) {
							connectAddress = cm.group(1).toLowerCase();
							addLog("[PluginSP] 공개 주소 (Minekube Connect): " + connectAddress);
						}
					}
					if (JOINED.matcher(line).find()) playersOnline++;
					else if (LEFT.matcher(line).find()) playersOnline = Math.max(0, playersOnline - 1);
					if (state == State.STARTING && DONE.matcher(line).find()) {
						state = State.RUNNING;
						setStatus("서버 준비 완료 — 접속 중…");
						if (useConnect) watchConnect();
					} else if (state == State.STARTING && line.contains("FAILED TO BIND TO PORT")) {
						error = "포트 " + port + "을(를) 열 수 없습니다. 이미 사용 중이면 서버 설정에서 포트를 바꾸세요.";
					}
				}
			}
			int code = process.waitFor();
			PluginSp.LOGGER.info("Server for '{}' exited with code {}", world.levelId(), code);
			syncBack();
			if (state == State.STARTING && !cancelled) {
				if (error == null) error = "서버가 시작 도중 종료되었습니다 (exit code " + code + "). 아래 로그나 " + workDir.getFileName() + "/logs/latest.log를 확인하세요.";
				finish(State.FAILED);
			} else {
				finish(State.STOPPED);
			}
		} catch (Exception e) {
			PluginSp.LOGGER.error("Server for '{}' failed", world.levelId(), e);
			error = e.getMessage() == null ? e.toString() : e.getMessage();
			if (process != null) {
				process.destroyForcibly();
				try {
					process.waitFor(10, TimeUnit.SECONDS);
				} catch (InterruptedException ignored) {
				}
			}
			if (copiedIn) syncBack();
			finish(State.FAILED);
		}
	}

	/** Copies the world's server files back and keeps whitelist changes made in-game. */
	private void syncBack() {
		ServerFiles.unlinkPlugins(workDir);
		try {
			List<String> names = ServerFiles.readWhitelistNames(workDir);
			if (!names.isEmpty()) {
				WorldServerSettings fresh = world.loadSettings();
				boolean hostListed = fresh.containsWhitelisted(hostName);
				fresh.whitelist = new ArrayList<>(names.stream().filter(n -> hostListed || !n.equalsIgnoreCase(hostName)).toList());
				fresh.save(world);
			}
			ServerFiles.copyOut(workDir, world.serverFilesDir());
		} catch (Exception e) {
			PluginSp.LOGGER.error("Could not copy server files back to {}", world.levelId(), e);
		}
		copyPlayerBackToSingleplayer();
		// Paper keeps world_gen_settings.dat & co. where singleplayer doesn't look: put them back
		PaperLayout.toVanilla(world.dir());
	}

	private void finish(State s) {
		closeNetwork();
		state = s;
		setStatus(s == State.FAILED ? "실패" : "종료됨");
	}

	private boolean resolveOnlineMode(User user) {
		return switch (settings.onlineMode) {
			case ON -> true;
			case OFF -> false;
			// a real Microsoft session has a long JWT access token and a non-offline UUID
			case AUTO -> {
				String token = user.getAccessToken();
				yield token != null && token.length() > 40 && !user.getProfileId().equals(UUIDUtil.createOfflinePlayerUUID(user.getName()));
			}
		};
	}

	/**
	 * Singleplayer saves the host under players/data/&lt;singleplayer_uuid&gt;.dat. If the server will see a
	 * different UUID (offline mode, another account), carry the singleplayer character over once.
	 */
	private void migratePlayerData(Path worldDir, UUID target) {
		try {
			Path levelDat = worldDir.resolve("level.dat");
			if (!Files.isRegularFile(levelDat)) return;
			CompoundTag root = NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap());
			Optional<UUID> sp = root.getCompound("Data").flatMap(d -> d.read("singleplayer_uuid", UUIDUtil.CODEC));
			if (sp.isEmpty() || sp.get().equals(target)) return;
			spUuid = sp.get();
			serverUuid = target;
			String from = sp.get().toString();
			String to = target.toString();
			copyIfMissing(worldDir.resolve("players/data/" + from + ".dat"), worldDir.resolve("players/data/" + to + ".dat"));
			copyIfMissing(worldDir.resolve("players/advancements/" + from + ".json"), worldDir.resolve("players/advancements/" + to + ".json"));
			copyIfMissing(worldDir.resolve("players/stats/" + from + ".json"), worldDir.resolve("players/stats/" + to + ".json"));
		} catch (Exception e) {
			PluginSp.LOGGER.warn("Could not migrate singleplayer data for '{}'", world.levelId(), e);
		}
	}

	/**
	 * When the server saw the host under another UUID (offline mode, other account), copy the character back to
	 * the singleplayer UUID so opening the world normally continues where the server left off.
	 */
	private void copyPlayerBackToSingleplayer() {
		if (spUuid == null || serverUuid == null) return;
		Path w = world.dir();
		for (String sub : new String[] {"players/data/%s.dat", "players/advancements/%s.json", "players/stats/%s.json"}) {
			Path from = w.resolve(sub.formatted(serverUuid));
			Path to = w.resolve(sub.formatted(spUuid));
			try {
				if (Files.isRegularFile(from)) {
					Files.createDirectories(to.getParent());
					Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
				}
			} catch (IOException e) {
				PluginSp.LOGGER.warn("Could not copy {} back for singleplayer", from.getFileName(), e);
			}
		}
	}

	// ---------------------------------------------------------------- resource pack / public address / performance

	/** @return [url, sha1] for server.properties ("" when there is no pack) */
	private String[] preparePack() {
		try {
			switch (settings.packMode) {
				case URL -> {
					String url = settings.packUrl.trim();
					if (url.isEmpty()) return new String[] {"", ""};
					String sha = settings.packSha1.trim().toLowerCase();
					return new String[] {url, sha.matches("[0-9a-f]{40}") ? sha : ""};
				}
				case FILE -> {
					if (settings.packFile.isBlank()) return new String[] {"", ""};
					Path src = world.resourcePacksDir().resolve(settings.packFile);
					if (!src.normalize().startsWith(world.resourcePacksDir().normalize())) throw new IOException("잘못된 리소스팩 이름");
					setStatus("리소스팩 준비 중…");
					ResourcePackServer ps = ResourcePackServer.start(src, PluginSp.root().resolve("pack-build"), lan);
					packServer = ps;
					String hostPort;
					if (settings.publicAddress) {
						try {
							PublicTunnel t = PublicTunnel.open(settings, ps.port(), settings.lastPackPublicPort, this::addLog);
							packTunnel = t;
							hostPort = t.address();
						} catch (IOException e) {
							addLog("[PluginSP] 리소스팩 공개 주소를 만들지 못해서 LAN/이 컴퓨터에만 배포해요: " + e.getMessage());
							hostPort = localHost() + ":" + ps.port();
						}
					} else {
						hostPort = localHost() + ":" + ps.port();
					}
					addLog("[PluginSP] 리소스팩 " + settings.packFile + " 배포: http://" + hostPort + ps.path());
					return new String[] {"http://" + hostPort + ps.path(), ps.sha1()};
				}
				default -> {
					return new String[] {"", ""};
				}
			}
		} catch (IOException e) {
			addLog("[PluginSP] 리소스팩을 준비하지 못했어요 (리소스팩 없이 열어요): " + e.getMessage());
			return new String[] {"", ""};
		}
	}

	/** LAN IP when LAN is on (so other computers can download), otherwise this computer only. */
	private String localHost() {
		if (lan) {
			List<String> ips = ServerFiles.lanAddresses();
			if (!ips.isEmpty()) return ips.get(0);
		}
		return "127.0.0.1";
	}

	/**
	 * Paper + "어디서나": Minekube Connect gives a port-less address (name.play.minekube.net) through an outgoing
	 * connection, so it works on networks you don't control. Installed automatically from Modrinth; switched off
	 * again (renamed to .disabled) when the public address is off. Fabric servers use bore / Pinggy instead.
	 */
	private boolean prepareConnect() {
		if (settings.serverType != WorldServerSettings.ServerType.PAPER) return false;
		Path dir = world.pluginsDir(settings);
		try {
			Files.createDirectories(dir);
			Path jar = null, disabled = null;
			try (java.util.stream.Stream<Path> st = Files.list(dir)) {
				for (Path p : st.toList()) {
					String n = p.getFileName().toString().toLowerCase();
					if (n.startsWith("connect-spigot") && n.endsWith(".jar")) jar = p;
					else if (n.startsWith("connect-spigot") && n.endsWith(".jar.disabled")) disabled = p;
				}
			}
			if (!settings.usesConnect(config)) {
				// only switch off a copy this mod put there
				if (jar != null && settings.connectInstalledByMod) Files.move(jar, jar.resolveSibling(jar.getFileName() + ".disabled"), StandardCopyOption.REPLACE_EXISTING);
				return false;
			}
			if (jar == null && disabled != null) {
				jar = disabled.resolveSibling(disabled.getFileName().toString().replace(".disabled", ""));
				Files.move(disabled, jar, StandardCopyOption.REPLACE_EXISTING);
			}
			if (jar == null) {
				setStatus("공개 주소용 Minekube Connect 받는 중…");
				Path dl = ModrinthDownloader.ensure("minekube-connect", PluginSp.minecraftVersion(), "paper", PluginSp.root().resolve("cache"));
				Files.copy(dl, dir.resolve(dl.getFileName()), StandardCopyOption.REPLACE_EXISTING);
				WorldServerSettings fresh = world.loadSettings();
				fresh.connectInstalledByMod = true;
				fresh.save(world);
				settings.connectInstalledByMod = true;
			}
			return true;
		} catch (Exception e) {
			addLog("[PluginSP] Minekube Connect를 준비하지 못했어요 (" + e.getMessage() + ") — bore/Pinggy로 연결해요.");
			return false;
		}
	}

	/** stable, unique-ish endpoint name per world: player name + world + random suffix kept in the settings */
	private String connectEndpoint() {
		WorldServerSettings fresh = world.loadSettings();
		if (fresh.connectEndpoint == null || !fresh.connectEndpoint.matches("[a-z0-9-]{3,40}")) {
			String base = (hostName + "-" + world.levelId()).toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
			if (base.length() > 24) base = base.substring(0, 24).replaceAll("-+$", "");
			if (base.length() < 3) base = "server";
			String suffix = Integer.toString(java.util.concurrent.ThreadLocalRandom.current().nextInt(36 * 36 * 36, 36 * 36 * 36 * 36), 36);
			fresh.connectEndpoint = base + "-" + suffix;
			fresh.save(world);
		}
		return fresh.connectEndpoint;
	}

	/** If Connect hasn't shown an address shortly after start, fall back to bore / Pinggy right away. */
	private void watchConnect() {
		Thread t = new Thread(() -> {
			try {
				Thread.sleep(45_000);
			} catch (InterruptedException e) {
				return;
			}
			if (state == State.RUNNING && connectAddress == null && tunnel == null) {
				addLog("[PluginSP] Minekube Connect 주소가 나오지 않아서 bore/Pinggy로 공개 주소를 만들어요.");
				setPublicLive(true);
			}
		}, "PluginSP-ConnectWatch");
		t.setDaemon(true);
		t.start();
	}

	private void openPublicAddress() {
		if (!settings.publicAddress) return;
		setStatus("공개 주소 연결 중…");
		openTunnel(settings);
		PublicTunnel pt = packTunnel;
		if (pt != null && pt.reusablePort() > 0) {
			WorldServerSettings fresh = world.loadSettings();
			fresh.lastPackPublicPort = pt.reusablePort();
			fresh.save(world);
		}
	}

	private void openTunnel(WorldServerSettings s) {
		publicError = null;
		try {
			PublicTunnel t = PublicTunnel.open(s, port, s.lastPublicPort, this::addLog);
			tunnel = t;
			addLog("[PluginSP] 공개 주소 (" + t.provider() + "): " + t.address());
			if (t.reusablePort() > 0) {
				WorldServerSettings fresh = world.loadSettings();
				fresh.lastPublicPort = t.reusablePort();
				fresh.save(world);
			}
		} catch (IOException e) {
			publicError = e.getMessage();
			addLog("[PluginSP] 공개 주소를 만들지 못했어요: " + e.getMessage() + " — 서버는 그대로 열려 있어요.");
		}
	}

	/** Turns the public address on or off while the server keeps running (no restart needed). */
	public void setPublicLive(boolean on) {
		setPublicLive(on, false);
	}

	/** @param reopen close and open again (after changing the relay) */
	public void setPublicLive(boolean on, boolean reopen) {
		if (state != State.RUNNING || publicBusy) return;
		publicBusy = true;
		Thread t = new Thread(() -> {
			try {
				PublicTunnel current = tunnel;
				if (reopen && current != null) {
					tunnel = null;
					current.close();
					current = null;
				}
				if (on && current == null) {
					openTunnel(world.loadSettings());
				} else if (!on && connectAddress != null) {
					connectAddress = null;
					addLog("[PluginSP] 공개 주소(Minekube Connect)는 서버를 다시 열 때 꺼져요.");
				}
				if (!on && current != null) {
					tunnel = null;
					current.close();
					addLog("[PluginSP] 공개 주소를 닫았어요.");
				}
			} finally {
				publicBusy = false;
			}
		}, "PluginSP-PublicLive");
		t.setDaemon(true);
		t.start();
	}

	/** Paper: scale the mob spawn limits in bukkit.yml (exists after the first run). */
	private void applyPerformance() {
		if (settings.serverType != WorldServerSettings.ServerType.PAPER) return;
		Path bukkit = workDir.resolve("bukkit.yml");
		if (!Files.isRegularFile(bukkit)) return;
		try {
			PerfPreset p = settings.perfPreset.resolve();
			String y = Files.readString(bukkit, StandardCharsets.UTF_8);
			for (int i = 0; i < PerfPreset.SPAWN_KEYS.length; i++) {
				String changed = YamlEdit.set(y, "spawn-limits", PerfPreset.SPAWN_KEYS[i], String.valueOf(p.spawnLimit(i)));
				if (changed != null) y = changed;
			}
			Files.writeString(bukkit, y, StandardCharsets.UTF_8);
		} catch (IOException e) {
			PluginSp.LOGGER.warn("Could not apply spawn limits", e);
		}
	}

	private void closeNetwork() {
		PublicTunnel t = tunnel, pt = packTunnel;
		ResourcePackServer ps = packServer;
		if (t != null) t.close();
		if (pt != null) pt.close();
		if (ps != null) ps.close();
		tunnel = null;
		packTunnel = null;
		packServer = null;
	}

	private static void copyIfMissing(Path from, Path to) throws IOException {
		if (Files.isRegularFile(from) && !Files.exists(to)) {
			Files.createDirectories(to.getParent());
			Files.copy(from, to, StandardCopyOption.COPY_ATTRIBUTES);
			PluginSp.LOGGER.info("Copied singleplayer data {} -> {}", from.getFileName(), to.getFileName());
		}
	}

	/** Keeps the user's own edits to server.properties and only sets what the mod's settings control. */
	private void writeServerProperties(boolean online, Minecraft mc, String packUrl, String packSha1) throws IOException {
		Path file = workDir.resolve("server.properties");
		Properties p = new Properties();
		if (Files.isRegularFile(file)) {
			try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				p.load(r);
			}
		}
		p.setProperty("server-ip", lan ? "" : "127.0.0.1");
		p.setProperty("server-port", String.valueOf(port));
		p.setProperty("level-name", world.levelId());
		p.setProperty("online-mode", String.valueOf(online));
		p.setProperty("max-players", String.valueOf(settings.maxPlayers));
		p.setProperty("white-list", String.valueOf(settings.whitelistEnabled));
		p.setProperty("enforce-whitelist", String.valueOf(settings.whitelistEnabled));
		p.setProperty("hardcore", String.valueOf(world.hardcore()));
		// a dedicated server forces these onto the world at startup, so they must match the world (or the chosen difficulty)
		p.setProperty("difficulty", world.hardcore() ? "hard" : world.difficulty());
		p.setProperty("gamemode", world.gameMode());
		p.setProperty("motd", settings.motd.isBlank() ? world.levelName() : settings.motd);
		if (useConnect) p.setProperty("enforce-secure-profile", "false"); // required by Minekube Connect
		p.setProperty("enable-rcon", "false");
		p.setProperty("enable-query", "false");
		p.setProperty("management-server-enabled", "false");
		p.putIfAbsent("enable-status", "true");
		p.setProperty("network-compression-threshold", lan || settings.publicAddress ? "256" : "-1");
		p.putIfAbsent("spawn-protection", "0");
		PerfPreset perf = settings.perfPreset.resolve();
		p.setProperty("view-distance", String.valueOf(perf.view));
		p.setProperty("simulation-distance", String.valueOf(perf.simulation));
		p.setProperty("entity-broadcast-range-percentage", String.valueOf(perf.entityRange));
		p.setProperty("resource-pack", packUrl);
		p.setProperty("resource-pack-sha1", packSha1);
		p.setProperty("resource-pack-id", packUrl.isEmpty() ? "" : UUID.nameUUIDFromBytes((packSha1.isEmpty() ? packUrl : packSha1).getBytes(StandardCharsets.UTF_8)).toString());
		p.setProperty("require-resource-pack", String.valueOf(!packUrl.isEmpty() && settings.packRequired));
		// the prompt is a JSON text component; a JSON string is the plain-text form
		p.setProperty("resource-pack-prompt", packUrl.isEmpty() || settings.packPrompt.isBlank() ? "" : new com.google.gson.Gson().toJson(settings.packPrompt));
		p.putIfAbsent("player-idle-timeout", "0");
		p.putIfAbsent("pause-when-empty-seconds", "-1");
		p.putIfAbsent("allow-flight", "true");
		try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			p.store(w, "Managed by Plugin Singleplayer. Values set in the in-game server settings are overwritten on every launch.");
		}
	}

	private static int freePort() throws IOException {
		try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return s.getLocalPort();
		}
	}

	/** The same Java runtime the game is running on (26.3 already requires Java 25, which the servers need too). */
	private static String javaExecutable() {
		return ProcessHandle.current().info().command()
			.filter(c -> Files.isExecutable(Path.of(c)))
			.orElseGet(() -> Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString());
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private void setStatus(String s) {
		status = s;
	}

	private void addLog(String line) {
		synchronized (log) {
			log.addLast(line);
			while (log.size() > LOG_LINES) log.removeFirst();
		}
		synchronized (console) {
			console.addLast(line);
			while (console.size() > CONSOLE_LINES) console.removeFirst();
		}
		consoleVersion++;
	}

	// ---------------------------------------------------------------- stop

	/** Asks the server to save and stop (non-blocking). Safe to call repeatedly. */
	public void requestStop() {
		cancelled = true;
		Process p = process;
		if (p == null) return;
		if (state == State.STOPPED || state == State.FAILED) return;
		if (state != State.STOPPING) {
			state = State.STOPPING;
			setStatus("월드 저장 후 서버 종료 중…");
			try {
				OutputStream os = p.getOutputStream();
				os.write("stop\n".getBytes(StandardCharsets.UTF_8));
				os.flush();
			} catch (IOException e) {
				p.destroy();
			}
			Thread killer = new Thread(() -> {
				try {
					if (!p.waitFor(config.stopTimeoutSeconds, TimeUnit.SECONDS)) {
						PluginSp.LOGGER.warn("Server did not stop in {}s, killing it", config.stopTimeoutSeconds);
						p.destroy();
						if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly();
					}
				} catch (InterruptedException ignored) {
				}
			}, "PluginSP-StopWatchdog");
			killer.setDaemon(true);
			killer.start();
		}
	}

	/** Used when the game itself closes: stop and wait so the world is saved. */
	public void stopAndWait() {
		requestStop();
		long deadline = System.currentTimeMillis() + (config.stopTimeoutSeconds + 20L) * 1000L;
		while (busy() && System.currentTimeMillis() < deadline) {
			try {
				Thread.sleep(100);
			} catch (InterruptedException e) {
				break;
			}
		}
		Process p = process;
		if (p != null && p.isAlive()) p.destroyForcibly();
	}
}
