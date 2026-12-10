package inkwell.internal.rolling.retention;

import inkwell.internal.rolling.pattern.FileNamePattern;
import inkwell.internal.rolling.pattern.FinishedName;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

public final class FinishedFiles {

	private final FileNamePattern pattern;

	private final Path root;

	public FinishedFiles(FileNamePattern pattern, Path root) {
		this.pattern = pattern;
		this.root = root;
	}

	public Path root() {
		return this.root;
	}

	List<FinishedFile> list() throws IOException {
		var groups = new LinkedHashMap<String, List<Found>>();
		for (var path : walk()) {
			var name = this.pattern.match(relativeName(path));
			if (name.isPresent()) {
				var found = found(path, name.get());
				if (found != null) {
					groups.computeIfAbsent(name.get().key(), key -> new ArrayList<>()).add(found);
				}
			}
		}
		var files = new ArrayList<FinishedFile>();
		for (var entry : groups.entrySet()) {
			files.add(merge(entry.getKey(), entry.getValue()));
		}
		files.sort(Comparator.comparing(FinishedFile::modified).thenComparingInt(FinishedFile::index).thenComparing(FinishedFile::key));
		return files;
	}

	public int highestIndex(Instant when) throws IOException {
		if (!this.pattern.hasIndex()) {
			return 0;
		}
		var folder = this.root.resolve(this.pattern.plainName(when, 1)).getParent();
		if (!Files.isDirectory(folder)) {
			return 0;
		}
		var regex = this.pattern.sameDateRegex(when);
		var highest = 0;
		try (var entries = Files.newDirectoryStream(folder)) {
			for (var entry : entries) {
				var matcher = regex.matcher(relativeName(entry));
				if (matcher.matches()) {
					highest = Math.max(highest, Integer.parseInt(matcher.group("index")));
				}
			}
		}
		return highest;
	}

	public int indexToContinueIn(Instant when) throws IOException {
		if (!this.pattern.hasIndex()) {
			return 0;
		}
		var highest = highestIndex(when);
		if (highest == 0) {
			return 1;
		}
		return Files.exists(this.root.resolve(this.pattern.plainName(when, highest))) ? highest : highest + 1;
	}

	void deleteStaleTemporaries() throws IOException {
		for (var path : walk()) {
			if (this.pattern.isTemporary(relativeName(path))) {
				Files.deleteIfExists(path);
			}
		}
	}

	private List<Path> walk() throws IOException {
		if (!Files.isDirectory(this.root)) {
			return List.of();
		}
		try (var paths = Files.walk(this.root, this.pattern.folderDepth() + 1)) {
			return paths.filter(Files::isRegularFile).toList();
		} catch (UncheckedIOException e) {
			throw e.getCause();
		}
	}

	private String relativeName(Path path) {
		return this.root.relativize(path).toString().replace(File.separatorChar, '/');
	}

	private static Found found(Path path, FinishedName name) throws IOException {
		try {
			return new Found(path, name, Files.size(path), Files.getLastModifiedTime(path).toInstant());
		} catch (NoSuchFileException e) {
			return null;
		}
	}

	private static FinishedFile merge(String key, List<Found> variants) {
		var plain = variants.stream().filter(found -> !found.name().compressed()).findFirst();
		var chosen = plain.orElse(variants.get(0));
		var paths = variants.stream().map(Found::path).toList();
		return new FinishedFile(key, chosen.name().index(), chosen.modified(), chosen.bytes(), plain.map(Found::path).orElse(null), paths);
	}

	private record Found(Path path, FinishedName name, long bytes, Instant modified) {
	}

}
