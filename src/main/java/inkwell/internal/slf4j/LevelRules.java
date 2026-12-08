package inkwell.internal.slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.event.Level;

public final class LevelRules {

	private final Optional<Level> root;

	private final Map<String, Optional<Level>> byLogger;

	public LevelRules(Level root, Map<String, Level> byLogger) {
		this.root = Optional.ofNullable(root);
		var levels = new HashMap<String, Optional<Level>>();
		byLogger.forEach((logger, level) -> levels.put(logger, Optional.ofNullable(level)));
		this.byLogger = Map.copyOf(levels);
	}

	public Level levelFor(String logger) {
		var name = logger;
		while (true) {
			var level = this.byLogger.get(name);
			if (level != null) {
				return level.orElse(null);
			}
			var dot = name.lastIndexOf('.');
			if (dot < 0) {
				return this.root.orElse(null);
			}
			name = name.substring(0, dot);
		}
	}

}
