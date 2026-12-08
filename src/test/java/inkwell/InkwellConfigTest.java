package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.RolledFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
	void rollingPropertiesProduceASinkThatRolls(@TempDir Path directory) throws IOException {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxBytes", " 10 ");
		properties.setProperty("inkwell.file.roll", "Daily");
		properties.setProperty("inkwell.file.maxFiles", "2");
		properties.setProperty("inkwell.file.maxTotalBytes", "1000");
		properties.setProperty("inkwell.file.maxAgeDays", "30");

		var sink = InkwellConfig.fromProperties(properties).sink();
		for (var line = 1; line <= 6; line++) {
			var bytes = ("line " + line + "\n").getBytes(StandardCharsets.UTF_8);
			sink.write(bytes, bytes.length);
		}
		sink.close();

		assertThat(RolledFiles.names(directory)).hasSize(3).contains("application.log");
		assertThat(RolledFiles.linesOverAllFiles(directory)).containsExactly("line 4", "line 5", "line 6");
	}

	@Test
	void everyRollNameIsAcceptedInAnyCase(@TempDir Path directory) throws IOException {
		for (var roll : new String[] {"hourly", "DAILY", "None"}) {
			var properties = new Properties();
			properties.setProperty("inkwell.sink", "file:" + directory.resolve(roll + ".log"));
			properties.setProperty("inkwell.file.roll", roll);

			InkwellConfig.fromProperties(properties).sink().close();
		}

		assertThat(RolledFiles.names(directory)).containsExactly("DAILY.log", "None.log", "hourly.log");
	}

	@Test
	void anUnknownRollNameIsRejectedWithTheAllowedNames(@TempDir Path directory) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));
		properties.setProperty("inkwell.file.roll", "weekly");

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The roll must be one of hourly, daily, none, got weekly");
	}

	@Test
	void aRetentionPropertyWithNothingThatRollsIsRejected(@TempDir Path directory) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxFiles", "5");

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("needs maxBytes or a roll period");
	}

	@Test
	void anInvalidRollingValueIsRejectedWithTheValue(@TempDir Path directory) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxBytes", "-1");

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("got -1");
	}

	@Test
	void theRingFilePropertyAloneKeepsThePlainFileSink(@TempDir Path directory) throws IOException {
		var properties = new Properties();
		properties.setProperty("inkwell.ring", "mapped");
		properties.setProperty("inkwell.file", directory.resolve("ring.bin").toString());
		properties.setProperty("inkwell.sink", "file:" + directory.resolve("application.log"));

		var config = InkwellConfig.fromProperties(properties);
		var bytes = "a line\n".getBytes(StandardCharsets.UTF_8);
		for (var line = 0; line < 1000; line++) {
			config.sink().write(bytes, bytes.length);
		}
		config.sink().close();

		assertThat(config.ringFile()).isEqualTo(directory.resolve("ring.bin"));
		assertThat(RolledFiles.names(directory)).containsExactly("application.log");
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
