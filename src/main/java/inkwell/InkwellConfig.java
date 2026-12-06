package inkwell;

import java.nio.file.Path;
import org.slf4j.event.Level;

public final class InkwellConfig {

	private final RingKind ring;

	private final Path ringFile;

	private final int stripes;

	private final int stripeBytes;

	private final Sink sink;

	private final Level level;

	private final String pattern;

	private final long orderingWindowNanos;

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
	}

	public static Builder builder() {
		return new Builder();
	}

	static InkwellConfig fromSystemProperties() {
		var builder = builder();
		var ring = System.getProperty("inkwell.ring", "heap");
		builder.ring(RingKind.valueOf(ring.toUpperCase(java.util.Locale.ROOT)));
		var file = System.getProperty("inkwell.file");
		if (file != null) {
			builder.ringFile(Path.of(file));
		}
		var sink = System.getProperty("inkwell.sink", "stdout");
		builder.sink(switch (sink) {
			case "stdout" -> Sinks.stdout();
			case "discard" -> Sinks.discard();
			default -> {
				if (!sink.startsWith("file:")) {
					throw new IllegalArgumentException("The sink must be stdout, discard or file:<path>, got " + sink);
				}
				yield Sinks.file(Path.of(sink.substring("file:".length())));
			}
		});
		return builder.build();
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

	public static final class Builder {

		private RingKind ring = RingKind.MAPPED;

		private Path ringFile;

		private int stripes = Integer.getInteger("inkwell.stripes", Integer.highestOneBit(Runtime.getRuntime().availableProcessors() * 2 - 1) << 1);

		private int stripeBytes = Integer.getInteger("inkwell.stripeBytes", 1 << 20);

		private Sink sink;

		private Level level = Level.INFO;

		private String pattern = "%d{ISO8601} [%thread] %-5level %logger %X - %msg%n";

		private long orderingWindowNanos = Long.getLong("inkwell.windowNanos", 250_000L);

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
