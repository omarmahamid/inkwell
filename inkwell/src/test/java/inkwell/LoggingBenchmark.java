package inkwell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.LogManager;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(value = 2, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
public class LoggingBenchmark {

	private static final String PATTERN = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

	@Param({"INKWELL", "LOG4J2_ASYNC", "LOGBACK_ASYNC"})
	public Backend backend;

	private Logger logger;

	public static void main(String[] args) throws Exception {
		org.openjdk.jmh.Main.main(args);
	}

	@Setup(Level.Trial)
	public void bind() throws IOException {
		System.setProperty("slf4j.provider", this.backend.provider);
		switch (this.backend) {
			case INKWELL -> Inkwell.configure(InkwellConfig.builder()
					.ring(RingKind.MAPPED)
					.ringFile(Files.createTempFile("inkwell-jmh", ".bin"))
					.sink(Sinks.file(Path.of("/dev/null")))
					.pattern(PATTERN)
					.build());
			case LOGBACK_ASYNC -> System.setProperty("logback.configurationFile", "logback-jmh.xml");
			case LOG4J2_ASYNC -> {
				System.setProperty("log4j2.contextSelector", "org.apache.logging.log4j.core.async.AsyncLoggerContextSelector");
				System.setProperty("log4j2.configurationFile", "log4j2-jmh.xml");
			}
		}
		var factory = LoggerFactory.getILoggerFactory().getClass().getName();
		if (!factory.equals(this.backend.factory)) {
			throw new IllegalStateException("Expected the logger factory " + this.backend.factory + " but SLF4J bound " + factory);
		}
		if (this.backend == Backend.LOG4J2_ASYNC) {
			var context = LogManager.getContext(false).getClass().getSimpleName();
			if (!context.equals("AsyncLoggerContext")) {
				throw new IllegalStateException("Log4j2 must run with async loggers but its context is " + context);
			}
		}
		this.logger = LoggerFactory.getLogger("orders");
		if (!this.logger.isInfoEnabled() || this.logger.isDebugEnabled()) {
			throw new IllegalStateException("The level of the benchmark logger must be INFO");
		}
	}

	@Benchmark
	public void infoWithTwoArguments(Caller caller) {
		this.logger.info("order {} placed by {}", caller.sequence++, "alice");
	}

	@Benchmark
	public void infoWithNoArguments(Caller caller) {
		this.logger.info("order placed");
	}

	@Benchmark
	public void debugBelowTheLevel(Caller caller) {
		this.logger.debug("order {} placed by {}", caller.sequence++, "alice");
	}

	public enum Backend {

		INKWELL("inkwell.InkwellServiceProvider", "inkwell.InkwellLoggerFactory"),

		LOG4J2_ASYNC("org.apache.logging.slf4j.SLF4JServiceProvider", "org.apache.logging.slf4j.Log4jLoggerFactory"),

		LOGBACK_ASYNC("ch.qos.logback.classic.spi.LogbackServiceProvider", "ch.qos.logback.classic.LoggerContext");

		private final String provider;

		private final String factory;

		Backend(String provider, String factory) {
			this.provider = provider;
			this.factory = factory;
		}

	}

	@State(Scope.Thread)
	public static class Caller {

		private long sequence;

		@Setup(Level.Trial)
		public void context(LoggingBenchmark benchmark) {
			MDC.put("user", "alice");
			MDC.put("request", "r-1001");
		}

	}

}
