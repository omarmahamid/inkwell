package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class EngineTest {

	private static final byte[] LOGGER = "orders".getBytes(StandardCharsets.UTF_8);

	private static final int INFO = 2;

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

	private static Engine engine(Sink sink) {
		var config = InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.stripes(1)
				.stripeBytes(4096)
				.sink(sink)
				.build();
		return new Engine(config, new InkwellMdcAdapter());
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
