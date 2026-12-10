package inkwell.internal.slf4j;

import inkwell.Event;
import inkwell.internal.engine.RecordWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.helpers.LegacyAbstractLogger;
import org.slf4j.helpers.MessageFormatter;
import org.slf4j.spi.LoggingEventBuilder;

public final class InkwellLogger extends LegacyAbstractLogger {

	private static final int TRACE = 0;

	private static final int DEBUG = 1;

	private static final int INFO = 2;

	private static final int WARN = 3;

	private static final int ERROR = 4;

	private static final int OFF = 5;

	private static final VarHandle THRESHOLD = thresholdHandle();

	private final transient RecordWriter writer;

	private final byte[] nameBytes;

	private int threshold;

	public InkwellLogger(String name, RecordWriter writer, Level level) {
		this.name = name;
		this.writer = writer;
		this.nameBytes = name.getBytes(StandardCharsets.UTF_8);
		this.threshold = thresholdOf(level);
	}

	public void changeLevel(Level level) {
		THRESHOLD.setVolatile(this, thresholdOf(level));
	}

	private int threshold() {
		return (int) THRESHOLD.getOpaque(this);
	}

	@Override
	public boolean isTraceEnabled() {
		return TRACE >= threshold();
	}

	@Override
	public boolean isDebugEnabled() {
		return DEBUG >= threshold();
	}

	@Override
	public boolean isInfoEnabled() {
		return INFO >= threshold();
	}

	@Override
	public boolean isWarnEnabled() {
		return WARN >= threshold();
	}

	@Override
	public boolean isErrorEnabled() {
		return ERROR >= threshold();
	}

	@Override
	public void info(String message) {
		if (INFO >= threshold()) {
			this.writer.write(INFO, this.nameBytes, message, 0, null, null, null);
		}
	}

	@Override
	public void info(String format, Object argument) {
		if (INFO >= threshold() && !(argument instanceof Throwable)) {
			this.writer.write(INFO, this.nameBytes, format, 1, argument, null, null);
		} else {
			super.info(format, argument);
		}
	}

	@Override
	public void info(String format, Object first, Object second) {
		if (INFO >= threshold() && !(second instanceof Throwable)) {
			this.writer.write(INFO, this.nameBytes, format, 2, first, second, null);
		} else {
			super.info(format, first, second);
		}
	}

	@Override
	public void warn(String format, Object first, Object second) {
		if (WARN >= threshold() && !(second instanceof Throwable)) {
			this.writer.write(WARN, this.nameBytes, format, 2, first, second, null);
		} else {
			super.warn(format, first, second);
		}
	}

	@Override
	public void error(String format, Object first, Object second) {
		if (ERROR >= threshold() && !(second instanceof Throwable)) {
			this.writer.write(ERROR, this.nameBytes, format, 2, first, second, null);
		} else {
			super.error(format, first, second);
		}
	}

	@Override
	public void debug(String format, Object first, Object second) {
		if (DEBUG >= threshold() && !(second instanceof Throwable)) {
			this.writer.write(DEBUG, this.nameBytes, format, 2, first, second, null);
		} else {
			super.debug(format, first, second);
		}
	}

	@Override
	protected String getFullyQualifiedCallerName() {
		return null;
	}

	@Override
	public LoggingEventBuilder makeLoggingEventBuilder(Level level) {
		return this.writer.json() ? this.writer.event(level.toInt() / 10, this.nameBytes) : super.makeLoggingEventBuilder(level);
	}

	public Event event(Level level) {
		var index = level.toInt() / 10;
		if (index < threshold()) {
			return NoEvent.INSTANCE;
		}
		return this.writer.json() ? this.writer.event(index, this.nameBytes) : new BuilderEvent(super.makeLoggingEventBuilder(level));
	}

	@Override
	protected void handleNormalizedLoggingCall(Level level, Marker marker, String format, Object[] arguments, Throwable throwable) {
		var index = level.toInt() / 10;
		if (index < threshold()) {
			return;
		}
		if (throwable == null) {
			var count = arguments == null ? 0 : arguments.length;
			this.writer.write(index, this.nameBytes, format, count, null, null, arguments);
			return;
		}
		if (this.writer.json()) {
			var event = this.writer.event(index, this.nameBytes).setCause(throwable);
			if (arguments != null) {
				for (var argument : arguments) {
					event.addArgument(argument);
				}
			}
			event.log(format);
			return;
		}
		var text = new StringWriter();
		text.append(MessageFormatter.basicArrayFormat(format, arguments)).append(System.lineSeparator());
		throwable.printStackTrace(new PrintWriter(text));
		var rendered = text.toString().stripTrailing();
		this.writer.write(index, this.nameBytes, rendered, 0, null, null, null);
	}

	private static int thresholdOf(Level level) {
		return level == null ? OFF : level.toInt() / 10;
	}

	private static VarHandle thresholdHandle() {
		try {
			return MethodHandles.lookup().findVarHandle(InkwellLogger.class, "threshold", int.class);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

}
