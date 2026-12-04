package kr.hoyeon.screenrecorder;

/**
 * Makes the microphone sound smooth, at 48 kHz mono, in the order a broadcast voice chain uses:
 * <ol>
 * <li>high-pass at 90 Hz: rumble, desk thumps, breath pops and DC offset out;</li>
 * <li>low-pass (2 x 2nd order): the hiss and harsh top end out - at 14 kHz, or below the microphone's own limit
 * when it records at a low rate (so resampling leaves no metallic edge);</li>
 * <li>noise reduction ("standard"): a downward expander that learns the room's noise floor and gently turns
 * down what is only noise (to -18 dB, never a hard cut), opening in 4 ms and closing slowly over 250 ms;</li>
 * <li>compressor ("even out the voice"): -22 dBFS, 3:1, so quiet and loud speech come out at a steadier level;</li>
 * <li>a soft limiter so shouting rounds off instead of crackling.</li>
 * </ol>
 * The first 150 ms fade in, so starting the microphone doesn't pop.
 */
final class VoiceFilter {
	private static final float RATE = AudioTimeline.RATE;

	private final Biquad hp, lp1, lp2;
	private final boolean gateOn, compressOn;
	// expander
	private float noise = 0.002F, env, gate = 1F;
	private int hold;
	private int blockN;
	private double blockSum;
	private final float[] blocks = new float[50]; // the last 2.5 s of 50 ms levels
	private int blockAt, blocksSeen;
	// compressor
	private float compEnv, compGain = 1F;
	private int fadeIn = (int) (RATE * 0.15F);
	private final int fadeLen = fadeIn;

	VoiceFilter(int inputRate, boolean gate, boolean compress) {
		this.gateOn = gate;
		this.compressOn = compress;
		hp = Biquad.highPass(90, 0.707);
		float top = Math.min(14000F, inputRate * 0.45F);
		lp1 = Biquad.lowPass(top, 0.541);
		lp2 = Biquad.lowPass(top, 1.307);
	}

	/** In place, samples in -32768..32767. */
	void process(float[] s, int n) {
		final float openC = coef(0.004F), closeC = coef(0.25F), envC = coef(0.010F);
		final float compAtt = coef(0.008F), compRel = coef(0.200F);
		for (int i = 0; i < n; i++) {
			float x = s[i] / 32768F;
			x = lp2.run(lp1.run(hp.run(x)));
			if (gateOn) {
				float a = Math.abs(x);
				env += (a - env) * envC;
				// noise floor: the quietest 50 ms of the last 2.5 seconds (there is always a pause between words),
				// a little above it because the quietest stretch is quieter than the noise on average
				blockSum += x * x;
				if (++blockN == (int) (RATE * 0.05F)) {
					blocks[blockAt] = (float) Math.sqrt(blockSum / blockN);
					blockAt = (blockAt + 1) % blocks.length;
					blocksSeen = Math.min(blocks.length, blocksSeen + 1);
					float min = Float.MAX_VALUE;
					for (int b = 0; b < blocksSeen; b++) min = Math.min(min, blocks[b]);
					float target = Math.max(0.0003F, Math.min(min * 1.25F, 0.05F));
					noise += (target - noise) * 0.3F;
					blockN = 0;
					blockSum = 0;
				}
				float open = noise * 3.2F; // about 10 dB above the floor
				float want;
				if (env >= open) {
					want = 1F;
					hold = (int) (RATE * 0.15F);
				} else if (hold > 0) {
					hold--;
					want = 1F;
				} else {
					float r = env / open;
					want = Math.max(0.125F, r * r); // -18 dB at most
				}
				gate += (want - gate) * (want > gate ? openC : closeC);
				x *= gate;
			}
			if (compressOn) {
				// compressor on a smooth level
				float lvl = Math.abs(x);
				compEnv += (lvl - compEnv) * (lvl > compEnv ? compAtt : compRel);
				float db = 20F * (float) Math.log10(Math.max(compEnv, 1e-6F));
				float over = db - (-22F);
				float g = over > 0 ? (float) Math.pow(10, (-over * (1 - 1 / 3F)) / 20F) : 1F;
				compGain = g;
				x *= compGain * 1.6F; // ~+4 dB makeup
			}
			// soft limiter
			float ax = Math.abs(x);
			if (ax > 0.7F) x = Math.copySign(0.7F + 0.29F * (float) Math.tanh((ax - 0.7F) / 0.29F), x);
			if (fadeIn > 0) {
				x *= 1F - fadeIn / (float) fadeLen;
				fadeIn--;
			}
			s[i] = x * 32767F;
		}
	}

	private static float coef(float seconds) {
		return (float) (1 - Math.exp(-1.0 / (seconds * RATE)));
	}

	/** RBJ biquad, direct form II transposed. */
	static final class Biquad {
		private final float b0, b1, b2, a1, a2;
		private float z1, z2;

		private Biquad(double b0, double b1, double b2, double a0, double a1, double a2) {
			this.b0 = (float) (b0 / a0);
			this.b1 = (float) (b1 / a0);
			this.b2 = (float) (b2 / a0);
			this.a1 = (float) (a1 / a0);
			this.a2 = (float) (a2 / a0);
		}

		static Biquad lowPass(double f, double q) {
			double w = 2 * Math.PI * f / RATE, c = Math.cos(w), al = Math.sin(w) / (2 * q);
			return new Biquad((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al);
		}

		static Biquad highPass(double f, double q) {
			double w = 2 * Math.PI * f / RATE, c = Math.cos(w), al = Math.sin(w) / (2 * q);
			return new Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al);
		}

		float run(float x) {
			float y = b0 * x + z1;
			z1 = b1 * x - a1 * y + z2;
			z2 = b2 * x - a2 * y;
			return y;
		}
	}
}
