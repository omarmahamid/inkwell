package inkwell;

import java.io.IOException;
import java.io.OutputStream;

final class StreamSink implements Sink {

	private final OutputStream stream;

	StreamSink(OutputStream stream) {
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
