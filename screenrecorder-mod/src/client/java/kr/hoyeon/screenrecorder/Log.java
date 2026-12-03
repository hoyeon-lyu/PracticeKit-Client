package kr.hoyeon.screenrecorder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The mod's log (a class of its own, so the worker threads never touch the game-side classes just to log). */
final class Log {
	static final Logger LOG = LoggerFactory.getLogger("screenrecorder");

	private Log() {
	}
}
