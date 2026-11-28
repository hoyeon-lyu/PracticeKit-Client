package kr.hoyeon.practicekit.bot;

/** Implemented on every mannequin by MannequinMixin. */
public interface PracticeBotHolder {
	BotSettings practicekit$getSettings();

	void practicekit$setSettings(BotSettings settings);

	BotBrain practicekit$getBrain();

	default boolean practicekit$isBot() {
		return practicekit$getSettings() != null;
	}
}
