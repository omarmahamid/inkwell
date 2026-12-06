package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

class InkwellThroughSlf4jTest {

	private static final int THREADS = 4;

	private static final int LINES_PER_THREAD = 5_000;

	private static final Pattern LINE = Pattern.compile(
			"^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2},\\d{3} \\[(w\\d)] INFO  orders user=u\\d - order (\\d+) placed by w\\d$");

	@Test
	void everyLineLoggedThroughSlf4jReachesTheFileInItsThreadsOrder(@TempDir Path directory) throws Exception {
		var output = directory.resolve("app.log");
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.MAPPED)
				.ringFile(directory.resolve("ring.bin"))
				.sink(Sinks.file(output))
				.build());
		var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
		var logger = LoggerFactory.getLogger("orders");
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
		factory.stop();

		var lines = Files.readAllLines(output);
		var nextExpected = new HashMap<String, Long>();
		for (var line : lines) {
			var matcher = LINE.matcher(line);
			assertThat(matcher.matches()).as("line shape of <%s>", line).isTrue();
			var expected = nextExpected.getOrDefault(matcher.group(1), 0L);
			assertThat(Long.parseLong(matcher.group(2))).as("sequence of thread %s", matcher.group(1)).isEqualTo(expected);
			nextExpected.put(matcher.group(1), expected + 1);
		}
		assertThat(lines).hasSize(THREADS * LINES_PER_THREAD);
		assertThat(nextExpected).hasSize(THREADS).containsValue((long) LINES_PER_THREAD);
	}

}
