package inkwell;

import inkwell.internal.sink.DiscardSink;
import inkwell.internal.sink.FanOutSink;
import inkwell.internal.sink.FileSink;
import inkwell.internal.sink.StreamSink;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;

public final class Sinks {

	private Sinks() {
	}

	public static Sink file(Path file) {
		try {
			return new FileSink(file);
		} catch (IOException e) {
			throw new UncheckedIOException("Cannot open the log file " + file, e);
		}
	}

	public static RollingFileSink.Builder rollingFile(Path file) {
		return RollingFileSink.Builder.forActiveFile(file);
	}

	public static RollingFileSink.Builder rollingPattern(String pattern) {
		return RollingFileSink.Builder.forPattern(pattern);
	}

	public static Sink stream(OutputStream stream) {
		return new StreamSink(stream);
	}

	public static Sink stdout() {
		return new StreamSink(new FileOutputStream(FileDescriptor.out));
	}

	public static Sink all(Sink... sinks) {
		if (sinks == null || sinks.length == 0) {
			throw new IllegalArgumentException("At least one sink is needed");
		}
		for (var sink : sinks) {
			if (sink == null) {
				throw new IllegalArgumentException("A sink can not be null");
			}
		}
		return new FanOutSink(sinks);
	}

	public static Sink discard() {
		return new DiscardSink();
	}

}
