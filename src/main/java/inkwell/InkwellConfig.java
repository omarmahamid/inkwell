package inkwell;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import org.slf4j.event.Level;

public final class InkwellConfig {

	private static final String LOGGER_LEVEL_PREFIX = "inkwell.level.";

	private static final String MAX_BYTES_KEY = "inkwell.file.maxBytes";

	private static final String ROLL_KEY = "inkwell.file.roll";

	private static final String MAX_FILES_KEY = "inkwell.file.maxFiles";

	private static final String MAX_TOTAL_BYTES_KEY = "inkwell.file.maxTotalBytes";

	private static final String MAX_AGE_DAYS_KEY = "inkwell.file.maxAgeDays";

	private static final List<String> ROLLING_KEYS = List.of(MAX_BYTES_KEY, ROLL_KEY, MAX_FILES_KEY, MAX_TOTAL_BYTES_KEY, MAX_AGE_DAYS_KEY);

	private final RingKind ring;

	private final Path ringFile;

	private final int stripes;

	private final int stripeBytes;

	private final Sink sink;

	private final Level level;

	private final String pattern;

	private final long orderingWindowNanos;

	private final Map<String, Level> loggerLevels;

	private final boolean shutdownHook;

	private InkwellConfig(Builder builder) {
		if (Integer.bitCount(builder.stripes) != 1) {
			throw new IllegalArgumentException("The stripe count must be a power of two, got " + builder.stripes);
		}
		if (Integer.bitCount(builder.stripeBytes) != 1 || builder.stripeBytes < 4096) {
			throw new IllegalArgumentException("The stripe size must be a power of two of at least 4096 bytes, got " + builder.stripeBytes);
		}
		if (builder.ring == RingKind.MAPPED && builder.ringFile == null) {
			throw new IllegalArgumentException("A mapped ring needs a ring file");
		}
		if (builder.sink == null) {
			throw new IllegalArgumentException("The sink can not be null");
		}
		this.ring = builder.ring;
		this.ringFile = builder.ringFile;
		this.stripes = builder.stripes;
		this.stripeBytes = builder.stripeBytes;
		this.sink = builder.sink;
		this.level = builder.level;
		this.pattern = builder.pattern;
		this.orderingWindowNanos = builder.orderingWindowNanos;
		this.loggerLevels = Collections.unmodifiableMap(new HashMap<>(builder.loggerLevels));
		this.shutdownHook = builder.shutdownHook;
	}

	public static Builder builder() {
		return new Builder();
	}

	static InkwellConfig fromProperties(Properties properties) {
		var builder = builder();
		var ring = properties.getProperty("inkwell.ring", "heap");
		builder.ring(RingKind.valueOf(ring.trim().toUpperCase(Locale.ROOT)));
		var file = properties.getProperty("inkwell.file");
		if (file != null) {
			builder.ringFile(Path.of(file.trim()));
		}
		var stripes = properties.getProperty("inkwell.stripes");
		if (stripes != null) {
			builder.stripes(Integer.parseInt(stripes.trim()));
		}
		var stripeBytes = properties.getProperty("inkwell.stripeBytes");
		if (stripeBytes != null) {
			builder.stripeBytes(Integer.parseInt(stripeBytes.trim()));
		}
		var window = properties.getProperty("inkwell.windowNanos");
		if (window != null) {
			builder.orderingWindowNanos(Long.parseLong(window.trim()));
		}
		var pattern = properties.getProperty("inkwell.pattern");
		if (pattern != null) {
			builder.pattern(pattern);
		}
		var level = properties.getProperty("inkwell.level");
		if (level != null) {
			builder.level = levelOf(level);
		}
		for (var name : properties.stringPropertyNames()) {
			if (name.startsWith(LOGGER_LEVEL_PREFIX)) {
				builder.loggerLevels.put(name.substring(LOGGER_LEVEL_PREFIX.length()), levelOf(properties.getProperty(name)));
			}
		}
		builder.shutdownHook(Boolean.parseBoolean(properties.getProperty("inkwell.shutdownHook", "false").trim()));
		builder.sink(sinkOf(properties.getProperty("inkwell.sink", "stdout").trim(), properties));
		return builder.build();
	}

	private static Sink sinkOf(String sink, Properties properties) {
		return switch (sink) {
			case "stdout" -> Sinks.stdout();
			case "discard" -> Sinks.discard();
			default -> {
				if (!sink.startsWith("file:")) {
					throw new IllegalArgumentException("The sink must be stdout, discard or file:<path>, got " + sink);
				}
				var file = Path.of(sink.substring("file:".length()));
				yield hasRollingKeys(properties) ? rollingFileOf(file, properties) : Sinks.file(file);
			}
		};
	}

	private static boolean hasRollingKeys(Properties properties) {
		return ROLLING_KEYS.stream().anyMatch(key -> properties.getProperty(key) != null);
	}

	private static Sink rollingFileOf(Path file, Properties properties) {
		var builder = Sinks.rollingFile(file);
		var maxBytes = properties.getProperty(MAX_BYTES_KEY);
		if (maxBytes != null) {
			builder.maxBytes(Long.parseLong(maxBytes.trim()));
		}
		var roll = properties.getProperty(ROLL_KEY);
		if (roll != null) {
			builder.roll(rollOf(roll));
		}
		var maxFiles = properties.getProperty(MAX_FILES_KEY);
		if (maxFiles != null) {
			builder.maxFiles(Integer.parseInt(maxFiles.trim()));
		}
		var maxTotalBytes = properties.getProperty(MAX_TOTAL_BYTES_KEY);
		if (maxTotalBytes != null) {
			builder.maxTotalBytes(Long.parseLong(maxTotalBytes.trim()));
		}
		var maxAgeDays = properties.getProperty(MAX_AGE_DAYS_KEY);
		if (maxAgeDays != null) {
			builder.maxAgeDays(Integer.parseInt(maxAgeDays.trim()));
		}
		return builder.build();
	}

	private static RollPeriod rollOf(String name) {
		return switch (name.trim().toLowerCase(Locale.ROOT)) {
			case "hourly" -> RollPeriod.HOURLY;
			case "daily" -> RollPeriod.DAILY;
			case "none" -> RollPeriod.NONE;
			default -> throw new IllegalArgumentException("The roll must be one of hourly, daily, none, got " + name);
		};
	}

	private static Level levelOf(String name) {
		return switch (name.trim().toUpperCase(Locale.ROOT)) {
			case "ALL", "TRACE" -> Level.TRACE;
			case "DEBUG" -> Level.DEBUG;
			case "INFO" -> Level.INFO;
			case "WARN" -> Level.WARN;
			case "ERROR" -> Level.ERROR;
			case "OFF" -> null;
			default -> throw new IllegalArgumentException("The level must be one of ALL, TRACE, DEBUG, INFO, WARN, ERROR, OFF, got " + name);
		};
	}

	RingKind ring() {
		return this.ring;
	}

	Path ringFile() {
		return this.ringFile;
	}

	int stripes() {
		return this.stripes;
	}

	int stripeBytes() {
		return this.stripeBytes;
	}

	Sink sink() {
		return this.sink;
	}

	Level level() {
		return this.level;
	}

	String pattern() {
		return this.pattern;
	}

	long orderingWindowNanos() {
		return this.orderingWindowNanos;
	}

	Map<String, Level> loggerLevels() {
		return this.loggerLevels;
	}

	boolean shutdownHook() {
		return this.shutdownHook;
	}

	public static final class Builder {

		private RingKind ring = RingKind.MAPPED;

		private Path ringFile;

		private int stripes = Integer.getInteger("inkwell.stripes", Integer.highestOneBit(Runtime.getRuntime().availableProcessors() * 2 - 1) << 1);

		private int stripeBytes = Integer.getInteger("inkwell.stripeBytes", 1 << 20);

		private Sink sink;

		private Level level = Level.INFO;

		private String pattern = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

		private long orderingWindowNanos = Long.getLong("inkwell.windowNanos", 250_000L);

		private final Map<String, Level> loggerLevels = new HashMap<>();

		private boolean shutdownHook;

		private Builder() {
		}

		public Builder ring(RingKind ring) {
			if (ring == null) {
				throw new IllegalArgumentException("The ring kind can not be null");
			}
			this.ring = ring;
			return this;
		}

		public Builder ringFile(Path ringFile) {
			this.ringFile = ringFile;
			return this;
		}

		public Builder stripes(int stripes) {
			this.stripes = stripes;
			return this;
		}

		public Builder stripeBytes(int stripeBytes) {
			this.stripeBytes = stripeBytes;
			return this;
		}

		public Builder sink(Sink sink) {
			this.sink = sink;
			return this;
		}

		public Builder level(Level level) {
			if (level == null) {
				throw new IllegalArgumentException("The level can not be null");
			}
			this.level = level;
			return this;
		}

		public Builder off() {
			this.level = null;
			return this;
		}

		public Builder off(String logger) {
			this.loggerLevels.put(logger, null);
			return this;
		}

		public Builder level(String logger, Level level) {
			if (logger == null || logger.isEmpty()) {
				throw new IllegalArgumentException("The logger name can not be empty");
			}
			if (level == null) {
				throw new IllegalArgumentException("The level can not be null");
			}
			this.loggerLevels.put(logger, level);
			return this;
		}

		public Builder shutdownHook(boolean shutdownHook) {
			this.shutdownHook = shutdownHook;
			return this;
		}

		public Builder pattern(String pattern) {
			if (pattern == null || pattern.isEmpty()) {
				throw new IllegalArgumentException("The pattern can not be empty");
			}
			this.pattern = pattern;
			return this;
		}

		public Builder orderingWindowNanos(long orderingWindowNanos) {
			this.orderingWindowNanos = orderingWindowNanos;
			return this;
		}

		public InkwellConfig build() {
			return new InkwellConfig(this);
		}

	}

}
