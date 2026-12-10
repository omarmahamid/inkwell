package inkwell;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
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
public class ZerologComparisonBenchmark {

	private Path logFile;

	private Logger logger;

	public static void main(String[] args) throws Exception {
		org.openjdk.jmh.Main.main(args);
	}

	@Setup(Level.Trial)
	public void logToAFile() throws IOException {
		this.logFile = Files.createTempFile("inkwell-jmh-", ".log");
		System.setProperty("slf4j.provider", InkwellServiceProvider.class.getName());
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.sink(Sinks.file(this.logFile))
				.build());
		this.logger = LoggerFactory.getLogger("bench.Orders");
	}

	@TearDown(Level.Iteration)
	public void emptyTheFile() throws IOException {
		try (var channel = FileChannel.open(this.logFile, StandardOpenOption.WRITE)) {
			channel.truncate(0);
		}
	}

	@TearDown(Level.Trial)
	public void deleteTheFile() throws IOException {
		Files.deleteIfExists(this.logFile);
	}

	@Benchmark
	public void infoToAFile(Caller caller) {
		this.logger.info("order {} placed by {}", caller.order++, "alice");
	}

	@State(Scope.Thread)
	public static class Caller {

		private long order = 10_000_000L;

	}

}
