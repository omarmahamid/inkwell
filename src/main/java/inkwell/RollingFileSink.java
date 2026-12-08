package inkwell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

public final class RollingFileSink implements Sink {

	private static final long UNLIMITED_BYTES = Long.MAX_VALUE;

	private static final int UNLIMITED_COUNT = Integer.MAX_VALUE;

	private final Path active;

	private final Path directory;

	private final Pattern finishedName;

	private final String base;

	private final String extension;

	private final long maxBytes;

	private final RollPeriod roll;

	private final int maxFiles;

	private final long maxTotalBytes;

	private final int maxAgeDays;

	private final InstantSource time;

	private final ZoneId zone;

	private FileChannel channel;

	private long bytesInFile;

	private String openPeriod;

	private boolean renameFailureReported;

	private boolean retentionFailureReported;

	private RollingFileSink(Builder builder) throws IOException {
		this.active = builder.file.toAbsolutePath();
		this.directory = this.active.getParent();
		var name = this.active.getFileName().toString();
		var dot = name.lastIndexOf('.');
		this.base = dot > 0 ? name.substring(0, dot) : name;
		this.extension = dot > 0 ? name.substring(dot) : "";
		this.finishedName = Pattern.compile(Pattern.quote(this.base) + "\\.(\\d{4}-\\d{2}-\\d{2}(?:-\\d{2})?)\\.(\\d{1,9})"
				+ Pattern.quote(this.extension) + "(?:\\.gz)?");
		this.maxBytes = builder.maxBytes;
		this.roll = builder.roll;
		this.maxFiles = builder.maxFiles;
		this.maxTotalBytes = builder.maxTotalBytes;
		this.maxAgeDays = builder.maxAgeDays;
		this.time = builder.time;
		this.zone = builder.zone;
		openActiveFile();
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		var currentPeriod = periodOf(this.time.instant());
		if (this.bytesInFile == 0) {
			if (currentPeriod.compareTo(this.openPeriod) > 0) {
				this.openPeriod = currentPeriod;
			}
		} else if (exceedsMaxBytes(length) || movedPast(currentPeriod)) {
			rollOver();
		}
		var view = ByteBuffer.wrap(buffer, 0, length);
		while (view.hasRemaining()) {
			this.channel.write(view);
		}
		this.bytesInFile += length;
	}

	@Override
	public void close() throws IOException {
		this.channel.close();
	}

	private String periodOf(Instant instant) {
		return this.roll.label(instant, this.zone);
	}

	private boolean exceedsMaxBytes(int length) {
		return this.maxBytes != UNLIMITED_BYTES && this.bytesInFile + length > this.maxBytes;
	}

	private boolean movedPast(String currentPeriod) {
		return this.roll != RollPeriod.NONE && currentPeriod.compareTo(this.openPeriod) > 0;
	}

	private void openActiveFile() throws IOException {
		var opened = FileChannel.open(this.active, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
		try {
			if (!lockedByThisSink(opened)) {
				throw new IllegalStateException("The log file " + this.active + " is in use by another process");
			}
			this.bytesInFile = opened.size();
			var reference = this.bytesInFile > 0 ? Files.getLastModifiedTime(this.active).toInstant() : this.time.instant();
			this.openPeriod = periodOf(reference);
			this.channel = opened;
		} catch (IOException | RuntimeException e) {
			opened.close();
			throw e;
		}
	}

	private static boolean lockedByThisSink(FileChannel opened) throws IOException {
		try {
			return opened.tryLock() != null;
		} catch (OverlappingFileLockException e) {
			return false;
		}
	}

	private void rollOver() throws IOException {
		try {
			Files.move(this.active, nextFinishedFile(), StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			if (!this.renameFailureReported) {
				this.renameFailureReported = true;
				System.err.println("Inkwell could not roll the log file " + this.active + ", it keeps writing to it: " + e);
			}
			return;
		}
		this.channel.close();
		openActiveFile();
		applyRetention();
	}

	private Path nextFinishedFile() throws IOException {
		var highest = 0;
		for (var file : listFinishedFiles()) {
			if (file.period().equals(this.openPeriod)) {
				highest = Math.max(highest, file.index());
			}
		}
		return this.directory.resolve(this.base + "." + this.openPeriod + "." + (highest + 1) + this.extension);
	}

	private List<FinishedFile> listFinishedFiles() throws IOException {
		var finished = new ArrayList<FinishedFile>();
		try (var names = Files.newDirectoryStream(this.directory)) {
			for (var path : names) {
				var matcher = this.finishedName.matcher(path.getFileName().toString());
				if (matcher.matches()) {
					finished.add(new FinishedFile(path, matcher.group(1), Integer.parseInt(matcher.group(2)), Files.size(path)));
				}
			}
		}
		finished.sort(Comparator.comparing(FinishedFile::period).thenComparingInt(FinishedFile::index));
		return finished;
	}

	private void applyRetention() {
		try {
			deleteWhatRetentionRejects(listFinishedFiles());
		} catch (IOException e) {
			if (!this.retentionFailureReported) {
				this.retentionFailureReported = true;
				System.err.println("Inkwell could not apply retention to the log files of " + this.active + ": " + e);
			}
		}
	}

	private void deleteWhatRetentionRejects(List<FinishedFile> oldestFirst) throws IOException {
		var today = LocalDate.ofInstant(this.time.instant(), this.zone);
		var count = oldestFirst.size();
		var totalBytes = this.bytesInFile;
		for (var file : oldestFirst) {
			totalBytes += file.bytes();
		}
		for (var file : oldestFirst) {
			if (count <= this.maxFiles && totalBytes <= this.maxTotalBytes && !isTooOld(file, today)) {
				return;
			}
			Files.deleteIfExists(file.path());
			count--;
			totalBytes -= file.bytes();
		}
	}

	private boolean isTooOld(FinishedFile file, LocalDate today) {
		return ChronoUnit.DAYS.between(LocalDate.parse(file.period().substring(0, 10)), today) > this.maxAgeDays;
	}

	private record FinishedFile(Path path, String period, int index, long bytes) {
	}

	public static final class Builder {

		private final Path file;

		private long maxBytes = UNLIMITED_BYTES;

		private RollPeriod roll = RollPeriod.NONE;

		private int maxFiles = UNLIMITED_COUNT;

		private long maxTotalBytes = UNLIMITED_BYTES;

		private int maxAgeDays = UNLIMITED_COUNT;

		private InstantSource time = InstantSource.system();

		private ZoneId zone = ZoneId.systemDefault();

		Builder(Path file) {
			if (file == null) {
				throw new IllegalArgumentException("The log file can not be null");
			}
			this.file = file;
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

		public Sink build() {
			var limitsRetention = this.maxFiles != UNLIMITED_COUNT || this.maxTotalBytes != UNLIMITED_BYTES || this.maxAgeDays != UNLIMITED_COUNT;
			if (limitsRetention && this.maxBytes == UNLIMITED_BYTES && this.roll == RollPeriod.NONE) {
				throw new IllegalArgumentException("A retention limit needs maxBytes or a roll period, otherwise no file is ever finished");
			}
			try {
				return new RollingFileSink(this);
			} catch (IOException e) {
				throw new UncheckedIOException("Cannot open the log file " + this.file, e);
			}
		}

	}

}
