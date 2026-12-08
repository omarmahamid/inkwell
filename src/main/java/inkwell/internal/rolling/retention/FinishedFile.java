package inkwell.internal.rolling.retention;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

record FinishedFile(String key, int index, Instant modified, long bytes, Path plain, List<Path> paths) {

	boolean isPlain() {
		return this.plain != null;
	}

	boolean includes(Path file) {
		return this.paths.contains(file);
	}

}
