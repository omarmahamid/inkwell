package inkwell.internal.format;

import java.nio.charset.StandardCharsets;
import java.util.function.Function;

public final class TextCache {

	private static final int SLOTS = 256;

	private static final byte[] KEY_START = ",\"".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] KEY_END = "\":".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] QUOTE = "\"".getBytes(StandardCharsets.US_ASCII);

	private final Entry[] entries = new Entry[SLOTS];

	private final String[] seenOnce = new String[SLOTS];

	private final Function<String, byte[]> render;

	private TextCache(Function<String, byte[]> render) {
		this.render = render;
	}

	public static TextCache ofKeys() {
		return new TextCache(key -> wrapped(KEY_START, key, KEY_END));
	}

	public static TextCache ofMessages(byte[] messageKey) {
		var before = java.util.Arrays.copyOf(messageKey, messageKey.length + 1);
		before[messageKey.length] = '"';
		return new TextCache(message -> wrapped(before, message, QUOTE));
	}

	public byte[] find(String text) {
		var slot = text.hashCode() & (SLOTS - 1);
		var entry = this.entries[slot];
		if (entry != null && entry.source == text) {
			return entry.bytes;
		}
		if (this.seenOnce[slot] != text) {
			this.seenOnce[slot] = text;
			return null;
		}
		var fresh = new Entry(text, this.render.apply(text));
		this.entries[slot] = fresh;
		return fresh.bytes;
	}

	private static byte[] wrapped(byte[] before, String text, byte[] after) {
		var escaped = JsonText.escaped(text);
		var out = new byte[before.length + escaped.length + after.length];
		System.arraycopy(before, 0, out, 0, before.length);
		System.arraycopy(escaped, 0, out, before.length, escaped.length);
		System.arraycopy(after, 0, out, before.length + escaped.length, after.length);
		return out;
	}

	private record Entry(String source, byte[] bytes) {
	}

}
