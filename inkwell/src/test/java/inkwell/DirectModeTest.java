package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectModeTest {

	private static final Instant DECEMBER_7 = Instant.parse("2026-12-07T10:00:00Z");

	@TempDir
	Path directory;

	@Test
	void linesAreWrittenStraightIntoThePatternNameAndNothingIsRenamed() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = sink("app.%d{yyyy-MM-dd}.log", time);

		TestWrites.write(sink, "first\n");
		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log");
		time.set(Instant.parse("2026-12-07T23:59:59Z"));
		TestWrites.write(sink, "same day\n");
		time.set(Instant.parse("2026-12-08T00:00:01Z"));
		TestWrites.write(sink, "next day\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log", "app.2026-12-08.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.log"))).isEqualTo("first\nsame day\n");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-08.log"))).isEqualTo("next day\n");
	}

	@Test
	void anIdlePeriodLeavesNoEmptyFileBehind() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = sink("app.%d{yyyy-MM-dd}.log", time);

		TestWrites.write(sink, "monday\n");
		time.set(Instant.parse("2026-12-10T08:00:00Z"));
		TestWrites.write(sink, "thursday\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log", "app.2026-12-10.log");
	}

	@Test
	void theSizeRollsInsideOnePeriodWithCountingIndexes() throws IOException {
		var sink = sink("app.%d{yyyy-MM-dd}.%i.log", new SettableTime(DECEMBER_7), 10);

		for (var line = 1; line <= 4; line++) {
			TestWrites.write(sink, "line " + line + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-07.1.log", "app.2026-12-07.2.log", "app.2026-12-07.3.log", "app.2026-12-07.4.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.3.log"))).isEqualTo("line 3\n");
	}

	@Test
	void aRestartContinuesInTheHighestExistingIndexOfThePeriod() throws IOException {
		var first = sink("app.%d{yyyy-MM-dd}.%i.log", new SettableTime(DECEMBER_7), 10);
		for (var line = 1; line <= 3; line++) {
			TestWrites.write(first, "line " + line + "\n");
		}
		first.close();

		var second = sink("app.%d{yyyy-MM-dd}.%i.log", new SettableTime(DECEMBER_7), 10);
		TestWrites.write(second, "a\n");
		TestWrites.write(second, "bbbbb\n");
		second.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-07.1.log", "app.2026-12-07.2.log", "app.2026-12-07.3.log", "app.2026-12-07.4.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.3.log"))).isEqualTo("line 3\na\n");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.4.log"))).isEqualTo("bbbbb\n");
	}

	@Test
	void aRestartNeverReopensAnIndexThatOnlyExistsCompressed() throws IOException {
		Files.writeString(this.directory.resolve("app.2026-12-07.1.log.gz"), "compressed\n");
		Files.writeString(this.directory.resolve("app.2026-12-07.2.log.gz"), "compressed\n");
		var sink = sink("app.%d{yyyy-MM-dd}.%i.log", new SettableTime(DECEMBER_7), 100);

		TestWrites.write(sink, "new\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-07.1.log.gz", "app.2026-12-07.2.log.gz", "app.2026-12-07.3.log");
	}

	@Test
	void aPatternWithOnlyAnIndexCountsUpBySizeAcrossDays() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = sink("app.%i.log", time, 10);

		TestWrites.write(sink, "line 1\n");
		time.set(Instant.parse("2026-12-09T10:00:00Z"));
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.1.log", "app.2.log");
	}

	@Test
	void foldersOfThePatternAreCreatedWhenTheFileIsFirstWritten() throws IOException {
		var sink = sink("logs/%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.log", new SettableTime(DECEMBER_7));

		TestWrites.write(sink, "line\n");
		sink.close();

		assertThat(RolledFiles.relativeFiles(this.directory)).containsExactly("logs/2026/12/app.2026-12-07.log");
	}

	@Test
	void theFileBeingWrittenHasNoCompressionEndingAndAFinishedOneGetsIt() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log.gz")
				.timeSource(time, ZoneOffset.UTC)
				.build();

		TestWrites.write(sink, "monday\n");
		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log");
		time.set(Instant.parse("2026-12-08T10:00:00Z"));
		TestWrites.write(sink, "tuesday\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-07.log.gz", "app.2026-12-08.log");
		assertThat(RolledFiles.content(this.directory.resolve("app.2026-12-07.log.gz"))).isEqualTo("monday\n");
	}

	@Test
	void aSecondSinkOnTheSameCurrentFileIsRefusedUnlessItIsShared() throws IOException {
		var first = sink("app.%d{yyyy-MM-dd}.log", new SettableTime(DECEMBER_7));
		try {
			assertThatThrownBy(() -> sink("app.%d{yyyy-MM-dd}.log", new SettableTime(DECEMBER_7)))
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("in use by another process");
		} finally {
			first.close();
		}
	}

	@Test
	void aSizeLimitWithoutAnIndexInThePatternIsRejected() {
		assertThatThrownBy(() -> sink("app.%d{yyyy-MM-dd}.log", new SettableTime(DECEMBER_7), 10))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("maxBytes needs %i");
	}

	@Test
	void retentionAppliesToTheFinishedFilesOfADirectSink() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log").maxFiles(1)
				.timeSource(time, ZoneOffset.UTC).build();

		for (var day = 7; day <= 10; day++) {
			time.set(Instant.parse("2026-12-" + String.format("%02d", day) + "T10:00:00Z"));
			TestWrites.write(sink, "day " + day + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-09.log", "app.2026-12-10.log");
	}

	private Sink sink(String pattern, SettableTime time) {
		return Sinks.rollingPattern(this.directory + "/" + pattern).timeSource(time, ZoneOffset.UTC).build();
	}

	private Sink sink(String pattern, SettableTime time, long maxBytes) {
		return Sinks.rollingPattern(this.directory + "/" + pattern).maxBytes(maxBytes).timeSource(time, ZoneOffset.UTC).build();
	}

}
