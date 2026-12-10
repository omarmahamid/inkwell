package inkwell.internal.rolling.cron;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;

public final class CronExpression {

	private static final int FIRST_YEAR = 1970;

	private static final int LAST_YEAR = 2099;

	private static final int ATTEMPTS = 4;

	private static final Map<String, Integer> NO_NAMES = Map.of();

	private static final Map<String, Integer> MONTH_NAMES = Map.ofEntries(
			Map.entry("JAN", 1), Map.entry("FEB", 2), Map.entry("MAR", 3), Map.entry("APR", 4),
			Map.entry("MAY", 5), Map.entry("JUN", 6), Map.entry("JUL", 7), Map.entry("AUG", 8),
			Map.entry("SEP", 9), Map.entry("OCT", 10), Map.entry("NOV", 11), Map.entry("DEC", 12));

	private static final Map<String, Integer> DAY_NAMES = Map.of(
			"SUN", 1, "MON", 2, "TUE", 3, "WED", 4, "THU", 5, "FRI", 6, "SAT", 7);

	private final CronField seconds;

	private final CronField minutes;

	private final CronField hours;

	private final CronField daysOfMonth;

	private final CronField months;

	private final CronField daysOfWeek;

	private final CronField years;

	private CronExpression(String expression) {
		var fields = expression.trim().split("\\s+");
		if (fields.length != 6 && fields.length != 7) {
			throw new IllegalArgumentException("The cron expression '" + expression + "' can not be used: it needs the fields second minute hour day-of-month month day-of-week and an optional year");
		}
		this.seconds = CronField.parse(fields[0], 0, 59, NO_NAMES, false, expression);
		this.minutes = CronField.parse(fields[1], 0, 59, NO_NAMES, false, expression);
		this.hours = CronField.parse(fields[2], 0, 23, NO_NAMES, false, expression);
		this.daysOfMonth = CronField.parse(fields[3], 1, 31, NO_NAMES, true, expression);
		this.months = CronField.parse(fields[4], 1, 12, MONTH_NAMES, false, expression);
		this.daysOfWeek = CronField.parse(fields[5], 1, 7, DAY_NAMES, true, expression);
		this.years = CronField.parse(fields.length == 7 ? fields[6] : "*", FIRST_YEAR, LAST_YEAR, NO_NAMES, false, expression);
		if (this.daysOfMonth.restricts() && this.daysOfWeek.restricts()) {
			throw new IllegalArgumentException("The cron expression '" + expression + "' can not be used: the day-of-month and the day-of-week can not both be set, use ? in one of them");
		}
	}

	public static CronExpression parse(String expression) {
		if (expression == null || expression.isBlank()) {
			throw new IllegalArgumentException("The cron expression can not be empty");
		}
		return new CronExpression(expression);
	}

	public Optional<Instant> firstAfter(Instant instant, ZoneId zone) {
		var preferredOffset = zone.getRules().getOffset(instant);
		var from = LocalDateTime.ofInstant(instant, zone).truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
		for (var attempt = 0; attempt < ATTEMPTS; attempt++) {
			var local = firstLocalAtOrAfter(from);
			if (local == null) {
				return Optional.empty();
			}
			var fire = ZonedDateTime.ofLocal(local, zone, preferredOffset).toInstant();
			if (fire.isAfter(instant)) {
				return Optional.of(fire);
			}
			from = local.plusSeconds(1);
		}
		return Optional.empty();
	}

	private LocalDateTime firstLocalAtOrAfter(LocalDateTime start) {
		var cursor = start;
		while (cursor.getYear() <= LAST_YEAR) {
			var date = cursor.toLocalDate();
			if (!this.years.matches(date.getYear())) {
				var year = this.years.firstAtOrAfter(date.getYear() + 1);
				if (year < 0) {
					return null;
				}
				cursor = LocalDate.of(year, 1, 1).atStartOfDay();
			} else if (!this.months.matches(date.getMonthValue())) {
				cursor = date.withDayOfMonth(1).plusMonths(1).atStartOfDay();
			} else if (!matchesDay(date)) {
				cursor = date.plusDays(1).atStartOfDay();
			} else if (!this.hours.matches(cursor.getHour())) {
				cursor = nextHour(cursor);
			} else if (!this.minutes.matches(cursor.getMinute())) {
				cursor = cursor.truncatedTo(ChronoUnit.HOURS).plusMinutes(nextOrWrap(this.minutes, cursor.getMinute()));
			} else if (!this.seconds.matches(cursor.getSecond())) {
				cursor = cursor.truncatedTo(ChronoUnit.MINUTES).plusSeconds(nextOrWrap(this.seconds, cursor.getSecond()));
			} else {
				return cursor;
			}
		}
		return null;
	}

	private LocalDateTime nextHour(LocalDateTime cursor) {
		var hour = this.hours.firstAtOrAfter(cursor.getHour() + 1);
		var day = cursor.toLocalDate();
		return hour < 0 ? day.plusDays(1).atStartOfDay() : day.atTime(hour, 0);
	}

	private static int nextOrWrap(CronField field, int current) {
		var next = field.firstAtOrAfter(current + 1);
		return next < 0 ? 60 : next;
	}

	private boolean matchesDay(LocalDate date) {
		var dayOfMonth = this.daysOfMonth.matches(date.getDayOfMonth());
		var dayOfWeek = this.daysOfWeek.matches(cronDayOfWeek(date.getDayOfWeek()));
		if (this.daysOfMonth.restricts()) {
			return dayOfMonth;
		}
		if (this.daysOfWeek.restricts()) {
			return dayOfWeek;
		}
		return true;
	}

	private static int cronDayOfWeek(DayOfWeek day) {
		return day.getValue() % 7 + 1;
	}

}
