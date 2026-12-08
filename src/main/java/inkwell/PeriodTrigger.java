package inkwell;

import java.time.Instant;

final class PeriodTrigger extends TimeTrigger {

	private final FileNamePattern pattern;

	PeriodTrigger(FileNamePattern pattern) {
		this.pattern = pattern;
	}

	@Override
	Instant dueAfter(Instant openedAt) {
		return this.pattern.nextPeriodStart(openedAt);
	}

}
