package inkwell.internal.slf4j;

import inkwell.Event;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.slf4j.Marker;
import org.slf4j.spi.LoggingEventBuilder;

public final class BuilderEvent implements Event {

	private final LoggingEventBuilder builder;

	public BuilderEvent(LoggingEventBuilder builder) {
		this.builder = builder;
	}

	@Override
	public Event str(String key, String value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event i64(String key, long value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event f64(String key, double value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event bool(String key, boolean value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event raw(String key, byte[] json) {
		this.builder.addKeyValue(key, new String(json, StandardCharsets.UTF_8));
		return this;
	}

	@Override
	public Event cause(Throwable cause) {
		this.builder.setCause(cause);
		return this;
	}

	@Override
	public Event setCause(Throwable cause) {
		this.builder.setCause(cause);
		return this;
	}

	@Override
	public Event addMarker(Marker marker) {
		this.builder.addMarker(marker);
		return this;
	}

	@Override
	public Event addArgument(Object argument) {
		this.builder.addArgument(argument);
		return this;
	}

	@Override
	public Event addArgument(Supplier<?> argument) {
		this.builder.addArgument(argument);
		return this;
	}

	@Override
	public Event addKeyValue(String key, Object value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event addKeyValue(String key, Supplier<Object> value) {
		this.builder.addKeyValue(key, value);
		return this;
	}

	@Override
	public Event setMessage(String message) {
		this.builder.setMessage(message);
		return this;
	}

	@Override
	public Event setMessage(Supplier<String> message) {
		this.builder.setMessage(message);
		return this;
	}

	@Override
	public void log() {
		this.builder.log();
	}

	@Override
	public void log(String message) {
		this.builder.log(message);
	}

	@Override
	public void log(String message, Object argument) {
		this.builder.log(message, argument);
	}

	@Override
	public void log(String message, Object first, Object second) {
		this.builder.log(message, first, second);
	}

	@Override
	public void log(String message, Object... arguments) {
		this.builder.log(message, arguments);
	}

	@Override
	public void log(Supplier<String> message) {
		this.builder.log(message);
	}

}
