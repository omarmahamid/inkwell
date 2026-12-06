package bench;

import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.filter.AbstractFilter;

final class WriterThreadProbe extends AbstractFilter {

	private volatile String writer;

	@Override
	public Result filter(LogEvent event) {
		if (this.writer == null) {
			this.writer = Thread.currentThread().getName();
		}
		return Result.NEUTRAL;
	}

	String writer() {
		return this.writer;
	}

}
