package inkwell.internal.format;

import java.nio.charset.StandardCharsets;

final class Digits {

	private static final byte[] SMALLEST = "-9223372036854775808".getBytes(StandardCharsets.US_ASCII);

	private static final long EIGHT_DIGITS = 100_000_000L;

	private static final byte[] PAIRS = pairs();

	private Digits() {
	}

	static int writeLong(long value, byte[] out, int at) {
		if (value >= 0) {
			return positive(value, out, at);
		}
		if (value == Long.MIN_VALUE) {
			System.arraycopy(SMALLEST, 0, out, at, SMALLEST.length);
			return at + SMALLEST.length;
		}
		out[at] = '-';
		return positive(-value, out, at + 1);
	}

	static void threeDigits(int value, byte[] out, int at) {
		var hundreds = value / 100;
		var pair = (value - hundreds * 100) * 2;
		out[at] = (byte) ('0' + hundreds);
		out[at + 1] = PAIRS[pair];
		out[at + 2] = PAIRS[pair + 1];
	}

	private static int positive(long value, byte[] out, int at) {
		if (value < EIGHT_DIGITS) {
			return upToEightDigits((int) value, out, at);
		}
		var high = value / EIGHT_DIGITS;
		var end = positive(high, out, at);
		eightDigits((int) (value - high * EIGHT_DIGITS), out, end);
		return end + 8;
	}

	private static int upToEightDigits(int value, byte[] out, int at) {
		var digits = value < 10 ? 1 : value < 100 ? 2 : value < 1_000 ? 3 : value < 10_000 ? 4
				: value < 100_000 ? 5 : value < 1_000_000 ? 6 : value < 10_000_000 ? 7 : 8;
		var end = at + digits;
		var position = end;
		var rest = value;
		while (rest >= 100) {
			var quotient = rest / 100;
			var pair = (rest - quotient * 100) * 2;
			out[position - 2] = PAIRS[pair];
			out[position - 1] = PAIRS[pair + 1];
			position -= 2;
			rest = quotient;
		}
		if (rest >= 10) {
			out[position - 2] = PAIRS[rest * 2];
			out[position - 1] = PAIRS[rest * 2 + 1];
		} else {
			out[position - 1] = (byte) ('0' + rest);
		}
		return end;
	}

	private static void eightDigits(int value, byte[] out, int at) {
		var rest = value;
		for (var position = at + 6; position >= at; position -= 2) {
			var quotient = rest / 100;
			var pair = (rest - quotient * 100) * 2;
			out[position] = PAIRS[pair];
			out[position + 1] = PAIRS[pair + 1];
			rest = quotient;
		}
	}

	private static byte[] pairs() {
		var pairs = new byte[200];
		for (var i = 0; i < 100; i++) {
			pairs[i * 2] = (byte) ('0' + i / 10);
			pairs[i * 2 + 1] = (byte) ('0' + i % 10);
		}
		return pairs;
	}

}
