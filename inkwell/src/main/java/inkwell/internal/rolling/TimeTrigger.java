package inkwell.internal.rolling;

import java.time.Instant;

abstract class TimeTrigger implements RollTrigger {

	private Instant openedAt;

	private Instant dueAt;

	@Override
	public final boolean isDue(OpenLog file, int incomingBytes, Instant now) {
		if (!file.openedAt().equals(this.openedAt)) {
			this.openedAt = file.openedAt();
			this.dueAt = dueAfter(this.openedAt);
		}
		return !now.isBefore(this.dueAt);
	}

	abstract Instant dueAfter(Instant openedAt);

}
