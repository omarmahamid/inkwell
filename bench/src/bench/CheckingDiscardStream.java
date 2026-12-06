package bench;

import java.io.OutputStream;

final class CheckingDiscardStream extends OutputStream {

	private final LineChecker checker;

	private final byte[] single = new byte[1];

	private volatile String writer;

	CheckingDiscardStream(LineChecker checker) {
		this.checker = checker;
	}

	@Override
	public void write(int b) {
		noteWriter();
		this.single[0] = (byte) b;
		this.checker.feed(this.single, 0, 1);
	}

	@Override
	public void write(byte[] bytes, int offset, int length) {
		noteWriter();
		this.checker.feed(bytes, offset, length);
	}

	String writer() {
		return this.writer;
	}

	private void noteWriter() {
		if (this.writer == null) {
			this.writer = Thread.currentThread().getName();
		}
	}

}
