package inkwell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

final class RealLogger {

	static final CapturingSink SINK = new CapturingSink();

	static {
		try {
			var directory = Files.createTempDirectory("inkwell-test");
			Inkwell.configure(InkwellConfig.builder()
					.ring(RingKind.MAPPED)
					.ringFile(directory.resolve("ring.bin"))
					.sink(SINK)
					.level(Level.INFO)
					.level("levels.debugged", Level.DEBUG)
					.level("levels.quiet", Level.WARN)
					.build());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private RealLogger() {
	}

	static Logger named(String name) {
		return LoggerFactory.getLogger(name);
	}

}
