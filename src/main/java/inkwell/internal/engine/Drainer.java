package inkwell.internal.engine;

import inkwell.Sink;
import inkwell.internal.ring.RecordLayout;
import inkwell.internal.ring.Ring;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.locks.LockSupport;

final class Drainer implements Runnable {

	private static final int CYCLE_BUDGET = 1 << 16;

	private static final long NOT_READY = Long.MIN_VALUE;

	private static final int FLUSH_BYTES = 64 << 10;

	private static final long FLUSH_NANOS = 1_000_000L;

	private final Ring ring;

	private final MemorySegment segment;

	private final Clock clock;

	private final Sink sink;

	private final long windowNanos;

	private final long[] cursors;

	private final long[] released;

	private final long[] heapTimestamps;

	private final int[] heapStripes;

	private byte[] batch = new byte[1 << 20];

	private int batchLength;

	private long firstUnflushedAt;

	private volatile boolean running = true;

	private volatile boolean failed;

	Drainer(Ring ring, Clock clock, Sink sink, long windowNanos) {
		this.ring = ring;
		this.segment = ring.segment();
		this.clock = clock;
		this.sink = sink;
		this.windowNanos = windowNanos;
		this.cursors = new long[ring.stripes()];
		this.released = new long[ring.stripes()];
		this.heapTimestamps = new long[ring.stripes()];
		this.heapStripes = new int[ring.stripes()];
	}

	void requestStop() {
		this.running = false;
	}

	boolean failed() {
		return this.failed;
	}

	@Override
	public void run() {
		try {
			var idle = 0;
			while (true) {
				var stopping = !this.running;
				var drained = cycle(stopping);
				if (drained > 0) {
					idle = 0;
					continue;
				}
				flush();
				if (stopping && everythingConsumed()) {
					break;
				}
				idle = idleWait(idle);
			}
			flush();
			this.sink.close();
		} catch (IOException e) {
			this.failed = true;
			throw new UncheckedIOException("The sink failed, lines logged from now on are discarded", e);
		} finally {
			this.ring.shutWrites();
		}
	}

	private int cycle(boolean stopping) throws IOException {
		var watermark = stopping ? Long.MAX_VALUE : this.clock.now() - this.windowNanos;
		var advanced = false;
		var size = 0;
		for (var s = 0; s < this.cursors.length; s++) {
			var before = this.cursors[s];
			var timestamp = readyHead(s, watermark);
			advanced |= this.cursors[s] != before;
			if (timestamp != NOT_READY) {
				size = push(size, timestamp, s);
			}
		}
		var count = 0;
		while (size > 0 && count < CYCLE_BUDGET) {
			var stripe = this.heapStripes[0];
			emit(stripe);
			count++;
			var timestamp = readyHead(stripe, watermark);
			if (timestamp == NOT_READY) {
				size--;
				this.heapTimestamps[0] = this.heapTimestamps[size];
				this.heapStripes[0] = this.heapStripes[size];
			} else {
				this.heapTimestamps[0] = timestamp;
			}
			siftDown(size);
		}
		if (count == 0) {
			return advanced ? 1 : 0;
		}
		if (this.batchLength >= FLUSH_BYTES || System.nanoTime() - this.firstUnflushedAt >= FLUSH_NANOS) {
			flush();
		}
		return count;
	}

	private long readyHead(int stripe, long watermark) {
		while (true) {
			var record = this.ring.recordAt(stripe, this.cursors[stripe]);
			var length = this.ring.lengthAt(record);
			if (length <= 0) {
				return NOT_READY;
			}
			if (this.segment.get(ValueLayout.JAVA_BYTE, record + RecordLayout.KIND) == Ring.KIND_PAD) {
				this.cursors[stripe] += length;
				continue;
			}
			var timestamp = this.segment.get(ValueLayout.JAVA_LONG, record + RecordLayout.TIMESTAMP);
			return timestamp > watermark ? NOT_READY : timestamp;
		}
	}

	private void emit(int stripe) throws IOException {
		var record = this.ring.recordAt(stripe, this.cursors[stripe]);
		var textLength = this.segment.get(ValueLayout.JAVA_INT, record + RecordLayout.TEXT_LENGTH);
		ensureRoom(textLength);
		if (this.batchLength == 0) {
			this.firstUnflushedAt = System.nanoTime();
		}
		MemorySegment.copy(this.segment, ValueLayout.JAVA_BYTE, record + RecordLayout.PAYLOAD, this.batch, this.batchLength, textLength);
		this.batchLength += textLength;
		this.cursors[stripe] += this.segment.get(ValueLayout.JAVA_INT, record);
	}

	private int push(int size, long timestamp, int stripe) {
		var i = size;
		while (i > 0) {
			var parent = (i - 1) >>> 1;
			if (this.heapTimestamps[parent] <= timestamp) {
				break;
			}
			this.heapTimestamps[i] = this.heapTimestamps[parent];
			this.heapStripes[i] = this.heapStripes[parent];
			i = parent;
		}
		this.heapTimestamps[i] = timestamp;
		this.heapStripes[i] = stripe;
		return size + 1;
	}

	private void siftDown(int size) {
		var timestamp = this.heapTimestamps[0];
		var stripe = this.heapStripes[0];
		var i = 0;
		while (true) {
			var child = 2 * i + 1;
			if (child >= size) {
				break;
			}
			if (child + 1 < size && this.heapTimestamps[child + 1] < this.heapTimestamps[child]) {
				child++;
			}
			if (this.heapTimestamps[child] >= timestamp) {
				break;
			}
			this.heapTimestamps[i] = this.heapTimestamps[child];
			this.heapStripes[i] = this.heapStripes[child];
			i = child;
		}
		this.heapTimestamps[i] = timestamp;
		this.heapStripes[i] = stripe;
	}

	private void ensureRoom(int needed) throws IOException {
		if (this.batch.length - this.batchLength >= needed) {
			return;
		}
		writeBatch();
		if (this.batch.length < needed) {
			this.batch = new byte[needed];
		}
	}

	private void flush() throws IOException {
		writeBatch();
		for (var s = 0; s < this.cursors.length; s++) {
			if (this.released[s] != this.cursors[s]) {
				this.ring.release(s, this.released[s], this.cursors[s]);
				this.released[s] = this.cursors[s];
			}
		}
	}

	private void writeBatch() throws IOException {
		if (this.batchLength > 0) {
			this.sink.write(this.batch, this.batchLength);
			this.batchLength = 0;
		}
	}

	private boolean everythingConsumed() {
		for (var s = 0; s < this.cursors.length; s++) {
			if (this.ring.tail(s) != this.cursors[s]) {
				return false;
			}
		}
		return true;
	}

	private static int idleWait(int idle) {
		if (idle < 100) {
			Thread.onSpinWait();
		} else if (idle < 200) {
			Thread.yield();
		} else {
			LockSupport.parkNanos(100_000L);
		}
		return idle + 1;
	}

}
