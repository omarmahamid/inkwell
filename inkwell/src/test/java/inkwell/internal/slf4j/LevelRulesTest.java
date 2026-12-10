package inkwell.internal.slf4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

	@Test
	void aLevelAddedOnANameKeepsTheLevelsBelowIt() {
		var changed = this.rules.with("org.springframework", Level.ERROR);

		assertThat(changed.levelFor("org.springframework.boot.SpringApplication")).isEqualTo(Level.ERROR);
		assertThat(changed.levelFor("org.springframework.web.servlet.DispatcherServlet")).isEqualTo(Level.DEBUG);
	}

	@Test
	void aRemovedNameFollowsItsParentAgain() {
		var changed = this.rules.without("org.springframework.web");

		assertThat(changed.levelFor("org.springframework.web.servlet.DispatcherServlet")).isEqualTo(Level.WARN);
	}

	@Test
	void aChangeLeavesTheOriginalRulesAsTheyWere() {
		this.rules.with(LevelRules.ROOT, Level.ERROR);

		assertThat(this.rules.levelFor("com.zaxxer.hikari.HikariDataSource")).isEqualTo(Level.INFO);
	}

	@Test
	void theRootLevelCanNotBeRemoved() {
		assertThatThrownBy(() -> this.rules.without(LevelRules.ROOT))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The root level can not be removed, set it to a level or to off");
	}

}
