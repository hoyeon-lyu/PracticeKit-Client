package io.github.hoyeonlyu.pluginsp.mixin;

import io.github.hoyeonlyu.pluginsp.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractTextAreaWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Inside this mod's screens, the config file editor gets a flat dark background. */
@Mixin(AbstractTextAreaWidget.class)
public abstract class TextAreaStyleMixin {
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void pluginsp$flat(GuiGraphicsExtractor g, CallbackInfo ci) {
		if (!Ui.styled()) return;
		AbstractTextAreaWidget self = (AbstractTextAreaWidget) (Object) this;
		Ui.card(g, self.getX(), self.getY(), self.getWidth(), self.getHeight(), Ui.FIELD, self.isFocused() ? Ui.ACCENT : Ui.BORDER);
		ci.cancel();
	}
}
