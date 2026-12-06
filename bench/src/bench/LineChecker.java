package bench;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class LineChecker {

	private static final byte[] STAMP_SHAPE = "dddd-dd-dd dd:dd:dd,ddd".getBytes(StandardCharsets.US_ASCII);

	private static final VarHandle LONG_VIEW = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

	private static final VarHandle STAMP_WORD = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);

	private static final long NEWLINES = 0x0A0A0A0A0A0A0A0AL;

	private static final long ONES = 0x0101010101010101L;

	private static final long HIGHS = 0x8080808080808080L;

	private static final byte[] PLACED_BY = " placed by w".getBytes(StandardCharsets.US_ASCII);

	private static final int STAMP_WIDTH = 23;

	private final long[] next;

	private final long[] gaps;

	private final byte[] buffer = new byte[1 << 22];

	private int filled;

	private long counted;

	private volatile long lines;

	private long disorders;

	private long unparseable;

	private final byte[] stampScratch = new byte[STAMP_WIDTH + 1];

	private long previousHigh = Long.MIN_VALUE;

	private long previousMiddle;

	private long previousLow;

	private long backwardLines;

	private long maxBackwardMillis;

	private String firstProblem;

	LineChecker(int threads) {
		this.next = new long[threads];
		this.gaps = new long[threads];
	}

	void feed(byte[] bytes, int offset, int length) {
		var remaining = length;
		var from = offset;
		while (remaining > 0) {
			var chunk = Math.min(remaining, this.buffer.length - this.filled);
			if (chunk == 0) {
				throw new IllegalStateException("a line longer than " + this.buffer.length + " bytes reached the checker");
			}
			System.arraycopy(bytes, from, this.buffer, this.filled, chunk);
			this.filled += chunk;
			from += chunk;
			remaining -= chunk;
			consumeCompleteLines();
		}
	}

	long lines() {
		return this.lines;
	}

	Verdict verdict(long[] callsPerThread, boolean lossAllowed) {
		var calls = 0L;
		var missing = 0L;
		for (var t = 0; t < callsPerThread.length; t++) {
			calls += callsPerThread[t];
			missing += this.gaps[t] + (callsPerThread[t] - this.next[t]);
		}
		var dropped = calls - this.counted;
		var problems = new StringBuilder();
		if (this.disorders > 0) {
			problems.append("out-of-order-or-duplicate=").append(this.disorders).append(' ');
		}
		if (this.unparseable > 0) {
			problems.append("unparseable=").append(this.unparseable).append(' ');
		}
		if (this.filled != 0) {
			problems.append("trailing-partial-line-bytes=").append(this.filled).append(' ');
		}
		if (missing != dropped) {
			problems.append("missing-by-sequence=").append(missing).append("-differs-from-calls-minus-lines=").append(dropped).append(' ');
		}
		if (!lossAllowed && dropped != 0) {
			problems.append("lost-lines=").append(dropped).append(' ');
		}
		if (this.firstProblem != null) {
			problems.append("first=").append(this.firstProblem);
		}
		return new Verdict(calls, this.counted, dropped, this.backwardLines, this.maxBackwardMillis, problems.toString().trim());
	}

	private void consumeCompleteLines() {
		var start = 0;
		var position = 0;
		var limit = this.filled;
		while (true) {
			var newline = indexOfNewline(position, limit);
			if (newline < 0) {
				break;
			}
			checkLine(start, newline);
			start = newline + 1;
			position = start;
		}
		this.lines = this.counted;
		if (start > 0) {
			System.arraycopy(this.buffer, start, this.buffer, 0, limit - start);
			this.filled = limit - start;
		}
	}

	private int indexOfNewline(int from, int limit) {
		var position = from;
		while (position + 8 <= limit) {
			var word = (long) LONG_VIEW.get(this.buffer, position) ^ NEWLINES;
			var found = (word - ONES) & ~word & HIGHS;
			if (found != 0) {
				return position + (Long.numberOfTrailingZeros(found) >>> 3);
			}
			position += 8;
		}
		while (position < limit) {
			if (this.buffer[position] == '\n') {
				return position;
			}
			position++;
		}
		return -1;
	}

	private void checkLine(int start, int newline) {
		this.counted++;
		var tagStart = newline - 2;
		var markerStart = tagStart - PLACED_BY.length;
		if (newline - start <= STAMP_WIDTH || markerStart <= start || !stampShaped(start) || !digit(tagStart) || !digit(tagStart + 1) || !matchesMarker(markerStart)) {
			rejectUnparseable(start, newline);
			return;
		}
		trackOrder(start);
		var thread = (this.buffer[tagStart] - '0') * 10 + (this.buffer[tagStart + 1] - '0');
		var position = markerStart - 1;
		var sequence = 0L;
		var scale = 1L;
		while (position > start && digit(position)) {
			sequence += (this.buffer[position] - '0') * scale;
			scale *= 10;
			position--;
		}
		if (scale == 1 || thread >= this.next.length) {
			rejectUnparseable(start, newline);
			return;
		}
		var expected = this.next[thread];
		if (sequence == expected) {
			this.next[thread] = sequence + 1;
		} else if (sequence > expected) {
			this.gaps[thread] += sequence - expected;
			this.next[thread] = sequence + 1;
		} else {
			this.disorders++;
			if (this.firstProblem == null) {
				this.firstProblem = "thread " + thread + " expected " + expected + " got " + sequence;
			}
		}
	}

	private void trackOrder(int start) {
		var high = (long) STAMP_WORD.get(this.buffer, start);
		var middle = (long) STAMP_WORD.get(this.buffer, start + 8);
		var low = (long) STAMP_WORD.get(this.buffer, start + 15);
		var order = high != this.previousHigh ? Long.compare(high, this.previousHigh)
				: middle != this.previousMiddle ? Long.compare(middle, this.previousMiddle)
				: Long.compare(low, this.previousLow);
		if (order < 0) {
			this.backwardLines++;
			var step = stampMillis(this.previousHigh, this.previousMiddle, this.previousLow) - stampMillis(high, middle, low);
			this.maxBackwardMillis = Math.max(this.maxBackwardMillis, step);
		}
		this.previousHigh = high;
		this.previousMiddle = middle;
		this.previousLow = low;
	}

	private long stampMillis(long high, long middle, long low) {
		STAMP_WORD.set(this.stampScratch, 0, high);
		STAMP_WORD.set(this.stampScratch, 8, middle);
		STAMP_WORD.set(this.stampScratch, 15, low);
		var days = (number(0, 4) * 12L + number(5, 2)) * 31L + number(8, 2);
		return ((days * 24L + number(11, 2)) * 60L + number(14, 2)) * 60_000L + number(17, 2) * 1000L + number(20, 3);
	}

	private int number(int from, int width) {
		var value = 0;
		for (var i = from; i < from + width; i++) {
			value = value * 10 + (this.stampScratch[i] - '0');
		}
		return value;
	}

	private boolean digit(int position) {
		var b = this.buffer[position];
		return b >= '0' && b <= '9';
	}

	private boolean stampShaped(int start) {
		for (var i = 0; i < STAMP_SHAPE.length; i++) {
			var b = this.buffer[start + i];
			if (STAMP_SHAPE[i] == 'd' ? b < '0' || b > '9' : b != STAMP_SHAPE[i]) {
				return false;
			}
		}
		return true;
	}

	private boolean matchesMarker(int from) {
		for (var i = 0; i < PLACED_BY.length; i++) {
			if (this.buffer[from + i] != PLACED_BY[i]) {
				return false;
			}
		}
		return true;
	}

	private void rejectUnparseable(int start, int newline) {
		this.unparseable++;
		if (this.firstProblem == null) {
			this.firstProblem = "unparseable line: " + new String(this.buffer, start, Math.min(newline - start, 200), StandardCharsets.UTF_8).replaceAll("\\p{Cntrl}", "?");
		}
	}

}
