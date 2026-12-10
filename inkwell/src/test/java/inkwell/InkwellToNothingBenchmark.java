package inkwell;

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
import org.openjdk.jmh.annotations.Warmup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class InkwellToNothingBenchmark {

	private Logger logger;

	public static void main(String[] args) throws Exception {
		org.openjdk.jmh.Main.main(args);
	}

	@Setup(Level.Trial)
	public void logToNothing() {
		System.setProperty("slf4j.provider", InkwellServiceProvider.class.getName());
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.sink(Sinks.discard())
				.build());
		this.logger = LoggerFactory.getLogger("bench.Orders");
	}

	@Benchmark
	public void infoToNothing(Caller caller) {
		this.logger.info("order {} placed by {}", caller.order++, "alice");
	}

	@Benchmark
	public void debugBelowTheLevel(Caller caller) {
		this.logger.debug("order {} placed by {}", caller.order++, "alice");
	}

	@State(Scope.Thread)
	public static class Caller {

		private long order = 10_000_000L;

	}

}
