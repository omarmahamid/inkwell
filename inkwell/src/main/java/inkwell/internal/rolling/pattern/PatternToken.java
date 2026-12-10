package inkwell.internal.rolling.pattern;

import java.time.Instant;
import java.util.regex.Pattern;

sealed interface PatternToken permits PatternToken.Literal, PatternToken.Index, DateToken {

	String render(Instant when, int index);

	String regex(Instant fixedDate);

	int folders();

	record Literal(String text) implements PatternToken {

		@Override
		public String render(Instant when, int index) {
			return this.text;
		}

		@Override
		public String regex(Instant fixedDate) {
			return Pattern.quote(this.text);
		}

		@Override
		public int folders() {
			return (int) this.text.chars().filter(character -> character == '/').count();
		}

	}

	record Index(int width) implements PatternToken {

		@Override
		public String render(Instant when, int index) {
			return this.width > 1 ? String.format("%0" + this.width + "d", index) : Integer.toString(index);
		}

		@Override
		public String regex(Instant fixedDate) {
			return "(?<index>\\d{1,9})";
		}

		@Override
		public int folders() {
			return 0;
		}

	}

}
