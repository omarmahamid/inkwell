package bench;

import org.slf4j.Logger;
import org.slf4j.MDC;

final class Workload {

	static final String LOGGER_NAME = "bench.Orders";

	static final String TEMPLATE = "order {} placed by {}";

	static final String PATTERN = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

	private Workload() {
	}

	static String threadName(int index) {
		return String.format("w%02d", index);
	}

	static void enterRequestContext(int index) {
		MDC.put("user", String.format("u%02d", index));
		MDC.put("req", String.format("r-%02d", index));
	}

	static void logOne(Logger logger, long sequence, String tag) {
		logger.info(TEMPLATE, sequence, tag);
	}

}
