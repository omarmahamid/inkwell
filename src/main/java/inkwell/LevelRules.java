package inkwell;

import java.util.Map;
import org.slf4j.event.Level;

final class LevelRules {

	private final Level root;

	private final Map<String, Level> byLogger;

	LevelRules(Level root, Map<String, Level> byLogger) {
		this.root = root;
		this.byLogger = Map.copyOf(byLogger);
	}

	Level levelFor(String logger) {
		var name = logger;
		while (true) {
			var level = this.byLogger.get(name);
			if (level != null) {
				return level;
			}
			var dot = name.lastIndexOf('.');
			if (dot < 0) {
				return this.root;
			}
			name = name.substring(0, dot);
		}
	}

}
