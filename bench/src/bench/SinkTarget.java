package bench;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class SinkTarget {

	private final LineChecker checker;

	private final Path file;

	private final CheckingDiscardStream discard;

	private long fileOffset;

	private long fileNewlines;

	private SinkTarget(LineChecker checker, Path file, CheckingDiscardStream discard) {
		this.checker = checker;
		this.file = file;
		this.discard = discard;
	}

	static SinkTarget of(String sink, Path file, int threads) throws IOException {
		var checker = new LineChecker(threads);
		return switch (sink) {
			case "discard" -> new SinkTarget(checker, null, new CheckingDiscardStream(checker));
			case "file" -> {
				Files.deleteIfExists(file);
				yield new SinkTarget(checker, file, null);
			}
			default -> throw new IllegalArgumentException("The sink must be file or discard, got " + sink);
		};
	}

	OutputStream discard() {
		return this.discard;
	}

	Path file() {
		return this.file;
	}

	String writer() {
		return this.discard == null ? "file" : String.valueOf(this.discard.writer()).replace(' ', '_');
	}

	long linesSoFar() {
		if (this.file == null) {
			return this.checker.lines();
		}
		try (var channel = FileChannel.open(this.file, StandardOpenOption.READ)) {
			var buffer = ByteBuffer.allocate(1 << 20);
			while (true) {
				buffer.clear();
				var read = channel.read(buffer, this.fileOffset);
				if (read <= 0) {
					return this.fileNewlines;
				}
				for (var i = 0; i < read; i++) {
					if (buffer.get(i) == '\n') {
						this.fileNewlines++;
					}
				}
				this.fileOffset += read;
			}
		} catch (IOException e) {
			return this.fileNewlines;
		}
	}

	void awaitQuiet(long target) throws InterruptedException {
		var last = -1L;
		var stableSince = System.nanoTime();
		while (true) {
			var now = linesSoFar();
			if (now >= target) {
				return;
			}
			if (now != last) {
				last = now;
				stableSince = System.nanoTime();
			} else if (System.nanoTime() - stableSince > 300_000_000L) {
				return;
			}
			Thread.sleep(5);
		}
	}

	Verdict verify(long[] callsPerThread, boolean lossAllowed) {
		if (this.file != null) {
			try (var channel = FileChannel.open(this.file, StandardOpenOption.READ)) {
				var bytes = new byte[1 << 22];
				var buffer = ByteBuffer.wrap(bytes);
				while (true) {
					buffer.clear();
					var read = channel.read(buffer);
					if (read <= 0) {
						break;
					}
					this.checker.feed(bytes, 0, read);
				}
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
		return this.checker.verdict(callsPerThread, lossAllowed);
	}

}
