package inkwell.internal.rolling.cron;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class CronExpressionTest {

	private static final Instant MONDAY_MORNING = Instant.parse("2026-12-07T10:07:30Z");

	private static Instant fireAfter(String expression, Instant instant) {
		return CronExpression.parse(expression).firstAfter(instant, ZoneOffset.UTC).orElseThrow();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"0 0 12 * * ?|2026-12-07T12:00:00Z",
			"0 0 12 * * *|2026-12-07T12:00:00Z",
			"0 0 * * * ?|2026-12-07T11:00:00Z",
			"0 0,30 8,20 * * ?|2026-12-07T20:00:00Z",
			"0 0 9-11 * * ?|2026-12-07T11:00:00Z",
			"0 */15 * * * ?|2026-12-07T10:15:00Z",
			"0 5/20 * * * ?|2026-12-07T10:25:00Z",
			"*/20 * * * * ?|2026-12-07T10:07:40Z",
			"0 0 6 ? * MON-FRI|2026-12-08T06:00:00Z",
			"0 0 6 ? * sat,sun|2026-12-12T06:00:00Z",
			"0 0 0 ? * 1|2026-12-13T00:00:00Z",
			"0 0 0 ? * 2|2026-12-14T00:00:00Z",
			"0 0 0 1 JAN ?|2027-01-01T00:00:00Z",
			"0 0 0 1 JAN-MAR ?|2027-01-01T00:00:00Z",
			"0 0 0 15 * ?|2026-12-15T00:00:00Z",
			"0 30 10 ? * *|2026-12-07T10:30:00Z",
			"0 0 0 1 1 ? 2030|2030-01-01T00:00:00Z",
			"0 0 0 29 2 ?|2028-02-29T00:00:00Z",
			"0 0 22-2 * * ?|2026-12-07T22:00:00Z",
			"0 0 0 ? DEC FRI|2026-12-11T00:00:00Z"})
	void theFirstFireTimeAfterAnInstantFollowsEveryFieldKind(String expression, String expected) {
		assertThat(fireAfter(expression, MONDAY_MORNING)).isEqualTo(Instant.parse(expected));
	}

	@Test
	void aFireTimeEqualToTheInstantIsNotAfterIt() {
		var noon = Instant.parse("2026-12-07T12:00:00Z");

		assertThat(fireAfter("0 0 12 * * ?", noon)).isEqualTo(Instant.parse("2026-12-08T12:00:00Z"));
		assertThat(fireAfter("0 0 12 * * ?", noon.minusMillis(1))).isEqualTo(noon);
	}

	@Test
	void theFireTimeIsTakenInTheGivenZone() {
		var tokyo = ZoneId.of("Asia/Tokyo");

		var fire = CronExpression.parse("0 0 0 * * ?").firstAfter(Instant.parse("2026-12-07T10:00:00Z"), tokyo).orElseThrow();

		assertThat(fire).isEqualTo(Instant.parse("2026-12-07T15:00:00Z"));
	}

	@Test
	void anExpressionWhoseYearIsPastHasNoFireTime() {
		assertThat(CronExpression.parse("0 0 0 1 1 ? 2020").firstAfter(MONDAY_MORNING, ZoneOffset.UTC)).isEmpty();
	}

	@Test
	void aLocalTimeThatDoesNotExistOnADaylightSavingDayFiresWhenTheClockSkipsAhead() {
		var berlin = ZoneId.of("Europe/Berlin");

		var fire = CronExpression.parse("0 30 2 * * ?").firstAfter(Instant.parse("2027-03-28T00:00:00Z"), berlin).orElseThrow();

		assertThat(fire).isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"0 0 L * * ?",
			"0 0 0 15W * ?",
			"0 0 0 LW * ?",
			"0 0 0 ? * 6#3",
			"0 0 0 ? * 5L",
			"0 0 0 L-3 * ?",
			"nonsense",
			"0 0 12 * *",
			"0 0 12 * * ? 2030 extra",
			"0 0 12 1 * MON",
			"0 61 12 * * ?",
			"0 0 25 * * ?",
			"0 0 0 32 * ?",
			"0 0 0 * 13 ?",
			"0 0 0 ? * 8",
			"0 0 0 ? * FUN",
			"0 0 0 1 * ? 1900",
			"0 0/0 * * * ?",
			"0 ? 12 * * ?",
			"0 0 0 1- * ?",
			"0 0 0 1-2-3 * ?",
			"0 0 x * * ?",
			"0 0 12 * * ?,"})
	void everyUnsupportedOrBrokenExpressionIsRejectedWithItsText(String expression) {
		assertThatThrownBy(() -> CronExpression.parse(expression))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("'" + expression + "'");
	}

	@Test
	void anEmptyExpressionIsRejected() {
		assertThatThrownBy(() -> CronExpression.parse(" ")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("can not be empty");
		assertThatThrownBy(() -> CronExpression.parse(null)).isInstanceOf(IllegalArgumentException.class);
	}

}
