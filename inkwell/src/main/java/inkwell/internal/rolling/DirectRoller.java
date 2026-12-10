package inkwell.internal.rolling;

import inkwell.Sink;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;

public final class DirectRoller implements Sink {

	private final RollSetup setup;

	private final boolean shared;

	private OpenLog log;

	private Instant period;

	public DirectRoller(RollSetup setup, boolean shared, boolean cleanOnStart) throws IOException {
		this.setup = setup;
		this.shared = shared;
		var now = setup.time().instant();
		this.period = setup.pattern().periodStart(now);
		this.log = OpenLog.open(pathFor(this.period, setup.finished().indexToContinueIn(this.period)), shared, now);
		try {
			setup.keeper().start(this.log.path(), this.log.bytes(), cleanOnStart);
		} catch (IOException | RuntimeException e) {
			this.log.close();
			throw e;
		}
	}

	@Override
	public void write(byte[] buffer, int length) throws IOException {
		var now = this.setup.time().instant();
		this.log.refresh(now);
		var currentPeriod = this.setup.pattern().periodStart(now);
		if (this.setup.pattern().hasPeriod() && currentPeriod.isAfter(this.period)) {
			switchTo(currentPeriod, this.setup.finished().indexToContinueIn(currentPeriod));
		} else if (this.log.bytes() > 0 && RollTrigger.anyDue(this.setup.triggers(), this.log, length, now)) {
			switchTo(this.period, this.setup.finished().highestIndex(this.period) + 1);
		}
		this.log.write(buffer, length);
	}

	@Override
	public void close() throws IOException {
		this.log.close();
	}

	private void switchTo(Instant nextPeriod, int nextIndex) throws IOException {
		var next = OpenLog.open(pathFor(nextPeriod, nextIndex), this.shared, this.setup.time().instant());
		var finished = this.log.path();
		this.log.close();
		this.log = next;
		this.period = nextPeriod;
		this.setup.keeper().afterRoll(finished, next.path(), next.bytes());
	}

	private Path pathFor(Instant when, int index) {
		return this.setup.root().resolve(this.setup.pattern().plainName(when, index));
	}

}
