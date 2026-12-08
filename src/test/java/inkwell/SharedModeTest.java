package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.ChildProcess;
import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SharedModeTest {

	private static final Pattern TAGGED_LINE = Pattern.compile("([AB]) line (\\d+) end p{150}");

	private static final long LINES_PER_PROCESS = 4_000;

	@TempDir
	Path directory;

	@Test
	void everyForbiddenCombinationIsRejectedWithAMessage() {
		var pattern = this.directory + "/app.%d{yyyy-MM-dd}.%i.log";

		assertThatThrownBy(() -> Sinks.rollingFile(this.directory.resolve("a.log")).shared(true).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shared needs a rolling pattern sink");
		assertThatThrownBy(() -> Sinks.rollingPattern(this.directory + "/app.%i.log").shared(true).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shared needs a period");
		assertThatThrownBy(() -> Sinks.rollingPattern(pattern).shared(true).maxBytes(100).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shared can not be combined with maxBytes");
		assertThatThrownBy(() -> Sinks.rollingPattern(pattern + ".gz").shared(true).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shared can not be combined with compression");
		assertThatThrownBy(() -> Sinks.rollingPattern(pattern).shared(true).compress(Compression.GZIP).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shared can not be combined with compression");
		assertThatThrownBy(() -> Sinks.rollingPattern(pattern).shared(true).cron("0 0 * * * ?").build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cron needs an active file");
		assertThatThrownBy(() -> Sinks.rollingPattern(pattern).shared(true).rollOnStart(true).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rollOnStart needs an active file");
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	@Test
	void twoSharedSinksInOneProcessAppendToTheSameFileWithoutLosingOrTearingALine() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:00:00Z"));
		var first = sharedSink(time);
		var second = sharedSink(time);

		for (var line = 0; line < 500; line++) {
			TestWrites.write(first, "first " + line + " " + "x".repeat(line % 50) + "\n");
			TestWrites.write(second, "second " + line + " " + "y".repeat(line % 50) + "\n");
		}
		first.close();
		second.close();

		var lines = Files.readAllLines(this.directory.resolve("app.2026-12-07.log"));
		assertThat(lines).hasSize(1000);
		assertThat(lines).allMatch(line -> line.matches("first \\d+ x*") || line.matches("second \\d+ y*"));
	}

	@Test
	void eachSharedSinkSwitchesToTheNextPeriodOnItsOwn() throws IOException {
		var firstTime = new SettableTime(Instant.parse("2026-12-07T23:59:00Z"));
		var secondTime = new SettableTime(Instant.parse("2026-12-07T23:59:00Z"));
		var first = sharedSink(firstTime);
		var second = sharedSink(secondTime);

		TestWrites.write(first, "first before\n");
		firstTime.set(Instant.parse("2026-12-08T00:00:01Z"));
		TestWrites.write(first, "first after\n");
		TestWrites.write(second, "second before\n");
		secondTime.set(Instant.parse("2026-12-08T00:00:05Z"));
		TestWrites.write(second, "second after\n");
		first.close();
		second.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log", "app.2026-12-08.log");
		assertThat(Files.readAllLines(this.directory.resolve("app.2026-12-07.log"))).containsExactly("first before", "second before");
		assertThat(Files.readAllLines(this.directory.resolve("app.2026-12-08.log"))).containsExactly("first after", "second after");
	}

	@Test
	void deletingAFinishedFileTwiceFromTwoSharedSinksIsHarmless() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:00:00Z"));
		var first = Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log").shared(true).maxFiles(1).timeSource(time, ZoneOffset.UTC).build();
		var second = Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log").shared(true).maxFiles(1).timeSource(time, ZoneOffset.UTC).build();

		for (var day = 8; day <= 11; day++) {
			time.set(Instant.parse("2026-12-" + String.format("%02d", day) + "T10:00:00Z"));
			TestWrites.write(first, "first " + day + "\n");
			TestWrites.write(second, "second " + day + "\n");
		}
		first.close();
		second.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-10.log", "app.2026-12-11.log");
	}

	@Test
	void twoSeparateProcessesWriteTheSamePatternWithEveryLineIntactAndPresentExactlyOnce() throws Exception {
		var logs = this.directory.resolve("logs");
		Files.writeString(this.directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.sink=rolling:" + path(logs) + "/app.%d{yyyy-MM-dd}.log",
				"inkwell.file.shared=true",
				"inkwell.pattern=%msg%n"));
		var start = this.directory.resolve("start");

		var first = ChildProcess.start(this.directory, List.of(), "tagged", "A", Long.toString(LINES_PER_PROCESS), start.toString());
		var second = ChildProcess.start(this.directory, List.of(), "tagged", "B", Long.toString(LINES_PER_PROCESS), start.toString());
		awaitStarted(first);
		awaitStarted(second);
		Files.createFile(start);
		var firstResult = first.awaitExit();
		var secondResult = second.awaitExit();

		assertThat(firstResult.exit()).isZero();
		assertThat(secondResult.exit()).isZero();
		var fromA = new ArrayList<Long>();
		var fromB = new ArrayList<Long>();
		var switchesBetweenProcesses = 0;
		var previous = "";
		try (var files = Files.list(logs)) {
			for (var file : files.toList()) {
				for (var line : Files.readAllLines(file)) {
					var matcher = TAGGED_LINE.matcher(line);
					assertThat(matcher.matches()).as("a whole line, got: " + line).isTrue();
					(matcher.group(1).equals("A") ? fromA : fromB).add(Long.parseLong(matcher.group(2)));
					switchesBetweenProcesses += matcher.group(1).equals(previous) ? 0 : 1;
					previous = matcher.group(1);
				}
			}
		}
		assertThat(switchesBetweenProcesses).as("the two processes wrote at the same time").isGreaterThan(2);
		var expected = LongStream.range(0, LINES_PER_PROCESS).boxed().toList();
		assertThat(fromA).containsExactlyInAnyOrderElementsOf(expected);
		assertThat(fromB).containsExactlyInAnyOrderElementsOf(expected);
	}

	private Sink sharedSink(SettableTime time) {
		return Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log")
				.shared(true)
				.timeSource(time, ZoneOffset.UTC)
				.build();
	}

	private static void awaitStarted(ChildProcess child) throws InterruptedException {
		var deadline = System.nanoTime() + 30_000_000_000L;
		while (!child.hasPrinted("recovered=")) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("A child process did not start");
			}
			Thread.sleep(10);
		}
	}

	private static String path(Path path) {
		return path.toString().replace('\\', '/');
	}

}
