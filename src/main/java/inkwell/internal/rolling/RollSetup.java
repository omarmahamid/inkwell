package inkwell.internal.rolling;

import inkwell.internal.rolling.pattern.FileNamePattern;
import inkwell.internal.rolling.retention.FinishedFileKeeper;
import inkwell.internal.rolling.retention.FinishedFiles;
import java.nio.file.Path;
import java.time.InstantSource;

public record RollSetup(Path root, FileNamePattern pattern, FinishedFiles finished, FinishedFileKeeper keeper,
		RollTrigger[] triggers, InstantSource time) {
}
