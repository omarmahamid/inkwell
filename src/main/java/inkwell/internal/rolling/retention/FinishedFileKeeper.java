package inkwell.internal.rolling.retention;

import inkwell.internal.rolling.compress.Compressor;
import java.io.IOException;
import java.nio.file.Path;

public final class FinishedFileKeeper {

	private final FinishedFiles finished;

	private final Retention retention;

	private final Compressor compressor;

	public FinishedFileKeeper(FinishedFiles finished, Retention retention, Compressor compressor) {
		this.finished = finished;
		this.retention = retention;
		this.compressor = compressor;
	}

	public void start(Path current, long currentBytes, boolean cleanOnStart) throws IOException {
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

	public void afterRoll(Path rolled, Path current, long currentBytes) {
		this.retention.apply(current, currentBytes);
		if (this.compressor != null) {
			this.compressor.submit(rolled);
		}
	}

	public void close() {
		if (this.compressor != null) {
			this.compressor.close();
		}
	}

}
