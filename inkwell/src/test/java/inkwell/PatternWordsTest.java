package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.engine.Engine;
import inkwell.internal.engine.InkwellMdcAdapter;
import inkwell.internal.format.PatternLayout;
import inkwell.internal.slf4j.LevelRules;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

class PatternWordsTest {

	private final ByteArrayOutputStream output = new ByteArrayOutputStream();

	@Test
	void theDateCanCarryTheZoneOffsetWithOrWithoutAColon() {
		var factory = factory("%d{yyyy-MM-dd HH:mm:ss.SSSXXX} | %d{yyyy-MM-dd HH:mm:ss.SSSZ} | %msg%n", new LevelRules(Level.INFO, Map.of()));

		factory.getLogger("shop").info("dated");

		var offset = OffsetDateTime.now().getOffset();
		var colon = offset.getTotalSeconds() == 0 ? "+00:00" : offset.getId();
		assertThat(written(factory))
				.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}[+-]\\d{2}:\\d{2} \\| \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}[+-]\\d{4} \\| dated\n")
				.contains(colon + " | ")
				.contains(colon.replace(":", "") + " | dated");
	}

	@Test
	void theLoggerNameCanBeCutToItsLastPart() {
		var factory = factory("%logger{0} | %msg%n", new LevelRules(Level.INFO, Map.of()));

		factory.getLogger("shop.orders.OrderService").info("a");
		factory.getLogger("NoPackage").info("b");

		assertThat(written(factory)).isEqualTo("OrderService | a\nNoPackage | b\n");
	}

	@Test
	void anyOtherLoggerNameLengthIsRejected() {
		assertThatThrownBy(() -> PatternLayout.compile("%logger{36} %msg%n", false))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("Unsupported logger name length 36 in pattern %logger{36} %msg%n");
	}

	@Test
	void theCleanMessageDropsControlCharactersButKeepsTabsAndLineBreaks() {
		var factory = factory("%msgc%n", new LevelRules(Level.INFO, Map.of()));
		var logger = factory.getLogger("shop");

		logger.info("bell\u0007 escape\u001b[31m delete\u007f c1\u0085 tab\there");
		logger.info("lone\rcarriage and {}", "argument\u0000 with nul");
		logger.info("kept unicode é©中 and windows\r\nbreak");
		logger.info("untouched");

		assertThat(written(factory)).isEqualTo(
				"bell escape[31m delete c1 tab\there\n"
						+ "lonecarriage and argument with nul\n"
						+ "kept unicode é©中 and windows\r\nbreak\n"
						+ "untouched\n");
	}

	@Test
	void aLoggerTurnedOffWritesNothing() {
		var levels = new HashMap<String, Level>();
		levels.put("shop.noisy", null);
		var factory = factory("%level %logger - %msg%n", new LevelRules(Level.INFO, levels));

		factory.getLogger("shop.noisy.Chatter").error("silenced");
		factory.getLogger("shop.orders.OrderService").info("written");

		assertThat(written(factory)).isEqualTo("INFO shop.orders.OrderService - written\n");
	}

	@Test
	void withTheRootOffOnlyLoggersWithTheirOwnLevelWrite() {
		var factory = factory("%level %logger - %msg%n", new LevelRules(null, Map.of("shop.orders", Level.WARN)));

		factory.getLogger("other").error("silenced");
		factory.getLogger("shop.orders.OrderService").warn("written");

		assertThat(written(factory)).isEqualTo("WARN shop.orders.OrderService - written\n");
	}

	private InkwellLoggerFactory factory(String pattern, LevelRules levels) {
		var engine = new Engine(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.stripes(1)
				.stripeBytes(65536)
				.pattern(pattern)
				.sink(Sinks.stream(this.output))
				.build().engineSettings(), new InkwellMdcAdapter());
		engine.start();
		return new InkwellLoggerFactory(engine, levels);
	}

	private String written(InkwellLoggerFactory factory) {
		factory.stop();
		return this.output.toString(StandardCharsets.UTF_8);
	}

}
