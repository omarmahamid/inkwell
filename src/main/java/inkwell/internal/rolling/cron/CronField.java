package inkwell.internal.rolling.cron;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Locale;
import java.util.Map;

final class CronField {

	private final BitSet values;

	private final boolean any;

	private CronField(BitSet values, boolean any) {
		this.values = values;
		this.any = any;
	}

	static CronField parse(String text, int min, int max, Map<String, Integer> names, boolean allowQuestionMark, String expression) {
		var values = new BitSet(max + 1);
		var any = text.equals("*") || text.equals("?");
		if (text.equals("?") && !allowQuestionMark) {
			throw problem(expression, "? is only allowed for the day-of-month and the day-of-week");
		}
		if (text.contains("#")) {
			throw problem(expression, "# is not supported");
		}
		for (var part : text.split(",", -1)) {
			addPart(values, part, min, max, names, expression);
		}
		return new CronField(values, any);
	}

	boolean matches(int value) {
		return this.values.get(value);
	}

	boolean restricts() {
		return !this.any;
	}

	int firstAtOrAfter(int value) {
		return this.values.nextSetBit(value);
	}

	private static void addPart(BitSet values, String part, int min, int max, Map<String, Integer> names, String expression) {
		var stepAt = part.indexOf('/');
		var range = stepAt < 0 ? part : part.substring(0, stepAt);
		var step = stepAt < 0 ? 1 : numberOf(part.substring(stepAt + 1), expression);
		if (step < 1) {
			throw problem(expression, "the step in '" + part + "' must be at least 1");
		}
		int from;
		int to;
		if (range.equals("*") || range.equals("?")) {
			from = min;
			to = max;
		} else if (range.contains("-")) {
			var bounds = range.split("-", -1);
			if (bounds.length != 2) {
				throw problem(expression, "'" + part + "' is not a range");
			}
			from = valueOf(bounds[0], min, max, names, expression);
			to = valueOf(bounds[1], min, max, names, expression);
		} else {
			from = valueOf(range, min, max, names, expression);
			to = stepAt < 0 ? from : max;
		}
		var span = new ArrayList<Integer>();
		if (from <= to) {
			for (var value = from; value <= to; value++) {
				span.add(value);
			}
		} else {
			for (var value = from; value <= max; value++) {
				span.add(value);
			}
			for (var value = min; value <= to; value++) {
				span.add(value);
			}
		}
		for (var i = 0; i < span.size(); i += step) {
			values.set(span.get(i));
		}
	}

	private static int valueOf(String token, int min, int max, Map<String, Integer> names, String expression) {
		var name = names.get(token.toUpperCase(Locale.ROOT));
		var value = name != null ? name : numberOf(token, expression);
		if (value < min || value > max) {
			throw problem(expression, "'" + token + "' is outside " + min + " to " + max);
		}
		return value;
	}

	private static int numberOf(String token, String expression) {
		if (token.matches("L|LW|W|\\d+W|\\d*L(-\\d+)?")) {
			throw problem(expression, "'" + token + "' (L and W) is not supported");
		}
		if (!token.matches("\\d{1,9}")) {
			throw problem(expression, "'" + token + "' is not a number or a name");
		}
		return Integer.parseInt(token);
	}

	private static IllegalArgumentException problem(String expression, String reason) {
		return new IllegalArgumentException("The cron expression '" + expression + "' can not be used: " + reason);
	}

}
