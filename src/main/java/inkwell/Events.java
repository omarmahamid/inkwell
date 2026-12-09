package inkwell;

import inkwell.internal.slf4j.BuilderEvent;
import inkwell.internal.slf4j.InkwellLogger;
import inkwell.internal.slf4j.NoEvent;
import org.slf4j.Logger;
import org.slf4j.event.Level;

public final class Events {

	private Events() {
	}

	public static Event trace(Logger logger) {
		return at(logger, Level.TRACE);
	}

	public static Event debug(Logger logger) {
		return at(logger, Level.DEBUG);
	}

	public static Event info(Logger logger) {
		return at(logger, Level.INFO);
	}

	public static Event warn(Logger logger) {
		return at(logger, Level.WARN);
	}

	public static Event error(Logger logger) {
		return at(logger, Level.ERROR);
	}

	public static Event at(Logger logger, Level level) {
		if (logger instanceof InkwellLogger inkwell) {
			return inkwell.event(level);
		}
		return logger.isEnabledForLevel(level) ? new BuilderEvent(logger.atLevel(level)) : NoEvent.INSTANCE;
	}

}
