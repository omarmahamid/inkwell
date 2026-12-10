package inkwell.internal.ring;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class Ring {

	// The ASCII bytes of "INKWELL1": marks a file as an Inkwell ring.
	static final long MAGIC = 0x494E4B57454C4C31L;

	public static final byte KIND_LOG = 1;

	public static final byte KIND_PAD = 2;

	public static final long NO_SPACE = -1L;

	private static final VarHandle LONG = ValueLayout.JAVA_LONG.varHandle();

	private static final VarHandle INT = ValueLayout.JAVA_INT.varHandle();

	private static final long FILE_HEADER = 4096;

	// tail, head and clean each get their own 128 bytes, so callers and the drainer never write the same cache line.
	private static final long LINE = 128;

	private static final long STRIPE_HEADER = 3 * LINE;

	private static final long CLEAN_SHUTDOWN_AT = 24;

	private static final int SPINS_BEFORE_WAIT = 16;

	private final MemorySegment segment;

	private final FileChannel channel;

	private final int stripes;

	private final long stripeBytes;

	private final long stripeMask;

	private final long dataStart;

	private final SpaceWaiters[] waiters;

	private Ring(MemorySegment segment, FileChannel channel, int stripes, long stripeBytes) {
		this.segment = segment;
		this.channel = channel;
		this.stripes = stripes;
		this.stripeBytes = stripeBytes;
		this.stripeMask = stripeBytes - 1;
		this.dataStart = dataStart(stripes);
		this.waiters = new SpaceWaiters[stripes];
		for (var s = 0; s < stripes; s++) {
			this.waiters[s] = new SpaceWaiters();
		}
	}

	public static Ring heap(int stripes, int stripeBytes) {
		var total = totalBytes(stripes, stripeBytes);
		var segment = MemorySegment.ofArray(new long[(int) (total / Long.BYTES)]);
		var ring = new Ring(segment, null, stripes, stripeBytes);
		ring.writeFreshHeader();
		return ring;
	}

	public static Ring mapped(Path file, int stripes, int stripeBytes) {
		var total = totalBytes(stripes, stripeBytes);
		try {
			var channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
			if (channel.size() != total) {
				writeZeros(channel, total);
			}
			var segment = channel.map(FileChannel.MapMode.READ_WRITE, 0, total, Arena.global());
			return new Ring(segment, channel, stripes, stripeBytes);
		} catch (IOException e) {
			throw new UncheckedIOException("Cannot create the ring file " + file, e);
		}
	}

	// Rounds up to the next multiple of 4096, so the stripe data starts on a memory page boundary.
	private static long dataStart(int stripes) {
		return (FILE_HEADER + stripes * STRIPE_HEADER + 4095) & ~4095L;
	}

	private static long totalBytes(int stripes, long stripeBytes) {
		return dataStart(stripes) + stripes * stripeBytes;
	}

	private static void writeZeros(FileChannel channel, long total) throws IOException {
		channel.truncate(0);
		var zeros = ByteBuffer.allocateDirect(1 << 20);
		var position = 0L;
		while (position < total) {
			zeros.clear();
			zeros.limit((int) Math.min(zeros.capacity(), total - position));
			position += channel.write(zeros, position);
		}
		channel.force(true);
	}

	public boolean holdsUncleanRun() {
		return (long) LONG.get(this.segment, 0L) == MAGIC && (int) INT.get(this.segment, CLEAN_SHUTDOWN_AT) == 0;
	}

	public boolean matchesGeometry() {
		return (int) INT.get(this.segment, 8L) == this.stripes && (long) LONG.get(this.segment, 16L) == this.stripeBytes;
	}

	public void writeFreshHeader() {
		this.segment.fill((byte) 0);
		INT.set(this.segment, 8L, this.stripes);
		LONG.set(this.segment, 16L, this.stripeBytes);
		INT.set(this.segment, CLEAN_SHUTDOWN_AT, 0);
		LONG.setRelease(this.segment, 0L, MAGIC);
	}

	public void markCleanShutdown() {
		INT.setRelease(this.segment, CLEAN_SHUTDOWN_AT, 1);
	}

	public int stripes() {
		return this.stripes;
	}

	public MemorySegment segment() {
		return this.segment;
	}

	public long claim(int stripe, int size) {
		var tailAt = tailAt(stripe);
		var cleanAt = cleanAt(stripe);
		var spins = 0;
		while (true) {
			var tail = (long) LONG.getVolatile(this.segment, tailAt);
			var offset = tail & this.stripeMask;
			var pad = offset + size > this.stripeBytes ? this.stripeBytes - offset : 0;
			var clean = (long) LONG.getAcquire(this.segment, cleanAt);
			if (tail + pad + size >= clean + this.stripeBytes) {
				if (this.waiters[stripe].closed()) {
					return NO_SPACE;
				}
				if (spins < SPINS_BEFORE_WAIT) {
					spins++;
					Thread.onSpinWait();
				} else {
					this.waiters[stripe].awaitCleanPast(this.segment, cleanAt, clean);
				}
				continue;
			}
			if (LONG.compareAndSet(this.segment, tailAt, tail, tail + pad + size)) {
				var base = dataAt(stripe);
				if (pad > 0) {
					this.segment.set(ValueLayout.JAVA_BYTE, base + offset + 4, KIND_PAD);
					INT.setRelease(this.segment, base + offset, (int) pad);
					offset = 0;
				}
				var record = base + offset;
				INT.set(this.segment, record, -size);
				return record;
			}
		}
	}

	public void commit(long record, int size) {
		INT.setRelease(this.segment, record, size);
	}

	public int lengthAt(long record) {
		return (int) INT.getAcquire(this.segment, record);
	}

	public long tail(int stripe) {
		return (long) LONG.getVolatile(this.segment, tailAt(stripe));
	}

	long head(int stripe) {
		return (long) LONG.getAcquire(this.segment, headAt(stripe));
	}

	public long recordAt(int stripe, long position) {
		return dataAt(stripe) + (position & this.stripeMask);
	}

	public long stripeBytes() {
		return this.stripeBytes;
	}

	public void release(int stripe, long from, long to) {
		LONG.setRelease(this.segment, headAt(stripe), to);
		var base = dataAt(stripe);
		var position = from;
		while (position < to) {
			var offset = position & this.stripeMask;
			var run = Math.min(to - position, this.stripeBytes - offset);
			this.segment.asSlice(base + offset, run).fill((byte) 0);
			position += run;
		}
		LONG.setVolatile(this.segment, cleanAt(stripe), to);
		this.waiters[stripe].wakeAll();
	}

	public void shutWrites() {
		for (var waiter : this.waiters) {
			waiter.close();
		}
	}

	void resetPositions() {
		for (var s = 0; s < this.stripes; s++) {
			this.segment.asSlice(dataAt(s), this.stripeBytes).fill((byte) 0);
			LONG.set(this.segment, tailAt(s), 0L);
			LONG.set(this.segment, headAt(s), 0L);
			LONG.setRelease(this.segment, cleanAt(s), 0L);
		}
		INT.setRelease(this.segment, CLEAN_SHUTDOWN_AT, 0);
	}

	public void close() {
		if (this.channel == null) {
			return;
		}
		try {
			this.channel.close();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private long tailAt(int stripe) {
		return FILE_HEADER + stripe * STRIPE_HEADER;
	}

	private long headAt(int stripe) {
		return FILE_HEADER + stripe * STRIPE_HEADER + LINE;
	}

	private long cleanAt(int stripe) {
		return FILE_HEADER + stripe * STRIPE_HEADER + 2 * LINE;
	}

	private long dataAt(int stripe) {
		return this.dataStart + stripe * this.stripeBytes;
	}

}
