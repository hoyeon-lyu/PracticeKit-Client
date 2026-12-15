package io.github.hoyeonlyu.pluginsp;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/**
 * Re-evaluates the automatic memory size every hour while a server runs and whenever its settings change.
 * A Java process can't raise its heap limit while running, so a bigger need is announced and applied the
 * next time the server opens; until then the server keeps growing up to its current limit as needed.
 */
public final class MemoryMonitor {
	private static final long HOUR_MS = 60L * 60L * 1000L;
	private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(8000L);

	private static long nextHourlyCheck;
	/** last value we told the player about, so the same warning isn't repeated every hour */
	private static int lastAnnouncedMb;
	private static String lastAnnouncedWorld = "";

	private MemoryMonitor() {}

	/** Called every client tick (cheap: one time comparison). */
	public static void tick(Minecraft mc) {
		ServerSession s = ServerSession.current();
		if (s == null || s.state() != ServerSession.State.RUNNING) {
			nextHourlyCheck = 0;
			return;
		}
		long now = System.currentTimeMillis();
		if (nextHourlyCheck == 0) {
			nextHourlyCheck = now + HOUR_MS;
			return;
		}
		if (now >= nextHourlyCheck) {
			nextHourlyCheck = now + HOUR_MS;
			evaluate(mc, s.world, "hourly");
		}
	}

	/** Call after anything that affects the estimate changed (settings, plugins, mods, datapacks, config files). */
	public static void onSettingsChanged(WorldRef world) {
		evaluate(Minecraft.getInstance(), world, "settings changed");
	}

	private static void evaluate(Minecraft mc, WorldRef world, String reason) {
		try {
			WorldServerSettings settings = world.loadSettings();
			if (!settings.isAutoMemory()) return;
			MemoryEstimator.Estimate est = MemoryEstimator.estimate(world, settings);
			PluginSp.LOGGER.info("Memory check ({}) for '{}': needs {} MB", reason, world.levelId(), est.mb());
			if (!world.isRunning()) return; // applied automatically at the next launch
			int running = ServerSession.current().memoryMb();
			if (running <= 0 || est.mb() <= running) return;
			if (est.mb() == lastAnnouncedMb && world.levelId().equals(lastAnnouncedWorld)) return;
			lastAnnouncedMb = est.mb();
			lastAnnouncedWorld = world.levelId();
			mc.execute(() -> SystemToast.addOrUpdate(mc.gui.toastManager(), TOAST,
				Component.translatable("pluginsp.memory.toast.title"),
				Component.translatable("pluginsp.memory.toast.body", running, est.mb())));
		} catch (Exception e) {
			PluginSp.LOGGER.warn("Memory check failed for '{}'", world.levelId(), e);
		}
	}
}
