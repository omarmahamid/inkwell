package inkwell.internal.format;

import inkwell.JsonField;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public final class JsonLayout {

	private static final String[] UPPER_LEVELS = {"TRACE", "DEBUG", "INFO", "WARN", "ERROR"};

	private static final String[] LOWER_LEVELS = {"trace", "debug", "info", "warn", "error"};

	private static final int ISO_WIDTH = 29;

	private static final int EPOCH_MILLIS_WIDTH = 13;

	private static final int EPOCH_SECONDS_WIDTH = 10;

	private static final int ISO_MILLIS_AT = 20;

	private static final long SMALLEST_10_DIGITS = 1_000_000_000L;

	private static final long LARGEST_10_DIGITS = 9_999_999_999L;

	private final JsonSettings settings;

	private final boolean epochMillis;

	private final String[] levels;

	private final byte[] messageKey;

	private final byte[] errorKey;

	private final byte[] stackKey;

	private final byte[] tooLarge;

	private final byte[] constants;

	private final DateCache dates = new DateCache();

	public JsonLayout(JsonSettings settings) {
		this.settings = settings;
		this.epochMillis = settings.epochMillis();
		this.levels = settings.lowerCaseLevels() ? LOWER_LEVELS : UPPER_LEVELS;
		this.messageKey = key(settings.name(JsonField.MESSAGE));
		this.errorKey = key(settings.name(JsonField.ERROR));
		this.stackKey = key(settings.name(JsonField.STACK));
		var tooLarge = new ByteArrayOutputStream();
		put(tooLarge, ",\"truncated\":true");
		tooLarge.writeBytes(this.messageKey);
		put(tooLarge, "\"the line was larger than half a stripe, bytes: ");
		this.tooLarge = tooLarge.toByteArray();
		var constants = new ByteArrayOutputStream();
		for (var constant : settings.constants().entrySet()) {
			constants.writeBytes(key(constant.getKey()));
			text(constants, JsonText.escaped(constant.getValue()));
		}
		this.constants = constants.toByteArray();
	}

	public byte[] messageKey() {
		return this.messageKey;
	}

	public byte[] errorKey() {
		return this.errorKey;
	}

	public byte[] stackKey() {
		return this.stackKey;
	}

	byte[] tooLarge() {
		return this.tooLarge;
	}

	Prefix prefix(ThreadContext context, int level, byte[] logger) {
		var out = new ByteArrayOutputStream(256);
		var dateAt = -1;
		if (this.settings.writes(JsonField.TIME)) {
			out.writeBytes(key(this.settings.name(JsonField.TIME)));
			if (!this.epochMillis) {
				out.write('"');
			}
			dateAt = out.size();
			out.writeBytes(new byte[dateWidth()]);
			if (!this.epochMillis) {
				out.write('"');
			}
		}
		if (this.settings.writes(JsonField.LEVEL)) {
			out.writeBytes(key(this.settings.name(JsonField.LEVEL)));
			text(out, this.levels[level].getBytes(StandardCharsets.US_ASCII));
		}
		if (this.settings.writes(JsonField.THREAD)) {
			out.writeBytes(key(this.settings.name(JsonField.THREAD)));
			text(out, JsonText.escaped(context.threadNameBytes()));
		}
		if (this.settings.writes(JsonField.LOGGER)) {
			out.writeBytes(key(this.settings.name(JsonField.LOGGER)));
			text(out, JsonText.escaped(logger));
		}
		out.writeBytes(this.constants);
		if (this.settings.writes(JsonField.MDC)) {
			var keys = context.keys();
			var values = context.values();
			for (var i = 0; i < keys.length; i++) {
				out.writeBytes(key(keys[i]));
				if (values[i] == null) {
					put(out, "null");
				} else {
					text(out, JsonText.escaped(values[i]));
				}
			}
		}
		var bytes = out.toByteArray();
		if (bytes.length == 0) {
			return new Prefix(bytes, dateAt, true);
		}
		bytes[0] = '{';
		return new Prefix(bytes, dateAt, false);
	}

	int dateWidth() {
		return this.epochMillis ? EPOCH_MILLIS_WIDTH : ISO_WIDTH;
	}

	int millisAt() {
		return this.epochMillis ? EPOCH_SECONDS_WIDTH : ISO_MILLIS_AT;
	}

	void renderSecond(long epochSecond, byte[] out, int at) {
		if (!this.epochMillis) {
			this.dates.write(epochSecond * 1000L, out, at, (byte) '.', DateCache.ZONE_WITH_COLON);
			out[at + 10] = 'T';
			return;
		}
		var remaining = Math.clamp(epochSecond, SMALLEST_10_DIGITS, LARGEST_10_DIGITS);
		for (var i = at + EPOCH_SECONDS_WIDTH - 1; i >= at; i--) {
			out[i] = (byte) ('0' + remaining % 10);
			remaining /= 10;
		}
	}

	private static byte[] key(String name) {
		var escaped = JsonText.escaped(name);
		var key = new byte[escaped.length + 4];
		key[0] = ',';
		key[1] = '"';
		System.arraycopy(escaped, 0, key, 2, escaped.length);
		key[key.length - 2] = '"';
		key[key.length - 1] = ':';
		return key;
	}

	private static void text(ByteArrayOutputStream out, byte[] escaped) {
		out.write('"');
		out.writeBytes(escaped);
		out.write('"');
	}

	private static void put(ByteArrayOutputStream out, String text) {
		out.writeBytes(text.getBytes(StandardCharsets.US_ASCII));
	}

	record Prefix(byte[] bytes, int dateAt, boolean bare) {
	}

}
