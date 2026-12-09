package inkwell.testsupport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {

	private final String text;

	private int at;

	private Json(String text) {
		this.text = text;
	}

	@SuppressWarnings("unchecked")
	public static Map<String, Object> object(String text) {
		var json = new Json(text);
		var value = json.value();
		if (json.at != text.length()) {
			throw json.failure("text after the value");
		}
		if (!(value instanceof Map<?, ?>)) {
			throw json.failure("not an object");
		}
		return (Map<String, Object>) value;
	}

	private Object value() {
		var c = peek();
		if (c == '{') {
			return members();
		}
		if (c == '[') {
			return elements();
		}
		if (c == '"') {
			return string();
		}
		if (c == 't') {
			return literal("true", Boolean.TRUE);
		}
		if (c == 'f') {
			return literal("false", Boolean.FALSE);
		}
		if (c == 'n') {
			return literal("null", null);
		}
		return number();
	}

	private Map<String, Object> members() {
		var members = new LinkedHashMap<String, Object>();
		this.at++;
		if (peek() == '}') {
			this.at++;
			return members;
		}
		while (true) {
			if (peek() != '"') {
				throw failure("a key must be a string");
			}
			var key = string();
			expect(':');
			if (members.containsKey(key)) {
				throw failure("duplicate key " + key);
			}
			members.put(key, value());
			var next = next();
			if (next == '}') {
				return members;
			}
			if (next != ',') {
				throw failure("expected , or }");
			}
		}
	}

	private List<Object> elements() {
		var elements = new ArrayList<Object>();
		this.at++;
		if (peek() == ']') {
			this.at++;
			return elements;
		}
		while (true) {
			elements.add(value());
			var next = next();
			if (next == ']') {
				return elements;
			}
			if (next != ',') {
				throw failure("expected , or ]");
			}
		}
	}

	private String string() {
		var out = new StringBuilder();
		this.at++;
		while (true) {
			var c = next();
			if (c == '"') {
				return out.toString();
			}
			if (c < 0x20) {
				throw failure("raw control character " + (int) c);
			}
			if (c != '\\') {
				out.append(c);
				continue;
			}
			var escape = next();
			switch (escape) {
				case '"', '\\', '/' -> out.append(escape);
				case 'b' -> out.append('\b');
				case 'f' -> out.append('\f');
				case 'n' -> out.append('\n');
				case 'r' -> out.append('\r');
				case 't' -> out.append('\t');
				case 'u' -> {
					if (this.at + 4 > this.text.length()) {
						throw failure("short unicode escape");
					}
					out.append((char) Integer.parseInt(this.text.substring(this.at, this.at + 4), 16));
					this.at += 4;
				}
				default -> throw failure("unknown escape " + escape);
			}
		}
	}

	private Object number() {
		var start = this.at;
		while (this.at < this.text.length() && "+-0123456789.eE".indexOf(this.text.charAt(this.at)) >= 0) {
			this.at++;
		}
		var digits = this.text.substring(start, this.at);
		if (!digits.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
			throw failure("not a number: " + digits);
		}
		if (digits.matches("-?[0-9]+")) {
			return Long.parseLong(digits);
		}
		return Double.parseDouble(digits);
	}

	private Object literal(String word, Object value) {
		if (!this.text.startsWith(word, this.at)) {
			throw failure("expected " + word);
		}
		this.at += word.length();
		return value;
	}

	private void expect(char expected) {
		if (next() != expected) {
			throw failure("expected " + expected);
		}
	}

	private char peek() {
		if (this.at >= this.text.length()) {
			throw failure("unexpected end");
		}
		return this.text.charAt(this.at);
	}

	private char next() {
		var c = peek();
		this.at++;
		return c;
	}

	private IllegalArgumentException failure(String reason) {
		return new IllegalArgumentException(reason + " at " + this.at + " in <" + this.text + ">");
	}

}
