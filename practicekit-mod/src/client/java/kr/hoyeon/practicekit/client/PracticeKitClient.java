package kr.hoyeon.practicekit.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Client side: a key (default F7) that shows/hides the crosshair.
 * The choice is saved to config/practicekit-client.properties so it survives restarts.
 */
public final class PracticeKitClient implements ClientModInitializer {
	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("practicekit", "main"));
	private static KeyMapping toggleCrosshair;
	/** 1.17: opens the /pk menu (every PracticeKit command in one place). */
	private static KeyMapping openMenu;
	private static boolean crosshairVisible = true;

	private static Path configFile() {
		return FabricLoader.getInstance().getConfigDir().resolve("practicekit-client.properties");
	}

	private static void load() {
		Path file = configFile();
		if (!Files.exists(file)) return;
		Properties p = new Properties();
		try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			p.load(in);
			crosshairVisible = Boolean.parseBoolean(p.getProperty("crosshair_visible", "true"));
		} catch (IOException ignored) {
			crosshairVisible = true;
		}
	}

	private static void save() {
		Properties p = new Properties();
		p.setProperty("crosshair_visible", Boolean.toString(crosshairVisible));
		try {
			Files.createDirectories(configFile().getParent());
			try (var out = Files.newBufferedWriter(configFile(), StandardCharsets.UTF_8)) {
				p.store(out, "PracticeKit client settings");
			}
		} catch (IOException ignored) {
		}
	}

	public static boolean isCrosshairVisible() {
		return crosshairVisible;
	}

	@Override
	public void onInitializeClient() {
		load();
		toggleCrosshair = KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.practicekit.toggle_crosshair", InputConstants.KEY_F7, CATEGORY));
		openMenu = KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.practicekit.open_menu", InputConstants.KEY_RSHIFT, CATEGORY));

		// Wrap the vanilla crosshair element: it is only drawn while the toggle is on.
		HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, original -> (graphics, deltaTracker) -> {
			if (crosshairVisible) original.extractRenderState(graphics, deltaTracker);
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openMenu.consumeClick()) {
				// key presses only count with no screen open, so this is always from the game itself
				if (client.player != null) client.player.connection.sendCommand("pk");
			}
			while (toggleCrosshair.consumeClick()) {
				crosshairVisible = !crosshairVisible;
				save();
				if (client.player != null) {
					client.player.sendOverlayMessage(Component.translatable(
						crosshairVisible ? "message.practicekit.crosshair_on" : "message.practicekit.crosshair_off"));
				}
			}
		});
	}

	@SuppressWarnings("unused")
	private static Minecraft mc() {
		return Minecraft.getInstance();
	}
}
