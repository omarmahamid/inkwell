package inkwell.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.logging.LogManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.logging.LogFile;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggerConfiguration;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class InkwellLoggingSystemTest {

	private final LoggingSystem system = LoggingSystem.get(getClass().getClassLoader());

	private final String name = TestLog.uniqueName("shop");

	@AfterEach
	void restoreTheRootLevel() {
		this.system.setLogLevel(null, LogLevel.INFO);
	}

	@Test
	void springBootPicksInkwellFromTheClasspath() {
		assertThat(this.system).isInstanceOf(InkwellLoggingSystem.class);
	}

	@Test
	void aLevelSetBySpringReachesALoggerThatAlreadyExists() {
		var logger = LoggerFactory.getLogger(this.name + ".Service");

		this.system.setLogLevel(this.name, LogLevel.DEBUG);
		logger.debug("debug from {}", this.name);

		assertThat(TestLog.awaitLinesWith("debug from " + this.name)).containsExactly("DEBUG " + this.name + ".Service debug from " + this.name);
	}

	@Test
	void theRootArrivesWithoutAName() {
		this.system.setLogLevel(null, LogLevel.WARN);

		assertThat(this.system.getLoggerConfiguration("root")).isEqualTo(new LoggerConfiguration("ROOT", LogLevel.WARN, LogLevel.WARN));
	}

	@Test
	void fatalIsWrittenAsError() {
		this.system.setLogLevel(this.name, LogLevel.FATAL);

		assertThat(this.system.getLoggerConfiguration(this.name)).isEqualTo(new LoggerConfiguration(this.name, LogLevel.ERROR, LogLevel.ERROR));
	}

	@Test
	void offSilencesTheNameAndEverythingBelowIt() {
		var logger = LoggerFactory.getLogger(this.name + ".Service");

		this.system.setLogLevel(this.name, LogLevel.OFF);
		logger.error("silenced {}", this.name);
		LoggerFactory.getLogger("marker").error("after {}", this.name);

		TestLog.awaitLinesWith("after " + this.name);
		assertThat(TestLog.linesWith("silenced " + this.name)).isEmpty();
		assertThat(this.system.getLoggerConfiguration(this.name + ".Service")).isEqualTo(new LoggerConfiguration(this.name + ".Service", null, LogLevel.OFF));
	}

	@Test
	void aResetNameFollowsItsParentAgain() {
		this.system.setLogLevel(this.name, LogLevel.DEBUG);
		this.system.setLogLevel(this.name + ".inner", LogLevel.ERROR);

		this.system.setLogLevel(this.name + ".inner", null);

		assertThat(this.system.getLoggerConfiguration(this.name + ".inner")).isEqualTo(new LoggerConfiguration(this.name + ".inner", null, LogLevel.DEBUG));
	}

	@Test
	void theConfigurationsStartWithTheRootAndListTheLoggersCreated() {
		LoggerFactory.getLogger(this.name + ".Listed");

		var configurations = this.system.getLoggerConfigurations();

		assertThat(configurations.getFirst()).isEqualTo(new LoggerConfiguration("ROOT", LogLevel.INFO, LogLevel.INFO));
		assertThat(configurations).contains(new LoggerConfiguration(this.name + ".Listed", null, LogLevel.INFO));
	}

	@Test
	void javaUtilLoggingReachesInkwellOnceSpringStartsTheSystem() {
		this.system.beforeInitialize();

		java.util.logging.Logger.getLogger(this.name + ".jul").warning("from java.util.logging " + this.name);

		assertThat(TestLog.awaitLinesWith("from java.util.logging " + this.name)).containsExactly("WARN " + this.name + ".jul from java.util.logging " + this.name);
	}

	@Test
	void javaUtilLoggingPassesTheLowestLevelInkwellWrites() {
		this.system.beforeInitialize();

		this.system.setLogLevel(this.name, LogLevel.TRACE);
		java.util.logging.Logger.getLogger(this.name + ".jul").finest("finest " + this.name);

		assertThat(LogManager.getLogManager().getLogger("").getLevel()).isEqualTo(java.util.logging.Level.ALL);
		assertThat(TestLog.awaitLinesWith("finest " + this.name)).containsExactly("TRACE " + this.name + ".jul finest " + this.name);
		this.system.setLogLevel(this.name, null);
	}

	@Test
	void springFileSettingsThatInkwellDoesNotUseAreReported() {
		var environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of("logging.file.name", "target/" + this.name + ".log")));

		this.system.initialize(null, "classpath:" + this.name + ".xml", LogFile.get(environment));

		assertThat(TestLog.awaitLinesWith("classpath:" + this.name + ".xml")).containsExactly(
				"WARN inkwell.spring.InkwellLoggingSystem logging.config is set to classpath:" + this.name + ".xml, but Inkwell reads its settings from inkwell.properties and does not use that file");
		assertThat(TestLog.awaitLinesWith("target/" + this.name + ".log")).containsExactly(
				"WARN inkwell.spring.InkwellLoggingSystem logging.file is set to target/" + this.name + ".log, but Inkwell writes where inkwell.properties says: set inkwell.sink=file:<path> there");
	}

	@Test
	void anotherSlf4jBackendStopsStartupWithTheFix() {
		assertThatThrownBy(() -> InkwellLoggingSystemFactory.loggingSystemFor(new OtherBackend()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("inkwell-spring-boot is on the classpath, but SLF4J uses " + OtherBackend.class.getName()
						+ ". Exclude spring-boot-starter-logging so that Inkwell is the only SLF4J backend");
	}

	private static final class OtherBackend implements ILoggerFactory {

		@Override
		public Logger getLogger(String name) {
			return null;
		}

	}

}
