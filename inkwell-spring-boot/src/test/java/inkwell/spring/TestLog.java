package inkwell.spring;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

final class TestLog {

	private static final Path FILE = Path.of("target/inkwell-spring-boot-test.log");

	private TestLog() {
	}

	static String uniqueName(String prefix) {
		return prefix + UUID.randomUUID().toString().replace("-", "");
	}

	static List<String> awaitLinesWith(String token) {
		var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (true) {
			var lines = linesWith(token);
			if (!lines.isEmpty()) {
				return lines;
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("No line with <" + token + "> in " + FILE.toAbsolutePath());
			}
			LockSupport.parkNanos(1_000_000L);
		}
	}

	static List<String> linesWith(String token) {
		try {
			if (!Files.exists(FILE)) {
				return List.of();
			}
			var text = Files.readString(FILE, StandardCharsets.UTF_8);
			return text.substring(0, text.lastIndexOf('\n') + 1).lines().filter(line -> line.contains(token)).toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

}
