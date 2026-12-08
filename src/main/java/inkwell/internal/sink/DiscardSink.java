package inkwell.internal.sink;

import inkwell.Sink;

public final class DiscardSink implements Sink {

	@Override
	public void write(byte[] buffer, int length) {
	}

	@Override
	public void close() {
	}

}
