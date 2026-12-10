package inkwell.testsupport;

import inkwell.InkwellLoggerFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ChildApplication {

	private static final Logger logger = LoggerFactory.getLogger("child.orders");

	private ChildApplication() {
	}

	public static void main(String[] args) {
		var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
		System.out.println("recovered=" + factory.recoveredRecords());
		switch (args[0]) {
			case "levels" -> {
				logger.debug("child debug {}", 1);
				logger.info("child info {}", 2);
				LoggerFactory.getLogger("other.Service").info("other info");
				LoggerFactory.getLogger("other.Service").warn("other warn");
			}
			case "lines" -> {
				var count = Long.parseLong(args[1]);
				for (var i = 0L; i < count; i++) {
					logger.info("line {} end", i);
				}
				if (args[2].equals("halt")) {
					Runtime.getRuntime().halt(0);
				}
				factory.stop();
			}
			case "pausing" -> {
				var count = Long.parseLong(args[1]);
				for (var i = 0L; i < count; i++) {
					logger.info("line {} end", i);
					if (i == count / 2) {
						LockSupport.parkNanos(200_000_000L);
					}
				}
				if (args[2].equals("halt")) {
					Runtime.getRuntime().halt(0);
				}
				factory.stop();
			}
			case "tagged" -> {
				var token = args[1];
				var count = Long.parseLong(args[2]);
				var start = Path.of(args[3]);
				while (!Files.exists(start)) {
					LockSupport.parkNanos(1_000_000L);
				}
				var padding = "p".repeat(150);
				for (var i = 0L; i < count; i++) {
					logger.info("{} line {} end {}", token, i, padding);
				}
				factory.stop();
			}
			default -> throw new IllegalArgumentException("Unknown mode " + args[0]);
		}
	}

}
