package inkwell.internal.sink;

import inkwell.Sink;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class FileSink implements Sink {

	private final FileChannel channel;

	public FileSink(Path file) throws IOException {
		this.channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		var view = ByteBuffer.wrap(buffer, 0, length);
		while (view.hasRemaining()) {
			this.channel.write(view);
		}
	}

	@Override
	public void close() throws IOException {
		this.channel.close();
	}

}
