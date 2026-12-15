package io.github.hoyeonlyu.pluginsp;

import net.minecraft.client.Minecraft;

/**
 * "서버만 켜 두기": the game draws almost nothing (2 fps while idle, 20 fps for a moment after input),
 * plays no sound or music and gives its spare memory back, while the background server keeps running.
 */
public final class ServerOnlyMode {
	private static volatile boolean active;

	private ServerOnlyMode() {}

	public static boolean active() {
		return active;
	}

	public static void enter(Minecraft mc) {
		if (active) return;
		active = true;
		mc.getMusicManager().stopPlaying();
		mc.getSoundManager().stop();
		// a full GC lets the JVM shrink the game's heap now that no world is loaded
		Thread gc = new Thread(System::gc, "PluginSP-GC");
		gc.setDaemon(true);
		gc.start();
		PluginSp.LOGGER.info("Server-only mode on");
	}

	public static void exit() {
		if (!active) return;
		active = false;
		PluginSp.LOGGER.info("Server-only mode off");
	}
}
