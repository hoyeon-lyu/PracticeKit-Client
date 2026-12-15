package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Game calls whose names differ between Minecraft versions (//#if MC blocks, see tools/mcver/preprocess.py). */
public final class Mc {
	private Mc() {
	}

	/** The open screen, or null in game. */
	public static Screen screen() {
		//#if MC >= 26.2
		return Minecraft.getInstance().gui.screen();
		//#else
		//$$ return Minecraft.getInstance().screen;
		//#endif
	}

	public static void setScreen(Screen s) {
		//#if MC >= 26.2
		Minecraft.getInstance().gui.setScreen(s);
		//#else
		//$$ Minecraft.getInstance().setScreen(s);
		//#endif
	}

	/** The frame the game draws into (world, HUD and menus). */
	public static RenderTarget mainTarget() {
		//#if MC >= 26.2
		return Minecraft.getInstance().gameRenderer.mainRenderTarget();
		//#else
		//$$ return Minecraft.getInstance().getMainRenderTarget();
		//#endif
	}

	/** A chat line for the local player only. */
	public static void chat(Component c) {
		var p = Minecraft.getInstance().player;
		if (p == null) return;
		//#if MC >= 26.1
		p.sendSystemMessage(c);
		//#else
		//$$ p.displayClientMessage(c, false);
		//#endif
	}

	/** A line above the hotbar. */
	public static void actionBar(Component c) {
		var p = Minecraft.getInstance().player;
		if (p == null) return;
		//#if MC >= 26.1
		p.sendOverlayMessage(c);
		//#else
		//$$ p.displayClientMessage(c, true);
		//#endif
	}
}
