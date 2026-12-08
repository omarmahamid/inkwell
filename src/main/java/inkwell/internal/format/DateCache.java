package inkwell.internal.format;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

final class DateCache {

	static final int NO_ZONE = 0;

	static final int ZONE_DIGITS = 1;

	static final int ZONE_WITH_COLON = 2;

	private static final int[] WIDTHS = { 23, 28, 29 };

	private final ZoneId zone = ZoneId.systemDefault();

	private volatile RenderedSecond current = new RenderedSecond(Long.MIN_VALUE, new byte[19], new byte[6]);

	static int width(int zoneStyle) {
		return WIDTHS[zoneStyle];
	}

	void write(long epochMillis, byte[] out, int at, byte separator, int zoneStyle) {
		var second = Math.floorDiv(epochMillis, 1000L);
		var rendered = this.current;
		if (rendered.epochSecond() != second) {
			rendered = render(second);
			this.current = rendered;
		}
		System.arraycopy(rendered.text(), 0, out, at, 19);
		var millis = (int) Math.floorMod(epochMillis, 1000L);
		out[at + 19] = separator;
		out[at + 20] = (byte) ('0' + millis / 100);
		out[at + 21] = (byte) ('0' + millis / 10 % 10);
		out[at + 22] = (byte) ('0' + millis % 10);
		if (zoneStyle == NO_ZONE) {
			return;
		}
		var offset = rendered.offset();
		out[at + 23] = offset[0];
		out[at + 24] = offset[1];
		out[at + 25] = offset[2];
		if (zoneStyle == ZONE_WITH_COLON) {
			out[at + 26] = offset[3];
			out[at + 27] = offset[4];
			out[at + 28] = offset[5];
		} else {
			out[at + 26] = offset[4];
			out[at + 27] = offset[5];
		}
	}

	private RenderedSecond render(long second) {
		var instant = Instant.ofEpochSecond(second);
		var time = LocalDateTime.ofInstant(instant, this.zone);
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
		var minutes = this.zone.getRules().getOffset(instant).getTotalSeconds() / 60;
		var offset = new byte[6];
		offset[0] = (byte) (minutes < 0 ? '-' : '+');
		put(offset, 1, Math.abs(minutes) / 60, 2);
		offset[3] = ':';
		put(offset, 4, Math.abs(minutes) % 60, 2);
		return new RenderedSecond(second, text, offset);
	}

	private static void put(byte[] text, int at, int value, int width) {
		var remaining = value;
		for (var i = width - 1; i >= 0; i--) {
			text[at + i] = (byte) ('0' + remaining % 10);
			remaining /= 10;
		}
	}

	private record RenderedSecond(long epochSecond, byte[] text, byte[] offset) {
	}

}
