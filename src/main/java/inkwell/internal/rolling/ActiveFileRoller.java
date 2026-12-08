package inkwell.internal.rolling;

import inkwell.Sink;
import inkwell.internal.rolling.compress.OnceReporter;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class ActiveFileRoller implements Sink {

	private final RollSetup setup;

	private final Path activeFile;

	private final boolean namedByOpeningInstant;

	private final OnceReporter renameFailures;

	private OpenLog log;

	public ActiveFileRoller(RollSetup setup, Path activeFile, boolean namedByOpeningInstant, boolean rollOnStart, boolean cleanOnStart) throws IOException {
		this.setup = setup;
		this.activeFile = activeFile;
		this.namedByOpeningInstant = namedByOpeningInstant;
		this.renameFailures = new OnceReporter("could not roll the log file " + activeFile + ", it keeps writing to it");
		this.log = OpenLog.open(activeFile, false, setup.time().instant());
		try {
			setup.keeper().start(activeFile, this.log.bytes(), cleanOnStart);
			if (rollOnStart && this.log.bytes() > 0) {
				rollOver();
			}
		} catch (IOException | RuntimeException e) {
			this.log.close();
			throw e;
		}
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		var now = this.setup.time().instant();
		this.log.refresh(now);
		if (this.log.bytes() > 0 && RollTrigger.anyDue(this.setup.triggers(), this.log, length, now)) {
			rollOver();
		}
		this.log.write(buffer, length);
	}

	@Override
	public void close() throws IOException {
		this.log.close();
	}

	private void rollOver() throws IOException {
		Path target;
		try {
			target = moveActiveFileToFinishedName();
		} catch (IOException e) {
			this.renameFailures.report(e);
			return;
		}
		this.log.close();
		this.log = OpenLog.open(this.activeFile, false, this.setup.time().instant());
		this.setup.keeper().afterRoll(target, this.activeFile, this.log.bytes());
	}

	private Path moveActiveFileToFinishedName() throws IOException {
		var openedAt = this.log.openedAt();
		var named = this.namedByOpeningInstant ? openedAt : this.setup.pattern().periodStart(openedAt);
		var index = this.setup.pattern().hasIndex() ? this.setup.finished().highestIndex(named) + 1 : 0;
		var target = this.setup.root().resolve(this.setup.pattern().plainName(named, index));
		Files.createDirectories(target.getParent());
		if (Files.exists(target)) {
			throw new FileAlreadyExistsException(target.toString());
		}
		Files.move(this.activeFile, target, StandardCopyOption.ATOMIC_MOVE);
		return target;
	}

}
