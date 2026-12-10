package inkwell.internal.rolling.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.rolling.compress.CompressionFormat;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FileNamePatternTest {

	private static final Instant MONDAY_NOON = Instant.parse("2026-12-07T12:34:56Z");

	private static FileNamePattern parse(String text) {
		return FileNamePattern.parse(text, ZoneOffset.UTC, Locale.US);
	}

	@Test
	void aBareDateRendersYearMonthDay() {
		assertThat(parse("app.%d.log").plainName(MONDAY_NOON, 0)).isEqualTo("app.2026-12-07.log");
	}

	@Test
	void theIndexIsRenderedPlainOrZeroPadded() {
		assertThat(parse("app.%i.log").plainName(MONDAY_NOON, 7)).isEqualTo("app.7.log");
		assertThat(parse("app.%03i.log").plainName(MONDAY_NOON, 7)).isEqualTo("app.007.log");
		assertThat(parse("app.%03i.log").plainName(MONDAY_NOON, 1234)).isEqualTo("app.1234.log");
	}

	@Test
	void aZoneInTheDateShiftsTheRenderedDay() {
		var pattern = parse("app.%d{yyyy-MM-dd HH, Asia/Tokyo}.log");

		assertThat(pattern.plainName(Instant.parse("2026-12-07T16:30:00Z"), 0)).isEqualTo("app.2026-12-08 01.log");
	}

	@Test
	void aDateWithoutAZoneUsesTheSinkZone() {
		var pattern = FileNamePattern.parse("app.%d{yyyy-MM-dd HH}.log", ZoneOffset.ofHours(-5), Locale.US);

		assertThat(pattern.plainName(Instant.parse("2026-12-07T03:30:00Z"), 0)).isEqualTo("app.2026-12-06 22.log");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"%d{yyyy-MM-dd-HH-mm-ss}|2026-12-07T12:34:56Z|2026-12-07T12:34:57Z",
			"%d{yyyy-MM-dd-HH-mm}|2026-12-07T12:34:00Z|2026-12-07T12:35:00Z",
			"%d{yyyy-MM-dd-HH}|2026-12-07T12:00:00Z|2026-12-07T13:00:00Z",
			"%d{yyyy-MM-dd}|2026-12-07T00:00:00Z|2026-12-08T00:00:00Z",
			"%d{yyyy-'W'ww}|2026-12-06T00:00:00Z|2026-12-13T00:00:00Z",
			"%d{yyyy-MM}|2026-12-01T00:00:00Z|2027-01-01T00:00:00Z",
			"%d{yyyy}|2026-01-01T00:00:00Z|2027-01-01T00:00:00Z",
			"%d{yyyy/MM, aux}/%d{yyyy-MM-dd}|2026-12-07T00:00:00Z|2026-12-08T00:00:00Z",
			"%d{E MMM dd}|2026-12-07T00:00:00Z|2026-12-08T00:00:00Z"})
	void thePeriodIsTheSmallestUnitOfThePrimaryDate(String text, String start, String next) {
		var pattern = parse("app." + text + ".log");

		assertThat(pattern.hasPeriod()).isTrue();
		assertThat(pattern.periodStart(MONDAY_NOON)).isEqualTo(Instant.parse(start));
		assertThat(pattern.nextPeriodStart(MONDAY_NOON)).isEqualTo(Instant.parse(next));
	}

	@Test
	void aWeekStartsOnTheFirstDayOfTheDefaultLocale() {
		var sunday = FileNamePattern.parse("app.%d{yyyy-'W'ww}.log", ZoneOffset.UTC, Locale.US);
		var monday = FileNamePattern.parse("app.%d{yyyy-'W'ww}.log", ZoneOffset.UTC, Locale.FRANCE);

		assertThat(sunday.periodStart(MONDAY_NOON)).isEqualTo(Instant.parse("2026-12-06T00:00:00Z"));
		assertThat(monday.periodStart(MONDAY_NOON)).isEqualTo(Instant.parse("2026-12-07T00:00:00Z"));
	}

	@Test
	void aPeriodIsTakenInTheZoneOfTheDate() {
		var pattern = parse("app.%d{yyyy-MM-dd, Asia/Tokyo}.log");

		assertThat(pattern.periodStart(Instant.parse("2026-12-07T16:30:00Z"))).isEqualTo(Instant.parse("2026-12-07T15:00:00Z"));
	}

	@Test
	void anAuxDateIsRenderedButNeverBecomesThePeriod() {
		var pattern = parse("%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.log");

		assertThat(pattern.plainName(MONDAY_NOON, 0)).isEqualTo("2026/12/app.2026-12-07.log");
		assertThat(pattern.folderDepth()).isEqualTo(2);
		assertThat(pattern.root()).isEmpty();
	}

	@Test
	void theRootIsTheFolderPartBeforeTheFirstToken() {
		var pattern = parse("/var/log/app/%d{yyyy-MM}/sub/app.%i.log");

		assertThat(pattern.root()).isEqualTo("/var/log/app/");
		assertThat(pattern.folderDepth()).isEqualTo(2);
		assertThat(parse("logs/app.log").root()).isEqualTo("logs/");
		assertThat(parse("app.log").root()).isEmpty();
	}

	@ParameterizedTest
	@CsvSource({".gz,GZIP", ".zip,ZIP", ".deflate,DEFLATE", ".bz2,BZIP2", ".xz,XZ", ".zst,ZSTD"})
	void theEndingOfThePatternChoosesTheCompression(String ending, CompressionFormat expected) {
		var pattern = parse("app.%i.log" + ending);

		assertThat(pattern.compression()).isEqualTo(expected);
		assertThat(pattern.plainName(MONDAY_NOON, 1)).isEqualTo("app.1.log");
		assertThat(pattern.finishedName(MONDAY_NOON, 1)).isEqualTo("app.1.log" + ending);
		assertThat(parse("app.%i.log").compression()).isEqualTo(CompressionFormat.NONE);
	}

	@Test
	void theRegexRecognisesFinishedFilesWithAndWithoutTheEndingAndNeverATemporaryFile() {
		var regex = parse("app.%d{yyyy-MM-dd}.%i.log.gz").finishedRegex();

		assertThat(regex.matcher("app.2026-12-07.1.log").matches()).isTrue();
		assertThat(regex.matcher("app.2026-12-07.12.log.gz").matches()).isTrue();
		assertThat(regex.matcher("app.2026-12-07.1.log.gz.tmp").matches()).isFalse();
		assertThat(regex.matcher("app.2026-12-07.1.log.tmp").matches()).isFalse();
		assertThat(regex.matcher("app.2026-12-07.log").matches()).isFalse();
		assertThat(regex.matcher("xapp.2026-12-07.1.log").matches()).isFalse();
		assertThat(regex.matcher("app.2026-12-07.1.txt").matches()).isFalse();
		assertThat(regex.matcher("app.2026-12-07.1.logXgz").matches()).isFalse();
	}

	@Test
	void literalsInThePatternAreQuotedInTheRegex() {
		var regex = parse("a+b(1).%i.log").finishedRegex();

		assertThat(regex.matcher("a+b(1).3.log").matches()).isTrue();
		assertThat(regex.matcher("aab(1).3.log").matches()).isFalse();
		assertThat(regex.matcher("a+b(1)X3.log").matches()).isFalse();
	}

	@Test
	void textLettersInTheDateMatchLettersAndNumericLettersMatchDigits() {
		var regex = parse("app.%d{yyyy-MMM-dd EEE}.log").finishedRegex();

		assertThat(regex.matcher("app.2026-Dec-07 Mon.log").matches()).isTrue();
		assertThat(regex.matcher("app.2026-12-07 Mon.log").matches()).isFalse();
		assertThat(regex.matcher("app.2026-Dec-07 11.log").matches()).isFalse();
		assertThat(regex.matcher("app.2026-Dec-xx Mon.log").matches()).isFalse();
	}

	@Test
	void matchingAFinishedFileGivesItsKeyIndexAndWhetherItIsCompressed() {
		var pattern = parse("%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.%i.log.gz");

		var plain = pattern.match("2026/12/app.2026-12-07.4.log").orElseThrow();
		var compressed = pattern.match("2026/12/app.2026-12-07.4.log.gz").orElseThrow();

		assertThat(plain).isEqualTo(new FinishedName("2026/12/app.2026-12-07.4.log", 4, false));
		assertThat(compressed).isEqualTo(new FinishedName("2026/12/app.2026-12-07.4.log", 4, true));
		assertThat(pattern.match("2026/12/other.2026-12-07.4.log")).isEmpty();
	}

	@Test
	void aTemporaryFileBelongsToThePatternOnlyWhenItsTargetDoes() {
		var pattern = parse("app.%i.log.gz");

		assertThat(pattern.isTemporary("app.3.log.gz.tmp")).isTrue();
		assertThat(pattern.isTemporary("other.3.log.gz.tmp")).isFalse();
		assertThat(pattern.isTemporary("app.3.log.tmp")).isFalse();
		assertThat(pattern.isTemporary("app.3.log.gz")).isFalse();
	}

	@Test
	void theSameDateRegexOnlyMatchesTheRenderedDate() {
		var pattern = parse("app.%d{yyyy-MM-dd}.%i.log");

		var regex = pattern.sameDateRegex(MONDAY_NOON);

		assertThat(regex.matcher("app.2026-12-07.5.log").matches()).isTrue();
		assertThat(regex.matcher("app.2026-12-08.5.log").matches()).isFalse();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', quoteCharacter = '"', value = {
			"|can not be empty",
			"   |can not be empty",
			"logs/|has no file name",
			"app.%d{yyyy-MM-dd}.%d{HH}.log|more than one primary %d",
			"app.%d{yyyy/MM, aux}.log|only aux dates",
			"app.%d{yyyy-MM-dd, Mars/Base}.log|unknown time zone 'Mars/Base'",
			"app.%d{yyyy-MM-dd.log|without a closing }",
			"app.%d{}.log|empty date pattern",
			"app.%d{---}.log|without any date letter",
			"app.%d{yyyy-j}.log|invalid date pattern",
			"app.%d{yyyy-MM-dd a}.log|'a' in the date pattern",
			"app.%d{yyyy-QQ}.log|'Q' in the date pattern",
			"app.%d{yyyy[-MM]}.log|'[' in the date pattern",
			"app.%i.%i.log|more than one %i",
			"app.%012i.log|pads %i to 12 digits",
			"app.%00i.log|pads %i to 0 digits",
			"app.%d{yyyy, UTC, Asia/Tokyo}.log|more than one time zone"})
	void everyInvalidPatternIsRejectedWithItsMessage(String text, String message) {
		assertThatThrownBy(() -> parse(text)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(message);
	}

	@Test
	void aNullPatternIsRejected() {
		assertThatThrownBy(() -> parse(null)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("can not be empty");
	}

	@ParameterizedTest
	@ValueSource(strings = {"app.log", "app.%d.log", "app.%i.log", "logs/%d{yyyy}/app.%03i.log.xz"})
	void validPatternsAreAccepted(String text) {
		assertThat(parse(text).finishedRegex()).isNotNull();
	}

}
