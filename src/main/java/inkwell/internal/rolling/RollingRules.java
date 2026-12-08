package inkwell.internal.rolling;

import inkwell.RollPeriod;
import inkwell.internal.rolling.compress.CompressionFormat;
import inkwell.internal.rolling.pattern.FileNamePattern;
import inkwell.internal.rolling.retention.Retention;

public record RollingRules(boolean direct, boolean explicitPattern, RollPeriod roll, String cron, boolean rollOnStart,
		boolean cleanOnStart, boolean shared, long maxBytes, int maxFiles, long maxTotalBytes, int maxAgeDays) {

	public void checkModeSettings() {
		if (this.roll != null && this.explicitPattern) {
			throw new IllegalArgumentException("roll can not be combined with a file name pattern, the roll period is the smallest unit of the %d in the pattern");
		}
		if (this.cron != null && this.roll != null) {
			throw new IllegalArgumentException("cron can not be combined with roll");
		}
		if (this.direct && this.cron != null) {
			throw new IllegalArgumentException("cron needs an active file, it can not be used with a rolling pattern sink");
		}
		if (this.direct && this.rollOnStart) {
			throw new IllegalArgumentException("rollOnStart needs an active file, it can not be used with a rolling pattern sink");
		}
		if (this.shared && !this.direct) {
			throw new IllegalArgumentException("shared needs a rolling pattern sink without an active file, use Sinks.rollingPattern or the rolling: sink");
		}
	}

	public FileNamePattern withCompression(FileNamePattern pattern, CompressionFormat requested) {
		if (requested == null) {
			return pattern;
		}
		if (pattern.compression() != CompressionFormat.NONE && pattern.compression() != requested) {
			throw new IllegalArgumentException("compress " + requested + " conflicts with the ending of the file name pattern, which compresses with " + pattern.compression());
		}
		return pattern.compression() == requested ? pattern : pattern.withCompression(requested);
	}

	public void checkAgainst(FileNamePattern pattern) {
		checkIndex(pattern);
		checkShared(pattern);
		var limitsRetention = this.maxFiles != Retention.UNLIMITED_COUNT || this.maxTotalBytes != Retention.UNLIMITED_BYTES
				|| this.maxAgeDays != Retention.UNLIMITED_COUNT;
		var rolls = this.maxBytes != Retention.UNLIMITED_BYTES || rollsByPeriod(pattern) || this.cron != null || this.rollOnStart;
		if (limitsRetention && !rolls) {
			throw new IllegalArgumentException("A retention limit needs maxBytes or a roll period (a %d period in the pattern, cron and rollOnStart count too), otherwise no file is ever finished");
		}
		if (this.cleanOnStart && !limitsRetention) {
			throw new IllegalArgumentException("cleanOnStart needs a retention limit: maxFiles, maxTotalBytes or maxAgeDays");
		}
	}

	public boolean rollsByPeriod(FileNamePattern pattern) {
		if (this.direct || this.explicitPattern) {
			return pattern.hasPeriod() && this.cron == null;
		}
		return this.roll != null && this.roll != RollPeriod.NONE;
	}

	private void checkIndex(FileNamePattern pattern) {
		if (pattern.hasIndex()) {
			return;
		}
		if (this.maxBytes != Retention.UNLIMITED_BYTES) {
			throw new IllegalArgumentException("maxBytes needs %i in the file name pattern, a file can be finished more than once per period");
		}
		if (this.rollOnStart) {
			throw new IllegalArgumentException("rollOnStart needs %i in the file name pattern, a file can be finished more than once per period");
		}
		if (this.cron != null) {
			throw new IllegalArgumentException("cron needs %i in the file name pattern, a file can be finished more than once per period");
		}
	}

	private void checkShared(FileNamePattern pattern) {
		if (!this.shared) {
			return;
		}
		if (!pattern.hasPeriod()) {
			throw new IllegalArgumentException("shared needs a period: put a %d in the file name pattern");
		}
		if (this.maxBytes != Retention.UNLIMITED_BYTES) {
			throw new IllegalArgumentException("shared can not be combined with maxBytes, the processes could not agree on which file is full");
		}
		if (pattern.compression() != CompressionFormat.NONE) {
			throw new IllegalArgumentException("shared can not be combined with compression, the processes could not agree on who compresses a file");
		}
	}

}
