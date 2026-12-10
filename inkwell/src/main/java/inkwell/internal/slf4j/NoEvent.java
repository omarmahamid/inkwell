package inkwell.internal.slf4j;

import inkwell.Event;
import java.util.function.Supplier;
import org.slf4j.Marker;

public final class NoEvent implements Event {

	public static final NoEvent INSTANCE = new NoEvent();

	private NoEvent() {
	}

	@Override
	public Event str(String key, String value) {
		return this;
	}

	@Override
	public Event i64(String key, long value) {
		return this;
	}

	@Override
	public Event f64(String key, double value) {
		return this;
	}

	@Override
	public Event bool(String key, boolean value) {
		return this;
	}

	@Override
	public Event raw(String key, byte[] json) {
		return this;
	}

	@Override
	public Event cause(Throwable cause) {
		return this;
	}

	@Override
	public Event setCause(Throwable cause) {
		return this;
	}

	@Override
	public Event addMarker(Marker marker) {
		return this;
	}

	@Override
	public Event addArgument(Object argument) {
		return this;
	}

	@Override
	public Event addArgument(Supplier<?> argument) {
		return this;
	}

	@Override
	public Event addKeyValue(String key, Object value) {
		return this;
	}

	@Override
	public Event addKeyValue(String key, Supplier<Object> value) {
		return this;
	}

	@Override
	public Event setMessage(String message) {
		return this;
	}

	@Override
	public Event setMessage(Supplier<String> message) {
		return this;
	}

	@Override
	public void log() {
	}

	@Override
	public void log(String message) {
	}

	@Override
	public void log(String message, Object argument) {
	}

	@Override
	public void log(String message, Object first, Object second) {
	}

	@Override
	public void log(String message, Object... arguments) {
	}

	@Override
	public void log(Supplier<String> message) {
	}

}
