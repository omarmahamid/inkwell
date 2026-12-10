package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.engine.Engine;
import inkwell.internal.engine.InkwellMdcAdapter;
import inkwell.internal.slf4j.LevelRules;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.event.Level;

class ColorWordsTest {

	private static final String RESET = "\u001b[0;39m";

	private final ByteArrayOutputStream output = new ByteArrayOutputStream();

	@Test
	void eachFixedColorWritesTheBytesLogbackWrites() {
		var factory = factory("%black(a)%red(b)%green(c)%yellow(d)%blue(e)%magenta(f)%cyan(g)%white(h)%gray(i)"
				+ "%boldRed(j)%boldGreen(k)%boldYellow(l)%boldBlue(m)%boldMagenta(n)%boldCyan(o)%boldWhite(p)%faint(q)%n", ColorMode.ALWAYS);

		factory.getLogger("shop").info("ignored");

		assertThat(written(factory)).isEqualTo(colored("30", "a") + colored("31", "b") + colored("32", "c") + colored("33", "d")
				+ colored("34", "e") + colored("35", "f") + colored("36", "g") + colored("37", "h") + colored("1;30", "i")
				+ colored("1;31", "j") + colored("1;32", "k") + colored("1;33", "l") + colored("1;34", "m") + colored("1;35", "n")
				+ colored("1;36", "o") + colored("1;37", "p") + colored("2", "q") + "\n");
	}

	@Test
	void highlightColorsEachLevelTheWayLogbackDoes() {
		var factory = factory("%highlight(%-5level)|%msg%n", ColorMode.ALWAYS);

		logAtEveryLevel(factory.getLogger("shop"));

		assertThat(written(factory)).isEqualTo(
				colored("1;31", "ERROR") + "|e\n"
						+ colored("31", "WARN ") + "|w\n"
						+ colored("34", "INFO ") + "|i\n"
						+ colored("39", "DEBUG") + "|d\n"
						+ colored("39", "TRACE") + "|t\n");
	}

	@Test
	void clrWithoutAColorNameColorsEachLevelTheWaySpringBootDoes() {
		var factory = factory("%clr(%-5level)|%clr(%msg){}%n", ColorMode.ALWAYS);

		logAtEveryLevel(factory.getLogger("shop"));

		assertThat(written(factory)).isEqualTo(
				colored("31", "ERROR") + "|" + colored("31", "e") + "\n"
						+ colored("33", "WARN ") + "|" + colored("33", "w") + "\n"
						+ colored("32", "INFO ") + "|" + colored("32", "i") + "\n"
						+ colored("32", "DEBUG") + "|" + colored("32", "d") + "\n"
						+ colored("32", "TRACE") + "|" + colored("32", "t") + "\n");
	}

	@Test
	void clrTakesSpringBootsColorNamesInAnyCase() {
		var factory = factory("%clr(a){faint}%clr(b){bright_red}%clr(c){BOLD}%clr(d){default}%clr(e){reverse}%n", ColorMode.ALWAYS);

		factory.getLogger("shop").info("ignored");

		assertThat(written(factory)).isEqualTo(colored("2", "a") + colored("91", "b") + colored("1", "c") + colored("39", "d")
				+ colored("7", "e") + "\n");
	}

	@Test
	void theTextAfterAnInnerColorGoesBackToTheOuterColor() {
		var factory = factory("%red(a %blue(b) c)|%highlight(x %cyan(%logger) y)%n", ColorMode.ALWAYS);

		factory.getLogger("shop").warn("ignored");

		assertThat(written(factory)).isEqualTo(
				"\u001b[31ma \u001b[34mb" + RESET + "\u001b[31m c" + RESET
						+ "|\u001b[31mx \u001b[36mshop" + RESET + "\u001b[31m y" + RESET + "\n");
	}

	@Test
	void aLevelColorAroundALoggerNameLongerThanTheFirstBufferIsWrittenWhole() {
		var name = "shop." + "a".repeat(300);
		var factory = factory("%highlight(%logger)%n", ColorMode.ALWAYS);

		factory.getLogger(name).error("ignored");

		assertThat(written(factory)).isEqualTo(colored("1;31", name) + "\n");
	}

	@Test
	void withColorsOffTheColorWordsWriteExactlyWhatThePatternWithoutThemWrites() {
		var colored = factory("%highlight(%-5level) %faint([%thread]) %cyan(%logger) %clr(:){faint} %clr(%msg)%n", ColorMode.NEVER);
		logAtEveryLevel(colored.getLogger("shop.orders.OrderService"));
		var coloredLines = written(colored);
		this.output.reset();
		var plain = factory("%-5level [%thread] %logger : %msg%n", ColorMode.NEVER);
		logAtEveryLevel(plain.getLogger("shop.orders.OrderService"));

		assertThat(coloredLines).isEqualTo(written(plain)).doesNotContain("\u001b");
	}

	@Test
	void theDefaultPatternWritesNoEscapeCodesToAStreamThatIsNotStandardOutput() {
		var engine = new Engine(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.stripes(1)
				.stripeBytes(65536)
				.sink(Sinks.stream(this.output))
				.build().engineSettings(), new InkwellMdcAdapter());
		engine.start();
		var factory = new InkwellLoggerFactory(engine, new LevelRules(Level.INFO, Map.of()));

		factory.getLogger("shop.orders.OrderService").warn("placed");

		assertThat(written(factory))
				.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2},\\d{3} \\[[^\\]]+\\] WARN  shop\\.orders\\.OrderService  - placed\n");
	}

	@Test
	void aParenthesisAfterAWordThatIsNotAColorStaysText() {
		var factory = factory("%logger(%msg)%n", ColorMode.ALWAYS);

		factory.getLogger("shop").info("placed");

		assertThat(written(factory)).isEqualTo("shop(placed)\n");
	}

	@Test
	void autoColorsOnlyStandardOutputOnATerminalWithoutNoColor() {
		assertThat(ColorMode.autoColors(true, true, null)).isTrue();
		assertThat(ColorMode.autoColors(true, true, "")).isTrue();
		assertThat(ColorMode.autoColors(true, true, "1")).isFalse();
		assertThat(ColorMode.autoColors(true, false, null)).isFalse();
		assertThat(ColorMode.autoColors(false, true, null)).isFalse();
	}

	@Test
	void autoLeavesEveryOtherSinkPlainAndAlwaysAndNeverIgnoreTheSink() {
		var stream = Sinks.stream(this.output);

		assertThat(ColorMode.AUTO.colorsFor(stream)).isFalse();
		assertThat(ColorMode.AUTO.colorsFor(Sinks.all(Sinks.stdout(), stream))).isFalse();
		assertThat(ColorMode.ALWAYS.colorsFor(stream)).isTrue();
		assertThat(ColorMode.NEVER.colorsFor(Sinks.stdout())).isFalse();
	}

	@Test
	void theColorPropertyIsReadAndAnyOtherValueIsRejected(@TempDir Path directory) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));
		properties.setProperty("inkwell.color", " Always ");

		assertThat(InkwellConfig.fromProperties(properties).engineSettings().colors()).isTrue();

		properties.setProperty("inkwell.color", "sometimes");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The color mode must be auto, always or never, got sometimes");
	}

	@Test
	void aColorWordWithoutItsClosingParenthesisIsRejected() {
		assertThatThrownBy(() -> factory("%red([%thread] %msg%n", ColorMode.NEVER))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The color word %red( has no closing ) in pattern %red([%thread] %msg%n");
	}

	@Test
	void aColorNameThatSpringBootDoesNotHaveIsRejectedWithTheNamesItHas() {
		assertThatThrownBy(() -> factory("%clr(%msg){purple}%n", ColorMode.NEVER))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageStartingWith("Unsupported color purple in %clr, use one of [black, blue, bold, bright_black,")
				.hasMessageEndingWith(", in pattern %clr(%msg){purple}%n");
	}

	@Test
	void anOptionOnALogbackColorWordIsRejected() {
		assertThatThrownBy(() -> factory("%red(%msg){faint}%n", ColorMode.NEVER))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The color word %red takes no option, got {faint} in pattern %red(%msg){faint}%n");
	}

	@Test
	void anUnknownColorWordIsRejectedLikeAnyUnknownWord() {
		assertThatThrownBy(() -> factory("%purple(%msg)%n", ColorMode.NEVER))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("Unsupported conversion word %purple in pattern %purple(%msg)%n");
	}

	private static void logAtEveryLevel(Logger logger) {
		logger.error("e");
		logger.warn("w");
		logger.info("i");
		logger.debug("d");
		logger.trace("t");
	}

	private static String colored(String code, String text) {
		return "\u001b[" + code + "m" + text + RESET;
	}

	private InkwellLoggerFactory factory(String pattern, ColorMode color) {
		var engine = new Engine(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.stripes(1)
				.stripeBytes(65536)
				.pattern(pattern)
				.color(color)
				.sink(Sinks.stream(this.output))
				.build().engineSettings(), new InkwellMdcAdapter());
		engine.start();
		return new InkwellLoggerFactory(engine, new LevelRules(Level.TRACE, Map.of()));
	}

	private String written(InkwellLoggerFactory factory) {
		factory.stop();
		return this.output.toString(StandardCharsets.UTF_8);
	}

}
