package inkwell;

import java.io.IOException;

final class FanOutSink implements Sink {

	private final Sink[] sinks;

	FanOutSink(Sink[] sinks) {
		this.sinks = sinks.clone();
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		for (var sink : this.sinks) {
			sink.write(buffer, length);
		}
	}

	@Override
	public void close() throws IOException {
		for (var sink : this.sinks) {
			sink.close();
		}
	}

}
