package kr.hoyeon.practicekit.bot;

/** Implemented on every mannequin by MannequinMixin. */
public interface PracticeBotHolder {
	BotSettings practicekit$getSettings();

	void practicekit$setSettings(BotSettings settings);

	BotBrain practicekit$getBrain();

	/** Starts or stops elytra gliding (the vanilla fall-flying flag; Player#startFallFlying is player-only). */
	void practicekit$setGliding(boolean on);

	default boolean practicekit$isBot() {
		return practicekit$getSettings() != null;
	}
}
