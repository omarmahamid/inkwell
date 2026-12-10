package inkwell.testsupport;

import inkwell.Sink;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class TestWrites {

	private TestWrites() {
	}

	public static void write(Sink sink, String text) throws IOException {
		var bytes = text.getBytes(StandardCharsets.UTF_8);
		sink.write(bytes, bytes.length);
	}

}
