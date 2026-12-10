package inkwell.internal.rolling.pattern;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

record DateToken(DateTimeFormatter formatter, ZoneId zone, boolean aux, PeriodUnit unit, String regex, int folders)
		implements PatternToken {

	private static final String DEFAULT_DATE_PATTERN = "yyyy-MM-dd";

	private static final String TEXT = "\\p{L}+";

	private static final String AUX = "aux";

	static DateToken parse(String body, ZoneId defaultZone, Locale locale, String wholePattern) {
		var options = (body == null ? DEFAULT_DATE_PATTERN : body).split(",", -1);
		var spec = options[0];
		var aux = false;
		ZoneId zone = null;
		for (var i = 1; i < options.length; i++) {
			var option = options[i].trim();
			if (option.equalsIgnoreCase(AUX)) {
				aux = true;
			} else if (zone != null) {
				throw new IllegalArgumentException("The file name pattern '" + wholePattern + "' names more than one time zone in %d{" + body + "}");
			} else {
				zone = zoneOf(option, wholePattern);
			}
		}
		if (spec.isBlank()) {
			throw new IllegalArgumentException("The file name pattern '" + wholePattern + "' has a %d with an empty date pattern");
		}
		var formatter = formatterOf(spec, locale, wholePattern);
		var scan = new Scan(spec, wholePattern);
		var folders = (int) spec.chars().filter(character -> character == '/').count();
		return new DateToken(formatter, zone == null ? defaultZone : zone, aux, scan.smallestUnit(), scan.regex(), folders);
	}

	@Override
	public String render(Instant when, int index) {
		return this.formatter.format(when.atZone(this.zone));
	}

	@Override
	public String regex(Instant fixedDate) {
		return fixedDate == null ? this.regex : Pattern.quote(render(fixedDate, 0));
	}

	private static ZoneId zoneOf(String name, String wholePattern) {
		try {
			return ZoneId.of(name);
		} catch (DateTimeException e) {
			throw new IllegalArgumentException("The file name pattern '" + wholePattern + "' names the unknown time zone '" + name + "'", e);
		}
	}

	private static DateTimeFormatter formatterOf(String spec, Locale locale, String wholePattern) {
		try {
			return DateTimeFormatter.ofPattern(spec, locale);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("The file name pattern '" + wholePattern + "' has the invalid date pattern '" + spec + "': " + e.getMessage(), e);
		}
	}

	private static final class Scan {

		private final String spec;

		private final String wholePattern;

		private final StringBuilder regex = new StringBuilder();

		private PeriodUnit smallest;

		private Scan(String spec, String wholePattern) {
			this.spec = spec;
			this.wholePattern = wholePattern;
			var position = 0;
			while (position < spec.length()) {
				var character = spec.charAt(position);
				if (character == '\'') {
					position = quoted(position);
				} else if (Character.isLetter(character) && character < 128) {
					position = run(position);
				} else if ("[]#{}".indexOf(character) >= 0) {
					throw unsupported(character);
				} else {
					this.regex.append(Pattern.quote(String.valueOf(character)));
					position++;
				}
			}
			if (this.smallest == null) {
				throw new IllegalArgumentException("The file name pattern '" + wholePattern + "' has the date pattern '" + spec + "' without any date letter");
			}
		}

		private PeriodUnit smallestUnit() {
			return this.smallest;
		}

		private String regex() {
			return this.regex.toString();
		}

		private int quoted(int start) {
			if (start + 1 < this.spec.length() && this.spec.charAt(start + 1) == '\'') {
				this.regex.append(Pattern.quote("'"));
				return start + 2;
			}
			var position = start + 1;
			var literal = new StringBuilder();
			while (position < this.spec.length()) {
				if (this.spec.charAt(position) == '\'') {
					if (position + 1 < this.spec.length() && this.spec.charAt(position + 1) == '\'') {
						literal.append('\'');
						position += 2;
						continue;
					}
					break;
				}
				literal.append(this.spec.charAt(position));
				position++;
			}
			this.regex.append(Pattern.quote(literal.toString()));
			return position + 1;
		}

		private int run(int start) {
			var letter = this.spec.charAt(start);
			var end = start;
			while (end < this.spec.length() && this.spec.charAt(end) == letter) {
				end++;
			}
			var count = end - start;
			var unit = unitOf(letter);
			if (unit == null) {
				throw unsupported(letter);
			}
			this.regex.append(isText(letter, count) ? TEXT : numeric(letter, count));
			if (this.smallest == null || unit.ordinal() < this.smallest.ordinal()) {
				this.smallest = unit;
			}
			return end;
		}

		private IllegalArgumentException unsupported(char character) {
			return new IllegalArgumentException("The file name pattern '" + this.wholePattern + "' uses '" + character + "' in the date pattern '" + this.spec + "', which is not supported");
		}

		private static PeriodUnit unitOf(char letter) {
			return switch (letter) {
				case 'y', 'u', 'Y' -> PeriodUnit.YEAR;
				case 'M', 'L' -> PeriodUnit.MONTH;
				case 'w', 'W' -> PeriodUnit.WEEK;
				case 'd', 'D', 'E', 'e', 'c' -> PeriodUnit.DAY;
				case 'H', 'h', 'K', 'k' -> PeriodUnit.HOUR;
				case 'm' -> PeriodUnit.MINUTE;
				case 's', 'S' -> PeriodUnit.SECOND;
				default -> null;
			};
		}

		private static boolean isText(char letter, int count) {
			return switch (letter) {
				case 'M', 'L', 'e', 'c' -> count >= 3;
				case 'E' -> true;
				default -> false;
			};
		}

		private static String numeric(char letter, int count) {
			if (letter == 'y' || letter == 'u' || letter == 'Y') {
				return count == 2 ? "\\d{2}" : "\\d+";
			}
			return count == 1 ? "\\d{1,3}" : "\\d{" + count + ",}";
		}

	}

}
