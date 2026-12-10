package kr.hoyeon.practicekit.bot;

import java.util.SplittableRandom;
import java.util.UUID;

/**
 * 2.7.0: the random numbers of the learned policy (Learner intents, MoveLearner footwork), apart from Minecraft's.
 * Every decision draws from its own generator seeded by (experiment id, bot UUID, layer, decision index), so two runs
 * of the same experiment make the same picks in the same situations, and one layer deciding more often never shifts
 * the other layer's numbers. Minecraft's random sources are not touched.
 */
final class PolicyRng {
	/** The experiment the indexes count in (set with the measurement experiment); epoch changes with it. */
	static volatile String experiment = "none";
	static volatile int epoch;

	private PolicyRng() {
	}

	static void newExperiment(String id) {
		experiment = id == null ? "none" : id;
		epoch++;
	}

	static SplittableRandom of(UUID bot, String layer, long index) {
		long h = mix(experiment.hashCode() * 0x9E3779B97F4A7C15L);
		h = mix(h ^ bot.getMostSignificantBits());
		h = mix(h ^ bot.getLeastSignificantBits());
		h = mix(h ^ layer.hashCode() * 0xC2B2AE3D27D4EB4FL);
		h = mix(h ^ index);
		return new SplittableRandom(h);
	}

	private static long mix(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	/** Per bot and layer: the next decision index within the current experiment. */
	static final class Counter {
		private int seenEpoch = -1;
		private long next;

		long next() {
			if (seenEpoch != epoch) {
				seenEpoch = epoch;
				next = 0;
			}
			return next++;
		}
	}
}
