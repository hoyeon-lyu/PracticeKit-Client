package kr.hoyeon.live2dhud;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
//#if MC < 26.3
import com.mojang.blaze3d.textures.FilterMode;
//#else
//$$ import com.mojang.renderpearl.api.textures.FilterMode;
//#endif
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * Textures made from pixels in memory, sampled with linear filtering (the character turns and sways a little), and
 * registered under an id so the GUI can draw them with a colour (alpha) like any other texture.
 */
final class LinearTexture {
	private LinearTexture() {
	}

	/** Uploads the image and registers it as {@code id} (render thread). */
	static void register(Identifier id, Images.Img im) {
		//#if MC >= 26.4
		//$$ var device = RenderSystem.getDevice();
		//$$ var tex = device.createTexture("live2dhud layer", com.mojang.renderpearl.api.textures.GpuTexture.USAGE_TEXTURE_BINDING
		//$$ 	| com.mojang.renderpearl.api.textures.GpuTexture.USAGE_COPY_DST, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, im.w(), im.h(), 1, 1);
		//$$ try (NativeImage n = toNative(im)) {
		//$$ 	n.writeToGpuTexture(device.createCommandEncoder(), tex);
		//$$ }
		//$$ var view = device.createTextureView(tex);
		//$$ var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		//$$ OWNED.put(id, new Owned(tex, view));
		//$$ net.minecraft.client.renderer.texture.TextureHandle handle = new net.minecraft.client.renderer.texture.TextureHandle() {
		//$$ 	@Override
		//$$ 	public com.mojang.renderpearl.api.textures.GpuTextureView textureView() {
		//$$ 		return view;
		//$$ 	}
		//$$
		//$$ 	@Override
		//$$ 	public com.mojang.renderpearl.api.textures.GpuSampler sampler() {
		//$$ 		return sampler;
		//$$ 	}
		//$$ };
		//$$ Minecraft.getInstance().getTextureManager().registerProvider(id, new net.minecraft.client.renderer.texture.ExternalTextureProvider(handle, (i, p) -> {
		//$$ }));
		//#else
		Minecraft.getInstance().getTextureManager().register(id, new Dynamic(toNative(im)));
		//#endif
	}

	/** Frees the texture registered as {@code id} (render thread, once nothing queued still draws it). */
	static void release(Identifier id) {
		Minecraft.getInstance().getTextureManager().release(id);
		//#if MC >= 26.4
		//$$ Owned o = OWNED.remove(id);
		//$$ if (o != null) {
		//$$ 	o.view.close();
		//$$ 	o.tex.close();
		//$$ }
		//#endif
	}

	//#if MC >= 26.4
	//$$ private record Owned(com.mojang.renderpearl.api.textures.GpuTexture tex, com.mojang.renderpearl.api.textures.GpuTextureView view) {
	//$$ }
	//$$
	//$$ private static final java.util.Map<Identifier, Owned> OWNED = new java.util.HashMap<>();
	//#else
	private static final class Dynamic extends net.minecraft.client.renderer.texture.DynamicTexture {
		Dynamic(NativeImage image) {
			super(() -> "live2dhud layer", image);
			//#if MC >= 1.21.11
			sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
			//#else
			//$$ getTexture().setTextureFilter(FilterMode.LINEAR, false);
			//$$ getTexture().setAddressMode(com.mojang.blaze3d.textures.AddressMode.CLAMP_TO_EDGE);
			//#endif
		}
	}
	//#endif

	private static NativeImage toNative(Images.Img im) {
		NativeImage n = new NativeImage(im.w(), im.h(), false);
		int[] px = im.px();
		for (int y = 0; y < im.h(); y++) {
			for (int x = 0; x < im.w(); x++) {
				int c = px[y * im.w() + x];
				// ARGB -> ABGR
				n.setPixelABGR(x, y, (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16));
			}
		}
		return n;
	}
}
