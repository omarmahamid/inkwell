package bench;

import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.InkwellLoggerFactory;
import inkwell.RingKind;
import inkwell.Sinks;
import java.io.OutputStream;
import java.nio.file.Path;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public final class InkwellSetup implements BackendSetup {

	@Override
	public Runnable start(String variant, boolean enabled, OutputStream discardSink, Path file) {
		var ring = switch (variant) {
			case "mapped" -> RingKind.MAPPED;
			case "heap" -> RingKind.HEAP;
			default -> throw new IllegalArgumentException("The Inkwell variant must be mapped or heap, got " + variant);
		};
		var ringFile = Path.of(System.getProperty("bench.ringFile", "inkwell-ring.bin"));
		Inkwell.configure(InkwellConfig.builder()
				.ring(ring)
				.ringFile(ringFile)
				.sink(file != null ? Sinks.file(file) : Sinks.stream(discardSink))
				.level(enabled ? Level.INFO : Level.WARN)
				.pattern(Workload.PATTERN)
				.build());
		var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
		return factory::stop;
	}

}
