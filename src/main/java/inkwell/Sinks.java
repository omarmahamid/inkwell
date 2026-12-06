package inkwell;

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

	public static Sink stream(OutputStream stream) {
		return new StreamSink(stream);
	}

	public static Sink stdout() {
		return new StreamSink(new FileOutputStream(FileDescriptor.out));
	}

	public static Sink discard() {
		return new DiscardSink();
	}

}
