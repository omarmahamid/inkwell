import inkwell.Events;
import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.JsonField;
import inkwell.JsonTime;
import inkwell.LineFormat;
import inkwell.RingKind;
import inkwell.Sink;
import inkwell.Sinks;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

public final class Versus {

	private static final long FIRST_ORDER = 10_000_000L;

	public static void main(String[] args) throws Exception {
		var variant = args[0];
		var sinkKind = args[1];
		var threads = Integer.parseInt(args[2]);
		var total = Long.parseLong(args[3]);
		var warmUps = Integer.parseInt(args[4]);
		var runs = Integer.parseInt(args[5]);
		var folder = Path.of(args[6]);
		var file = folder.resolve("inkwell.log");
		Files.deleteIfExists(file);
		var onFile = sinkKind.equals("file");
		var sink = new Counting(onFile ? Sinks.file(file) : Sinks.discard());
		var config = InkwellConfig.builder().sink(sink).level(Level.INFO);
		var json = variant.startsWith("inkwell-json");
		if (json) {
			config.format(LineFormat.JSON).jsonTime(JsonTime.EPOCH_MILLIS);
			if (variant.startsWith("inkwell-json-lean")) {
				config.jsonOmit(JsonField.THREAD, JsonField.LOGGER).jsonLowerCaseLevels(true);
			}
		}
		if (variant.endsWith("-mapped")) {
			var ring = folder.resolve("inkwell-ring.bin");
			Files.deleteIfExists(ring);
			config.ring(RingKind.MAPPED).ringFile(ring);
		} else {
			config.ring(RingKind.HEAP);
		}
		Inkwell.configure(config.build());
		var logger = LoggerFactory.getLogger("bench.Orders");

		var lineLength = lengthOfOneLine(logger, sink, json);
		for (var run = -warmUps; run < runs; run++) {
			if (onFile) {
				truncate(file);
			}
			var before = sink.bytes;
			var perThread = total / threads;
			var ready = new CountDownLatch(threads);
			var go = new CountDownLatch(1);
			var workers = new Thread[threads];
			for (var t = 0; t < threads; t++) {
				var first = FIRST_ORDER + t * perThread;
				workers[t] = Thread.ofPlatform().name("worker-" + t).start(() -> {
					ready.countDown();
					await(go);
					if (json) {
						for (var i = 0L; i < perThread; i++) {
							Events.info(logger).i64("order", first + i).str("user", "alice").log("order placed");
						}
					} else {
						for (var i = 0L; i < perThread; i++) {
							logger.info("order {} placed by {}", first + i, "alice");
						}
					}
				});
			}
			ready.await();
			var start = System.nanoTime();
			go.countDown();
			for (var worker : workers) {
				worker.join();
			}
			var callerNanos = System.nanoTime() - start;
			var expected = before + perThread * threads * lineLength;
			while (sink.bytes < expected) {
				Thread.onSpinWait();
			}
			var drainedNanos = System.nanoTime() - start;
			var delivered = (sink.bytes - before) / lineLength;
			var ok = sink.bytes == expected && (!onFile || newlines(file) == perThread * threads);
			System.out.println("RESULT\t" + variant + "\t" + sinkKind + "\t" + threads + "\t" + run + "\t" + callerNanos + "\t"
					+ drainedNanos + "\t" + delivered + "\t0\t" + lineLength + "\t" + ok);
		}
		System.exit(0);
	}

	private static int lengthOfOneLine(Logger logger, Counting sink, boolean json) throws InterruptedException {
		var probe = Thread.ofPlatform().name("worker-0").start(() -> {
			if (json) {
				Events.info(logger).i64("order", FIRST_ORDER).str("user", "alice").log("order placed");
			} else {
				logger.info("order {} placed by {}", FIRST_ORDER, "alice");
			}
		});
		probe.join();
		while (sink.bytes == 0) {
			LockSupport.parkNanos(1_000_000L);
		}
		LockSupport.parkNanos(100_000_000L);
		return (int) sink.bytes;
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void truncate(Path file) throws IOException {
		try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
			channel.truncate(0);
		}
	}

	private static long newlines(Path file) throws IOException {
		var count = 0L;
		var buffer = ByteBuffer.allocateDirect(1 << 20);
		try (var channel = FileChannel.open(file, StandardOpenOption.READ)) {
			while (channel.read(buffer) >= 0) {
				buffer.flip();
				while (buffer.hasRemaining()) {
					if (buffer.get() == '\n') {
						count++;
					}
				}
				buffer.clear();
			}
		}
		return count;
	}

	private static final class Counting implements Sink {

		private final Sink target;

		private volatile long bytes;

		private Counting(Sink target) {
			this.target = target;
		}

		@Override
		public void write(byte[] buffer, int length) throws IOException {
			this.target.write(buffer, length);
			this.bytes += length;
		}

		@Override
		public void close() throws IOException {
			this.target.close();
		}

	}

}
