package inkwell.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.context.annotation.Configuration;

class SpringApplicationTest {

	@Test
	void anApplicationLogsThroughInkwellAtTheLevelsOfItsLoggingProperties() {
		var name = TestLog.uniqueName("app");
		var application = new SpringApplication(EmptyApplication.class);
		application.setWebApplicationType(WebApplicationType.NONE);
		application.setDefaultProperties(Map.of("logging.level." + name, "DEBUG", "logging.level." + name + ".quiet", "ERROR"));

		try (var context = application.run()) {
			LoggerFactory.getLogger(name + ".Service").debug("debug from {}", name);
			LoggerFactory.getLogger(name + ".quiet.Service").warn("warn from {}", name);
			LoggerFactory.getLogger(name + ".Service").info("done {}", name);
			assertThat(context.getBean(LoggingSystem.class)).isInstanceOf(InkwellLoggingSystem.class);
		}

		assertThat(TestLog.awaitLinesWith("done " + name)).hasSize(1);
		assertThat(TestLog.linesWith(name)).containsExactly(
				"DEBUG " + name + ".Service debug from " + name,
				"INFO " + name + ".Service done " + name);
	}

	@Configuration(proxyBeanMethods = false)
	static class EmptyApplication {
	}

}
