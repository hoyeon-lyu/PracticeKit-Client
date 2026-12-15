package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//#if MC < 1.21.11
//$$ import com.mojang.blaze3d.pipeline.RenderPipeline;
//$$ import net.minecraft.resources.Identifier;
//$$ import org.spongepowered.asm.mixin.injection.Redirect;
//#endif

/** Inside this mod's screens, vanilla buttons get the flat background instead of the stone texture. */
@Mixin(AbstractButton.class)
public abstract class AbstractButtonStyleMixin {
	//#if MC >= 1.21.11
	@Inject(method = "extractDefaultSprite", at = @At("HEAD"), cancellable = true)
	private void pluginsp$flat(GuiGraphicsExtractor g, CallbackInfo ci) {
		if (!Ui.styled()) return;
	//#else
	//$$ // 1.21.10 and before draw the sprite inside renderWidget: replace just that call
	//$$ @Redirect(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
	//$$ 	target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIII)V"))
	//$$ private void pluginsp$flat(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h, int color) {
	//$$ 	if (!Ui.styled()) {
	//$$ 		g.blitSprite(pipeline, sprite, x, y, w, h, color);
	//$$ 		return;
	//$$ 	}
	//#endif
		AbstractButton self = (AbstractButton) (Object) this;
		int bg = !self.active ? 0xFF15161A : self.isHoveredOrFocused() ? Ui.CARD_HOVER : Ui.CARD;
		Ui.round(g, self.getX(), self.getY(), self.getWidth(), self.getHeight(), bg);
		if (self.isFocused() && self.active) {
			g.fill(self.getX() + 2, self.getY() + self.getHeight() - 1, self.getX() + self.getWidth() - 2, self.getY() + self.getHeight(), Ui.ACCENT);
		}
		//#if MC >= 1.21.11
		ci.cancel();
		//#endif
	}
}
