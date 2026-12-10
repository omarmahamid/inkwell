package inkwell.testsupport;

import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.InkwellServiceProvider;
import inkwell.RingKind;
import inkwell.Sinks;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public final class RealLogger {

	public static final LogFile LOG;

	private static final boolean ECHO = Boolean.getBoolean("inkwell.test.echo") || System.getProperty("idea.test.cyclic.buffer.size") != null;

	static {
		System.setProperty("slf4j.provider", InkwellServiceProvider.class.getName());
		try {
			var directory = Files.createTempDirectory("inkwell-test");
			LOG = new LogFile(directory.resolve("application.log"));
			Inkwell.configure(InkwellConfig.builder()
					.ring(RingKind.MAPPED)
					.ringFile(directory.resolve("ring.bin"))
					.sink(ECHO ? Sinks.all(Sinks.stream(System.out), Sinks.file(LOG.path())) : Sinks.file(LOG.path()))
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

	public static Logger named(String name) {
		return LoggerFactory.getLogger(name);
	}

}
