package inkwell.internal.sink;

import inkwell.Sink;
import java.io.IOException;
import java.io.OutputStream;

public final class StreamSink implements Sink {

	private final OutputStream stream;

	public StreamSink(OutputStream stream) {
		this.stream = stream;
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
