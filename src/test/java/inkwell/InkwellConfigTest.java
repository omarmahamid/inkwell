package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

class InkwellConfigTest {

	@Test
	void propertiesSetTheLevelsThePatternAndTheRing() {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "discard");
		properties.setProperty("inkwell.stripes", "4");
		properties.setProperty("inkwell.stripeBytes", "8192");
		properties.setProperty("inkwell.windowNanos", "1000");
		properties.setProperty("inkwell.pattern", "%level %msg%n");
		properties.setProperty("inkwell.level", "warn");
		properties.setProperty("inkwell.level.example.orders", "DEBUG");
		properties.setProperty("inkwell.shutdownHook", "true");

		var config = InkwellConfig.fromProperties(properties);

		assertThat(config.ring()).isEqualTo(RingKind.HEAP);
		assertThat(config.stripes()).isEqualTo(4);
		assertThat(config.stripeBytes()).isEqualTo(8192);
		assertThat(config.orderingWindowNanos()).isEqualTo(1000L);
		assertThat(config.pattern()).isEqualTo("%level %msg%n");
		assertThat(config.level()).isEqualTo(Level.WARN);
		assertThat(config.loggerLevels()).containsExactly(java.util.Map.entry("example.orders", Level.DEBUG));
		assertThat(config.shutdownHook()).isTrue();
	}

	@Test
	void offSilencesAndAllMeansTrace() {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "discard");
		properties.setProperty("inkwell.level", "OFF");
		properties.setProperty("inkwell.level.example.orders", "all");
		properties.setProperty("inkwell.level.example.noisy", "off");

		var config = InkwellConfig.fromProperties(properties);

		assertThat(config.level()).isNull();
		assertThat(config.loggerLevels()).containsEntry("example.orders", Level.TRACE).containsEntry("example.noisy", null);
	}

	@Test
	void anUnknownLevelNameIsRejectedWithTheAllowedNames() {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "discard");
		properties.setProperty("inkwell.level", "verbose");

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The level must be one of ALL, TRACE, DEBUG, INFO, WARN, ERROR, OFF, got verbose");
	}

}
