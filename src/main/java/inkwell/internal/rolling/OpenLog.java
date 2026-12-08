package inkwell.internal.rolling;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

final class OpenLog {

	private final Path path;

	private final FileChannel channel;

	private final boolean sharedWithOtherProcesses;

	private long bytes;

	private Instant openedAt;

	private OpenLog(Path path, FileChannel channel, boolean sharedWithOtherProcesses, long bytes, Instant openedAt) {
		this.path = path;
		this.channel = channel;
		this.sharedWithOtherProcesses = sharedWithOtherProcesses;
		this.bytes = bytes;
		this.openedAt = openedAt;
	}

	static OpenLog open(Path path, boolean sharedWithOtherProcesses, Instant now) throws IOException {
		var folder = path.getParent();
		if (folder != null) {
			Files.createDirectories(folder);
		}
		var channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
		try {
			if (!sharedWithOtherProcesses && !lockedByThisSink(channel)) {
				throw new IllegalStateException("The log file " + path + " is in use by another process");
			}
			var size = channel.size();
			var openedAt = size > 0 ? Files.getLastModifiedTime(path).toInstant() : now;
			return new OpenLog(path, channel, sharedWithOtherProcesses, size, openedAt);
		} catch (IOException | RuntimeException e) {
			channel.close();
			throw e;
		}
	}

	Path path() {
		return this.path;
	}

	long bytes() {
		return this.bytes;
	}

	Instant openedAt() {
		return this.openedAt;
	}

	void refresh(Instant now) {
		if (this.bytes == 0 && now.isAfter(this.openedAt)) {
			this.openedAt = now;
		}
	}

	void write(byte[] buffer, int length) throws IOException {
		var view = ByteBuffer.wrap(buffer, 0, length);
		if (this.sharedWithOtherProcesses) {
			try (var lock = this.channel.lock()) {
				writeAll(view);
			}
		} else {
			writeAll(view);
		}
		this.bytes += length;
	}

	void close() throws IOException {
		this.channel.close();
	}

	private void writeAll(ByteBuffer view) throws IOException {
		while (view.hasRemaining()) {
			this.channel.write(view);
		}
	}

	private static boolean lockedByThisSink(FileChannel channel) throws IOException {
		try {
			return channel.tryLock() != null;
		} catch (OverlappingFileLockException e) {
			return false;
		}
	}

}
