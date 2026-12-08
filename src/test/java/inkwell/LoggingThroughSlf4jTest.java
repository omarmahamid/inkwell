package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import inkwell.testsupport.LogFile;
import inkwell.testsupport.RealLogger;
import java.util.HashMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.slf4j.MarkerFactory;

class LoggingThroughSlf4jTest {

	private static final String DATE = "\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2},\\d{3}";

	private static final int THREADS = 4;

	private static final int LINES_PER_THREAD = 5_000;

	private static final Pattern ORDER_LINE = Pattern.compile(
			"^" + DATE + " \\[(w\\d)] INFO  orders user=u\\d - order (\\d+) placed by w\\d$");

	private final LogFile log = RealLogger.LOG;

	@Test
	void slf4jBindsToInkwell() {
		RealLogger.named("binding");

		assertThat(LoggerFactory.getILoggerFactory()).isInstanceOf(InkwellLoggerFactory.class);
	}

	@Test
	void everyLineOfEveryThreadArrivesInThatThreadsOrder() throws Exception {
		var logger = RealLogger.named("orders");
		var workers = new Thread[THREADS];
		for (var t = 0; t < THREADS; t++) {
			var tag = "w" + t;
			var user = "u" + t;
			workers[t] = Thread.ofPlatform().name(tag).start(() -> {
				MDC.put("user", user);
				for (var i = 0L; i < LINES_PER_THREAD; i++) {
					logger.info("order {} placed by {}", i, tag);
				}
			});
		}
		for (var worker : workers) {
			worker.join();
		}

		var lines = this.log.awaitLinesWith(" orders ", THREADS * LINES_PER_THREAD);

		var nextExpected = new HashMap<String, Long>();
		for (var line : lines) {
			var matcher = ORDER_LINE.matcher(line);
			assertThat(matcher.matches()).as("line shape of <%s>", line).isTrue();
			var expected = nextExpected.getOrDefault(matcher.group(1), 0L);
			assertThat(Long.parseLong(matcher.group(2))).as("sequence of thread %s", matcher.group(1)).isEqualTo(expected);
			nextExpected.put(matcher.group(1), expected + 1);
		}
		assertThat(lines).hasSize(THREADS * LINES_PER_THREAD);
		assertThat(nextExpected).hasSize(THREADS).containsValue((long) LINES_PER_THREAD);
	}

	@Test
	void aLineHasTheDateTheThreadTheLevelTheLoggerAndTheMessage() throws Exception {
		var worker = Thread.ofPlatform().name("shape-thread").start(() -> RealLogger.named("shape.Service").info("shape line"));
		worker.join();

		var lines = this.log.awaitLinesWith("shape line", 1);

		assertThat(lines.getFirst()).matches("^" + DATE + " \\[shape-thread] INFO  shape\\.Service  - shape line$");
	}

	@Test
	void argumentsAreFilledInFromZeroToFiveOfThem() {
		var logger = RealLogger.named("arguments");

		logger.info("args0 none");
		logger.info("args1 {}", 7);
		logger.info("args2 {} and {}", 7L, "seven");
		logger.info("args3 {} {} {}", 1, 2, 3);
		logger.info("args5 {} {} {} {} {}", 1, "two", 3L, null, 5.5);

		assertThat(this.log.awaitLinesWith("args0", 1).getFirst()).endsWith("- args0 none");
		assertThat(this.log.awaitLinesWith("args1", 1).getFirst()).endsWith("- args1 7");
		assertThat(this.log.awaitLinesWith("args2", 1).getFirst()).endsWith("- args2 7 and seven");
		assertThat(this.log.awaitLinesWith("args3", 1).getFirst()).endsWith("- args3 1 2 3");
		assertThat(this.log.awaitLinesWith("args5", 1).getFirst()).endsWith("- args5 1 two 3 null 5.5");
	}

	@Test
	void edgeNumbersAndTextOutsideAsciiAreWrittenExactly() {
		var logger = RealLogger.named("edges");

		logger.info("edge-min {}", Long.MIN_VALUE);
		logger.info("edge-negative {}", -42);
		logger.info("edge-unicode {} ✓", "héllo wörld");
		logger.info("edge-unfilled {} and {}", "one");

		assertThat(this.log.awaitLinesWith("edge-min", 1).getFirst()).endsWith("- edge-min -9223372036854775808");
		assertThat(this.log.awaitLinesWith("edge-negative", 1).getFirst()).endsWith("- edge-negative -42");
		assertThat(this.log.awaitLinesWith("edge-unicode", 1).getFirst()).endsWith("- edge-unicode héllo wörld ✓");
		assertThat(this.log.awaitLinesWith("edge-unfilled", 1).getFirst()).endsWith("- edge-unfilled one and {}");
	}

	@Test
	void anMdcValueIsOnTheLineUntilItIsRemoved() throws Exception {
		var logger = RealLogger.named("context");
		var worker = Thread.ofPlatform().start(() -> {
			MDC.put("user", "alice");
			MDC.put("request", "r-1");
			logger.info("mdc both");
			MDC.remove("user");
			logger.info("mdc one");
			MDC.clear();
			logger.info("mdc none");
		});
		worker.join();

		assertThat(this.log.awaitLinesWith("mdc both", 1).getFirst()).endsWith(" context user=alice, request=r-1 - mdc both");
		assertThat(this.log.awaitLinesWith("mdc one", 1).getFirst()).endsWith(" context request=r-1 - mdc one");
		assertThat(this.log.awaitLinesWith("mdc none", 1).getFirst()).endsWith(" context  - mdc none");
	}

	@Test
	void anExceptionIsWrittenWithItsStackTraceRightAfterItsMessage() {
		var logger = RealLogger.named("failures");

		logger.error("failure for {}", "order-9", new IllegalStateException("boom"));
		logger.info("failure sentinel");
		this.log.awaitLinesWith("failure sentinel", 1);

		var text = this.log.text();
		var start = text.indexOf("- failure for order-9");
		assertThat(start).isPositive();
		assertThat(text.substring(start)).startsWith(
				"- failure for order-9" + System.lineSeparator() + "java.lang.IllegalStateException: boom" + System.lineSeparator() + "\tat inkwell.LoggingThroughSlf4jTest.");
		assertThat(this.log.linesWith("failure for order-9").getFirst()).contains(" ERROR failures ");
	}

	@Test
	void aLoggerBelowTheRootLevelWritesNothing() {
		var logger = RealLogger.named("rootlevel.Service");

		logger.trace("rootlevel trace");
		logger.debug("rootlevel debug");
		logger.info("rootlevel info");
		logger.warn("rootlevel warn");
		logger.error("rootlevel error");

		this.log.awaitLinesWith("rootlevel error", 1);
		assertThat(this.log.linesWith("rootlevel "))
				.extracting(line -> line.substring(line.indexOf("] ") + 2))
				.containsExactly(
						"INFO  rootlevel.Service  - rootlevel info",
						"WARN  rootlevel.Service  - rootlevel warn",
						"ERROR rootlevel.Service  - rootlevel error");
		assertThat(logger.isDebugEnabled()).isFalse();
		assertThat(logger.isInfoEnabled()).isTrue();
	}

	@Test
	void aLoggerTakesTheLevelConfiguredForItsPackage() {
		var debugged = RealLogger.named("levels.debugged.Service");
		var quiet = RealLogger.named("levels.quiet.Service");

		debugged.trace("package trace");
		debugged.debug("package debug {}", 1);
		quiet.info("package info");
		quiet.warn("package warn");

		this.log.awaitLinesWith("package warn", 1);
		assertThat(this.log.linesWith("package "))
				.extracting(line -> line.substring(line.indexOf("] ") + 2))
				.containsExactly(
						"DEBUG levels.debugged.Service  - package debug 1",
						"WARN  levels.quiet.Service  - package warn");
		assertThat(debugged.isDebugEnabled()).isTrue();
		assertThat(debugged.isTraceEnabled()).isFalse();
		assertThat(quiet.isInfoEnabled()).isFalse();
	}

	@Test
	void aRenamedThreadPrintsItsNewName() throws Exception {
		var logger = RealLogger.named("renames");
		var worker = Thread.ofPlatform().name("before-rename").start(() -> {
			logger.info("rename first");
			Thread.currentThread().setName("after-rename");
			logger.info("rename second");
		});
		worker.join();

		assertThat(this.log.awaitLinesWith("rename first", 1).getFirst()).contains(" [before-rename] ");
		assertThat(this.log.awaitLinesWith("rename second", 1).getFirst()).contains(" [after-rename] ");
	}

	@Test
	void aLineLongerThanTheThreadsBufferIsWrittenWhole() {
		var body = "y".repeat(5_000);

		RealLogger.named("long").info("long-line {}", body);

		assertThat(this.log.awaitLinesWith("long-line", 1).getFirst()).endsWith("- long-line " + body);
	}

	@Test
	void markersAndTheFluentApiWriteOrdinaryLines() {
		var logger = RealLogger.named("apis");

		logger.info("test 1 {}", 1);

		logger.info(MarkerFactory.getMarker("AUDIT"), "marker line {}", 1);
		logger.atWarn().setMessage("fluent line {}").addArgument(2).log();

		assertThat(this.log.awaitLinesWith("marker line", 1).getFirst()).endsWith("INFO  apis  - marker line 1");
		assertThat(this.log.awaitLinesWith("fluent line", 1).getFirst()).endsWith("WARN  apis  - fluent line 2");
	}

}
