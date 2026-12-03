package kr.hoyeon.screenrecorder;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPipelines;

import java.util.Optional;

/**
 * (26.3 version: the graphics API moved to com.mojang.renderpearl.)
 * Takes frames off the graphics card without stalling the game, the way OBS's game capture does: the finished frame
 * (everything on screen - world, HUD, menus) is scaled on the GPU into a small texture when the output is smaller,
 * copied into a buffer, and read back a frame or two later when the copy is done. Several of these are in flight at
 * once (a ring of 4); when all are still busy the frame is skipped rather than waited for.
 * Render thread only.
 */
final class FrameGrabber implements AutoCloseable {
	private static final int SLOTS = 4;

	private final class Slot {
		GpuTexture texture;
		GpuTextureView view;
		GpuBuffer buffer;
		volatile boolean busy;
		long nanos;
	}

	private final int width, height;
	private final long periodNanos;
	private final VideoSink sink;
	private final Slot[] slots = new Slot[SLOTS];
	private long nextDue;
	private boolean stopped;
	int skipped;

	FrameGrabber(int width, int height, int fps, VideoSink sink, long startNanos) {
		this.width = width;
		this.height = height;
		this.periodNanos = 1_000_000_000L / fps;
		this.sink = sink;
		this.nextDue = startNanos;
		GpuDevice device = RenderSystem.getDevice();
		for (int i = 0; i < SLOTS; i++) {
			Slot s = new Slot();
			s.texture = device.createTexture("Screen Recorder frame", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT,
				GpuFormat.RGBA8_UNORM, width, height, 1, 1);
			s.view = device.createTextureView(s.texture);
			s.buffer = device.createBuffer(() -> "Screen Recorder readback", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) width * height * 4);
			slots[i] = s;
		}
	}

	/** End of a rendered frame (just before it is submitted): take it if one is due. */
	void onFrame(RenderTarget target) {
		if (stopped) return;
		long now = System.nanoTime();
		if (now < nextDue) return;
		// due again one period on; after a long frame, no burst of catch-up captures (the sink repeats frames)
		nextDue = Math.max(nextDue + periodNanos, now - periodNanos / 2);
		GpuTexture color = target.getColorTexture();
		GpuTextureView colorView = target.getColorTextureView();
		if (color == null || colorView == null) return;
		Slot slot = null;
		for (Slot s : slots) {
			if (!s.busy) {
				slot = s;
				break;
			}
		}
		if (slot == null) {
			skipped++;
			return;
		}
		Slot s = slot;
		s.busy = true;
		s.nanos = now;
		CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
		GpuTexture source;
		if (target.width == width && target.height == height && color.getFormat() == GpuFormat.RGBA8_UNORM) {
			source = color; // same size: straight from the game's frame
		} else {
			// smaller (or the window was resized): drawn scaled into our texture, smoothed (linear filtering)
			try (RenderPass pass = enc.createRenderPass(() -> "Screen Recorder scale", s.view, Optional.empty())) {
				RenderSystem.bindDefaultUniforms(pass);
				pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
				pass.setUniform("InSampler", colorView, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
				pass.draw(3, 1, 0, 0);
			}
			source = s.texture;
		}
		enc.copyTextureToBuffer(source, s.buffer, 0L, () -> read(s), 0);
	}

	/** No more frames; copies still on their way are thrown away when they arrive. */
	void stop() {
		stopped = true;
	}

	/** No copy in flight: the GPU objects can be freed. */
	boolean idle() {
		for (Slot s : slots) if (s.busy) return false;
		return true;
	}

	/** The copy is done: the pixels go to the encoder (bottom row first, RGBA), the slot is free again. */
	private void read(Slot s) {
		try {
			if (stopped) return;
			byte[] data = sink.borrow();
			if (data == null) {
				skipped++; // the encoder is behind: this frame is dropped (the next one is repeated in its place)
				return;
			}
			try (GpuBufferSlice.MappedView view = s.buffer.map(true, false)) {
				view.data().get(0, data, 0, width * height * 4);
			}
			sink.frame(data, s.nanos);
		} catch (Throwable t) {
			Log.LOG.warn("Screen Recorder: frame readback failed", t);
		} finally {
			s.busy = false;
		}
	}

	@Override
	public void close() {
		for (Slot s : slots) {
			if (s == null) continue;
			s.view.close();
			s.texture.close();
			s.buffer.close();
		}
	}
}
