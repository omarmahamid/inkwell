package versus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class InkwellVersusChronicle {

	@Param({ "inkwell-heap", "inkwell-mapped", "chronicle", "chronicle-appender-per-thread" })
	public String logger;

	private Path directory;

	private Logger log;

	@Setup(Level.Trial)
	public void openTheLogger() throws IOException, ReflectiveOperationException {
		var parent = Path.of(System.getProperty("versus.dir", System.getProperty("java.io.tmpdir")));
		Files.createDirectories(parent);
		this.directory = Files.createTempDirectory(parent, this.logger + "-");
		LoggerSetup.use(this.logger, this.directory);
		this.log = LoggerFactory.getLogger(LoggerSetup.LOGGER_NAME);
	}

	@TearDown(Level.Trial)
	public void deleteTheLogs() throws IOException {
		LoggerSetup.deleteEverythingIn(this.directory);
	}

	@Benchmark
	public void info(Caller caller) {
		this.log.info(LoggerSetup.TEMPLATE, caller.order++, "alice");
	}

	@State(Scope.Thread)
	public static class Caller {

		private long order = 10_000_000L;

	}

}
