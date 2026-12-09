package inkwell;

import java.util.function.Supplier;
import org.slf4j.Marker;
import org.slf4j.spi.LoggingEventBuilder;

public interface Event extends LoggingEventBuilder {

	Event str(String key, String value);

	Event i64(String key, long value);

	Event f64(String key, double value);

	Event bool(String key, boolean value);

	Event raw(String key, byte[] json);

	Event cause(Throwable cause);

	@Override
	Event setCause(Throwable cause);

	@Override
	Event addMarker(Marker marker);

	@Override
	Event addArgument(Object argument);

	@Override
	Event addArgument(Supplier<?> argument);

	@Override
	Event addKeyValue(String key, Object value);

	@Override
	Event addKeyValue(String key, Supplier<Object> value);

	@Override
	Event setMessage(String message);

	@Override
	Event setMessage(Supplier<String> message);

}
