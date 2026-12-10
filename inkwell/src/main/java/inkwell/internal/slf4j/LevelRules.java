package inkwell.internal.slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.event.Level;

public final class LevelRules {

	public static final String ROOT = "";

	private final Map<String, Optional<Level>> levels;

	public LevelRules(Level root, Map<String, Level> byLogger) {
		var levels = new HashMap<String, Optional<Level>>();
		byLogger.forEach((logger, level) -> levels.put(logger, Optional.ofNullable(level)));
		levels.put(ROOT, Optional.ofNullable(root));
		this.levels = Map.copyOf(levels);
	}

	private LevelRules(Map<String, Optional<Level>> levels) {
		this.levels = Map.copyOf(levels);
	}

	public Level levelFor(String logger) {
		var name = logger;
		while (true) {
			var level = this.levels.get(name);
			if (level != null) {
				return level.orElse(null);
			}
			var dot = name.lastIndexOf('.');
			name = dot < 0 ? ROOT : name.substring(0, dot);
		}
	}

	public LevelRules with(String logger, Level level) {
		var levels = new HashMap<>(this.levels);
		levels.put(logger, Optional.ofNullable(level));
		return new LevelRules(levels);
	}

	public LevelRules without(String logger) {
		if (ROOT.equals(logger)) {
			throw new IllegalArgumentException("The root level can not be removed, set it to a level or to off");
		}
		var levels = new HashMap<>(this.levels);
		levels.remove(logger);
		return new LevelRules(levels);
	}

	public Map<String, Optional<Level>> configured() {
		return this.levels;
	}

}
