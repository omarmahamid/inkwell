package versus;

import java.io.IOException;
import java.util.Map;
import net.openhft.chronicle.logger.ChronicleLogConfig;
import net.openhft.chronicle.logger.ChronicleLogLevel;
import net.openhft.chronicle.logger.ChronicleLogManager;
import net.openhft.chronicle.logger.ChronicleLogWriter;
import net.openhft.chronicle.queue.ChronicleQueue;
import net.openhft.chronicle.queue.ExcerptAppender;

final class AppenderPerThreadLogWriter implements ChronicleLogWriter {

	private final ChronicleQueue queue;

	private final ThreadLocal<ExcerptAppender> appenders;

	private AppenderPerThreadLogWriter(ChronicleQueue queue) {
		this.queue = queue;
		this.appenders = ThreadLocal.withInitial(queue::createAppender);
	}

	@SuppressWarnings("unchecked")
	static void replaceTheShippedWriterFor(String loggerName) throws ReflectiveOperationException {
		var manager = ChronicleLogManager.getInstance();
		var config = manager.cfg();
		var path = config.getString(loggerName, ChronicleLogConfig.KEY_PATH);
		var queue = config.getAppenderConfig().build(path, config.getString(loggerName, ChronicleLogConfig.KEY_WIRETYPE));
		var writers = ChronicleLogManager.class.getDeclaredField("writers");
		writers.setAccessible(true);
		((Map<String, ChronicleLogWriter>) writers.get(manager)).put(path, new AppenderPerThreadLogWriter(queue));
	}

	@Override
	public void write(ChronicleLogLevel level, long timestamp, String threadName, String loggerName, String message) {
		write(level, timestamp, threadName, loggerName, message, null);
	}

	@Override
	public void write(ChronicleLogLevel level, long timestamp, String threadName, String loggerName, String message,
			Throwable throwable, Object... args) {
		try (var document = this.appenders.get().writingDocument()) {
			var wire = document.wire();
			wire.write("ts").int64(timestamp)
					.write("level").asEnum(level)
					.write("threadName").text(threadName)
					.write("loggerName").text(loggerName)
					.write("message").text(message);
			if (throwable != null) {
				wire.write("throwable").throwable(throwable);
			}
			if (args != null && args.length > 0) {
				wire.write("args").sequence(values -> {
					for (var value : args) {
						values.object(value);
					}
				});
			}
		}
	}

	@Override
	public void close() throws IOException {
		this.queue.close();
	}

}
