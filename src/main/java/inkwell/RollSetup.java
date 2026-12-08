package inkwell;

import java.nio.file.Path;
import java.time.InstantSource;

record RollSetup(Path root, FileNamePattern pattern, FinishedFiles finished, FinishedFileKeeper keeper,
		RollTrigger[] triggers, InstantSource time) {
}
