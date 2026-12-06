package bench;

import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.FileAppender;
import org.apache.logging.log4j.core.async.AsyncLogger;
import org.apache.logging.log4j.core.async.AsyncLoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.layout.PatternLayout;

public final class Log4j2Setup implements BackendSetup {

	private static final String PATTERN = "%d{DEFAULT} [%thread] %-5level %logger user=%X{user}, req=%X{req} - %msg%n";

	private final WriterThreadProbe probe = new WriterThreadProbe();

	private String path = "unchecked";

	@Override
	public Runnable start(String variant, boolean enabled, OutputStream discardSink, Path file) {
		var async = switch (variant) {
			case "async" -> true;
			case "sync" -> false;
			default -> throw new IllegalArgumentException("The Log4j2 variant must be async or sync, got " + variant);
		};
		var context = (LoggerContext) LogManager.getContext(false);
		requirePath(context, async);
		var config = context.getConfiguration();
		var layout = PatternLayout.newBuilder().withPattern(PATTERN).withConfiguration(config).build();
		var appender = file != null ? fileAppender(config, layout, file) : new StreamAppender("sink", layout, this.probe, discardSink);
		appender.start();
		config.addAppender(appender);
		var root = config.getRootLogger();
		for (var name : List.copyOf(root.getAppenders().keySet())) {
			root.removeAppender(name);
		}
		root.addAppender(appender, null, null);
		root.setLevel(enabled ? Level.INFO : Level.WARN);
		context.updateLoggers();
		return () -> {
			this.path = describe(context);
			context.stop(30, TimeUnit.SECONDS);
		};
	}

	@Override
	public String path() {
		return this.path;
	}

	private Appender fileAppender(Configuration config, PatternLayout layout, Path file) {
		return FileAppender.newBuilder()
				.withFileName(file.toString())
				.withAppend(false)
				.setImmediateFlush(false)
				.setBufferedIo(true)
				.setLayout(layout)
				.setFilter(this.probe)
				.setName("sink")
				.setConfiguration(config)
				.build();
	}

	private static void requirePath(LoggerContext context, boolean async) {
		var logger = context.getLogger(Workload.LOGGER_NAME);
		if (async != (context instanceof AsyncLoggerContext) || async != (logger instanceof AsyncLogger)) {
			throw new IllegalStateException("Log4j2 is not on the requested path: context " + context.getClass().getName() + ", logger " + logger.getClass().getName());
		}
	}

	private String describe(LoggerContext context) {
		return context.getClass().getSimpleName() + "/" + context.getLogger(Workload.LOGGER_NAME).getClass().getSimpleName() + "/writer=" + this.probe.writer();
	}

}
