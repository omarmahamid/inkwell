package inkwell.internal.format;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

public final class PatternLayout {

	private static final int LITERAL = 0;

	private static final int DATE = 1;

	private static final int THREAD = 2;

	private static final int LEVEL_PADDED = 3;

	private static final int LEVEL = 4;

	private static final int LOGGER = 5;

	private static final int MDC = 6;

	private static final int MESSAGE = 7;

	private static final int NEWLINE = 8;

	private static final int CLEAN_MESSAGE = 9;

	private static final int LEVEL_COLOR = 10;

	private static final int SIMPLE_NAME = -1;

	private static final byte[][] LEVEL_NAMES = {
			"TRACE".getBytes(StandardCharsets.US_ASCII),
			"DEBUG".getBytes(StandardCharsets.US_ASCII),
			"INFO ".getBytes(StandardCharsets.US_ASCII),
			"WARN ".getBytes(StandardCharsets.US_ASCII),
			"ERROR".getBytes(StandardCharsets.US_ASCII)
	};

	private static final int[] LEVEL_WIDTHS = { 5, 5, 4, 4, 5 };

	private final int[] ops;

	private final byte[][] literals;

	private final int[] targets;

	private final ConcurrentHashMap<byte[], byte[]>[] shortNames;

	private final DateCache dates = new DateCache();

	private final byte[] dateSeparators;

	private final int[] dateZones;

	private final int datesWidth;

	private final int messages;

	private final int[] callOps;

	@SuppressWarnings("unchecked")
	private PatternLayout(int[] ops, byte[][] literals, int[] targets) {
		this.ops = ops;
		this.literals = literals;
		this.targets = targets;
		this.shortNames = new ConcurrentHashMap[ops.length];
		var messages = 0;
		var dates = 0;
		for (var i = 0; i < ops.length; i++) {
			if (ops[i] == DATE) {
				dates++;
			}
			if (ops[i] == MESSAGE || ops[i] == CLEAN_MESSAGE) {
				messages++;
			}
			if (ops[i] == LOGGER && targets[i] != 0) {
				this.shortNames[i] = new ConcurrentHashMap<>();
			}
		}
		this.messages = messages;
		this.callOps = new int[dates + messages];
		this.dateSeparators = new byte[dates];
		this.dateZones = new int[dates];
		var next = 0;
		var date = 0;
		var datesWidth = 0;
		for (var i = 0; i < ops.length; i++) {
			if (ops[i] == DATE) {
				this.dateSeparators[date] = literals[i][0];
				this.dateZones[date] = literals[i][1];
				datesWidth += DateCache.width(literals[i][1]);
				date++;
			}
			if (ops[i] == DATE || ops[i] == MESSAGE || ops[i] == CLEAN_MESSAGE) {
				this.callOps[next++] = ops[i];
			}
		}
		this.datesWidth = datesWidth;
	}

	public static PatternLayout compile(String pattern, boolean colors) {
		var compilation = new Compilation(pattern, colors);
		compilation.add(0, pattern.length());
		return compilation.layout();
	}

	private static int opOf(String name, String word, String pattern) {
		return switch (name) {
			case "d" -> DATE;
			case "thread", "t" -> THREAD;
			case "-5level", "-5p" -> LEVEL_PADDED;
			case "level", "p" -> LEVEL;
			case "logger", "c" -> LOGGER;
			case "X" -> MDC;
			case "msg", "m", "message" -> MESSAGE;
			case "msgc" -> CLEAN_MESSAGE;
			case "n" -> NEWLINE;
			default -> throw new IllegalArgumentException("Unsupported conversion word %" + word + " in pattern " + pattern);
		};
	}

	private static int target(String option, String pattern) {
		if (!option.equals("0")) {
			throw new IllegalArgumentException("Unsupported logger name length " + option + " in pattern " + pattern);
		}
		return SIMPLE_NAME;
	}

	private static byte[] dateStyle(String format, String pattern) {
		return switch (format) {
			case null -> new byte[] { ',', DateCache.NO_ZONE };
			case "ISO8601" -> new byte[] { ',', DateCache.NO_ZONE };
			case "yyyy-MM-dd HH:mm:ss.SSSZ" -> new byte[] { '.', DateCache.ZONE_DIGITS };
			case "yyyy-MM-dd HH:mm:ss.SSSXXX" -> new byte[] { '.', DateCache.ZONE_WITH_COLON };
			default -> throw new IllegalArgumentException("Unsupported date format " + format + " in pattern " + pattern);
		};
	}

	static byte[] simpleName(byte[] name) {
		var lastDot = name.length - 1;
		while (lastDot >= 0 && name[lastDot] != '.') {
			lastDot--;
		}
		return Arrays.copyOfRange(name, lastDot + 1, name.length);
	}

	private static String conversionWord(String rest) {
		var end = 0;
		while (end < rest.length() && (Character.isLetterOrDigit(rest.charAt(end)) || rest.charAt(end) == '-')) {
			end++;
		}
		if (end < rest.length() && rest.charAt(end) == '{') {
			end = rest.indexOf('}', end) + 1;
		}
		return rest.substring(0, end);
	}

	public int lineBound(ThreadContext context, int level, byte[] logger, int messageBound) {
		var lines = lines(context, level, logger);
		return lines.ends()[this.callOps.length] + this.datesWidth + this.messages * messageBound;
	}

	private LineCache lines(ThreadContext context, int level, byte[] logger) {
		var lines = context.lines();
		if (!lines.holds(this, logger, level)) {
			renderFixedParts(lines, level, logger, context.threadNameBytes(), context.mdcBytes());
		}
		return lines;
	}

	public int format(byte[] out, int start, int level, byte[] logger, ThreadContext context, Object template, int argCount, Object a, Object b, Object[] more) {
		var lines = lines(context, level, logger);
		var bytes = lines.bytes();
		var ends = lines.ends();
		var dateAt = lines.dateAt();
		var at = start;
		var from = 0;
		var date = 0;
		for (var i = 0; i < this.callOps.length; i++) {
			System.arraycopy(bytes, from, out, at, ends[i] - from);
			at += ends[i] - from;
			from = ends[i];
			if (this.callOps[i] == DATE) {
				dateAt[date] = at;
				at += DateCache.width(this.dateZones[date++]);
			} else if (this.callOps[i] == MESSAGE) {
				at = message(out, at, template, argCount, a, b, more);
			} else {
				at = cleaned(out, at, message(out, at, template, argCount, a, b, more));
			}
		}
		var last = ends[this.callOps.length];
		System.arraycopy(bytes, from, out, at, last - from);
		return at + last - from;
	}

	private void renderFixedParts(LineCache lines, int level, byte[] logger, byte[] thread, byte[] mdc) {
		var capacity = 0;
		for (var i = 0; i < this.ops.length; i++) {
			capacity += switch (this.ops[i]) {
				case LITERAL -> this.literals[i].length;
				case THREAD -> thread.length;
				case LEVEL_PADDED, LEVEL -> 5;
				case LOGGER -> logger.length;
				case MDC -> mdc.length;
				case NEWLINE -> 1;
				case LEVEL_COLOR -> ColorWords.levelStart(this.targets[i], level).length;
				default -> 0;
			};
		}
		var bytes = lines.bytes(capacity);
		var ends = lines.ends(this.callOps.length + 1);
		lines.dateAt(this.dateSeparators.length);
		var at = 0;
		var part = 0;
		for (var i = 0; i < this.ops.length; i++) {
			switch (this.ops[i]) {
				case DATE, MESSAGE, CLEAN_MESSAGE -> ends[part++] = at;
				case LITERAL -> at = copy(this.literals[i], bytes, at, this.literals[i].length);
				case THREAD -> at = copy(thread, bytes, at, thread.length);
				case LEVEL_PADDED -> at = copy(LEVEL_NAMES[level], bytes, at, 5);
				case LEVEL -> at = copy(LEVEL_NAMES[level], bytes, at, LEVEL_WIDTHS[level]);
				case LOGGER -> {
					var name = loggerText(i, logger);
					at = copy(name, bytes, at, name.length);
				}
				case MDC -> at = copy(mdc, bytes, at, mdc.length);
				case NEWLINE -> bytes[at++] = '\n';
				case LEVEL_COLOR -> {
					var start = ColorWords.levelStart(this.targets[i], level);
					at = copy(start, bytes, at, start.length);
				}
				default -> throw new IllegalStateException("Unknown layout op " + this.ops[i]);
			}
		}
		ends[part] = at;
		lines.hold(this, logger, level);
	}

	static int cleaned(byte[] out, int from, int to) {
		var i = from;
		while (i < to && kept(out, i, to)) {
			i++;
		}
		var at = i;
		for (; i < to; i++) {
			if (kept(out, i, to)) {
				out[at++] = out[i];
			} else if (out[i] == (byte) 0xC2) {
				i++;
			}
		}
		return at;
	}

	private static boolean kept(byte[] out, int i, int to) {
		var b = out[i];
		if (b >= 0x20) {
			return b != 0x7F;
		}
		if (b == (byte) 0xC2) {
			return i + 1 >= to || (out[i + 1] & 0xFF) > 0x9F;
		}
		if (b < 0) {
			return true;
		}
		return b == '\t' || b == '\n' || (b == '\r' && i + 1 < to && out[i + 1] == '\n');
	}

	private byte[] loggerText(int op, byte[] logger) {
		var names = this.shortNames[op];
		return names == null ? logger : names.computeIfAbsent(logger, PatternLayout::simpleName);
	}

	private static int copy(byte[] from, byte[] to, int at, int length) {
		System.arraycopy(from, 0, to, at, length);
		return at + length;
	}

	public void stamp(byte[] out, LineCache lines, long epochNanos) {
		var millis = epochNanos / 1_000_000L;
		var dateAt = lines.dateAt();
		for (var i = 0; i < this.dateSeparators.length; i++) {
			this.dates.write(millis, out, dateAt[i], this.dateSeparators[i], this.dateZones[i]);
		}
	}

	@SuppressWarnings("deprecation")
	private static int message(byte[] out, int start, Object template, int argCount, Object a, Object b, Object[] more) {
		return switch (template) {
			case MessageTemplate compiled -> compiled.render(out, start, argCount, a, b, more);
			case String text -> {
				text.getBytes(0, text.length(), out, start);
				yield start + text.length();
			}
			default -> {
				var bytes = (byte[]) template;
				System.arraycopy(bytes, 0, out, start, bytes.length);
				yield start + bytes.length;
			}
		};
	}

	private static final class Compilation {

		private final String pattern;

		private final boolean colors;

		private final ArrayList<Integer> ops = new ArrayList<>();

		private final ArrayList<byte[]> literals = new ArrayList<>();

		private final ArrayList<Integer> targets = new ArrayList<>();

		private final StringBuilder literal = new StringBuilder();

		private final ArrayDeque<ColorWords.Color> open = new ArrayDeque<>();

		private Compilation(String pattern, boolean colors) {
			this.pattern = pattern;
			this.colors = colors;
		}

		private void add(int from, int to) {
			var i = from;
			while (i < to) {
				var c = this.pattern.charAt(i);
				if (c != '%') {
					this.literal.append(c);
					i++;
					continue;
				}
				var word = conversionWord(this.pattern.substring(i + 1, to));
				var afterWord = i + 1 + word.length();
				i = ColorWords.isColorWord(word) && afterWord < to && this.pattern.charAt(afterWord) == '('
						? addColor(word, afterWord, to)
						: addWord(word, afterWord);
			}
		}

		private int addWord(String word, int afterWord) {
			var brace = word.indexOf('{');
			var name = brace < 0 ? word : word.substring(0, brace);
			var option = brace < 0 ? null : word.substring(brace + 1, word.length() - 1);
			var op = opOf(name, word, this.pattern);
			addOp(op, op == DATE ? dateStyle(option, this.pattern) : null, op == LOGGER && option != null ? target(option, this.pattern) : 0);
			return afterWord;
		}

		private int addColor(String word, int openingParenthesis, int to) {
			var closingParenthesis = closingParenthesis(word, openingParenthesis, to);
			var afterColor = closingParenthesis + 1;
			String option = null;
			if (afterColor < to && this.pattern.charAt(afterColor) == '{') {
				var closingBrace = this.pattern.indexOf('}', afterColor);
				if (closingBrace < 0 || closingBrace >= to) {
					throw new IllegalArgumentException("The option of %" + word + " has no closing } in pattern " + this.pattern);
				}
				option = this.pattern.substring(afterColor + 1, closingBrace);
				afterColor = closingBrace + 1;
			}
			var color = ColorWords.colorOf(word, option, this.pattern);
			if (!this.colors) {
				add(openingParenthesis + 1, closingParenthesis);
				return afterColor;
			}
			start(color);
			this.open.addLast(color);
			add(openingParenthesis + 1, closingParenthesis);
			this.open.removeLast();
			this.literal.append(ColorWords.RESET);
			this.open.forEach(this::start);
			return afterColor;
		}

		private int closingParenthesis(String word, int openingParenthesis, int to) {
			var depth = 0;
			for (var i = openingParenthesis; i < to; i++) {
				var c = this.pattern.charAt(i);
				if (c == '(') {
					depth++;
				} else if (c == ')' && --depth == 0) {
					return i;
				}
			}
			throw new IllegalArgumentException("The color word %" + word + "( has no closing ) in pattern " + this.pattern);
		}

		private void start(ColorWords.Color color) {
			switch (color) {
				case ColorWords.Fixed fixed -> this.literal.append(fixed.start());
				case ColorWords.ByLevel byLevel -> addOp(LEVEL_COLOR, null, byLevel.palette());
			}
		}

		private void addOp(int op, byte[] text, int target) {
			addPendingLiteral();
			this.ops.add(op);
			this.literals.add(text);
			this.targets.add(target);
		}

		private void addPendingLiteral() {
			if (this.literal.isEmpty()) {
				return;
			}
			this.ops.add(LITERAL);
			this.literals.add(this.literal.toString().getBytes(StandardCharsets.UTF_8));
			this.targets.add(0);
			this.literal.setLength(0);
		}

		private PatternLayout layout() {
			addPendingLiteral();
			return new PatternLayout(this.ops.stream().mapToInt(Integer::intValue).toArray(), this.literals.toArray(new byte[0][]),
					this.targets.stream().mapToInt(Integer::intValue).toArray());
		}

	}

}
