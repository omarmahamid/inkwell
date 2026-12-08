package inkwell.internal.rolling.pattern;

import inkwell.RollPeriod;

public enum RollPeriodDatePattern {

	NONE("yyyy-MM-dd"),
	HOURLY("yyyy-MM-dd-HH"),
	DAILY("yyyy-MM-dd");

	private final String datePattern;

	RollPeriodDatePattern(String datePattern) {
		this.datePattern = datePattern;
	}

	public static RollPeriodDatePattern of(RollPeriod roll) {
		return valueOf(roll.name());
	}

	public String datePattern() {
		return this.datePattern;
	}

}
