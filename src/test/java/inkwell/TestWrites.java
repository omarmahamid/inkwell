package inkwell;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class TestWrites {

	private TestWrites() {
	}

	static void write(Sink sink, String text) throws IOException {
		var bytes = text.getBytes(StandardCharsets.UTF_8);
		sink.write(bytes, bytes.length);
	}

}
