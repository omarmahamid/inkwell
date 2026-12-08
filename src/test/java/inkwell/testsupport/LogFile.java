package inkwell.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

public final class LogFile {

	private final Path file;

	LogFile(Path file) {
		this.file = file;
	}

	Path path() {
		return this.file;
	}

	public String text() {
		try {
			var text = Files.readString(this.file, StandardCharsets.UTF_8);
			return text.substring(0, text.lastIndexOf('\n') + 1);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public List<String> linesWith(String token) {
		return text().lines().filter(line -> line.contains(token)).toList();
	}

	public List<String> awaitLinesWith(String token, int count) {
		var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (true) {
			var lines = linesWith(token);
			if (lines.size() >= count) {
				return lines;
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("Expected " + count + " lines with <" + token + "> but " + this.file + " holds " + lines.size() + ": " + lines);
			}
			LockSupport.parkNanos(1_000_000L);
		}
	}

}
