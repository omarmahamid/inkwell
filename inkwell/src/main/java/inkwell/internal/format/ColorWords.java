package inkwell.internal.format;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

final class ColorWords {

	static final String RESET = "\u001b[0;39m";

	private static final String HIGHLIGHT = "highlight";

	private static final String SPRING = "clr";

	private static final int HIGHLIGHT_LEVELS = 0;

	private static final int SPRING_LEVELS = 1;

	private static final Map<String, String> LOGBACK_COLORS = Map.ofEntries(
			Map.entry("black", "30"),
			Map.entry("red", "31"),
			Map.entry("green", "32"),
			Map.entry("yellow", "33"),
			Map.entry("blue", "34"),
			Map.entry("magenta", "35"),
			Map.entry("cyan", "36"),
			Map.entry("white", "37"),
			Map.entry("gray", "1;30"),
			Map.entry("boldRed", "1;31"),
			Map.entry("boldGreen", "1;32"),
			Map.entry("boldYellow", "1;33"),
			Map.entry("boldBlue", "1;34"),
			Map.entry("boldMagenta", "1;35"),
			Map.entry("boldCyan", "1;36"),
			Map.entry("boldWhite", "1;37"),
			Map.entry("faint", "2"));

	private static final Map<String, String> SPRING_COLORS = Map.ofEntries(
			Map.entry("default", "39"),
			Map.entry("black", "30"),
			Map.entry("red", "31"),
			Map.entry("green", "32"),
			Map.entry("yellow", "33"),
			Map.entry("blue", "34"),
			Map.entry("magenta", "35"),
			Map.entry("cyan", "36"),
			Map.entry("white", "37"),
			Map.entry("bright_black", "90"),
			Map.entry("bright_red", "91"),
			Map.entry("bright_green", "92"),
			Map.entry("bright_yellow", "93"),
			Map.entry("bright_blue", "94"),
			Map.entry("bright_magenta", "95"),
			Map.entry("bright_cyan", "96"),
			Map.entry("bright_white", "97"),
			Map.entry("normal", "0"),
			Map.entry("bold", "1"),
			Map.entry("faint", "2"),
			Map.entry("italic", "3"),
			Map.entry("underline", "4"),
			Map.entry("reverse", "7"));

	private static final byte[][][] LEVEL_STARTS = {
			startsFromTraceToError("39", "39", "34", "31", "1;31"),
			startsFromTraceToError("32", "32", "32", "33", "31")
	};

	private ColorWords() {
	}

	static boolean isColorWord(String word) {
		return LOGBACK_COLORS.containsKey(word) || word.equals(HIGHLIGHT) || word.equals(SPRING);
	}

	static Color colorOf(String word, String option, String pattern) {
		if (word.equals(SPRING)) {
			return springColor(option, pattern);
		}
		if (option != null) {
			throw new IllegalArgumentException("The color word %" + word + " takes no option, got {" + option + "} in pattern " + pattern);
		}
		return word.equals(HIGHLIGHT) ? new ByLevel(HIGHLIGHT_LEVELS) : new Fixed(start(LOGBACK_COLORS.get(word)));
	}

	static byte[] levelStart(int palette, int level) {
		return LEVEL_STARTS[palette][level];
	}

	private static Color springColor(String option, String pattern) {
		if (option == null || option.isEmpty()) {
			return new ByLevel(SPRING_LEVELS);
		}
		var code = SPRING_COLORS.get(option.toLowerCase(Locale.ROOT));
		if (code == null) {
			throw new IllegalArgumentException("Unsupported color " + option + " in %clr, use one of " + new TreeSet<>(SPRING_COLORS.keySet())
					+ ", in pattern " + pattern);
		}
		return new Fixed(start(code));
	}

	private static String start(String code) {
		return "\u001b[" + code + "m";
	}

	private static byte[][] startsFromTraceToError(String... codes) {
		var starts = new byte[codes.length][];
		for (var level = 0; level < codes.length; level++) {
			starts[level] = start(codes[level]).getBytes(StandardCharsets.US_ASCII);
		}
		return starts;
	}

	sealed interface Color permits Fixed, ByLevel {
	}

	record Fixed(String start) implements Color {
	}

	record ByLevel(int palette) implements Color {
	}

}
