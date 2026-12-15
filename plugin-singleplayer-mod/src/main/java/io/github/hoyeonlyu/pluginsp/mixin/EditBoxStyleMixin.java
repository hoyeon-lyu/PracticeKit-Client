package io.github.hoyeonlyu.pluginsp.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import io.github.hoyeonlyu.pluginsp.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Inside this mod's screens, text fields get a flat dark field with an accent border when focused. */
@Mixin(EditBox.class)
public abstract class EditBoxStyleMixin {
	//#if MC >= 26.4
	//$$ @Redirect(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
	//$$ 	target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lnet/minecraft/client/gui/GuiPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
	//$$ private void pluginsp$flatField(GuiGraphicsExtractor g, net.minecraft.client.gui.GuiPipeline pipeline, Identifier sprite, int x, int y, int w, int h) {
	//#elif MC >= 26.3
	@Redirect(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
	private void pluginsp$flatField(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h) {
	//#else
	//$$ @Redirect(method = "extractWidgetRenderState", at = @At(value = "INVOKE",
	//$$ 	target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
	//$$ private void pluginsp$flatField(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h) {
	//#endif
		if (!Ui.styled()) {
			g.blitSprite(pipeline, sprite, x, y, w, h);
			return;
		}
		EditBox self = (EditBox) (Object) this;
		Ui.card(g, x, y, w, h, Ui.FIELD, self.isFocused() ? Ui.ACCENT : Ui.BORDER);
	}
}
