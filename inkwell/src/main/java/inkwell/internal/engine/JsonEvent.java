package inkwell.internal.engine;

import inkwell.Event;
import inkwell.internal.format.JsonLine;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.function.Supplier;
import org.slf4j.Marker;

public final class JsonEvent implements Event {

	private final RecordWriter writer;

	private final JsonLine line;

	private Object[] arguments = new Object[4];

	private int argumentCount;

	private String message;

	private Throwable cause;

	JsonEvent(RecordWriter writer, JsonLine line) {
		this.writer = writer;
		this.line = line;
	}

	JsonLine line() {
		return this.line;
	}

	void clear() {
		Arrays.fill(this.arguments, 0, this.argumentCount, null);
		this.argumentCount = 0;
		this.message = null;
		this.cause = null;
	}

	@Override
	public Event str(String key, String value) {
		key(key);
		if (value == null) {
			this.line.nullValue();
		} else {
			this.line.stringValue(value);
		}
		return this;
	}

	@Override
	public Event i64(String key, long value) {
		key(key);
		this.line.longValue(value);
		return this;
	}

	@Override
	public Event f64(String key, double value) {
		key(key);
		this.line.doubleValue(value);
		return this;
	}

	@Override
	public Event bool(String key, boolean value) {
		key(key);
		this.line.booleanValue(value);
		return this;
	}

	@Override
	public Event raw(String key, byte[] json) {
		key(key);
		this.line.bytes(json);
		return this;
	}

	@Override
	public Event cause(Throwable cause) {
		this.cause = cause;
		return this;
	}

	@Override
	public Event setCause(Throwable cause) {
		this.cause = cause;
		return this;
	}

	@Override
	public Event addMarker(Marker marker) {
		return this;
	}

	@Override
	public Event addArgument(Object argument) {
		if (this.argumentCount == this.arguments.length) {
			this.arguments = Arrays.copyOf(this.arguments, this.argumentCount * 2);
		}
		this.arguments[this.argumentCount++] = argument;
		return this;
	}

	@Override
	public Event addArgument(Supplier<?> argument) {
		return addArgument(argument.get());
	}

	@Override
	public Event addKeyValue(String key, Object value) {
		return switch (value) {
			case null -> {
				key(key);
				this.line.nullValue();
				yield this;
			}
			case String text -> str(key, text);
			case Long number -> i64(key, number);
			case Integer number -> i64(key, number);
			case Short number -> i64(key, number);
			case Byte number -> i64(key, number);
			case Boolean flag -> bool(key, flag);
			case Double number -> f64(key, number);
			case Float number -> f64(key, number);
			default -> str(key, String.valueOf(value));
		};
	}

	@Override
	public Event addKeyValue(String key, Supplier<Object> value) {
		return addKeyValue(key, value.get());
	}

	@Override
	public Event setMessage(String message) {
		this.message = message;
		return this;
	}

	@Override
	public Event setMessage(Supplier<String> message) {
		this.message = message.get();
		return this;
	}

	@Override
	public void log() {
		var line = this.line;
		if (this.cause != null) {
			writeCause(line, this.cause, this.writer.errorKey(), this.writer.stackKey());
		}
		this.writer.message(line, this.message, this.argumentCount, this.arguments);
		this.writer.commit(line);
		if (this.argumentCount > 0 || this.cause != null) {
			clear();
		}
		this.message = null;
	}

	@Override
	public void log(String message) {
		this.message = message;
		log();
	}

	@Override
	public void log(String message, Object argument) {
		this.message = message;
		addArgument(argument);
		log();
	}

	@Override
	public void log(String message, Object first, Object second) {
		this.message = message;
		addArgument(first);
		addArgument(second);
		log();
	}

	@Override
	public void log(String message, Object... arguments) {
		this.message = message;
		for (var argument : arguments) {
			addArgument(argument);
		}
		log();
	}

	@Override
	public void log(Supplier<String> message) {
		this.message = message.get();
		log();
	}

	private void key(String key) {
		var cached = this.writer.keyBytes(key);
		if (cached != null) {
			this.line.bytes(cached);
		} else {
			this.line.key(key);
		}
	}

	private static void writeCause(JsonLine line, Throwable cause, byte[] errorKey, byte[] stackKey) {
		line.bytes(errorKey);
		line.stringValue(cause.toString());
		var text = new StringWriter();
		cause.printStackTrace(new PrintWriter(text));
		line.bytes(stackKey);
		line.stringValue(text.toString().stripTrailing());
	}

}
