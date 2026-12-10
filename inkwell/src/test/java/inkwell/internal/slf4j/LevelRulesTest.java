package inkwell.internal.slf4j;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

class LevelRulesTest {

	private final LevelRules rules = new LevelRules(Level.INFO, Map.of(
			"org.springframework", Level.WARN,
			"org.springframework.web", Level.DEBUG,
			"example", Level.TRACE));

	@Test
	void aLoggerTakesTheLevelOfItsLongestConfiguredPrefix() {
		assertThat(this.rules.levelFor("org.springframework.web.servlet.DispatcherServlet")).isEqualTo(Level.DEBUG);
		assertThat(this.rules.levelFor("org.springframework.boot.SpringApplication")).isEqualTo(Level.WARN);
		assertThat(this.rules.levelFor("example")).isEqualTo(Level.TRACE);
	}

	@Test
	void aLoggerWithNoConfiguredPrefixTakesTheRootLevel() {
		assertThat(this.rules.levelFor("com.zaxxer.hikari.HikariDataSource")).isEqualTo(Level.INFO);
	}

	@Test
	void aPrefixOnlyMatchesOnADotBoundary() {
		assertThat(this.rules.levelFor("examples.Other")).isEqualTo(Level.INFO);
	}

}
