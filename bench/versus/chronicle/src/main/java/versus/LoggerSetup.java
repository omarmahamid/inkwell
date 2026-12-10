package versus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

final class LoggerSetup {

	static final String TEMPLATE = "order {} placed by {}";

	static final String LOGGER_NAME = "bench.Orders";

	private LoggerSetup() {
	}

	static void use(String logger, Path directory) throws IOException, ReflectiveOperationException {
		switch (logger) {
			case "inkwell-heap" -> useInkwell("heap", directory);
			case "inkwell-mapped" -> useInkwell("mapped", directory);
			case "chronicle" -> useChronicle(directory);
			case "chronicle-appender-per-thread" -> {
				useChronicle(directory);
				AppenderPerThreadLogWriter.replaceTheShippedWriterFor(LOGGER_NAME);
			}
			default -> throw new IllegalArgumentException(
					"The logger must be inkwell-heap, inkwell-mapped, chronicle or chronicle-appender-per-thread, got " + logger);
		}
	}

	static void deleteEverythingIn(Path directory) throws IOException {
		try (var paths = Files.walk(directory)) {
			for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
	}

	private static void useInkwell(String ring, Path directory) {
		System.setProperty("slf4j.provider", "inkwell.InkwellServiceProvider");
		System.setProperty("inkwell.ring", ring);
		System.setProperty("inkwell.file", directory.resolve("inkwell-ring.bin").toString());
		System.setProperty("inkwell.sink", "file:" + directory.resolve("inkwell.log"));
		System.setProperty("inkwell.level", "INFO");
		System.setProperty("inkwell.shutdownHook", "true");
	}

	private static void useChronicle(Path directory) throws IOException {
		var properties = directory.resolve("chronicle-logger.properties");
		Files.writeString(properties, "chronicle.logger.root.path=" + directory.resolve("queue") + "\n"
				+ "chronicle.logger.root.level=info\n");
		System.setProperty("slf4j.provider", "org.slf4j.impl.ChronicleServiceProvider");
		System.setProperty("chronicle.logger.properties", properties.toString());
	}

}
