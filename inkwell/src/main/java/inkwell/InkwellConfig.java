package inkwell;

import inkwell.internal.engine.EngineSettings;
import inkwell.internal.format.JsonSettings;
import inkwell.internal.rolling.FileSinkProperties;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import org.slf4j.event.Level;

public final class InkwellConfig {

	private static final String LOGGER_LEVEL_PREFIX = "inkwell.level.";

	private static final String JSON_NAME_PREFIX = "inkwell.json.name.";

	private static final String JSON_FIELD_PREFIX = "inkwell.json.field.";

	private final RingKind ring;

	private final Path ringFile;

	private final int stripes;

	private final int stripeBytes;

	private final Sink sink;

	private final Level level;

	private final String pattern;

	private final LineFormat format;

	private final JsonSettings json;

	private final long orderingWindowNanos;

	private final Map<String, Level> loggerLevels;

	private final boolean shutdownHook;

	private final ColorMode color;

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
		this.format = builder.format;
		this.json = builder.format == LineFormat.JSON
				? new JsonSettings(builder.jsonTime == JsonTime.EPOCH_MILLIS, builder.jsonLowerCaseLevels, builder.jsonNames, builder.jsonOmitted, builder.jsonConstants)
				: null;
		this.orderingWindowNanos = builder.orderingWindowNanos;
		this.loggerLevels = Collections.unmodifiableMap(new HashMap<>(builder.loggerLevels));
		this.shutdownHook = builder.shutdownHook;
		this.color = builder.color;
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
		var format = properties.getProperty("inkwell.format");
		if (format != null) {
			builder.format(formatOf(format));
		}
		var jsonTime = properties.getProperty("inkwell.json.time");
		if (jsonTime != null) {
			builder.jsonTime(jsonTimeOf(jsonTime));
		}
		var levelCase = properties.getProperty("inkwell.json.level");
		if (levelCase != null) {
			builder.jsonLowerCaseLevels(lowerCaseOf(levelCase));
		}
		var omit = properties.getProperty("inkwell.json.omit");
		if (omit != null && !omit.isBlank()) {
			for (var field : omit.split(",")) {
				builder.jsonOmit(jsonFieldOf(field));
			}
		}
		for (var name : new java.util.TreeSet<>(properties.stringPropertyNames())) {
			if (name.startsWith(JSON_NAME_PREFIX)) {
				builder.jsonName(jsonFieldOf(name.substring(JSON_NAME_PREFIX.length())), properties.getProperty(name).trim());
			} else if (name.startsWith(JSON_FIELD_PREFIX)) {
				builder.jsonField(name.substring(JSON_FIELD_PREFIX.length()), properties.getProperty(name));
			}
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
		var color = properties.getProperty("inkwell.color");
		if (color != null) {
			builder.color(colorModeOf(color));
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
				if (sink.startsWith("rolling:")) {
					yield FileSinkProperties.pattern(sink.substring("rolling:".length()).trim(), properties);
				}
				if (!sink.startsWith("file:")) {
					throw new IllegalArgumentException("The sink must be stdout, discard, file:<path> or rolling:<pattern>, got " + sink);
				}
				var file = Path.of(sink.substring("file:".length()));
				yield FileSinkProperties.hasAnyKey(properties) ? FileSinkProperties.activeFile(file, properties) : Sinks.file(file);
			}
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

	private static boolean lowerCaseOf(String text) {
		return switch (text.trim()) {
			case "lower" -> true;
			case "upper" -> false;
			default -> throw new IllegalArgumentException("The JSON level case must be upper or lower, got " + text);
		};
	}

	private static JsonField jsonFieldOf(String text) {
		return switch (text.trim()) {
			case "time" -> JsonField.TIME;
			case "level" -> JsonField.LEVEL;
			case "thread" -> JsonField.THREAD;
			case "logger" -> JsonField.LOGGER;
			case "mdc" -> JsonField.MDC;
			case "message" -> JsonField.MESSAGE;
			case "error" -> JsonField.ERROR;
			case "stack" -> JsonField.STACK;
			default -> throw new IllegalArgumentException("The JSON field must be one of time, level, thread, logger, mdc, message, error, stack, got " + text);
		};
	}

	private static ColorMode colorModeOf(String text) {
		return switch (text.trim().toLowerCase(Locale.ROOT)) {
			case "auto" -> ColorMode.AUTO;
			case "always" -> ColorMode.ALWAYS;
			case "never" -> ColorMode.NEVER;
			default -> throw new IllegalArgumentException("The color mode must be auto, always or never, got " + text);
		};
	}

	private static LineFormat formatOf(String text) {
		return switch (text.trim().toLowerCase(Locale.ROOT)) {
			case "text" -> LineFormat.TEXT;
			case "json" -> LineFormat.JSON;
			default -> throw new IllegalArgumentException("The format must be text or json, got " + text);
		};
	}

	private static JsonTime jsonTimeOf(String text) {
		return switch (text.trim()) {
			case "iso" -> JsonTime.ISO;
			case "epochMillis" -> JsonTime.EPOCH_MILLIS;
			default -> throw new IllegalArgumentException("The JSON time must be iso or epochMillis, got " + text);
		};
	}

	EngineSettings engineSettings() {
		return new EngineSettings(this.ring, this.ringFile, this.stripes, this.stripeBytes, this.sink, this.pattern, this.orderingWindowNanos, this.json,
				this.color.colorsFor(this.sink));
	}

	public static final class Builder {

		private RingKind ring = RingKind.MAPPED;

		private Path ringFile;

		private int stripes = Integer.getInteger("inkwell.stripes", Integer.highestOneBit(Runtime.getRuntime().availableProcessors() * 2 - 1) << 1);

		private int stripeBytes = Integer.getInteger("inkwell.stripeBytes", 1 << 20);

		private Sink sink;

		private Level level = Level.INFO;

		private String pattern = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

		private LineFormat format = LineFormat.TEXT;

		private JsonTime jsonTime = JsonTime.ISO;

		private boolean jsonLowerCaseLevels;

		private final Map<JsonField, String> jsonNames = new java.util.EnumMap<>(JsonField.class);

		private final java.util.Set<JsonField> jsonOmitted = java.util.EnumSet.noneOf(JsonField.class);

		private final Map<String, String> jsonConstants = new java.util.LinkedHashMap<>();

		private long orderingWindowNanos = Long.getLong("inkwell.windowNanos", 250_000L);

		private final Map<String, Level> loggerLevels = new HashMap<>();

		private boolean shutdownHook;

		private ColorMode color = ColorMode.AUTO;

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

		public Builder color(ColorMode color) {
			if (color == null) {
				throw new IllegalArgumentException("The color mode can not be null");
			}
			this.color = color;
			return this;
		}

		public Builder pattern(String pattern) {
			if (pattern == null || pattern.isEmpty()) {
				throw new IllegalArgumentException("The pattern can not be empty");
			}
			this.pattern = pattern;
			return this;
		}

		public Builder format(LineFormat format) {
			if (format == null) {
				throw new IllegalArgumentException("The line format can not be null");
			}
			this.format = format;
			return this;
		}

		public Builder jsonTime(JsonTime jsonTime) {
			if (jsonTime == null) {
				throw new IllegalArgumentException("The JSON time can not be null");
			}
			this.jsonTime = jsonTime;
			return this;
		}

		public Builder jsonName(JsonField field, String name) {
			if (field == null || name == null) {
				throw new IllegalArgumentException("The JSON field and its name can not be null");
			}
			this.jsonNames.put(field, name);
			return this;
		}

		public Builder jsonOmit(JsonField... fields) {
			this.jsonOmitted.addAll(java.util.List.of(fields));
			return this;
		}

		public Builder jsonLowerCaseLevels(boolean lowerCase) {
			this.jsonLowerCaseLevels = lowerCase;
			return this;
		}

		public Builder jsonField(String name, String value) {
			if (name == null || value == null) {
				throw new IllegalArgumentException("A constant JSON field needs a name and a value");
			}
			this.jsonConstants.put(name, value);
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
