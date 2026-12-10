package inkwell.internal.format;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class JsonLine {

	private static final byte[] TRUE = "true".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] FALSE = "false".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] NULL = "null".getBytes(StandardCharsets.US_ASCII);

	private static final long LARGEST_EXACT_DOUBLE = 1L << 53;

	private static final int SLACK = 16;

	private byte[] buffer;

	private int start;

	private int at;

	private int dateAt;

	private boolean open;

	private int staleBegins;

	private Object attachment;

	private JsonLayout layout;

	private byte[] logger;

	private byte[] thread;

	private byte[] mdc;

	private int level = -1;

	private byte[] prefix;

	private int prefixDateAt;

	private boolean bare;

	private long prefixSecond = Long.MIN_VALUE;

	public boolean open() {
		return this.open;
	}

	public int staleBegin() {
		return ++this.staleBegins;
	}

	public Object attachment() {
		return this.attachment;
	}

	public void attach(Object attachment) {
		this.attachment = attachment;
	}

	public void begin(JsonLayout layout, ThreadContext context, int level, byte[] logger, byte[] buffer, int start) {
		if (this.layout != layout || this.logger != logger || this.level != level || this.thread != context.threadNameBytes() || this.mdc != context.mdcBytes()) {
			var rendered = layout.prefix(context, level, logger);
			this.prefix = rendered.bytes();
			this.prefixDateAt = rendered.dateAt();
			this.bare = rendered.bare();
			this.prefixSecond = Long.MIN_VALUE;
			this.layout = layout;
			this.logger = logger;
			this.level = level;
			this.thread = context.threadNameBytes();
			this.mdc = context.mdcBytes();
		}
		var prefix = this.prefix;
		this.buffer = buffer.length >= start + prefix.length + SLACK ? buffer : new byte[start + prefix.length + 1024];
		this.start = start;
		System.arraycopy(prefix, 0, this.buffer, start, prefix.length);
		this.at = start + prefix.length;
		this.dateAt = start + this.prefixDateAt;
		this.open = true;
		this.staleBegins = 0;
	}

	public byte[] buffer() {
		return this.buffer;
	}

	public void stamp(long epochNanos) {
		var millis = Math.floorDiv(epochNanos, 1_000_000L);
		var second = Math.floorDiv(millis, 1000L);
		var layout = this.layout;
		var out = this.buffer;
		var at = this.dateAt;
		if (at < this.start) {
			return;
		}
		if (second != this.prefixSecond) {
			layout.renderSecond(second, this.prefix, this.prefixDateAt);
			this.prefixSecond = second;
			System.arraycopy(this.prefix, this.prefixDateAt, out, at, layout.dateWidth());
		}
		Digits.threeDigits((int) (millis - second * 1000L), out, at + layout.millisAt());
	}

	public void bytes(byte[] bytes) {
		ensure(bytes.length);
		System.arraycopy(bytes, 0, this.buffer, this.at, bytes.length);
		this.at += bytes.length;
	}

	public void key(String key) {
		var length = JsonText.escapedLength(key);
		ensure(length + 4);
		var out = this.buffer;
		out[this.at] = ',';
		out[this.at + 1] = '"';
		var end = JsonText.escape(key, out, this.at + 2);
		out[end] = '"';
		out[end + 1] = ':';
		this.at = end + 2;
	}

	public void longValue(long value) {
		ensure(20);
		this.at = MessageTemplate.writeLong(value, this.buffer, this.at);
	}

	public void booleanValue(boolean value) {
		bytes(value ? TRUE : FALSE);
	}

	public void nullValue() {
		bytes(NULL);
	}

	public void doubleValue(double value) {
		if (value != value || value == Double.POSITIVE_INFINITY || value == Double.NEGATIVE_INFINITY) {
			stringValue(Double.toString(value));
			return;
		}
		var whole = (long) value;
		if (whole == value && whole > -LARGEST_EXACT_DOUBLE && whole < LARGEST_EXACT_DOUBLE && (whole != 0 || Double.doubleToRawLongBits(value) == 0L)) {
			ensure(22);
			var end = MessageTemplate.writeLong(whole, this.buffer, this.at);
			this.buffer[end] = '.';
			this.buffer[end + 1] = '0';
			this.at = end + 2;
			return;
		}
		bytes(Double.toString(value).getBytes(StandardCharsets.US_ASCII));
	}

	@SuppressWarnings("deprecation")
	public void stringValue(String value) {
		var length = value.length();
		ensure(length + 2);
		var out = this.buffer;
		var from = this.at + 1;
		out[this.at] = '"';
		value.getBytes(0, length, out, from);
		if (JsonText.plainAscii(out, from, from + length) && !JsonText.wide(value)) {
			out[from + length] = '"';
			this.at = from + length + 1;
			return;
		}
		ensure(JsonText.escapedLength(value) + 2);
		out = this.buffer;
		var end = JsonText.escape(value, out, this.at + 1);
		out[end] = '"';
		this.at = end + 1;
	}

	public void utf8Value(byte[] value) {
		ensure(value.length + 2);
		this.buffer[this.at++] = '"';
		var from = this.at;
		System.arraycopy(value, 0, this.buffer, from, value.length);
		closeText(from, from + value.length);
	}

	public void templateValue(MessageTemplate template, int bound, int argCount, Object a, Object b, Object[] more) {
		ensure(bound + 2);
		this.buffer[this.at++] = '"';
		var from = this.at;
		closeText(from, template.render(this.buffer, from, argCount, a, b, more));
	}

	public int finish() {
		ensure(2 + Long.BYTES);
		if (this.bare) {
			if (this.at == this.start) {
				this.at++;
			}
			this.buffer[this.start] = '{';
		}
		this.buffer[this.at] = '}';
		this.buffer[this.at + 1] = '\n';
		this.at += 2;
		this.open = false;
		return this.at;
	}

	public int replaceWithTooLarge(int size) {
		this.at = this.start + this.prefix.length;
		bytes(this.layout.tooLarge());
		longValue(size);
		ensure(1);
		this.buffer[this.at++] = '"';
		return finish();
	}

	private void closeText(int from, int to) {
		var end = to;
		if (!JsonText.plainUtf8(this.buffer, from, to)) {
			end = from + JsonText.escapedLength(this.buffer, from, to);
			this.at = to;
			ensure(end - to + 1);
			JsonText.expand(this.buffer, from, to, end);
		}
		this.at = end;
		ensure(1);
		this.buffer[this.at++] = '"';
	}

	private void ensure(int extra) {
		if (this.at + extra + SLACK > this.buffer.length) {
			this.buffer = Arrays.copyOf(this.buffer, Math.max(this.buffer.length * 2, this.at + extra + SLACK));
		}
	}

}
