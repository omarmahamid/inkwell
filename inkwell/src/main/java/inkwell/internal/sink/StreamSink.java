package inkwell.internal.sink;

import inkwell.Sink;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

public final class StreamSink implements Sink {

	private final OutputStream stream;

	private final boolean standardOutput;

	public StreamSink(OutputStream stream) {
		this(stream, false);
	}

	private StreamSink(OutputStream stream, boolean standardOutput) {
		this.stream = stream;
		this.standardOutput = standardOutput;
	}

	public static StreamSink standardOutput() {
		return new StreamSink(new FileOutputStream(FileDescriptor.out), true);
	}

	public boolean writesToStandardOutput() {
		return this.standardOutput;
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		this.stream.write(buffer, 0, length);
		this.stream.flush();
	}

	@Override
	public void close() throws IOException {
		this.stream.flush();
	}

}
