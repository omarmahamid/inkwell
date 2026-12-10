package inkwell.internal.rolling.retention;

import inkwell.internal.rolling.compress.OnceReporter;
import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;

public final class Retention {

	public static final long UNLIMITED_BYTES = Long.MAX_VALUE;

	public static final int UNLIMITED_COUNT = Integer.MAX_VALUE;

	private final FinishedFiles finished;

	private final int maxFiles;

	private final long maxTotalBytes;

	private final int maxAgeDays;

	private final InstantSource time;

	private final OnceReporter failures;

	public Retention(FinishedFiles finished, int maxFiles, long maxTotalBytes, int maxAgeDays, InstantSource time) {
		this.finished = finished;
		this.maxFiles = maxFiles;
		this.maxTotalBytes = maxTotalBytes;
		this.maxAgeDays = maxAgeDays;
		this.time = time;
		this.failures = new OnceReporter("could not apply retention to the log files under " + finished.root());
	}

	void apply(Path current, long currentBytes) {
		if (this.maxFiles == UNLIMITED_COUNT && this.maxTotalBytes == UNLIMITED_BYTES && this.maxAgeDays == UNLIMITED_COUNT) {
			return;
		}
		try {
			deleteWhatTheLimitsReject(candidates(current), currentBytes);
		} catch (IOException e) {
			this.failures.report(e);
		}
	}

	private List<FinishedFile> candidates(Path current) throws IOException {
		var candidates = new ArrayList<FinishedFile>();
		for (var file : this.finished.list()) {
			if (!file.includes(current)) {
				candidates.add(file);
			}
		}
		return candidates;
	}

	private void deleteWhatTheLimitsReject(List<FinishedFile> oldestFirst, long currentBytes) throws IOException {
		var oldestAllowed = this.maxAgeDays == UNLIMITED_COUNT ? Instant.MIN : this.time.instant().minus(Duration.ofDays(this.maxAgeDays));
		var count = oldestFirst.size();
		var totalBytes = currentBytes;
		for (var file : oldestFirst) {
			totalBytes += file.bytes();
		}
		var deleted = new ArrayList<Path>();
		for (var file : oldestFirst) {
			if (count <= this.maxFiles && totalBytes <= this.maxTotalBytes && !file.modified().isBefore(oldestAllowed)) {
				break;
			}
			for (var path : file.paths()) {
				Files.deleteIfExists(path);
				deleted.add(path);
			}
			count--;
			totalBytes -= file.bytes();
		}
		removeEmptyFolders(deleted);
	}

	private void removeEmptyFolders(List<Path> deleted) throws IOException {
		for (var path : deleted) {
			var folder = path.getParent();
			while (folder != null && !folder.equals(this.finished.root()) && folder.startsWith(this.finished.root())) {
				try {
					Files.delete(folder);
				} catch (DirectoryNotEmptyException | NoSuchFileException e) {
					break;
				}
				folder = folder.getParent();
			}
		}
	}

}
