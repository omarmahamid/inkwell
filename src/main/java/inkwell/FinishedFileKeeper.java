package inkwell;

import inkwell.internal.rolling.compress.Compressor;
import java.io.IOException;
import java.nio.file.Path;

final class FinishedFileKeeper {

	private final FinishedFiles finished;

	private final Retention retention;

	private final Compressor compressor;

	FinishedFileKeeper(FinishedFiles finished, Retention retention, Compressor compressor) {
		this.finished = finished;
		this.retention = retention;
		this.compressor = compressor;
	}

	void start(Path current, long currentBytes, boolean cleanOnStart) throws IOException {
		if (this.compressor != null) {
			this.finished.deleteStaleTemporaries();
			for (var file : this.finished.list()) {
				if (file.isPlain() && !file.plain().equals(current)) {
					this.compressor.submit(file.plain());
				}
			}
		}
		if (cleanOnStart) {
			this.retention.apply(current, currentBytes);
		}
	}

	void afterRoll(Path rolled, Path current, long currentBytes) {
		this.retention.apply(current, currentBytes);
		if (this.compressor != null) {
			this.compressor.submit(rolled);
		}
	}

	void close() {
		if (this.compressor != null) {
			this.compressor.close();
		}
	}

}
