package inkwell;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

final class CapturingSink implements Sink {

	private final StringBuilder text = new StringBuilder();

	@Override
	public synchronized void write(byte[] buffer, int length) {
		this.text.append(new String(buffer, 0, length, StandardCharsets.UTF_8));
	}

	@Override
	public void close() {
	}

	synchronized String text() {
		return this.text.toString();
	}

	List<String> linesWith(String token) {
		return text().lines().filter(line -> line.contains(token)).toList();
	}

	List<String> awaitLinesWith(String token, int count) {
		var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (true) {
			var lines = linesWith(token);
			if (lines.size() >= count) {
				return lines;
			}
			if (System.nanoTime() > deadline) {
				throw new AssertionError("Expected " + count + " lines with <" + token + "> but the sink holds " + lines.size() + ": " + lines);
			}
			Thread.onSpinWait();
		}
	}

}
