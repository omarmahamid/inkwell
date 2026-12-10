package inkwell.internal.format;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

final class JsonText {

	private static final VarHandle LONG_AT = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

	private static final long ONES = 0x0101010101010101L;

	private static final long HIGH = 0x8080808080808080L;

	private static final long SPACES = ONES * 0x20;

	private static final long QUOTES = ONES * '"';

	private static final long SLASHES = ONES * '\\';

	private static final byte[] HEX = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'};

	private static final byte[] WIDTH = widths();

	private static final byte[] SHORT = shortEscapes();

	private JsonText() {
	}

	// Tests 8 bytes per step: a byte is flagged when it is above 127, below 32, a quote or a backslash.
	static boolean plainAscii(byte[] bytes, int from, int to) {
		var i = from;
		for (; i + Long.BYTES <= to; i += Long.BYTES) {
			var x = (long) LONG_AT.get(bytes, i);
			var quote = x ^ QUOTES;
			var slash = x ^ SLASHES;
			if (((x | ((x - SPACES) & ~x) | ((quote - ONES) & ~quote) | ((slash - ONES) & ~slash)) & HIGH) != 0) {
				return false;
			}
		}
		for (; i < to; i++) {
			var b = bytes[i];
			if (b < 0x20 || b == '"' || b == '\\') {
				return false;
			}
		}
		return true;
	}

	static boolean plainUtf8(byte[] bytes, int from, int to) {
		var i = from;
		for (; i + Long.BYTES <= to; i += Long.BYTES) {
			var x = (long) LONG_AT.get(bytes, i);
			var quote = x ^ QUOTES;
			var slash = x ^ SLASHES;
			if (((((x - SPACES) & ~x) | ((quote - ONES) & ~quote) | ((slash - ONES) & ~slash)) & HIGH) != 0) {
				return false;
			}
		}
		for (; i < to; i++) {
			var b = bytes[i];
			if ((b >= 0 && b < 0x20) || b == '"' || b == '\\') {
				return false;
			}
		}
		return true;
	}

	static boolean wide(String text) {
		var length = text.length();
		for (var i = 0; i < length; i++) {
			if (text.charAt(i) >= 0x100) {
				return true;
			}
		}
		return false;
	}

	static int escapedLength(String text) {
		var length = 0;
		var count = text.length();
		for (var i = 0; i < count; i++) {
			var c = text.charAt(i);
			if (c < 0x80) {
				length += WIDTH[c];
			} else if (c < 0x800) {
				length += 2;
			} else if (Character.isHighSurrogate(c) && i + 1 < count && Character.isLowSurrogate(text.charAt(i + 1))) {
				length += 4;
				i++;
			} else if (Character.isSurrogate(c)) {
				length += 6;
			} else {
				length += 3;
			}
		}
		return length;
	}

	static int escape(String text, byte[] out, int start) {
		var at = start;
		var count = text.length();
		for (var i = 0; i < count; i++) {
			var c = text.charAt(i);
			if (c < 0x80) {
				at = ascii((byte) c, out, at);
			} else if (c < 0x800) {
				out[at++] = (byte) (0xC0 | (c >> 6));
				out[at++] = (byte) (0x80 | (c & 0x3F));
			} else if (Character.isHighSurrogate(c) && i + 1 < count && Character.isLowSurrogate(text.charAt(i + 1))) {
				var point = Character.toCodePoint(c, text.charAt(++i));
				out[at++] = (byte) (0xF0 | (point >> 18));
				out[at++] = (byte) (0x80 | ((point >> 12) & 0x3F));
				out[at++] = (byte) (0x80 | ((point >> 6) & 0x3F));
				out[at++] = (byte) (0x80 | (point & 0x3F));
			} else if (Character.isSurrogate(c)) {
				at = unicode(c, out, at);
			} else {
				out[at++] = (byte) (0xE0 | (c >> 12));
				out[at++] = (byte) (0x80 | ((c >> 6) & 0x3F));
				out[at++] = (byte) (0x80 | (c & 0x3F));
			}
		}
		return at;
	}

	static int escapedLength(byte[] bytes, int from, int to) {
		var length = 0;
		for (var i = from; i < to; i++) {
			var b = bytes[i];
			length += b >= 0 ? WIDTH[b] : 1;
		}
		return length;
	}

	static void expand(byte[] bytes, int from, int to, int newTo) {
		var at = newTo;
		for (var i = to - 1; i >= from; i--) {
			var b = bytes[i];
			var width = b >= 0 ? WIDTH[b] : 1;
			at -= width;
			if (width == 1) {
				bytes[at] = b;
			} else {
				ascii(b, bytes, at);
			}
		}
	}

	static byte[] escaped(String text) {
		var out = new byte[escapedLength(text)];
		escape(text, out, 0);
		return out;
	}

	static byte[] escaped(byte[] utf8) {
		var out = new byte[escapedLength(utf8, 0, utf8.length)];
		var at = 0;
		for (var b : utf8) {
			if (b >= 0) {
				at = ascii(b, out, at);
			} else {
				out[at++] = b;
			}
		}
		return out;
	}

	private static int ascii(byte c, byte[] out, int at) {
		var width = WIDTH[c];
		if (width == 1) {
			out[at] = c;
			return at + 1;
		}
		if (width == 2) {
			out[at] = '\\';
			out[at + 1] = SHORT[c];
			return at + 2;
		}
		return unicode(c, out, at);
	}

	private static int unicode(int c, byte[] out, int at) {
		out[at] = '\\';
		out[at + 1] = 'u';
		out[at + 2] = HEX[(c >> 12) & 0xF];
		out[at + 3] = HEX[(c >> 8) & 0xF];
		out[at + 4] = HEX[(c >> 4) & 0xF];
		out[at + 5] = HEX[c & 0xF];
		return at + 6;
	}

	private static byte[] shortEscapes() {
		var letters = new byte[128];
		letters['"'] = '"';
		letters['\\'] = '\\';
		letters['\b'] = 'b';
		letters['\t'] = 't';
		letters['\n'] = 'n';
		letters['\f'] = 'f';
		letters['\r'] = 'r';
		return letters;
	}

	private static byte[] widths() {
		var widths = new byte[128];
		var letters = shortEscapes();
		for (var c = 0; c < 128; c++) {
			widths[c] = (byte) (letters[c] != 0 ? 2 : c < 0x20 ? 6 : 1);
		}
		return widths;
	}

}
