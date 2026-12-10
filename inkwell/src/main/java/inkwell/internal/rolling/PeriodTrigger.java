package inkwell.internal.rolling;

import inkwell.internal.rolling.pattern.FileNamePattern;
import java.time.Instant;

public final class PeriodTrigger extends TimeTrigger {

	private final FileNamePattern pattern;

	public PeriodTrigger(FileNamePattern pattern) {
		this.pattern = pattern;
	}

	@Override
	Instant dueAfter(Instant openedAt) {
		return this.pattern.nextPeriodStart(openedAt);
	}

}
