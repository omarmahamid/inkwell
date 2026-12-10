package inkwell.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import inkwell.RingKind;
import inkwell.Sink;
import inkwell.Sinks;
import inkwell.internal.ring.RecordLayout;
import inkwell.testsupport.RolledFiles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EngineTest {

	private static final byte[] LOGGER = "orders".getBytes(StandardCharsets.UTF_8);

	private static final int INFO = 2;

	private static final String DEFAULT_PATTERN = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

	private static final long WINDOW_NANOS = 250_000L;

	@Test
	void aLineLongerThanHalfAStripeIsCutAndTheNextLineStillArrives() {
		var output = new ByteArrayOutputStream();
		var engine = engine(Sinks.stream(output));
		engine.start();

		assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
			engine.writer().write(INFO, LOGGER, "x".repeat(10_000), 0, null, null, null);
			engine.writer().write(INFO, LOGGER, "after", 0, null, null, null);
			engine.stop();
		});

		var lines = output.toString(StandardCharsets.UTF_8).split("\n");
		assertThat(lines).hasSize(2);
		assertThat(lines[0].length()).isEqualTo(2048 - RecordLayout.PAYLOAD - 1);
		assertThat(lines[0]).endsWith("xxxx");
		assertThat(lines[1]).endsWith("- after");
	}

	@Test
	void everySinkOfAGroupReceivesEveryLine() {
		var first = new ByteArrayOutputStream();
		var second = new ByteArrayOutputStream();
		var engine = engine(Sinks.all(Sinks.stream(first), Sinks.stream(second)));
		engine.start();

		engine.writer().write(INFO, LOGGER, "to both {}", 1, 7L, null, null);
		engine.stop();

		assertThat(first.toString(StandardCharsets.UTF_8)).endsWith("- to both 7\n");
		assertThat(second.toString(StandardCharsets.UTF_8)).isEqualTo(first.toString(StandardCharsets.UTF_8));
	}

	@Test
	void loggingAfterStopReturnsInsteadOfBlocking() {
		var engine = engine(Sinks.discard());
		engine.start();
		engine.stop();

		assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
			for (var i = 0; i < 10_000; i++) {
				engine.writer().write(INFO, LOGGER, "late line {}", 1, (long) i, null, null);
			}
		});
	}

	@Test
	void aFailingSinkDoesNotBlockItsCallers() {
		var engine = engine(new FailingSink());
		engine.start();

		assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
			for (var i = 0; i < 10_000; i++) {
				engine.writer().write(INFO, LOGGER, "line {}", 1, (long) i, null, null);
			}
			engine.stop();
		});
	}

	@Test
	void aRollingFileSinkKeepsEveryLineOverAllFilesWithNoneLostOrDuplicated(@TempDir Path directory) {
		var sink = Sinks.rollingFile(directory.resolve("application.log")).maxBytes(4096).build();
		var engine = new Engine(new EngineSettings(RingKind.HEAP, null, 1, 4096, sink, "%msg%n", WINDOW_NANOS), new InkwellMdcAdapter());
		engine.start();

		assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
			for (var i = 0; i < 3_000; i++) {
				engine.writer().write(INFO, LOGGER, "line {} end", 1, (long) i, null, null);
			}
			engine.stop();
		});

		assertThat(RolledFiles.inFileOrder(directory).size()).isGreaterThan(3);
		assertThat(RolledFiles.linesOverAllFiles(directory)).containsExactlyElementsOf(
				LongStream.range(0, 3_000).mapToObj(i -> "line " + i + " end").toList());
	}

	private static Engine engine(Sink sink) {
		return new Engine(new EngineSettings(RingKind.HEAP, null, 1, 4096, sink, DEFAULT_PATTERN, WINDOW_NANOS), new InkwellMdcAdapter());
	}

	private static final class FailingSink implements Sink {

		@Override
		public void write(byte[] buffer, int length) throws IOException {
			throw new IOException("disk full");
		}

		@Override
		public void close() {
		}

	}

}
