package inkwell;

import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.event.Level;

public final class InkwellLoggerFactory implements ILoggerFactory {

	private final ConcurrentHashMap<String, InkwellLogger> loggers = new ConcurrentHashMap<>();

	private final Engine engine;

	private final Level level;

	InkwellLoggerFactory(Engine engine, Level level) {
		this.engine = engine;
		this.level = level;
	}

	@Override
	public Logger getLogger(String name) {
		return this.loggers.computeIfAbsent(name, key -> new InkwellLogger(key, this.engine.writer(), this.level));
	}

	public long recoveredRecords() {
		return this.engine.recovered();
	}

	public void stop() {
		this.engine.stop();
	}

}
