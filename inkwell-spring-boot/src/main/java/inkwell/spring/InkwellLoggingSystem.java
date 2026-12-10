package inkwell.spring;

import inkwell.InkwellLoggerFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.LogManager;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;
import org.slf4j.event.Level;
import org.springframework.boot.logging.LogFile;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.LoggingSystem;

final class InkwellLoggingSystem extends LoggingSystem {

	private static final Set<LogLevel> SUPPORTED_LEVELS = EnumSet.of(LogLevel.TRACE, LogLevel.DEBUG, LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR, LogLevel.FATAL, LogLevel.OFF);

	private final InkwellLoggerFactory factory;

	InkwellLoggingSystem(InkwellLoggerFactory factory) {
		this.factory = factory;
	}

	@Override
	public void beforeInitialize() {
		if (!SLF4JBridgeHandler.isInstalled()) {
			SLF4JBridgeHandler.removeHandlersForRootLogger();
			SLF4JBridgeHandler.install();
		}
		passJavaUtilLoggingFromTheLowestLevelWritten();
	}

	@Override
	public void initialize(LoggingInitializationContext context, String configLocation, LogFile logFile) {
		var logger = LoggerFactory.getLogger(InkwellLoggingSystem.class);
		if (configLocation != null) {
			logger.warn("logging.config is set to {}, but Inkwell reads its settings from inkwell.properties and does not use that file", configLocation);
		}
		if (logFile != null) {
			logger.warn("logging.file is set to {}, but Inkwell writes where inkwell.properties says: set inkwell.sink=file:<path> there", logFile);
		}
	}

	@Override
	public Runnable getShutdownHandler() {
		return this.factory::stop;
	}

	@Override
	public Set<LogLevel> getSupportedLogLevels() {
		return SUPPORTED_LEVELS;
	}

	@Override
	public void setLogLevel(String loggerName, LogLevel level) {
		var name = nameOf(loggerName);
		if (level == null) {
			this.factory.inherit(name);
		} else if (level == LogLevel.OFF) {
			this.factory.off(name);
		} else {
			this.factory.level(name, inkwellLevelOf(level));
		}
		passJavaUtilLoggingFromTheLowestLevelWritten();
	}

	@Override
	public List<LoggerConfiguration> getLoggerConfigurations() {
		var names = new TreeSet<>(this.factory.loggerNames());
		names.addAll(this.factory.levels().keySet());
		names.remove(ROOT_LOGGER_NAME);
		var configurations = new ArrayList<LoggerConfiguration>();
		configurations.add(getLoggerConfiguration(ROOT_LOGGER_NAME));
		names.forEach(name -> configurations.add(getLoggerConfiguration(name)));
		return configurations;
	}

	@Override
	public LoggerConfiguration getLoggerConfiguration(String loggerName) {
		var name = nameOf(loggerName);
		var configured = this.factory.levels().get(name);
		return new LoggerConfiguration(name, configured == null ? null : springLevelOf(configured), springLevelOf(this.factory.level(name)));
	}

	private void passJavaUtilLoggingFromTheLowestLevelWritten() {
		var lowest = this.factory.levels().values().stream()
				.flatMap(Optional::stream)
				.min(Comparator.comparingInt(Level::toInt));
		LogManager.getLogManager().getLogger("").setLevel(lowest.map(InkwellLoggingSystem::javaUtilLevelOf).orElse(java.util.logging.Level.OFF));
	}

	private static String nameOf(String loggerName) {
		return loggerName == null || loggerName.isEmpty() || ROOT_LOGGER_NAME.equalsIgnoreCase(loggerName) ? ROOT_LOGGER_NAME : loggerName;
	}

	private static Level inkwellLevelOf(LogLevel level) {
		return level == LogLevel.FATAL ? Level.ERROR : Level.valueOf(level.name());
	}

	private static LogLevel springLevelOf(Optional<Level> level) {
		return level.map(found -> LogLevel.valueOf(found.name())).orElse(LogLevel.OFF);
	}

	private static java.util.logging.Level javaUtilLevelOf(Level level) {
		return switch (level) {
			case TRACE -> java.util.logging.Level.ALL;
			case DEBUG -> java.util.logging.Level.FINER;
			case INFO -> java.util.logging.Level.CONFIG;
			case WARN -> java.util.logging.Level.WARNING;
			case ERROR -> java.util.logging.Level.SEVERE;
		};
	}

}
