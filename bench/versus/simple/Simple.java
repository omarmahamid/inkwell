import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.RingKind;
import inkwell.Sinks;
import java.nio.file.Path;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public final class Simple {

	public static void main(String[] args) throws InterruptedException {
		var threads = Integer.parseInt(args[0]);
		var linesPerThread = Long.parseLong(args[1]) / threads;
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.sink(args[2].equals("-") ? Sinks.stdout() : Sinks.file(Path.of(args[2])))
				.level(Level.INFO)
				.shutdownHook(true)
				.build());
		var logger = LoggerFactory.getLogger("bench.Orders");

		var workers = new Thread[threads];
		for (var t = 0; t < threads; t++) {
			workers[t] = Thread.ofPlatform().name("worker-" + t).start(() -> {
				for (var i = 0L; i < linesPerThread; i++) {
					logger.info("order {} placed by {}", i, "alice");
				}
			});
		}
		for (var worker : workers) {
			worker.join();
		}
	}

}
