package inkwell;

import inkwell.internal.rolling.ActiveFileRoller;
import inkwell.internal.rolling.CronTrigger;
import inkwell.internal.rolling.DirectRoller;
import inkwell.internal.rolling.PeriodTrigger;
import inkwell.internal.rolling.RollSetup;
import inkwell.internal.rolling.RollTrigger;
import inkwell.internal.rolling.RollingRules;
import inkwell.internal.rolling.SizeTrigger;
import inkwell.internal.rolling.compress.CompressionFormat;
import inkwell.internal.rolling.compress.Compressor;
import inkwell.internal.rolling.cron.CronExpression;
import inkwell.internal.rolling.pattern.FileNamePattern;
import inkwell.internal.rolling.pattern.RollPeriodDatePattern;
import inkwell.internal.rolling.retention.FinishedFileKeeper;
import inkwell.internal.rolling.retention.FinishedFiles;
import inkwell.internal.rolling.retention.Retention;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.InstantSource;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Locale;

public final class RollingFileSink implements Sink {

	private final Sink mode;

	private final FinishedFileKeeper keeper;

	private RollingFileSink(Sink mode, FinishedFileKeeper keeper) {
		this.mode = mode;
		this.keeper = keeper;
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		this.mode.write(buffer, length);
	}

	@Override
	public void close() throws IOException {
		try {
			this.mode.close();
		} finally {
			this.keeper.close();
		}
	}

	public static final class Builder {

		private final Path activeFile;

		private String pattern;

		private long maxBytes = Retention.UNLIMITED_BYTES;

		private RollPeriod roll;

		private String cron;

		private boolean rollOnStart;

		private boolean cleanOnStart;

		private boolean shared;

		private CompressionFormat compression;

		private int maxFiles = Retention.UNLIMITED_COUNT;

		private long maxTotalBytes = Retention.UNLIMITED_BYTES;

		private int maxAgeDays = Retention.UNLIMITED_COUNT;

		private InstantSource time = InstantSource.system();

		private ZoneId zone = ZoneId.systemDefault();

		private ClassLoader classpath = RollingFileSink.class.getClassLoader();

		private Builder(Path activeFile, String pattern) {
			this.activeFile = activeFile;
			this.pattern = pattern;
		}

		static Builder forActiveFile(Path file) {
			if (file == null) {
				throw new IllegalArgumentException("The log file can not be null");
			}
			return new Builder(file, null);
		}

		static Builder forPattern(String pattern) {
			if (pattern == null || pattern.isBlank()) {
				throw new IllegalArgumentException("The file name pattern can not be empty");
			}
			return new Builder(null, pattern);
		}

		public Builder pattern(String pattern) {
			if (pattern == null || pattern.isBlank()) {
				throw new IllegalArgumentException("The file name pattern can not be empty");
			}
			if (this.pattern != null) {
				throw new IllegalArgumentException("The file name pattern is already set to " + this.pattern + ", got " + pattern);
			}
			this.pattern = pattern;
			return this;
		}

		public Builder maxBytes(long maxBytes) {
			if (maxBytes <= 0) {
				throw new IllegalArgumentException("The maximum file size must be positive, got " + maxBytes);
			}
			this.maxBytes = maxBytes;
			return this;
		}

		public Builder roll(RollPeriod roll) {
			if (roll == null) {
				throw new IllegalArgumentException("The roll period can not be null");
			}
			this.roll = roll;
			return this;
		}

		public Builder cron(String cron) {
			CronExpression.parse(cron);
			this.cron = cron;
			return this;
		}

		public Builder rollOnStart(boolean rollOnStart) {
			this.rollOnStart = rollOnStart;
			return this;
		}

		public Builder cleanOnStart(boolean cleanOnStart) {
			this.cleanOnStart = cleanOnStart;
			return this;
		}

		public Builder shared(boolean shared) {
			this.shared = shared;
			return this;
		}

		public Builder compress(Compression compression) {
			if (compression == null) {
				throw new IllegalArgumentException("The compression can not be null");
			}
			this.compression = CompressionFormat.of(compression);
			return this;
		}

		public Builder maxFiles(int maxFiles) {
			if (maxFiles < 1) {
				throw new IllegalArgumentException("The maximum number of finished files must be at least 1, got " + maxFiles);
			}
			this.maxFiles = maxFiles;
			return this;
		}

		public Builder maxTotalBytes(long maxTotalBytes) {
			if (maxTotalBytes <= 0) {
				throw new IllegalArgumentException("The maximum total size must be positive, got " + maxTotalBytes);
			}
			this.maxTotalBytes = maxTotalBytes;
			return this;
		}

		public Builder maxAgeDays(int maxAgeDays) {
			if (maxAgeDays < 1) {
				throw new IllegalArgumentException("The maximum age in days must be at least 1, got " + maxAgeDays);
			}
			this.maxAgeDays = maxAgeDays;
			return this;
		}

		Builder timeSource(InstantSource time, ZoneId zone) {
			if (time == null) {
				throw new IllegalArgumentException("The time source can not be null");
			}
			if (zone == null) {
				throw new IllegalArgumentException("The time zone can not be null");
			}
			this.time = time;
			this.zone = zone;
			return this;
		}

		Builder classpath(ClassLoader classpath) {
			this.classpath = classpath;
			return this;
		}

		public Sink build() {
			var direct = this.activeFile == null;
			var explicit = this.pattern != null;
			var rules = new RollingRules(direct, explicit, this.roll, this.cron, this.rollOnStart, this.cleanOnStart, this.shared,
					this.maxBytes, this.maxFiles, this.maxTotalBytes, this.maxAgeDays);
			rules.checkModeSettings();
			var parsed = FileNamePattern.parse(explicit ? this.pattern : defaultPattern(), this.zone, Locale.getDefault());
			var pattern = rules.withCompression(parsed, this.compression);
			pattern.compression().requireLibraries(this.classpath);
			rules.checkAgainst(pattern);
			return assemble(pattern, rules);
		}

		private String defaultPattern() {
			var name = this.activeFile.getFileName().toString();
			var dot = name.lastIndexOf('.');
			var base = dot > 0 ? name.substring(0, dot) : name;
			var extension = dot > 0 ? name.substring(dot) : "";
			var roll = this.roll == null ? RollPeriod.NONE : this.roll;
			return base + ".%d{" + RollPeriodDatePattern.of(roll).datePattern() + "}.%i" + extension;
		}

		private Sink assemble(FileNamePattern pattern, RollingRules rules) {
			var direct = this.activeFile == null;
			var base = direct ? Path.of("").toAbsolutePath() : this.activeFile.toAbsolutePath().getParent();
			var finished = new FinishedFiles(pattern, base.resolve(pattern.root()));
			var retention = new Retention(finished, this.maxFiles, this.maxTotalBytes, this.maxAgeDays, this.time);
			var compressor = pattern.compression() == CompressionFormat.NONE ? null : new Compressor(pattern.compression());
			var keeper = new FinishedFileKeeper(finished, retention, compressor);
			var setup = new RollSetup(finished.root(), pattern, finished, keeper, triggers(pattern, rules), this.time);
			try {
				var mode = direct
						? new DirectRoller(setup, this.shared, this.cleanOnStart)
						: new ActiveFileRoller(setup, this.activeFile.toAbsolutePath(), this.cron != null, this.rollOnStart, this.cleanOnStart);
				return new RollingFileSink(mode, keeper);
			} catch (IOException e) {
				keeper.close();
				throw new UncheckedIOException("Cannot open the log file " + (direct ? pattern.root() + "..." : this.activeFile), e);
			} catch (RuntimeException e) {
				keeper.close();
				throw e;
			}
		}

		private RollTrigger[] triggers(FileNamePattern pattern, RollingRules rules) {
			var triggers = new ArrayList<RollTrigger>();
			if (this.maxBytes != Retention.UNLIMITED_BYTES) {
				triggers.add(new SizeTrigger(this.maxBytes));
			}
			if (this.activeFile != null && this.cron != null) {
				triggers.add(new CronTrigger(CronExpression.parse(this.cron), this.zone));
			} else if (this.activeFile != null && rules.rollsByPeriod(pattern)) {
				triggers.add(new PeriodTrigger(pattern));
			}
			return triggers.toArray(new RollTrigger[0]);
		}

	}

}
