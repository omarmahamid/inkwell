package inkwell.internal.rolling;

import inkwell.RollPeriod;
import inkwell.RollingFileSink;
import inkwell.Sink;
import inkwell.Sinks;
import inkwell.internal.rolling.compress.CompressionFormat;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

public final class FileSinkProperties {

	private static final String MAX_BYTES_KEY = "inkwell.file.maxBytes";

	private static final String ROLL_KEY = "inkwell.file.roll";

	private static final String MAX_FILES_KEY = "inkwell.file.maxFiles";

	private static final String MAX_TOTAL_BYTES_KEY = "inkwell.file.maxTotalBytes";

	private static final String MAX_AGE_DAYS_KEY = "inkwell.file.maxAgeDays";

	private static final String PATTERN_KEY = "inkwell.file.pattern";

	private static final String COMPRESS_KEY = "inkwell.file.compress";

	private static final String CRON_KEY = "inkwell.file.cron";

	private static final String ROLL_ON_START_KEY = "inkwell.file.rollOnStart";

	private static final String CLEAN_ON_START_KEY = "inkwell.file.cleanOnStart";

	private static final String SHARED_KEY = "inkwell.file.shared";

	private static final List<String> KEYS = List.of(MAX_BYTES_KEY, ROLL_KEY, MAX_FILES_KEY, MAX_TOTAL_BYTES_KEY, MAX_AGE_DAYS_KEY,
			PATTERN_KEY, COMPRESS_KEY, CRON_KEY, ROLL_ON_START_KEY, CLEAN_ON_START_KEY, SHARED_KEY);

	private static final Pattern SIZE = Pattern.compile("(\\d+)\\s*(KB|MB|GB)?", Pattern.CASE_INSENSITIVE);

	private FileSinkProperties() {
	}

	public static boolean hasAnyKey(Properties properties) {
		return KEYS.stream().anyMatch(key -> properties.getProperty(key) != null);
	}

	public static Sink activeFile(Path file, Properties properties) {
		return build(Sinks.rollingFile(file), properties, file.toString());
	}

	public static Sink pattern(String pattern, Properties properties) {
		if (properties.getProperty(PATTERN_KEY) != null) {
			throw new IllegalArgumentException(PATTERN_KEY + " can not be combined with the sink rolling:" + pattern + ", which holds its own pattern");
		}
		return build(Sinks.rollingPattern(pattern), properties, "rolling:" + pattern);
	}

	private static Sink build(RollingFileSink.Builder builder, Properties properties, String sink) {
		var pattern = properties.getProperty(PATTERN_KEY);
		if (pattern != null) {
			builder.pattern(pattern.trim());
		}
		var maxBytes = properties.getProperty(MAX_BYTES_KEY);
		if (maxBytes != null) {
			builder.maxBytes(sizeOf(MAX_BYTES_KEY, maxBytes));
		}
		var roll = properties.getProperty(ROLL_KEY);
		if (roll != null) {
			builder.roll(rollOf(roll));
		}
		var cron = properties.getProperty(CRON_KEY);
		if (cron != null) {
			builder.cron(cron.trim());
		}
		var compress = properties.getProperty(COMPRESS_KEY);
		if (compress != null) {
			builder.compress(CompressionFormat.named(compress).compression());
		}
		var maxFiles = properties.getProperty(MAX_FILES_KEY);
		if (maxFiles != null) {
			builder.maxFiles(intOf(MAX_FILES_KEY, maxFiles));
		}
		var maxTotalBytes = properties.getProperty(MAX_TOTAL_BYTES_KEY);
		if (maxTotalBytes != null) {
			builder.maxTotalBytes(sizeOf(MAX_TOTAL_BYTES_KEY, maxTotalBytes));
		}
		var maxAgeDays = properties.getProperty(MAX_AGE_DAYS_KEY);
		if (maxAgeDays != null) {
			builder.maxAgeDays(intOf(MAX_AGE_DAYS_KEY, maxAgeDays));
		}
		builder.rollOnStart(booleanOf(properties, ROLL_ON_START_KEY));
		builder.cleanOnStart(booleanOf(properties, CLEAN_ON_START_KEY));
		builder.shared(booleanOf(properties, SHARED_KEY));
		try {
			return builder.build();
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("The inkwell.file.* settings for the sink " + sink + " are not valid: " + e.getMessage(), e);
		}
	}

	public static long sizeOf(String key, String value) {
		var matcher = SIZE.matcher(value.trim());
		if (!matcher.matches()) {
			throw new IllegalArgumentException(key + " must be a number of bytes or a number followed by KB, MB or GB, got " + value);
		}
		var unit = matcher.group(2) == null ? 1L : switch (matcher.group(2).toUpperCase(Locale.ROOT)) {
			case "KB" -> 1L << 10;
			case "MB" -> 1L << 20;
			default -> 1L << 30;
		};
		try {
			return Math.multiplyExact(Long.parseLong(matcher.group(1)), unit);
		} catch (ArithmeticException | NumberFormatException e) {
			throw new IllegalArgumentException(key + " is too large, got " + value, e);
		}
	}

	private static int intOf(String key, String value) {
		try {
			return Integer.parseInt(value.trim());
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException(key + " must be a whole number, got " + value, e);
		}
	}

	private static boolean booleanOf(Properties properties, String key) {
		var value = properties.getProperty(key);
		if (value == null) {
			return false;
		}
		return switch (value.trim().toLowerCase(Locale.ROOT)) {
			case "true" -> true;
			case "false" -> false;
			default -> throw new IllegalArgumentException(key + " must be true or false, got " + value);
		};
	}

	private static RollPeriod rollOf(String name) {
		return switch (name.trim().toLowerCase(Locale.ROOT)) {
			case "hourly" -> RollPeriod.HOURLY;
			case "daily" -> RollPeriod.DAILY;
			case "none" -> RollPeriod.NONE;
			default -> throw new IllegalArgumentException("The roll must be one of hourly, daily, none, got " + name);
		};
	}

}
