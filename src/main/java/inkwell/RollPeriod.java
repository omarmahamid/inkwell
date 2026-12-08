package inkwell;

public enum RollPeriod {

	NONE("yyyy-MM-dd"),
	HOURLY("yyyy-MM-dd-HH"),
	DAILY("yyyy-MM-dd");

	private final String datePattern;

	RollPeriod(String datePattern) {
		this.datePattern = datePattern;
	}

	String datePattern() {
		return this.datePattern;
	}

}
