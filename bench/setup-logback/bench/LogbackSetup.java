package bench;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.AsyncAppender;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.FileAppender;
import ch.qos.logback.core.OutputStreamAppender;
import java.io.OutputStream;
import java.nio.file.Path;
import org.slf4j.LoggerFactory;

public final class LogbackSetup implements BackendSetup {

	@Override
	public Runnable start(String variant, boolean enabled, OutputStream discardSink, Path file) {
		var context = (LoggerContext) LoggerFactory.getILoggerFactory();
		context.reset();
		var encoder = new PatternLayoutEncoder();
		encoder.setContext(context);
		encoder.setPattern(Workload.PATTERN);
		encoder.start();
		var sink = sinkAppender(context, encoder, discardSink, file, variant.endsWith("-buffered"));
		var root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
		root.setLevel(enabled ? Level.INFO : Level.WARN);
		if (variant.startsWith("sync")) {
			root.addAppender(sink);
		} else {
			root.addAppender(asyncAppender(context, sink, variant));
		}
		return context::stop;
	}

	private static OutputStreamAppender<ILoggingEvent> sinkAppender(LoggerContext context, PatternLayoutEncoder encoder, OutputStream discardSink, Path file, boolean buffered) {
		var appender = file != null ? new FileAppender<ILoggingEvent>() : new OutputStreamAppender<ILoggingEvent>();
		appender.setContext(context);
		appender.setName("sink");
		appender.setEncoder(encoder);
		appender.setImmediateFlush(!buffered);
		if (appender instanceof FileAppender<ILoggingEvent> fileAppender) {
			fileAppender.setFile(file.toString());
			fileAppender.setAppend(false);
		} else {
			appender.setOutputStream(discardSink);
		}
		appender.start();
		return appender;
	}

	private static AsyncAppender asyncAppender(LoggerContext context, OutputStreamAppender<ILoggingEvent> sink, String variant) {
		var async = new AsyncAppender();
		async.setContext(context);
		async.setName("async");
		if (variant.startsWith("async-blocking")) {
			async.setQueueSize(8192);
			async.setDiscardingThreshold(0);
			async.setNeverBlock(false);
		} else if (!variant.startsWith("async-lossy")) {
			throw new IllegalArgumentException("Unknown logback variant " + variant);
		}
		async.addAppender(sink);
		async.start();
		return async;
	}

}
