package kr.hoyeon.live2dhud;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.TargetDataLine;

/**
 * How much the character is "talking", 0 .. 1: the microphone level when the mic is on, and quick mouth flaps while
 * the player types in chat.
 */
final class Talk {
	private static volatile float micLevel;
	private static volatile boolean micWanted;
	private static volatile String micProblem;
	private static Thread micThread;
	private static long typingUntil;
	private static int lastChatLength = -1;

	private Talk() {
	}

	/** Called every client tick with the chat box text length (-1 when chat is closed). */
	static void chatTick(int chatLength) {
		if (chatLength >= 0 && lastChatLength >= 0 && chatLength != lastChatLength) typingUntil = System.nanoTime() + 220_000_000L;
		lastChatLength = chatLength;
	}

	/** The level to open the mouth by right now. */
	static float level() {
		float typing = 0;
		if (System.nanoTime() < typingUntil) {
			double t = System.nanoTime() / 1e9;
			typing = (float) (0.35 + 0.35 * Math.sin(t * 2 * Math.PI * 6.5));
		}
		return Math.max(micWanted ? micLevel : 0, typing);
	}

	static String micProblem() {
		return micProblem;
	}

	/** Starts or stops listening to the microphone. */
	static synchronized void setMic(boolean on, float sensitivity) {
		Talk.sensitivity = sensitivity;
		if (on == micWanted && (!on || micThread != null && micThread.isAlive())) return;
		micWanted = on;
		if (!on) {
			micLevel = 0;
			return;
		}
		micProblem = null;
		micThread = new Thread(Talk::listen, "Live2D HUD mic");
		micThread.setDaemon(true);
		micThread.start();
	}

	private static volatile float sensitivity = 1F;

	private static void listen() {
		AudioFormat fmt = new AudioFormat(16000F, 16, 1, true, false);
		try (TargetDataLine line = AudioSystem.getTargetDataLine(fmt)) {
			line.open(fmt, 3200);
			line.start();
			byte[] buf = new byte[640]; // 20 ms
			float noise = -50F; // running estimate of the room's level, dBFS
			while (micWanted) {
				int n = line.read(buf, 0, buf.length);
				if (n <= 0) continue;
				double sum = 0;
				for (int i = 0; i + 1 < n; i += 2) {
					int s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
					sum += (double) s * s;
				}
				double rms = Math.sqrt(sum / (n / 2.0));
				float db = (float) (20 * Math.log10(Math.max(rms, 1) / 32768.0));
				// the floor follows quiet moments quickly and loud ones very slowly
				noise += db < noise ? (db - noise) * 0.2F : (db - noise) * 0.002F;
				float over = db - Math.max(noise, -60F) - 6F / sensitivity; // a few dB above the room counts as speech
				float level = Math.max(0, Math.min(1, over / (22F / sensitivity)));
				micLevel = level;
			}
			line.stop();
		} catch (Exception | LinkageError e) {
			micProblem = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
			micWanted = false;
		} finally {
			micLevel = 0;
		}
	}
}
