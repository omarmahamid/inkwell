package bench;

import java.io.OutputStream;
import java.io.Serializable;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.Layout;
import org.apache.logging.log4j.core.appender.AbstractOutputStreamAppender;
import org.apache.logging.log4j.core.appender.OutputStreamManager;
import org.apache.logging.log4j.core.config.Property;

final class StreamAppender extends AbstractOutputStreamAppender<OutputStreamManager> {

	StreamAppender(String name, Layout<? extends Serializable> layout, Filter filter, OutputStream target) {
		super(name, layout, filter, false, false, Property.EMPTY_ARRAY, new StreamManager(target, name, layout));
	}

	private static final class StreamManager extends OutputStreamManager {

		private StreamManager(OutputStream target, String name, Layout<?> layout) {
			super(target, name, layout, false);
		}

	}

}
