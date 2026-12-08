package inkwell.internal.format;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

public record MessageTemplate(String source, byte[][] parts, int length) {

	private static final byte[] NULL_TEXT = "null".getBytes(StandardCharsets.US_ASCII);

	public static MessageTemplate compile(String source) {
		var parts = new ArrayList<byte[]>();
		var from = 0;
		var brace = source.indexOf("{}");
		while (brace >= 0) {
			parts.add(source.substring(from, brace).getBytes(StandardCharsets.UTF_8));
			from = brace + 2;
			brace = source.indexOf("{}", from);
		}
		parts.add(source.substring(from).getBytes(StandardCharsets.UTF_8));
		var length = 2 * (parts.size() - 1);
		for (var part : parts) {
			length += part.length;
		}
		return new MessageTemplate(source, parts.toArray(new byte[0][]), length);
	}

	int render(byte[] out, int start, int argCount, Object a, Object b, Object[] more) {
		var at = start;
		var used = 0;
		var placeholders = this.parts.length - 1;
		while (used < argCount && used < placeholders) {
			at = copy(this.parts[used], out, at);
			at = argument(out, at, used == 0 ? a : used == 1 ? b : more[used - 2]);
			used++;
		}
		at = copy(this.parts[used], out, at);
		for (var next = used + 1; next <= placeholders; next++) {
			out[at++] = '{';
			out[at++] = '}';
			at = copy(this.parts[next], out, at);
		}
		return at;
	}

	private static int copy(byte[] bytes, byte[] out, int at) {
		System.arraycopy(bytes, 0, out, at, bytes.length);
		return at + bytes.length;
	}

	@SuppressWarnings("deprecation")
	private static int argument(byte[] out, int at, Object value) {
		return switch (value) {
			case null -> copy(NULL_TEXT, out, at);
			case Long l -> writeLong(l, out, at);
			case Integer i -> writeLong(i, out, at);
			case String s -> {
				s.getBytes(0, s.length(), out, at);
				yield at + s.length();
			}
			default -> copy((byte[]) value, out, at);
		};
	}

	private static int writeLong(long value, byte[] out, int at) {
		if (value == Long.MIN_VALUE) {
			var text = Long.toString(value).getBytes(StandardCharsets.US_ASCII);
			System.arraycopy(text, 0, out, at, text.length);
			return at + text.length;
		}
		var position = at;
		var remaining = value;
		if (remaining < 0) {
			out[position++] = '-';
			remaining = -remaining;
		}
		var digits = 1;
		for (var probe = remaining; probe >= 10; probe /= 10) {
			digits++;
		}
		var end = position + digits;
		for (var p = end - 1; p >= position; p--) {
			out[p] = (byte) ('0' + remaining % 10);
			remaining /= 10;
		}
		return end;
	}

}
