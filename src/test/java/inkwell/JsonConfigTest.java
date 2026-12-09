package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Properties;
import org.junit.jupiter.api.Test;

class JsonConfigTest {

	@Test
	void textIsTheDefaultAndHasNoJsonSettings() {
		assertThat(InkwellConfig.fromProperties(properties()).engineSettings().json()).isNull();
	}

	@Test
	void thePropertiesSetTheTimeTheNamesTheLeftOutFieldsTheLevelCaseAndTheConstantFields() {
		var json = InkwellConfig.fromProperties(properties(
				"inkwell.format", "json",
				"inkwell.json.time", "epochMillis",
				"inkwell.json.level", "lower",
				"inkwell.json.omit", "thread, logger",
				"inkwell.json.name.time", "@timestamp",
				"inkwell.json.name.message", "msg",
				"inkwell.json.field.service", "orders",
				"inkwell.json.field.env", "prod")).engineSettings().json();

		assertThat(json.epochMillis()).isTrue();
		assertThat(json.lowerCaseLevels()).isTrue();
		assertThat(json.omitted()).containsExactlyInAnyOrder(JsonField.THREAD, JsonField.LOGGER);
		assertThat(json.names()).containsEntry(JsonField.TIME, "@timestamp").containsEntry(JsonField.MESSAGE, "msg").hasSize(2);
		assertThat(json.constants()).containsEntry("service", "orders").containsEntry("env", "prod").hasSize(2);
	}

	@Test
	void theBuilderSetsTheSame() {
		var json = InkwellConfig.builder().ring(RingKind.HEAP).sink(Sinks.discard()).format(LineFormat.JSON).jsonTime(JsonTime.EPOCH_MILLIS)
				.jsonLowerCaseLevels(true).jsonOmit(JsonField.THREAD).jsonName(JsonField.LEVEL, "severity").jsonField("service", "orders").build()
				.engineSettings().json();

		assertThat(json.epochMillis()).isTrue();
		assertThat(json.lowerCaseLevels()).isTrue();
		assertThat(json.omitted()).containsExactly(JsonField.THREAD);
		assertThat(json.names()).containsEntry(JsonField.LEVEL, "severity");
		assertThat(json.constants()).containsEntry("service", "orders");
	}

	@Test
	void aWrongValueIsRejectedWithTheValueInTheMessage() {
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "xml")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("The format must be text or json, got xml");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.time", "unix")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("The JSON time must be iso or epochMillis, got unix");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.level", "Title")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("The JSON level case must be upper or lower, got Title");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.omit", "caller")))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The JSON field must be one of time, level, thread, logger, mdc, message, error, stack, got caller");
	}

	@Test
	void aSettingThatCanNotWorkIsRejected() {
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.omit", "message")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("Only time, level, thread, logger and mdc can be left out, got message");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.name.level", "time")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("Two JSON fields are both named time");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.field.message", "x")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("Two JSON fields are both named message");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.name.mdc", "context")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("The mdc is written as one field per entry and has no name of its own");
		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.name.time", " ")))
				.isInstanceOf(IllegalArgumentException.class).hasMessage("The name of the time field can not be empty");
	}

	@Test
	void aNameThatIsFreeBecauseItsFieldIsLeftOutCanBeUsedAgain() {
		var json = InkwellConfig.fromProperties(properties("inkwell.format", "json", "inkwell.json.omit", "thread", "inkwell.json.field.thread", "main-pool"))
				.engineSettings().json();

		assertThat(json.constants()).containsEntry("thread", "main-pool");
	}

	private static Properties properties(String... pairs) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", "discard");
		for (var i = 0; i < pairs.length; i += 2) {
			properties.setProperty(pairs[i], pairs[i + 1]);
		}
		return properties;
	}

}
