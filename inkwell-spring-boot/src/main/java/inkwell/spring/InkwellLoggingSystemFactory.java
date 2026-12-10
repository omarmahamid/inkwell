package inkwell.spring;

import inkwell.InkwellLoggerFactory;
import org.slf4j.ILoggerFactory;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.logging.LoggingSystemFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@Order(Ordered.HIGHEST_PRECEDENCE)
public final class InkwellLoggingSystemFactory implements LoggingSystemFactory {

	@Override
	public LoggingSystem getLoggingSystem(ClassLoader classLoader) {
		return loggingSystemFor(LoggerFactory.getILoggerFactory());
	}

	static LoggingSystem loggingSystemFor(ILoggerFactory factory) {
		if (factory instanceof InkwellLoggerFactory inkwell) {
			return new InkwellLoggingSystem(inkwell);
		}
		throw new IllegalStateException("inkwell-spring-boot is on the classpath, but SLF4J uses " + factory.getClass().getName()
				+ ". Exclude spring-boot-starter-logging so that Inkwell is the only SLF4J backend");
	}

}
