package inkwell;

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
import org.openjdk.jmh.annotations.Warmup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
public class ColorBenchmark {

	@Param({"PLAIN", "COLORED"})
	public Look look;

	private Logger logger;

	private long sequence;

	public static void main(String[] args) throws Exception {
		org.openjdk.jmh.Main.main(args);
	}

	@Setup(Level.Trial)
	public void bind() throws IOException {
		System.setProperty("slf4j.provider", "inkwell.InkwellServiceProvider");
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.MAPPED)
				.ringFile(Files.createTempFile("inkwell-jmh", ".bin"))
				.sink(Sinks.file(Path.of("/dev/null")))
				.pattern(this.look.pattern)
				.color(this.look.color)
				.build());
		this.logger = LoggerFactory.getLogger("orders");
	}

	@Benchmark
	public void infoWithTwoArguments() {
		this.logger.info("order {} placed by {}", this.sequence++, "alice");
	}

	public enum Look {

		PLAIN("%d{yyyy-MM-dd HH:mm:ss.SSSXXX} %-5level --- [%thread] %logger : %msg%n", ColorMode.NEVER),

		COLORED("%faint(%d{yyyy-MM-dd HH:mm:ss.SSSXXX}) %clr(%-5level) %faint(--- [%thread]) %cyan(%logger) %faint(:) %msg%n", ColorMode.ALWAYS);

		private final String pattern;

		private final ColorMode color;

		Look(String pattern, ColorMode color) {
			this.pattern = pattern;
			this.color = color;
		}

	}

}
