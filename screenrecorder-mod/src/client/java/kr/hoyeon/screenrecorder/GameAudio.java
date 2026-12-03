package kr.hoyeon.screenrecorder;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALC11;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.openal.SOFTLoopback;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.locks.LockSupport;

/**
 * The game's own sound, taken inside the game - no virtual audio device or other program needed.
 * <p>
 * Minecraft mixes its sounds with OpenAL Soft. With this mod its OpenAL context runs on a "loopback" device: OpenAL
 * Soft mixes exactly as before (3D positions, directional audio/HRTF, volumes), but the mixed result comes to this
 * class instead of going straight to the sound card. A thread here takes it 10 ms at a time, hands a copy to the
 * recording when one is running, and plays it on the real output device through a second, private OpenAL context -
 * so you hear the game as before (about 30 ms later) and the recording gets exactly what you hear, nothing else
 * from the computer.
 * <p>
 * If this OpenAL lacks what is needed (loopback, thread-local contexts) the game's sound is set up the normal way and
 * the recording has the microphone only.
 */
public final class GameAudio {
	private static final int CHUNK = 480; // frames per 10 ms at 48 kHz
	private static final int BUFFERS = 3;
	private static final int ALC_EXT_DISCONNECT_CONNECTED = 0x313;

	private static volatile long loopDevice, realDevice;
	private static volatile String realName = "(None)";
	private static volatile boolean realDisconnectSupported;
	private static volatile Thread pump;
	private static volatile boolean running;
	/** The recording's place for the game's sound, or null when nothing is recorded. */
	static volatile TimelineWriter tap;
	static volatile float gain = 1F;

	private GameAudio() {
	}

	public static boolean active() {
		return loopDevice != 0L;
	}

	/**
	 * Library.init: opens the real device (as Minecraft would: preferred, system default, any) and, when it can,
	 * returns a loopback device for Minecraft's context instead of it.
	 */
	public static long openDevices(String preferred, String systemDefault) {
		loopDevice = 0L;
		long real = 0L;
		if (preferred != null) real = tryOpen(preferred);
		if (real == 0L && systemDefault != null) real = tryOpen(systemDefault);
		if (real == 0L) real = tryOpen(null);
		if (real == 0L) throw new IllegalStateException("Failed to open OpenAL device");
		realDevice = real;
		realName = deviceName(real);
		realDisconnectSupported = ALC10.alcIsExtensionPresent(real, "ALC_EXT_disconnect");
		try {
			if (!ALC10.alcIsExtensionPresent(real, "ALC_EXT_thread_local_context") || !ALC10.alcIsExtensionPresent(0L, "ALC_SOFT_loopback")) {
				Log.LOG.info("Screen Recorder: this OpenAL can't loop the game's sound back - recordings will have the microphone only");
				return real;
			}
			long loop = SOFTLoopback.alcLoopbackOpenDeviceSOFT((ByteBuffer) null);
			if (loop == 0L) return real;
			if (!SOFTLoopback.alcIsRenderFormatSupportedSOFT(loop, AudioTimeline.RATE, SOFTLoopback.ALC_STEREO_SOFT, SOFTLoopback.ALC_SHORT_SOFT)) {
				ALC10.alcCloseDevice(loop);
				return real;
			}
			loopDevice = loop;
			Log.LOG.info("Screen Recorder: the game's sound goes through a loopback device to {} (so it can be recorded)", realName);
			return loop;
		} catch (Throwable t) {
			Log.LOG.warn("Screen Recorder: loopback sound not available", t);
			loopDevice = 0L;
			return real;
		}
	}

	private static long tryOpen(String name) {
		long d = ALC10.alcOpenDevice(name);
		if (d == 0L || ALC10.alcGetError(d) != ALC10.ALC_NO_ERROR) return 0L;
		return d;
	}

	private static String deviceName(long d) {
		String n = ALC10.alcGetString(d, ALC11.ALC_ALL_DEVICES_SPECIFIER);
		if (n == null) n = ALC10.alcGetString(d, ALC10.ALC_DEVICE_SPECIFIER);
		return n == null ? "Unknown" : n;
	}

	/** The real device's name (Minecraft compares it with the system's device list). */
	public static String realName() {
		return realName;
	}

	/** Library's context attributes on the loopback device: the render format, plus Minecraft's own (HRTF, limiter). */
	public static IntBuffer attributes(MemoryStack stack, boolean hrtf) {
		IntBuffer attr = stack.callocInt(15);
		int numHrtf = ALC10.alcGetInteger(loopDevice, 6548); // ALC_NUM_HRTF_SPECIFIERS_SOFT
		if (numHrtf > 0) {
			attr.put(6546).put(hrtf ? 1 : 0); // ALC_HRTF_SOFT
			attr.put(6550).put(0); // ALC_HRTF_ID_SOFT
		}
		attr.put(6554).put(1); // ALC_OUTPUT_LIMITER_SOFT
		attr.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT);
		attr.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT);
		attr.put(ALC10.ALC_FREQUENCY).put(AudioTimeline.RATE);
		return attr.put(0).flip();
	}

	public static boolean realDisconnected() {
		long d = realDevice;
		return realDisconnectSupported && d != 0L && ALC10.alcGetInteger(d, ALC_EXT_DISCONNECT_CONNECTED) == 0;
	}

	/** Library.init is done: the sound starts flowing to the speakers. */
	public static void start() {
		if (loopDevice == 0L || pump != null) return;
		running = true;
		Thread t = new Thread(GameAudio::run, "Screen Recorder sound");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY);
		pump = t;
		t.start();
	}

	/** Library.cleanup, before the loopback device closes. */
	public static void stop() {
		running = false;
		Thread t = pump;
		if (t != null) {
			try {
				t.join(2000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		pump = null;
	}

	/** Library.cleanup, at the end: the real device goes too (Minecraft closed the loopback one). */
	public static void closeReal() {
		long d = realDevice;
		boolean looped = loopDevice != 0L;
		realDevice = 0L;
		loopDevice = 0L;
		if (looped && d != 0L) ALC10.alcCloseDevice(d); // (without the loopback Minecraft closed it itself)
	}

	private static void run() {
		long loop = loopDevice, real = realDevice;
		long ctx = 0L;
		int source = 0;
		int[] buffers = new int[BUFFERS];
		ShortBuffer pcm = MemoryUtil.memAllocShort(CHUNK * 2);
		short[] copy = new short[CHUNK * 2];
		try {
			ctx = ALC10.alcCreateContext(real, (IntBuffer) null);
			if (ctx == 0L) throw new IllegalStateException("no output context");
			ALCCapabilities alc = ALC.createCapabilities(real);
			ALCapabilities before = null;
			try {
				before = AL.getCapabilities();
			} catch (IllegalStateException ignored) {
			}
			EXTThreadLocalContext.alcSetThreadContext(ctx);
			ALCapabilities mine = AL.createCapabilities(alc);
			if (before != null) AL.setCurrentProcess(before); // Minecraft's own stays the process default
			AL.setCurrentThread(mine);
			source = AL10.alGenSources();
			AL10.alGenBuffers(buffers);
			for (int b : buffers) {
				render(loop, pcm, copy);
				AL10.alBufferData(b, AL10.AL_FORMAT_STEREO16, pcm, AudioTimeline.RATE);
				AL10.alSourceQueueBuffers(source, b);
			}
			AL10.alSourcePlay(source);
			while (running) {
				int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
				for (int i = 0; i < processed; i++) {
					int b = AL10.alSourceUnqueueBuffers(source);
					render(loop, pcm, copy);
					AL10.alBufferData(b, AL10.AL_FORMAT_STEREO16, pcm, AudioTimeline.RATE);
					AL10.alSourceQueueBuffers(source, b);
				}
				if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) AL10.alSourcePlay(source); // after an underrun
				if (processed == 0) LockSupport.parkNanos(2_000_000L);
			}
		} catch (Throwable t) {
			Log.LOG.warn("Screen Recorder: game sound output stopped", t);
		} finally {
			try {
				if (source != 0) {
					AL10.alSourceStop(source);
					AL10.alDeleteSources(source);
					AL10.alDeleteBuffers(buffers);
				}
			} catch (Throwable ignored) {
			}
			EXTThreadLocalContext.alcSetThreadContext(0L);
			AL.setCurrentThread(null);
			if (ctx != 0L) ALC10.alcDestroyContext(ctx);
			MemoryUtil.memFree(pcm);
		}
	}

	/** 10 ms of the game's mix; a copy goes to the recording. */
	private static void render(long loop, ShortBuffer pcm, short[] copy) {
		pcm.clear();
		SOFTLoopback.alcRenderSamplesSOFT(loop, pcm, CHUNK);
		TimelineWriter w = tap;
		if (w != null) {
			pcm.get(0, copy, 0, CHUNK * 2);
			w.write(copy, CHUNK, gain);
		}
	}
}
