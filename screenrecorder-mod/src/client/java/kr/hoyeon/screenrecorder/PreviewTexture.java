package kr.hoyeon.screenrecorder;

//#if MC < 26.2
//$$ import com.mojang.blaze3d.textures.TextureFormat;
//#elif MC < 26.3
import com.mojang.blaze3d.GpuFormat;
//#else
//$$ import com.mojang.renderpearl.api.GpuFormat;
//#endif
import com.mojang.blaze3d.pipeline.RenderTarget;
//#if MC < 26.3
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
//#else
//$$ import com.mojang.renderpearl.api.commands.CommandEncoder;
//$$ import com.mojang.renderpearl.api.device.GpuDevice;
//$$ import com.mojang.renderpearl.api.commands.RenderPass;
//#endif
import com.mojang.blaze3d.systems.RenderSystem;
//#if MC < 26.3
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
//#else
//$$ import com.mojang.renderpearl.api.textures.FilterMode;
//$$ import com.mojang.renderpearl.api.textures.GpuTexture;
//$$ import com.mojang.renderpearl.api.textures.GpuTextureView;
//#endif
import net.minecraft.client.gui.GuiGraphicsExtractor;
//#if MC >= 26.4
//$$ import net.minecraft.client.renderer.RenderPassLayouts;
//$$ import net.minecraft.client.renderer.pipeline.RenderPipelines;
//#else
import net.minecraft.client.renderer.RenderPipelines;
//#endif

import java.util.Optional;

//#if MC < 26.3
/** A small copy of the game's picture, made on the graphics card, that a screen can draw (the settings preview). */
//#else
//$$ /** (26.3 version: the graphics API moved to com.mojang.renderpearl.) A small copy of the game's picture, made on the graphics card, that a screen can draw (the settings preview). */
//#endif
final class PreviewTexture implements AutoCloseable {
	final int width, height;
	private final GpuTexture texture;
	private final GpuTextureView view;

	PreviewTexture(int width, int height) {
		this.width = width;
		this.height = height;
		GpuDevice device = RenderSystem.getDevice();
		texture = device.createTexture("Screen Recorder preview", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT,
			//#if MC < 26.2
			//$$ TextureFormat.RGBA8, width, height, 1, 1);
			//#else
			GpuFormat.RGBA8_UNORM, width, height, 1, 1);
			//#endif
		view = device.createTextureView(texture);
		//#if MC < 26.1
		//$$ // 1.21.x GUI draws textures by id only: register a stand-in that shares this texture
		//$$ id = net.minecraft.resources.Identifier.fromNamespaceAndPath("screenrecorder", "preview/" + (++ids));
		//$$ net.minecraft.client.Minecraft.getInstance().getTextureManager().register(id, new Shared(texture, view));
		//#endif
	}

	//#if MC < 26.1
	//$$ private static int ids;
	//$$ private final net.minecraft.resources.Identifier id;
	//$$
	//$$ private static final class Shared extends net.minecraft.client.renderer.texture.AbstractTexture {
	//$$ 	Shared(GpuTexture t, GpuTextureView v) {
	//$$ 		texture = t;
	//$$ 		textureView = v;
	//#if MC >= 1.21.11
	//$$ 		sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
	//#else
	//$$ 		t.setTextureFilter(FilterMode.LINEAR, false);
	//$$ 		t.setAddressMode(com.mojang.blaze3d.textures.AddressMode.CLAMP_TO_EDGE);
	//#endif
	//$$ 	}
	//$$
	//$$ 	@Override
	//$$ 	public void close() {
	//$$ 		// the PreviewTexture owns the texture and closes it
	//$$ 	}
	//$$ }
	//#endif

	/** The target's picture, scaled down (render thread). */
	void update(RenderTarget target) {
		GpuTextureView colorView = target.getColorTextureView();
		if (colorView == null) return;
		CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
		// 1.21.10 and before have no samplers: the game's render target is set to linear filtering for this draw and put
		// back to what it was (the game keeps it NEAREST between its own passes), also if the draw fails
		//#if MC < 1.21.11
		//$$ FilterMode oldFilter = target.filterMode;
		//$$ target.setFilterMode(FilterMode.LINEAR);
		//$$ try {
		//#endif
		//#if MC >= 26.4
		//$$ try (RenderPass pass = enc.createRenderPass(() -> "Screen Recorder preview", RenderPassLayouts.COLOR_ONLY, view)) {
		//#elif MC < 26.2
		//$$ try (RenderPass pass = enc.createRenderPass(() -> "Screen Recorder preview", view, java.util.OptionalInt.empty())) {
		//#else
		try (RenderPass pass = enc.createRenderPass(() -> "Screen Recorder preview", view, Optional.empty())) {
		//#endif
			RenderSystem.bindDefaultUniforms(pass);
			//#if MC >= 26.4
			//$$ pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT, pass.activeSubpass()));
			//$$ pass.setUniform("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			//#elif MC < 26.3
			pass.setPipeline(RenderPipelines.TRACY_BLIT);
			//#if MC < 1.21.11
			//$$ pass.bindSampler("InSampler", colorView);
			//#else
			pass.bindTexture("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			//#endif
			//#else
			//$$ pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
			//$$ pass.setUniform("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			//#endif
			//#if MC < 26.2
			//$$ pass.draw(0, 3);
			//#else
			pass.draw(3, 1, 0, 0);
			//#endif
		}
		//#if MC < 1.21.11
		//$$ } finally {
		//$$ 	target.setFilterMode(oldFilter);
		//$$ }
		//#endif
	}

	void draw(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
		//#if MC < 26.1
		//$$ g.blit(id, x0, y0, x1, y1, 0F, 1F, 1F, 0F);
		//#else
		g.blit(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR), x0, y0, x1, y1, 0F, 1F, 1F, 0F);
		//#endif
	}

	@Override
	public void close() {
		//#if MC < 26.1
		//$$ net.minecraft.client.Minecraft.getInstance().getTextureManager().release(id);
		//#endif
		view.close();
		texture.close();
	}
}
