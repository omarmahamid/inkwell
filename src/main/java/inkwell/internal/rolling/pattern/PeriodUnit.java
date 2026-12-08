package inkwell.internal.rolling.pattern;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;

enum PeriodUnit {

	SECOND,
	MINUTE,
	HOUR,
	DAY,
	WEEK,
	MONTH,
	YEAR;

	Instant startOf(Instant instant, ZoneId zone, WeekFields weekFields) {
		return startOfPeriod(instant.atZone(zone), zone, weekFields).toInstant();
	}

	Instant startOfNext(Instant instant, ZoneId zone, WeekFields weekFields) {
		var start = startOfPeriod(instant.atZone(zone), zone, weekFields);
		var date = start.toLocalDate();
		var next = switch (this) {
			case SECOND -> start.plusSeconds(1);
			case MINUTE -> start.plusMinutes(1);
			case HOUR -> start.plusHours(1);
			case DAY -> date.plusDays(1).atStartOfDay(zone);
			case WEEK -> date.plusWeeks(1).atStartOfDay(zone);
			case MONTH -> date.plusMonths(1).atStartOfDay(zone);
			case YEAR -> date.plusYears(1).atStartOfDay(zone);
		};
		return next.toInstant();
	}

	private ZonedDateTime startOfPeriod(ZonedDateTime time, ZoneId zone, WeekFields weekFields) {
		var date = time.toLocalDate();
		return switch (this) {
			case SECOND -> time.truncatedTo(ChronoUnit.SECONDS);
			case MINUTE -> time.truncatedTo(ChronoUnit.MINUTES);
			case HOUR -> time.truncatedTo(ChronoUnit.HOURS);
			case DAY -> date.atStartOfDay(zone);
			case WEEK -> date.with(weekFields.dayOfWeek(), 1).atStartOfDay(zone);
			case MONTH -> date.withDayOfMonth(1).atStartOfDay(zone);
			case YEAR -> date.withDayOfYear(1).atStartOfDay(zone);
		};
	}

}
