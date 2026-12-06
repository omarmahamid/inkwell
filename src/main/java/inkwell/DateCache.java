package inkwell;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

final class DateCache {

	static final int WIDTH = 23;

	private final ZoneId zone = ZoneId.systemDefault();

	private volatile RenderedSecond current = new RenderedSecond(Long.MIN_VALUE, new byte[19]);

	int write(long epochMillis, byte[] out, int at) {
		var second = Math.floorDiv(epochMillis, 1000L);
		var rendered = this.current;
		if (rendered.epochSecond() != second) {
			rendered = render(second);
			this.current = rendered;
		}
		System.arraycopy(rendered.text(), 0, out, at, 19);
		var millis = (int) Math.floorMod(epochMillis, 1000L);
		out[at + 19] = ',';
		out[at + 20] = (byte) ('0' + millis / 100);
		out[at + 21] = (byte) ('0' + millis / 10 % 10);
		out[at + 22] = (byte) ('0' + millis % 10);
		return at + WIDTH;
	}

	private RenderedSecond render(long second) {
		var time = LocalDateTime.ofInstant(Instant.ofEpochSecond(second), this.zone);
		var text = new byte[19];
		put(text, 0, time.getYear(), 4);
		text[4] = '-';
		put(text, 5, time.getMonthValue(), 2);
		text[7] = '-';
		put(text, 8, time.getDayOfMonth(), 2);
		text[10] = ' ';
		put(text, 11, time.getHour(), 2);
		text[13] = ':';
		put(text, 14, time.getMinute(), 2);
		text[16] = ':';
		put(text, 17, time.getSecond(), 2);
		return new RenderedSecond(second, text);
	}

	private static void put(byte[] text, int at, int value, int width) {
		var remaining = value;
		for (var i = width - 1; i >= 0; i--) {
			text[at + i] = (byte) ('0' + remaining % 10);
			remaining /= 10;
		}
	}

	private record RenderedSecond(long epochSecond, byte[] text) {
	}

}
