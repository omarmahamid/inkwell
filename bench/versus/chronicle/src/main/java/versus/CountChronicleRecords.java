package versus;

import java.nio.file.Path;
import net.openhft.chronicle.queue.ChronicleQueue;

public final class CountChronicleRecords {

	private CountChronicleRecords() {
	}

	public static void main(String[] args) {
		var records = 0L;
		var wellFormed = 0L;
		var bytes = 0L;
		var sample = "";
		try (var queue = ChronicleQueue.singleBuilder(Path.of(args[0])).readOnly(true).build();
				var tailer = queue.createTailer()) {
			while (true) {
				try (var document = tailer.readingDocument()) {
					if (!document.isPresent()) {
						break;
					}
					var wire = document.wire();
					bytes += wire.bytes().readRemaining();
					var timestamp = wire.read("ts").int64();
					var level = wire.read("level").text();
					var thread = wire.read("threadName").text();
					var logger = wire.read("loggerName").text();
					var message = wire.read("message").text();
					var arguments = new StringBuilder();
					wire.read("args").sequence(arguments, (into, values) -> {
						while (values.hasNextSequenceItem()) {
							into.append(values.object()).append(' ');
						}
					});
					records++;
					if (timestamp > 0 && "INFO".equals(level) && LoggerSetup.LOGGER_NAME.equals(logger)
							&& LoggerSetup.TEMPLATE.equals(message) && arguments.toString().endsWith("alice ")) {
						wellFormed++;
					}
					if (records == 1) {
						sample = timestamp + " " + level + " [" + thread + "] " + logger + " " + message + " args: " + arguments;
					}
				}
			}
		}
		System.out.println(records + " records, " + wellFormed + " well formed, " + (records == 0 ? 0 : bytes / records)
				+ " bytes each");
		System.out.println("first: " + sample);
	}

}
