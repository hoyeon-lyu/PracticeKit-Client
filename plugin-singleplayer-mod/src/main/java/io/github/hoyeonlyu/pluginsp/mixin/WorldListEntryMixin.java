package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.PluginSpClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Folder icon on the right of every singleplayer world: opens that world's server settings. */
@Mixin(WorldSelectionList.WorldListEntry.class)
public abstract class WorldListEntryMixin {
	@Unique private static final Identifier ICON = Identifier.fromNamespaceAndPath("pluginsp", "folder");
	@Unique private static final Identifier ICON_HOVER = Identifier.fromNamespaceAndPath("pluginsp", "folder_highlighted");
	@Unique private static final Identifier CONSOLE = Identifier.fromNamespaceAndPath("pluginsp", "console");
	@Unique private static final Identifier CONSOLE_HOVER = Identifier.fromNamespaceAndPath("pluginsp", "console_highlighted");
	@Unique private static final int SIZE = 16;

	@Shadow @Final private WorldSelectionList list;
	@Shadow @Final private LevelSummary summary;
	@Shadow @Final private Screen screen;

	@Unique
	private boolean pluginsp$enabled() {
		return ((WorldSelectionListAccessor) list).pluginsp$getEntryType() == WorldSelectionList.EntryType.SINGLEPLAYER;
	}

	/** folder icon; the console icon sits to its right */
	@Unique
	private int pluginsp$x() {
		WorldSelectionList.Entry self = (WorldSelectionList.Entry) (Object) this;
		return self.getContentRight() - 2 * SIZE - 6;
	}

	@Unique
	private int pluginsp$consoleX() {
		return pluginsp$x() + SIZE + 4;
	}

	@Unique
	private int pluginsp$y() {
		WorldSelectionList.Entry self = (WorldSelectionList.Entry) (Object) this;
		return self.getContentY() + (self.getContentHeight() - SIZE) / 2;
	}

	@Unique
	private boolean pluginsp$over(double mx, double my) {
		return pluginsp$overAt(pluginsp$x(), mx, my);
	}

	@Unique
	private boolean pluginsp$overAt(int x, double mx, double my) {
		int y = pluginsp$y();
		return mx >= x && mx < x + SIZE && my >= y && my < y + SIZE;
	}

	/** the console is only there while this world's server runs (and only on the computer running it) */
	@Unique
	private boolean pluginsp$consoleShown() {
		return PluginSpClient.isHosted(summary);
	}

	@Inject(method = "extractContent", at = @At("TAIL"))
	//#if MC >= 26.4
	//$$ private void pluginsp$drawIcon(GuiGraphicsExtractor g, boolean hovered, CallbackInfo ci) {
	//$$ 	int mouseX = g.mouseX(), mouseY = g.mouseY();
	//#else
	private void pluginsp$drawIcon(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float a, CallbackInfo ci) {
	//#endif
		if (!pluginsp$enabled()) return;
		boolean over = pluginsp$over(mouseX, mouseY);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, over ? ICON_HOVER : ICON, pluginsp$x(), pluginsp$y(), SIZE, SIZE);
		if (pluginsp$consoleShown()) {
			boolean overConsole = pluginsp$overAt(pluginsp$consoleX(), mouseX, mouseY);
			g.blitSprite(RenderPipelines.GUI_TEXTURED, overConsole ? CONSOLE_HOVER : CONSOLE, pluginsp$consoleX(), pluginsp$y(), SIZE, SIZE);
		}
	}

	@Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
	private void pluginsp$click(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
		if (!pluginsp$enabled()) return;
		Minecraft mc = Minecraft.getInstance();
		if (pluginsp$over(event.x(), event.y())) {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
			PluginSpClient.openSettings(mc, screen, summary);
			cir.setReturnValue(true);
		} else if (pluginsp$consoleShown() && pluginsp$overAt(pluginsp$consoleX(), event.x(), event.y())) {
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
			PluginSpClient.openConsole(mc, screen);
			cir.setReturnValue(true);
		}
	}
}
