package inkwell;

import inkwell.internal.engine.Engine;
import inkwell.internal.slf4j.InkwellLogger;
import inkwell.internal.slf4j.LevelRules;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;

public final class InkwellLoggerFactory implements ILoggerFactory {

	private final ConcurrentHashMap<String, InkwellLogger> loggers = new ConcurrentHashMap<>();

	private final Engine engine;

	private final LevelRules levels;

	InkwellLoggerFactory(Engine engine, LevelRules levels) {
		this.engine = engine;
		this.levels = levels;
	}

	@Override
	public Logger getLogger(String name) {
		return this.loggers.computeIfAbsent(name, key -> new InkwellLogger(key, this.engine.writer(), this.levels.levelFor(key)));
	}

	public long recoveredRecords() {
		return this.engine.recovered();
	}

	public void stop() {
		this.engine.stop();
	}

}
