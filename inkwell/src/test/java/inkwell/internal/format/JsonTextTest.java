package inkwell.internal.format;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class JsonTextTest {

	private static final int LONGEST = 40;

	@Test
	void theEightByteCheckAgreesWithTheByteByByteCheckForEveryByteAtEveryPosition() {
		for (var length = 0; length <= LONGEST; length++) {
			for (var offset = 0; offset < 3; offset++) {
				var bytes = new byte[offset + length + 9];
				Arrays.fill(bytes, (byte) '"');
				Arrays.fill(bytes, offset, offset + length, (byte) 'a');
				assertThat(JsonText.plainAscii(bytes, offset, offset + length)).as("clean ascii of length %s at %s", length, offset).isTrue();
				assertThat(JsonText.plainUtf8(bytes, offset, offset + length)).as("clean utf8 of length %s at %s", length, offset).isTrue();
				for (var at = offset; at < offset + length; at++) {
					for (var value = 0; value < 256; value++) {
						bytes[at] = (byte) value;
						var control = value < 0x20 || value == '"' || value == '\\';
						assertThat(JsonText.plainAscii(bytes, offset, offset + length)).as("ascii check of byte %s at %s of %s", value, at, length).isEqualTo(!control && value < 0x80);
						assertThat(JsonText.plainUtf8(bytes, offset, offset + length)).as("utf8 check of byte %s at %s of %s", value, at, length).isEqualTo(!control);
					}
					bytes[at] = 'a';
				}
			}
		}
	}

	@Test
	void expandingInPlaceGivesTheSameBytesAsEscapingIntoANewArray() {
		var raw = "a\"b\\c\nd\te\u0001f\u001fg é 中 😀 end".getBytes(StandardCharsets.UTF_8);
		var expected = JsonText.escaped(raw);
		var bytes = Arrays.copyOf(raw, expected.length + 4);

		JsonText.expand(bytes, 0, raw.length, JsonText.escapedLength(raw, 0, raw.length));

		assertThat(Arrays.copyOf(bytes, expected.length)).isEqualTo(expected);
		assertThat(new String(expected, StandardCharsets.UTF_8)).isEqualTo("a\\\"b\\\\c\\nd\\te\\u0001f\\u001fg é 中 😀 end");
	}

	@Test
	void aStringIsEscapedIntoExactlyTheLengthThatWasComputed() {
		for (var text : new String[] {"", "plain", "quote\"", "back\\slash", "tab\tline\nfeed\rreturn\bbell\fform", "\u0000\u001f\u007f", "é", "中文", "😀", "\uD800", "x\uDC00y", "\uD800𐀀"}) {
			var out = new byte[JsonText.escapedLength(text) + 1];
			out[out.length - 1] = 42;

			var end = JsonText.escape(text, out, 0);

			assertThat(end).as("length of <%s>", text).isEqualTo(out.length - 1);
			assertThat(out[out.length - 1]).isEqualTo((byte) 42);
		}
	}

}
