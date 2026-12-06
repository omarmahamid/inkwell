package inkwell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

final class LogFile {

	private final Path file;

	private final boolean echo = Boolean.getBoolean("inkwell.test.echo") || System.getProperty("idea.test.cyclic.buffer.size") != null;

	LogFile(Path file) {
		this.file = file;
	}

	Path path() {
		return this.file;
	}

	String text() {
		try {
			var text = Files.readString(this.file, StandardCharsets.UTF_8);
			return text.substring(0, text.lastIndexOf('\n') + 1);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	List<String> linesWith(String token) {
		return text().lines().filter(line -> line.contains(token)).toList();
	}

	List<String> awaitLinesWith(String token, int count) {
		var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (true) {
			var lines = linesWith(token);
			if (lines.size() >= count) {
				if (this.echo && lines.size() <= 20) {
					lines.forEach(System.out::println);
				}
				return lines;
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("Expected " + count + " lines with <" + token + "> but " + this.file + " holds " + lines.size() + ": " + lines);
			}
			LockSupport.parkNanos(1_000_000L);
		}
	}

}
