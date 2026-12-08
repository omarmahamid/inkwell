package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CronRollTest {

	private static final String OPENED_AT_NAME = "app.%d{yyyy-MM-dd-HH-mm-ss}.%i.log";

	@TempDir
	Path directory;

	@Test
	void theFileRollsAtEachFireTimeAndIsNamedAfterTheInstantItWasOpened() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:07:30Z"));
		var sink = cronSink("0 0 * * * ?", time);

		TestWrites.write(sink, "a\n");
		time.set(Instant.parse("2026-12-07T10:59:59Z"));
		TestWrites.write(sink, "b\n");
		time.set(Instant.parse("2026-12-07T11:00:00Z"));
		TestWrites.write(sink, "c\n");
		time.set(Instant.parse("2026-12-07T11:30:00Z"));
		TestWrites.write(sink, "d\n");
		time.set(Instant.parse("2026-12-07T12:00:00Z"));
		TestWrites.write(sink, "e\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-07-10-07-30.1.log", "app.2026-12-07-11-00-00.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07-10-07-30.1.log"))).isEqualTo("a\nb\n");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07-11-00-00.1.log"))).isEqualTo("c\nd\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("e\n");
	}

	@Test
	void theDatePeriodOfThePatternNoLongerTriggersARollWhenCronIsSet() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:07:30Z"));
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("app.%d{yyyy-MM-dd}.%i.log")
				.cron("0 0 12 ? * FRI")
				.timeSource(time, ZoneOffset.UTC)
				.build();

		TestWrites.write(sink, "monday\n");
		time.set(Instant.parse("2026-12-08T00:00:01Z"));
		TestWrites.write(sink, "tuesday\n");
		time.set(Instant.parse("2026-12-11T12:00:00Z"));
		TestWrites.write(sink, "friday\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.1.log"))).isEqualTo("monday\ntuesday\n");
	}

	@Test
	void anEmptyFileIsNotRolledAndWaitsForItsFirstLine() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:07:30Z"));
		var sink = cronSink("0 0 * * * ?", time);

		time.set(Instant.parse("2026-12-07T15:00:00Z"));
		TestWrites.write(sink, "late first line\n");
		time.set(Instant.parse("2026-12-07T15:30:00Z"));
		TestWrites.write(sink, "same hour\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
	}

	@Test
	void aFileFoundAtStartIsDueFromItsLastModifiedTime() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.writeString(active, "left over\n");
		Files.setLastModifiedTime(active, FileTime.from(Instant.parse("2026-12-07T10:05:00Z")));
		var sink = cronSink("0 0 * * * ?", new SettableTime(Instant.parse("2026-12-07T11:30:00Z")));

		TestWrites.write(sink, "new\n");
		sink.close();

		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07-10-05-00.1.log"))).isEqualTo("left over\n");
		assertThat(RolledFiles.content(active)).isEqualTo("new\n");
	}

	@Test
	void aWeekdayCronRollsOnTheNextMatchingDay() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-11T10:00:00Z"));
		var sink = cronSink("0 0 6 ? * MON-FRI", time);

		TestWrites.write(sink, "friday\n");
		time.set(Instant.parse("2026-12-13T10:00:00Z"));
		TestWrites.write(sink, "sunday\n");
		time.set(Instant.parse("2026-12-14T06:00:00Z"));
		TestWrites.write(sink, "monday\n");
		time.set(Instant.parse("2026-12-15T06:00:00Z"));
		TestWrites.write(sink, "tuesday\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-11-10-00-00.1.log", "app.2026-12-14-06-00-00.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-11-10-00-00.1.log"))).isEqualTo("friday\nsunday\n");
	}

	@Test
	void aCronThatFiresEverySecondRollsOnTheNextSecondAndNamesTheFileAfterItsOpening() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T10:07:30Z"));
		var sink = cronSink("* * * * * ?", time);

		TestWrites.write(sink, "a\n");
		TestWrites.write(sink, "b\n");
		time.set(Instant.parse("2026-12-07T10:07:31Z"));
		TestWrites.write(sink, "c\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07-10-07-30.1.log", "application.log");
	}

	@Test
	void cronNeedsAnActiveFileNoRollSettingAndAnIndex() {
		var file = this.directory.resolve("application.log");

		assertThatThrownBy(() -> Sinks.rollingPattern(this.directory + "/app.%i.log").cron("0 0 * * * ?").build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cron needs an active file");
		assertThatThrownBy(() -> Sinks.rollingFile(file).cron("0 0 * * * ?").roll(RollPeriod.DAILY).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cron can not be combined with roll");
		assertThatThrownBy(() -> Sinks.rollingFile(file).pattern("app.%d{yyyy-MM-dd}.log").cron("0 0 * * * ?").build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cron needs %i");
	}

	@Test
	void everyUnsupportedOrBrokenExpressionIsRejectedWithItsText() {
		var file = this.directory.resolve("application.log");

		for (var expression : new String[] {"0 0 L * * ?", "0 0 0 15W * ?", "0 0 0 ? * 6#3", "every hour", "0 0 0 * *"}) {
			assertThatThrownBy(() -> Sinks.rollingFile(file).cron(expression))
					.isInstanceOf(IllegalArgumentException.class)
					.hasMessageContaining("'" + expression + "'");
		}
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	private Sink cronSink(String expression, SettableTime time) {
		return Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern(OPENED_AT_NAME)
				.cron(expression)
				.timeSource(time, ZoneOffset.UTC)
				.build();
	}

}
