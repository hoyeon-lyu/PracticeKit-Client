package kr.hoyeon.screenrecorder;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The microphone, through Java Sound: 48 kHz (or 44.1 kHz) 16-bit, mixed down to mono and put on the session's
 * timeline in both channels (TimelineWriter keeps it on the game's clock).
 * On macOS the first recording asks for microphone permission (for the launcher); without it the sound is silent.
 */
final class MicCapture {
	private final TargetDataLine line;
	private final AudioFormat format;
	final int sampleRate;
	private final int inChannels;
	private volatile boolean running = true;
	volatile boolean muted;
	private Thread thread;
	volatile float level; // last chunk's peak, 0..1 (for /rec status)

	private MicCapture(TargetDataLine line, AudioFormat format) {
		this.line = line;
		this.format = format;
		this.sampleRate = (int) format.getSampleRate();
		this.inChannels = format.getChannels();
	}

	/** Why the last open() found nothing (for the chat), or null. */
	static volatile String lastProblem;
	/** Which device and format the last open() got. */
	String description = "";

	/**
	 * The microphone named in the settings, else the system default, else any device that can record; null when none
	 * can be opened. Every common format is tried (Bluetooth headsets record at 16 or 24 kHz; the sound is resampled
	 * to 48 kHz afterwards).
	 */
	static MicCapture open(String device) {
		List<AudioFormat> formats = new ArrayList<>();
		for (float rate : new float[]{48000, 44100, 32000, 24000, 22050, 16000, 8000}) {
			formats.add(new AudioFormat(rate, 16, 1, true, false));
			formats.add(new AudioFormat(rate, 16, 2, true, false));
		}
		String problem = null;
		for (Mixer.Info mi : mixers(device)) {
			for (AudioFormat f : formats) {
				DataLine.Info info = new DataLine.Info(TargetDataLine.class, f);
				try {
					TargetDataLine l = mi == null ? (TargetDataLine) AudioSystem.getLine(info) : (TargetDataLine) AudioSystem.getMixer(mi).getLine(info);
					try {
						l.open(f, (int) (f.getFrameRate() * f.getFrameSize() / 10)); // 100 ms buffer
					} catch (Exception e) {
						l.open(f); // the device's own buffer size
					}
					MicCapture m = new MicCapture(l, f);
					m.description = (mi == null ? "default" : mi.getName()) + ", " + (int) f.getSampleRate() + " Hz " + (f.getChannels() == 1 ? "mono" : "stereo");
					Log.LOG.info("Screen Recorder: microphone {}", m.description);
					lastProblem = null;
					return m;
				} catch (IllegalArgumentException e) {
					// this format isn't offered: next one
				} catch (Exception | LinkageError e) {
					if (problem == null) problem = e.getClass().getSimpleName() + ": " + e.getMessage(); // the first real failure says most
				}
			}
		}
		lastProblem = list().isEmpty() ? "no recording device found" : problem != null ? problem : "no supported format";
		Log.LOG.info("Screen Recorder: no microphone could be opened ({})", lastProblem);
		return null;
	}

	/** The device named in the settings first, then the system default, then every device that can record. */
	private static List<Mixer.Info> mixers(String device) {
		List<Mixer.Info> named = new ArrayList<>(), others = new ArrayList<>();
		String want = device == null || "auto".equalsIgnoreCase(device) ? null : device.toLowerCase(Locale.ROOT);
		for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
			if (!hasCapture(mi)) continue;
			if (want != null && (mi.getName() + " " + mi.getDescription()).toLowerCase(Locale.ROOT).contains(want)) named.add(mi);
			else others.add(mi);
		}
		List<Mixer.Info> out = new ArrayList<>(named);
		out.add(null); // the system default
		out.addAll(others);
		return out;
	}

	/** /rec mictest: two seconds from the microphone; the loudest moment (0..1), or -1 when it couldn't be read. */
	float test(int millis) {
		try {
			line.start();
			int frameBytes = format.getFrameSize();
			byte[] buf = new byte[(int) (sampleRate * frameBytes * millis / 1000L)];
			int got = 0;
			long end = System.nanoTime() + (millis + 1500) * 1_000_000L;
			while (got < buf.length && System.nanoTime() < end) {
				int n = line.read(buf, got, Math.min(buf.length - got, sampleRate * frameBytes / 10));
				if (n <= 0) break;
				got += n;
			}
			int peak = 0;
			for (int i = 0; i + 1 < got; i += 2) peak = Math.max(peak, Math.abs((short) ((buf[i] & 0xFF) | buf[i + 1] << 8)));
			return got == 0 ? -1 : peak / 32768F;
		} finally {
			line.stop();
			line.close();
		}
	}

	/** Seconds the microphone has delivered nothing but exact zeros (what macOS gives when permission is off). */
	double zeroSeconds() {
		long since = zeroSince;
		return since == 0 ? 0 : (System.nanoTime() - since) / 1e9;
	}

	private volatile long zeroSince;

	private static boolean hasCapture(Mixer.Info mi) {
		try {
			for (Line.Info li : AudioSystem.getMixer(mi).getTargetLineInfo()) if (li.getLineClass() == TargetDataLine.class) return true;
		} catch (Exception ignored) {
		}
		return false;
	}

	/** Names of the microphones this computer has (for /rec mics). */
	static List<String> list() {
		List<String> names = new ArrayList<>();
		for (Mixer.Info mi : AudioSystem.getMixerInfo()) if (hasCapture(mi)) names.add(mi.getName());
		return names;
	}

	/** Starts putting the microphone on the timeline (mono to both channels, resampled to 48 kHz if needed). */
	void start(AudioTimeline timeline, float gain) {
		thread = new Thread(() -> run(new TimelineWriter(timeline), gain), "Screen Recorder microphone");
		thread.setDaemon(true);
		thread.setPriority(Thread.MAX_PRIORITY);
		line.start();
		thread.start();
	}

	private void run(TimelineWriter out, float gain) {
		int frameBytes = format.getFrameSize();
		int inFrames = sampleRate / 50; // 20 ms
		byte[] in = new byte[inFrames * frameBytes];
		float[] mono = new float[inFrames];
		short[] stereo = new short[(AudioTimeline.RATE / 50 + 8) * 2];
		double step = sampleRate / (double) AudioTimeline.RATE; // input samples per output sample
		double phase = 0;
		float prev = 0;
		try {
			while (running) {
				int n = line.read(in, 0, in.length);
				if (n <= 0) continue;
				int samples = n / frameBytes;
				int peak = 0;
				for (int i = 0; i < samples; i++) {
					int v;
					if (inChannels == 2) {
						int l = (short) ((in[i * 4] & 0xFF) | in[i * 4 + 1] << 8), r = (short) ((in[i * 4 + 2] & 0xFF) | in[i * 4 + 3] << 8);
						v = (l + r) / 2;
					} else {
						v = (short) ((in[i * 2] & 0xFF) | in[i * 2 + 1] << 8);
					}
					peak = Math.max(peak, Math.abs(v));
					mono[i] = v;
				}
				level = peak / 32768F;
				if (peak != 0) zeroSince = 0;
				else if (zeroSince == 0) zeroSince = System.nanoTime();
				int outN = 0;
				if (sampleRate == AudioTimeline.RATE) {
					for (int i = 0; i < samples; i++) {
						short v = (short) mono[i];
						stereo[outN * 2] = v;
						stereo[outN * 2 + 1] = v;
						outN++;
					}
				} else {
					// to 48 kHz by linear interpolation
					while (phase < samples && outN * 2 + 1 < stereo.length) {
						int i = (int) phase;
						float a = i == 0 ? prev : mono[i - 1], b = mono[i];
						float frac = (float) (phase - i);
						short v = (short) (a + (b - a) * frac);
						stereo[outN * 2] = v;
						stereo[outN * 2 + 1] = v;
						outN++;
						phase += step;
					}
					phase -= samples;
					prev = mono[samples - 1];
				}
				out.write(stereo, outN, muted ? 0F : gain);
			}
		} catch (Throwable t) {
			Log.LOG.warn("Screen Recorder: microphone stopped", t);
		}
	}

	void stop() {
		running = false;
		line.stop();
		line.close();
		if (thread != null) {
			try {
				thread.join(2000);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}
	}
}
