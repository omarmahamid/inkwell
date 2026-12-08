package inkwell.internal.rolling.compress;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class Compressor {

	private static final Path STOP = Path.of("stop");

	private final CompressionFormat compression;

	private final BlockingQueue<Path> queue = new LinkedBlockingQueue<>();

	private final OnceReporter failures = new OnceReporter("could not compress a finished log file, it stays uncompressed");

	private final Thread thread;

	public Compressor(CompressionFormat compression) {
		this.compression = compression;
		this.thread = Thread.ofPlatform().name("inkwell-compressor").daemon(true).priority(Thread.MIN_PRIORITY).unstarted(this::run);
		this.thread.start();
	}

	public void submit(Path plainFile) {
		this.queue.add(plainFile);
	}

	public void close() {
		this.queue.add(STOP);
		try {
			this.thread.join();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void run() {
		while (true) {
			Path plain;
			try {
				plain = this.queue.take();
			} catch (InterruptedException e) {
				return;
			}
			if (plain == STOP) {
				return;
			}
			try {
				compress(plain);
			} catch (NoSuchFileException e) {
				continue;
			} catch (IOException | RuntimeException | LinkageError e) {
				this.failures.report(new IOException(plain.toString(), e));
			}
		}
	}

	private void compress(Path plain) throws IOException {
		var name = plain.getFileName().toString();
		var target = plain.resolveSibling(name + this.compression.ending());
		var temporary = plain.resolveSibling(target.getFileName() + ".tmp");
		var modified = Files.getLastModifiedTime(plain);
		try (var input = Files.newInputStream(plain); var channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
				StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
			try (var output = this.compression.wrap(new KeepsChannelOpen(Channels.newOutputStream(channel)), name)) {
				input.transferTo(output);
			}
			channel.force(true);
		} catch (IOException | RuntimeException | LinkageError e) {
			Files.deleteIfExists(temporary);
			throw e;
		}
		Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
		Files.setLastModifiedTime(target, modified);
		Files.deleteIfExists(plain);
	}

	private static final class KeepsChannelOpen extends FilterOutputStream {

		private KeepsChannelOpen(OutputStream channelStream) {
			super(channelStream);
		}

		@Override
		public void write(byte[] buffer, int offset, int length) throws IOException {
			this.out.write(buffer, offset, length);
		}

		@Override
		public void close() throws IOException {
			this.out.flush();
		}

	}

}
