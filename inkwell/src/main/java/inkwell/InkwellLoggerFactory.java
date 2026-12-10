package inkwell;

import inkwell.internal.engine.Engine;
import inkwell.internal.slf4j.InkwellLogger;
import inkwell.internal.slf4j.LevelRules;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.event.Level;

public final class InkwellLoggerFactory implements ILoggerFactory {

	private final ConcurrentHashMap<String, InkwellLogger> loggers = new ConcurrentHashMap<>();

	private final Engine engine;

	private LevelRules levels;

	InkwellLoggerFactory(Engine engine, LevelRules levels) {
		this.engine = engine;
		this.levels = levels;
	}

	@Override
	public Logger getLogger(String name) {
		var logger = this.loggers.get(name);
		return logger != null ? logger : created(name);
	}

	public synchronized void level(String logger, Level level) {
		if (level == null) {
			throw new IllegalArgumentException("The level can not be null, use off(logger) to silence a logger");
		}
		apply(this.levels.with(ruleName(logger), level));
	}

	public synchronized void off(String logger) {
		apply(this.levels.with(ruleName(logger), null));
	}

	public synchronized void inherit(String logger) {
		apply(this.levels.without(ruleName(logger)));
	}

	public synchronized Optional<Level> level(String logger) {
		return Optional.ofNullable(this.levels.levelFor(ruleName(logger)));
	}

	public synchronized Map<String, Optional<Level>> levels() {
		var levels = new HashMap<String, Optional<Level>>();
		this.levels.configured().forEach((name, level) -> levels.put(LevelRules.ROOT.equals(name) ? Logger.ROOT_LOGGER_NAME : name, level));
		return Map.copyOf(levels);
	}

	public Set<String> loggerNames() {
		return Set.copyOf(this.loggers.keySet());
	}

	public long recoveredRecords() {
		return this.engine.recovered();
	}

	public void stop() {
		this.engine.stop();
	}

	private synchronized InkwellLogger created(String name) {
		return this.loggers.computeIfAbsent(name, key -> new InkwellLogger(key, this.engine.writer(), this.levels.levelFor(key)));
	}

	private void apply(LevelRules rules) {
		this.levels = rules;
		this.loggers.forEach((name, logger) -> logger.changeLevel(rules.levelFor(name)));
	}

	private static String ruleName(String logger) {
		if (logger == null) {
			throw new IllegalArgumentException("The logger name can not be null, use " + Logger.ROOT_LOGGER_NAME + " for the root");
		}
		return Logger.ROOT_LOGGER_NAME.equals(logger) ? LevelRules.ROOT : logger;
	}

}
