package inkwell;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public enum RollPeriod {

	NONE("uuuu-MM-dd"),
	HOURLY("uuuu-MM-dd-HH"),
	DAILY("uuuu-MM-dd");

	private final DateTimeFormatter formatter;

	RollPeriod(String pattern) {
		this.formatter = DateTimeFormatter.ofPattern(pattern);
	}

	String label(Instant instant, ZoneId zone) {
		return this.formatter.format(instant.atZone(zone));
	}

}
