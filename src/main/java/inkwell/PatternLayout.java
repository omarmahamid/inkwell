package inkwell;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

final class PatternLayout {

	private static final int LITERAL = 0;

	private static final int DATE = 1;

	private static final int THREAD = 2;

	private static final int LEVEL_PADDED = 3;

	private static final int LEVEL = 4;

	private static final int LOGGER = 5;

	private static final int MDC = 6;

	private static final int MESSAGE = 7;

	private static final int NEWLINE = 8;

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

	private final DateCache dates = new DateCache();

	private final int lastDate;

	private final int messages;

	private final int[] callOps;

	private PatternLayout(int[] ops, byte[][] literals) {
		this.ops = ops;
		this.literals = literals;
		var lastDate = -1;
		var messages = 0;
		var dates = 0;
		for (var i = 0; i < ops.length; i++) {
			if (ops[i] == DATE) {
				lastDate = i;
				dates++;
			}
			if (ops[i] == MESSAGE) {
				messages++;
			}
		}
		this.lastDate = lastDate;
		this.messages = messages;
		this.callOps = new int[dates + messages];
		var next = 0;
		for (var op : ops) {
			if (op == DATE || op == MESSAGE) {
				this.callOps[next++] = op;
			}
		}
	}

	static PatternLayout compile(String pattern) {
		var ops = new ArrayList<Integer>();
		var literals = new ArrayList<byte[]>();
		var literal = new StringBuilder();
		var i = 0;
		while (i < pattern.length()) {
			var c = pattern.charAt(i);
			if (c != '%') {
				literal.append(c);
				i++;
				continue;
			}
			if (!literal.isEmpty()) {
				ops.add(LITERAL);
				literals.add(literal.toString().getBytes(StandardCharsets.UTF_8));
				literal.setLength(0);
			}
			var rest = pattern.substring(i + 1);
			var word = conversionWord(rest);
			ops.add(switch (word) {
				case "d{ISO8601}", "d" -> DATE;
				case "thread", "t" -> THREAD;
				case "-5level", "-5p" -> LEVEL_PADDED;
				case "level", "p" -> LEVEL;
				case "logger", "c" -> LOGGER;
				case "X" -> MDC;
				case "msg", "m", "message" -> MESSAGE;
				case "n" -> NEWLINE;
				default -> throw new IllegalArgumentException("Unsupported conversion word %" + word + " in pattern " + pattern);
			});
			literals.add(null);
			i += 1 + word.length();
		}
		if (!literal.isEmpty()) {
			ops.add(LITERAL);
			literals.add(literal.toString().getBytes(StandardCharsets.UTF_8));
		}
		return new PatternLayout(ops.stream().mapToInt(Integer::intValue).toArray(), literals.toArray(new byte[0][]));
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

	int lineBound(ThreadContext context, int level, byte[] logger, int messageBound) {
		var lines = lines(context, level, logger);
		return lines.ends()[this.callOps.length] + (this.callOps.length - this.messages) * DateCache.WIDTH + this.messages * messageBound;
	}

	private LineCache lines(ThreadContext context, int level, byte[] logger) {
		var lines = context.lines();
		if (!lines.holds(this, logger, level)) {
			renderFixedParts(lines, level, logger, context.threadNameBytes(), context.mdcBytes());
		}
		return lines;
	}

	int format(byte[] out, int start, int level, byte[] logger, ThreadContext context, Object template, int argCount, Object a, Object b, Object[] more) {
		var lines = lines(context, level, logger);
		var bytes = lines.bytes();
		var ends = lines.ends();
		var at = start;
		var from = 0;
		for (var i = 0; i < this.callOps.length; i++) {
			System.arraycopy(bytes, from, out, at, ends[i] - from);
			at += ends[i] - from;
			from = ends[i];
			at = this.callOps[i] == DATE ? at + DateCache.WIDTH : message(out, at, template, argCount, a, b, more);
		}
		var last = ends[this.callOps.length];
		System.arraycopy(bytes, from, out, at, last - from);
		return at + last - from;
	}

	private void renderFixedParts(LineCache lines, int level, byte[] logger, byte[] thread, byte[] mdc) {
		var capacity = 0;
		for (var i = 0; i < this.ops.length; i++) {
			if (this.ops[i] != DATE && this.ops[i] != MESSAGE) {
				capacity += width(i, level, logger, thread, mdc);
			}
		}
		var bytes = lines.bytes(capacity);
		var ends = lines.ends(this.callOps.length + 1);
		var at = 0;
		var part = 0;
		for (var i = 0; i < this.ops.length; i++) {
			switch (this.ops[i]) {
				case DATE, MESSAGE -> ends[part++] = at;
				case LITERAL -> at = copy(this.literals[i], bytes, at, this.literals[i].length);
				case THREAD -> at = copy(thread, bytes, at, thread.length);
				case LEVEL_PADDED -> at = copy(LEVEL_NAMES[level], bytes, at, 5);
				case LEVEL -> at = copy(LEVEL_NAMES[level], bytes, at, LEVEL_WIDTHS[level]);
				case LOGGER -> at = copy(logger, bytes, at, logger.length);
				case MDC -> at = copy(mdc, bytes, at, mdc.length);
				case NEWLINE -> bytes[at++] = '\n';
				default -> throw new IllegalStateException("Unknown layout op " + this.ops[i]);
			}
		}
		ends[part] = at;
		lines.hold(this, logger, level);
	}

	private static int copy(byte[] from, byte[] to, int at, int length) {
		System.arraycopy(from, 0, to, at, length);
		return at + length;
	}

	void stamp(byte[] out, int start, int end, long epochNanos, int level, byte[] logger, byte[] thread, byte[] mdc) {
		var at = start;
		for (var i = 0; i <= this.lastDate; i++) {
			at = switch (this.ops[i]) {
				case DATE -> this.dates.write(epochNanos / 1_000_000L, out, at);
				case MESSAGE -> at + (end - start - widthWithoutMessages(level, logger, thread, mdc)) / this.messages;
				default -> at + width(i, level, logger, thread, mdc);
			};
		}
	}

	private int widthWithoutMessages(int level, byte[] logger, byte[] thread, byte[] mdc) {
		var width = 0;
		for (var i = 0; i < this.ops.length; i++) {
			if (this.ops[i] != MESSAGE) {
				width += width(i, level, logger, thread, mdc);
			}
		}
		return width;
	}

	private int width(int op, int level, byte[] logger, byte[] thread, byte[] mdc) {
		return switch (this.ops[op]) {
			case LITERAL -> this.literals[op].length;
			case DATE -> DateCache.WIDTH;
			case THREAD -> thread.length;
			case LEVEL_PADDED -> 5;
			case LEVEL -> LEVEL_WIDTHS[level];
			case LOGGER -> logger.length;
			case MDC -> mdc.length;
			case NEWLINE -> 1;
			default -> throw new IllegalStateException("No fixed width for layout op " + this.ops[op]);
		};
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

}
