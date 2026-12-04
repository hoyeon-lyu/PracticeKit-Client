package kr.hoyeon.screenrecorder;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

import java.util.Optional;

/** A small copy of the game's picture, made on the graphics card, that a screen can draw (the settings preview). */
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
			pass.setPipeline(RenderPipelines.TRACY_BLIT);
			pass.bindTexture("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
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
