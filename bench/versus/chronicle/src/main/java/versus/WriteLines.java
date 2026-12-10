package versus;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.slf4j.LoggerFactory;

public final class WriteLines {

	private WriteLines() {
	}

	public static void main(String[] args) throws Exception {
		var logger = args[0];
		var directory = Files.createDirectories(Path.of(args[1]));
		var threads = Integer.parseInt(args[2]);
		var linesPerThread = Long.parseLong(args[3]);
		LoggerSetup.use(logger, directory);
		var log = LoggerFactory.getLogger(LoggerSetup.LOGGER_NAME);
		var workers = new ArrayList<Thread>();
		for (var thread = 0; thread < threads; thread++) {
			workers.add(Thread.ofPlatform().start(() -> {
				for (long order = 0; order < linesPerThread; order++) {
					log.info(LoggerSetup.TEMPLATE, order, "alice");
				}
			}));
		}
		for (var worker : workers) {
			worker.join();
		}
	}

}
