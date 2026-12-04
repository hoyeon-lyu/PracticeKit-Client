package kr.hoyeon.screenrecorder;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

import java.util.Optional;

/** (26.3 version: the graphics API moved to com.mojang.renderpearl.) A small copy of the game's picture, made on the graphics card, that a screen can draw (the settings preview). */
final class PreviewTexture implements AutoCloseable {
	final int width, height;
	private final GpuTexture texture;
	private final GpuTextureView view;

	PreviewTexture(int width, int height) {
		this.width = width;
		this.height = height;
		GpuDevice device = RenderSystem.getDevice();
		texture = device.createTexture("Screen Recorder preview", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT,
			GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		view = device.createTextureView(texture);
	}

	/** The target's picture, scaled down (render thread). */
	void update(RenderTarget target) {
		GpuTextureView colorView = target.getColorTextureView();
		if (colorView == null) return;
		CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
		try (RenderPass pass = enc.createRenderPass(() -> "Screen Recorder preview", view, Optional.empty())) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
			pass.setUniform("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
	}

	void draw(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
		g.blit(view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR), x0, y0, x1, y1, 0F, 1F, 1F, 0F);
	}

	@Override
	public void close() {
		view.close();
		texture.close();
	}
}
