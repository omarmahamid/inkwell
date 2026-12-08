package inkwell.internal.rolling.pattern;

import inkwell.internal.rolling.compress.CompressionFormat;
import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

public final class FileNamePattern {

	private static final Pattern TOKEN_START = Pattern.compile("%(?:d|(?:0\\d+)?i)");

	private static final Pattern INDEX_TOKEN = Pattern.compile("%(?:0(\\d+))?i");

	private static final int MAX_INDEX_WIDTH = 9;

	private final String text;

	private final String root;

	private final List<PatternToken> tokens;

	private final CompressionFormat compression;

	private final DateToken primary;

	private final boolean hasIndex;

	private final int folderDepth;

	private final WeekFields weekFields;

	private final Pattern finishedRegex;

	private FileNamePattern(String text, String root, List<PatternToken> tokens, CompressionFormat compression, WeekFields weekFields) {
		this.text = text;
		this.root = root;
		this.tokens = tokens;
		this.compression = compression;
		this.weekFields = weekFields;
		this.primary = primaryDateOf(tokens, text);
		this.hasIndex = tokens.stream().anyMatch(token -> token instanceof PatternToken.Index);
		this.folderDepth = tokens.stream().mapToInt(PatternToken::folders).sum();
		this.finishedRegex = regexOf(null);
	}

	public static FileNamePattern parse(String text, ZoneId zone, Locale locale) {
		if (text == null || text.isBlank()) {
			throw new IllegalArgumentException("The file name pattern can not be empty");
		}
		var normalized = File.separatorChar == '\\' ? text.replace('\\', '/') : text;
		var compression = CompressionFormat.endingOf(normalized);
		var withoutEnding = normalized.substring(0, normalized.length() - compression.ending().length());
		var firstToken = TOKEN_START.matcher(withoutEnding);
		var tokenStart = firstToken.find() ? firstToken.start() : withoutEnding.length();
		var rootEnd = withoutEnding.lastIndexOf('/', tokenStart);
		var relative = withoutEnding.substring(rootEnd + 1);
		if (relative.isEmpty()) {
			throw new IllegalArgumentException("The file name pattern '" + text + "' has no file name after its last /");
		}
		var tokens = tokenize(relative, text, zone, locale);
		return new FileNamePattern(text, withoutEnding.substring(0, rootEnd + 1), tokens, compression, WeekFields.of(locale));
	}

	public FileNamePattern withCompression(CompressionFormat wanted) {
		return new FileNamePattern(this.text, this.root, this.tokens, wanted, this.weekFields);
	}

	public CompressionFormat compression() {
		return this.compression;
	}

	public String root() {
		return this.root;
	}

	public int folderDepth() {
		return this.folderDepth;
	}

	public boolean hasPeriod() {
		return this.primary != null;
	}

	public boolean hasIndex() {
		return this.hasIndex;
	}

	public Instant periodStart(Instant instant) {
		return this.primary == null ? instant : this.primary.unit().startOf(instant, this.primary.zone(), this.weekFields);
	}

	public Instant nextPeriodStart(Instant instant) {
		return this.primary.unit().startOfNext(instant, this.primary.zone(), this.weekFields);
	}

	public String plainName(Instant when, int index) {
		var name = new StringBuilder();
		for (var token : this.tokens) {
			name.append(token.render(when, index));
		}
		return name.toString();
	}

	String finishedName(Instant when, int index) {
		return plainName(when, index) + this.compression.ending();
	}

	Pattern finishedRegex() {
		return this.finishedRegex;
	}

	public Pattern sameDateRegex(Instant when) {
		return regexOf(when);
	}

	public Optional<FinishedName> match(String relativePath) {
		var matcher = this.finishedRegex.matcher(relativePath);
		if (!matcher.matches()) {
			return Optional.empty();
		}
		var ending = matcher.group("ending");
		var key = ending == null ? relativePath : relativePath.substring(0, relativePath.length() - ending.length());
		var index = this.hasIndex ? Integer.parseInt(matcher.group("index")) : 0;
		return Optional.of(new FinishedName(key, index, ending != null));
	}

	public boolean isTemporary(String relativePath) {
		if (!relativePath.endsWith(".tmp")) {
			return false;
		}
		return match(relativePath.substring(0, relativePath.length() - ".tmp".length())).filter(FinishedName::compressed).isPresent();
	}

	private Pattern regexOf(Instant fixedDate) {
		var body = new StringBuilder("^(?!.*\\.tmp$)");
		for (var token : this.tokens) {
			body.append(token.regex(fixedDate));
		}
		body.append("(?<ending>").append(endingsRegex()).append(")?$");
		return Pattern.compile(body.toString());
	}

	private String endingsRegex() {
		if (this.compression != CompressionFormat.NONE) {
			return Pattern.quote(this.compression.ending());
		}
		var endings = new ArrayList<String>();
		for (var other : CompressionFormat.values()) {
			if (other != CompressionFormat.NONE) {
				endings.add(Pattern.quote(other.ending()));
			}
		}
		return String.join("|", endings);
	}

	private static DateToken primaryDateOf(List<PatternToken> tokens, String text) {
		DateToken primary = null;
		var dates = 0;
		var indexes = 0;
		for (var token : tokens) {
			if (token instanceof DateToken date) {
				dates++;
				if (!date.aux()) {
					if (primary != null) {
						throw new IllegalArgumentException("The file name pattern '" + text + "' has more than one primary %d, mark all but one of them as aux");
					}
					primary = date;
				}
			} else if (token instanceof PatternToken.Index) {
				indexes++;
			}
		}
		if (dates > 0 && primary == null) {
			throw new IllegalArgumentException("The file name pattern '" + text + "' has only aux dates, it needs one %d that is not aux");
		}
		if (indexes > 1) {
			throw new IllegalArgumentException("The file name pattern '" + text + "' has more than one %i");
		}
		return primary;
	}

	private static List<PatternToken> tokenize(String relative, String text, ZoneId zone, Locale locale) {
		var tokens = new ArrayList<PatternToken>();
		var literal = new StringBuilder();
		var position = 0;
		while (position < relative.length()) {
			var index = INDEX_TOKEN.matcher(relative).region(position, relative.length());
			if (relative.startsWith("%d", position)) {
				flush(literal, tokens);
				var braces = relative.startsWith("{", position + 2);
				var close = braces ? relative.indexOf('}', position) : -1;
				if (braces && close < 0) {
					throw new IllegalArgumentException("The file name pattern '" + text + "' has a %d{ without a closing }");
				}
				var body = braces ? relative.substring(position + 3, close) : null;
				tokens.add(DateToken.parse(body, zone, locale, text));
				position = braces ? close + 1 : position + 2;
			} else if (index.lookingAt()) {
				flush(literal, tokens);
				tokens.add(new PatternToken.Index(widthOf(index.group(1), text)));
				position = index.end();
			} else {
				literal.append(relative.charAt(position));
				position++;
			}
		}
		flush(literal, tokens);
		return List.copyOf(tokens);
	}

	private static void flush(StringBuilder literal, List<PatternToken> tokens) {
		if (!literal.isEmpty()) {
			tokens.add(new PatternToken.Literal(literal.toString()));
			literal.setLength(0);
		}
	}

	private static int widthOf(String digits, String text) {
		if (digits == null) {
			return 1;
		}
		if (digits.length() > 1 || digits.equals("0")) {
			throw new IllegalArgumentException("The file name pattern '" + text + "' pads %i to " + digits + " digits, the width must be 1 to " + MAX_INDEX_WIDTH);
		}
		return Integer.parseInt(digits);
	}

}
