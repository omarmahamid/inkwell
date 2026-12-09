package inkwell.internal.format;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Test;

class DigitsTest {

	@Test
	void everyKindOfNumberIsWrittenAsLongToStringWritesIt() {
		var out = new byte[32];
		var random = new Random(7L);
		for (var i = 0; i < 2_000_000; i++) {
			var value = switch (i % 5) {
				case 0 -> (long) i - 1000;
				case 1 -> random.nextLong();
				case 2 -> random.nextLong() >> random.nextInt(64);
				case 3 -> (long) Math.pow(10, random.nextInt(19)) + random.nextInt(3) - 1;
				default -> -((long) Math.pow(10, random.nextInt(19)) + random.nextInt(3) - 1);
			};
			var end = Digits.writeLong(value, out, 3);
			assertThat(new String(out, 3, end - 3, StandardCharsets.US_ASCII)).isEqualTo(Long.toString(value));
		}
		for (var value : new long[] {0, 9, 10, 99, 100, 99_999_999L, 100_000_000L, 9_999_999_999_999_999L, 10_000_000_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE + 1, -1}) {
			var end = Digits.writeLong(value, out, 0);
			assertThat(new String(out, 0, end, StandardCharsets.US_ASCII)).isEqualTo(Long.toString(value));
		}
	}

	@Test
	void threeDigitsAreAlwaysThreeCharacters() {
		var out = new byte[3];
		for (var value = 0; value < 1000; value++) {
			Digits.threeDigits(value, out, 0);
			assertThat(new String(out, StandardCharsets.US_ASCII)).isEqualTo(String.format("%03d", value));
		}
	}

}
