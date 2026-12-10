package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PatternRollTest {

	private static final Instant MONDAY_MORNING = Instant.parse("2026-12-07T10:07:30Z");

	@TempDir
	Path directory;

	private Locale savedLocale;

	@BeforeEach
	void useTheUsLocaleForWeeks() {
		this.savedLocale = Locale.getDefault();
		Locale.setDefault(Locale.US);
	}

	@AfterEach
	void restoreTheLocale() {
		Locale.setDefault(this.savedLocale);
	}

	@ParameterizedTest
	@CsvSource({
			"app.%d{yyyy-MM-dd-HH-mm-ss}.log,2026-12-07T10:07:30Z,2026-12-07T10:07:31Z,app.2026-12-07-10-07-30.log",
			"app.%d{yyyy-MM-dd-HH-mm}.log,2026-12-07T10:07:59Z,2026-12-07T10:08:00Z,app.2026-12-07-10-07.log",
			"app.%d{yyyy-MM-dd-HH}.log,2026-12-07T10:59:59Z,2026-12-07T11:00:00Z,app.2026-12-07-10.log",
			"app.%d{yyyy-MM-dd}.log,2026-12-07T23:59:59Z,2026-12-08T00:00:00Z,app.2026-12-07.log",
			"app.%d{yyyy-'W'ww}.log,2026-12-12T23:59:59Z,2026-12-13T00:00:00Z,app.2026-W50.log",
			"app.%d{yyyy-MM}.log,2026-12-31T23:59:59Z,2027-01-01T00:00:00Z,app.2026-12.log",
			"app.%d{yyyy}.log,2026-12-31T23:59:59Z,2027-01-01T00:00:00Z,app.2026.log"})
	void eachRollPeriodProducesTheNameOfTheFinishedPeriod(String pattern, String before, String after, String finished) throws IOException {
		var time = new SettableTime(Instant.parse(before));
		var sink = sink(pattern, time);

		TestWrites.write(sink, "first\n");
		TestWrites.write(sink, "still first\n");
		time.set(Instant.parse(after));
		TestWrites.write(sink, "second\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(finished, "application.log");
		assertThat(RolledFiles.content(this.directory.resolve(finished))).isEqualTo("first\nstill first\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("second\n");
	}

	@Test
	void aWriteInsideTheSamePeriodNeverRolls() throws IOException {
		var time = new SettableTime(MONDAY_MORNING);
		var sink = sink("app.%d{yyyy-MM-dd-HH-mm}.log", time);

		TestWrites.write(sink, "one\n");
		time.set(Instant.parse("2026-12-07T10:07:59Z"));
		TestWrites.write(sink, "two\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
	}

	@Test
	void aZoneInTheDateShiftsTheDayBoundary() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T14:30:00Z"));
		var tokyo = sink("app.%d{yyyy-MM-dd, Asia/Tokyo}.log", time);
		var utcFile = this.directory.resolve("utc");
		Files.createDirectory(utcFile);
		var utc = Sinks.rollingFile(utcFile.resolve("application.log"))
				.pattern("app.%d{yyyy-MM-dd}.log")
				.timeSource(time, ZoneOffset.UTC)
				.build();

		TestWrites.write(tokyo, "before\n");
		TestWrites.write(utc, "before\n");
		time.set(Instant.parse("2026-12-07T15:30:00Z"));
		TestWrites.write(tokyo, "after\n");
		TestWrites.write(utc, "after\n");
		tokyo.close();
		utc.close();

		assertThat(RolledFiles.names(this.directory)).contains("app.2026-12-07.log", "application.log");
		assertThat(RolledFiles.names(utcFile)).containsExactly("application.log");
	}

	@Test
	void anAuxDateCreatesItsFoldersForTheFinishedFile() throws IOException {
		var time = new SettableTime(MONDAY_MORNING);
		var sink = sink("%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.log", time);

		TestWrites.write(sink, "first\n");
		time.set(Instant.parse("2026-12-08T00:00:01Z"));
		TestWrites.write(sink, "second\n");
		sink.close();

		assertThat(RolledFiles.relativeFiles(this.directory)).containsExactly("2026/12/app.2026-12-07.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("2026/12/app.2026-12-07.log"))).isEqualTo("first\n");
	}

	@Test
	void aZeroPaddedIndexCountsUpWhenOnlyTheSizeRolls() throws IOException {
		var time = new SettableTime(MONDAY_MORNING);
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("app.%03i.log")
				.maxBytes(10)
				.timeSource(time, ZoneOffset.UTC)
				.build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		time.set(Instant.parse("2027-12-07T10:07:30Z"));
		TestWrites.write(sink, "line 3\n");
		TestWrites.write(sink, "line 4\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.001.log", "app.002.log", "app.003.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.003.log"))).isEqualTo("line 3\n");
	}

	@Test
	void theIndexOfAPeriodPatternContinuesAfterTheHighestIndexOfTheSameDateOnly() throws IOException {
		Files.writeString(this.directory.resolve("app.2026-12-07.004.log"), "four\n");
		Files.writeString(this.directory.resolve("app.2026-12-08.009.log"), "other day\n");
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("app.%d{yyyy-MM-dd}.%03i.log")
				.maxBytes(10)
				.timeSource(new SettableTime(MONDAY_MORNING), ZoneOffset.UTC)
				.build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-07.004.log", "app.2026-12-07.005.log", "app.2026-12-08.009.log", "application.log");
	}

	@Test
	void aTargetThatAlreadyExistsIsNeverOverwrittenAndTheFailureIsReportedOnce() throws IOException {
		Files.writeString(this.directory.resolve("app.2026-12-07.log"), "precious\n");
		var time = new SettableTime(MONDAY_MORNING);
		var sink = sink("app.%d{yyyy-MM-dd}.log", time);
		var captured = new ByteArrayOutputStream();
		var savedError = System.err;
		System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
		try {
			TestWrites.write(sink, "first\n");
			time.set(Instant.parse("2026-12-08T00:00:01Z"));
			TestWrites.write(sink, "second\n");
			TestWrites.write(sink, "third\n");
		} finally {
			System.setErr(savedError);
			sink.close();
		}

		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.log"))).isEqualTo("precious\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("first\nsecond\nthird\n");
		assertThat(captured.toString(StandardCharsets.UTF_8)).containsOnlyOnce("could not roll the log file");
	}

	private Sink sink(String pattern, SettableTime time) {
		return Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern(pattern)
				.timeSource(time, ZoneOffset.UTC)
				.build();
	}

}
