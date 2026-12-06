package inkwell;

import java.io.IOException;

public interface Sink {

	void write(byte[] buffer, int length) throws IOException;

	void close() throws IOException;

}
