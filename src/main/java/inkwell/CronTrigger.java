package inkwell;

import inkwell.internal.rolling.cron.CronExpression;
import java.time.Instant;
import java.time.ZoneId;

final class CronTrigger extends TimeTrigger {

	private final CronExpression cron;

	private final ZoneId zone;

	CronTrigger(CronExpression cron, ZoneId zone) {
		this.cron = cron;
		this.zone = zone;
	}

	@Override
	Instant dueAfter(Instant openedAt) {
		return this.cron.firstAfter(openedAt, this.zone).orElse(Instant.MAX);
	}

}
